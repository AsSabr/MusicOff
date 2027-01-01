package tv.nomusic

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Берёт последнюю секунду звука, спрашивает модель и сообщает решение. Пока звучит музыка, между этими проверками часто
 * слушает последние полсекунды звука без музыки ([voice]): за музыкой модель речь почти не слышит, а в нём узнаёт сразу.
 * Если телевизору это не по силам, слушает полсекунды обычного звука.
 */
class Detector(
    private val classifier: Classifier,
    private val decider: Decider,
    initial: Input,
    private val voice: () -> VoiceSpotter?,
    private val onResult: (Scores, voice: Float, silent: Boolean) -> Unit,
) {
    class Input(val ring: FloatRing, val levelDb: () -> Float)

    @Volatile var input = initial
        set(value) { field = value; resetRequested = true }
    @Volatile private var resetRequested = false
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        running = true
        thread = Thread({ loop() }, "detector").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(2000)
        thread = null
    }

    private val window = FloatArray(Classifier.WINDOW)
    private val half = FloatArray(Classifier.WINDOW / 2)
    private var inferMs = 0f
    /** Насколько уверенно речь слышна в звуке без музыки. */
    private var voiceScore = 0f
    /** Музыка и другие звуки по двум последним проверкам: за секунду и за полсекунды. Берём то, что слышно яснее. */
    @Volatile var nearMusic = 0f
        private set
    @Volatile var nearOther = 0f
        private set
    /** Самый заметный вид звуков по слабым признакам за последнюю секунду; 1 на пороге. */
    @Volatile var hint = 0f
        private set
    private val hints = Hints()
    /** Музыка, в которой уверены обе проверки. */
    @Volatile var sureMusic = 0f
        private set

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        var lastTotal = -1L
        var fullAt = 0L
        var last = NOTHING
        while (running) {
            val started = SystemClock.elapsedRealtime()
            val src = input
            if (resetRequested) { resetRequested = false; lastTotal = -1; fullAt = 0 }
            val was = decider.verdict
            var hop = if (was == Verdict.CLEAN) HOP_MS else MUSIC_HOP_MS
            if (was != Verdict.CLEAN && started - fullAt < HOP_MS) {
                val asked = checkVoice(src)
                hear(last, short)
                if (!asked) hop = FRAME_MS
                if (asked || decider.verdict != was) onResult(last, voiceScore, false)
            } else {
                val total = src.ring.total
                if (total != lastTotal && src.ring.latest(window)) {
                    lastTotal = total
                    fullAt = started
                    val silent = src.levelDb() < SILENT_DB || rms(window) == 0f
                    last = if (silent) NOTHING else classify(window)
                    var verdict = decider.update(last.music, last.speech, last.singing, silent, SystemClock.elapsedRealtime())
                    // Музыка только что нашлась. Прежде чем глушить, убеждаемся, что под неё не говорят.
                    if (was == Verdict.CLEAN && verdict == Verdict.MUSIC) { checkVoice(src); verdict = decider.verdict }
                    if (verdict == Verdict.CLEAN) { voiceScore = 0f; short = NOTHING }
                    hear(last, short)
                    hint = hints.add(last.hints, short.hints)
                    // До 20 строк в секунду, нужны только при отладке: adb shell setprop log.tag.NoMusicDet DEBUG
                    if (Log.isLoggable("NoMusicDet", Log.DEBUG)) Log.d("NoMusicDet", "%s music=%.2f speech=%.2f singing=%.2f voice=%.2f other=%.2f hint=%.2f top=%s level=%.0f infer=%.0f"
                        .format(java.util.Locale.US, verdict, last.music, last.speech, last.singing, voiceScore, nearOther, hint, last.top, src.levelDb(), inferMs))
                    onResult(last, voiceScore, silent)
                }
            }
            // На слабом процессоре проверяем реже, чтобы не мешать воспроизведению.
            if (hop != FRAME_MS) hop = maxOf(hop, (inferMs * 2).toLong())
            val wait = hop - (SystemClock.elapsedRealtime() - started)
            if (wait > 0) Thread.sleep(wait)
        }
    }

    /** Последняя проверка полсекунды обычного звука. */
    private var short = NOTHING

    private fun hear(a: Scores, b: Scores) {
        nearMusic = maxOf(a.music, b.music)
        nearOther = maxOf(a.other, b.other)
        sureMusic = minOf(a.music, b.music)
    }

    /** Говорят ли поверх музыки. false, если голоса явно нет и модель не понадобилась. */
    private fun checkVoice(src: Input): Boolean {
        val v = voice()
        if (v != null && v.latest(half)) {
            if (v.nearDb < VOICE_FLOOR_DB) {
                voiceScore = 0f
                decider.updateVoice(0f, 0f, SystemClock.elapsedRealtime())
                return false
            }
            val s = classify(half)
            voiceScore = s.speech
            decider.updateVoice(s.speech, s.singing, SystemClock.elapsedRealtime())
        } else if (src.ring.latest(half)) {
            val s = classify(half)
            short = s
            voiceScore = 0f
            decider.updateShort(s.speech, s.singing, SystemClock.elapsedRealtime())
        }
        return true
    }

    private fun classify(x: FloatArray): Scores {
        val started = System.nanoTime()
        val s = classifier.classify(x)
        val took = (System.nanoTime() - started) / 1e6f
        inferMs = if (inferMs == 0f) took else inferMs * 0.9f + took * 0.1f
        return s
    }

    companion object {
        private val NOTHING = Scores(0f, 0f, 0f, "Silence")
        const val HOP_MS = 200L
        const val MUSIC_HOP_MS = 50L
        const val FRAME_MS = 16L
        /** Если голоса в звуке меньше, это музыка: модель можно не спрашивать. */
        const val VOICE_FLOOR_DB = -24f
        // Уровень измеряется после регулятора громкости, поэтому порог почти у цифровой тишины.
        const val SILENT_DB = -90f
    }
}
