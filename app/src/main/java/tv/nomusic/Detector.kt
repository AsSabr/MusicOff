package tv.nomusic

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Берёт последнюю секунду звука, спрашивает модель и сообщает решение. Пока звучит музыка, проверяет вдвое чаще
 * и через раз слушает только последние полсекунды: так начало речи заметно раньше.
 */
class Detector(
    private val classifier: Classifier,
    private val decider: Decider,
    initial: Input,
    private val onResult: (Scores, inferMs: Int, silent: Boolean) -> Unit,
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

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val window = FloatArray(Classifier.WINDOW)
        val short = FloatArray(Classifier.WINDOW)
        var inferMs = 0f
        var lastTotal = -1L
        var last = Scores(0f, 0f, 0f, "Silence")
        var wasShort = false
        while (running) {
            val started = SystemClock.elapsedRealtime()
            val src = input
            if (resetRequested) { resetRequested = false; lastTotal = -1 }
            val total = src.ring.total
            if (total != lastTotal && src.ring.latest(window)) {
                lastTotal = total
                val silent = src.levelDb() < SILENT_DB || rms(window) == 0f
                if (!silent && !wasShort && decider.verdict != Verdict.CLEAN) {
                    wasShort = true
                    val half = window.size / 2
                    for (i in short.indices) short[i] = window[half + i % half]
                    val s = classifier.classify(short)
                    decider.updateShort(s.speech, s.singing, SystemClock.elapsedRealtime())
                } else {
                    wasShort = false
                    last = if (silent) Scores(0f, 0f, 0f, "Silence") else classifier.classify(window)
                    val took = SystemClock.elapsedRealtime() - started
                    if (!silent) inferMs = if (inferMs == 0f) took.toFloat() else inferMs * 0.9f + took * 0.1f
                    val verdict = decider.update(last.music, last.speech, last.singing, silent, SystemClock.elapsedRealtime())
                    Log.d("NoMusicDet", "%s music=%.2f speech=%.2f singing=%.2f top=%s level=%.0f infer=%d"
                        .format(java.util.Locale.US, verdict, last.music, last.speech, last.singing, last.top, src.levelDb(), took))
                }
                onResult(last, inferMs.toInt(), silent)
            }
            // На слабом процессоре проверяем реже, чтобы не мешать воспроизведению.
            val hop = maxOf(if (decider.verdict == Verdict.CLEAN) HOP_MS else MUSIC_HOP_MS, (inferMs * 2.5f).toLong())
            val wait = hop - (SystemClock.elapsedRealtime() - started)
            if (wait > 0) Thread.sleep(wait)
        }
    }

    companion object {
        const val HOP_MS = 200L
        const val MUSIC_HOP_MS = 100L
        // Уровень измеряется после регулятора громкости, поэтому порог почти у цифровой тишины.
        const val SILENT_DB = -90f
    }
}
