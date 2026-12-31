package tv.nomusic

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlin.math.log10

/**
 * Быстрый признак голоса: какая доля энергии остаётся после выделения голоса моделью GTCRN.
 * Чистую музыку она почти целиком убирает, а с первым словом доля резко растёт.
 */
class VoiceGate {
    private val input = DoubleArray(FRAMES)
    private val voice = DoubleArray(FRAMES)
    private var pos = 0
    private var count = 0
    private val past = FloatArray(PAST) { NONE }
    private var pastPos = 0
    private var pastCount = 0
    private val sorted = FloatArray(PAST)

    /** Доля голоса за последние 128 мс, дБ. */
    var shareDb = NONE
        private set
    /** Голоса много: не тише музыки или почти. */
    var strong = false
        private set
    /** Голоса заметно больше, чем было только что в одной музыке. В фильмах он часто тише музыки, и порога [strong] не достигает. */
    var jump = false
        private set

    /**
     * Средние квадраты кадра до и после выделения голоса. true, если голос заметен.
     * [music]: сейчас звучит только музыка, по таким кадрам судим, что для неё обычно.
     * [quiet]: громкость убавлена нами. Такой звук приходит искажённым, и голоса модель находит в нём меньше.
     */
    fun push(inPower: Double, voicePower: Double, music: Boolean = false, quiet: Boolean = false): Boolean {
        input[pos] = inPower
        voice[pos] = voicePower
        pos = (pos + 1) % FRAMES
        if (count < FRAMES) count++
        val a = input.sum()
        val b = voice.sum()
        shareDb = if (a > 0 && b > 0) (10 * log10(b / a)).toFloat() else NONE
        val audible = count == FRAMES && a / FRAMES > MIN_POWER
        strong = audible && shareDb > if (quiet) QUIET_STRONG_DB else STRONG_DB
        jump = audible && shareDb > JUMP_FLOOR_DB && pastCount >= PAST_MIN && shareDb > usual() + JUMP_DB
        if (music && audible) {
            past[pastPos] = shareDb
            pastPos = (pastPos + 1) % PAST
            if (pastCount < PAST) pastCount++
        }
        return strong || jump
    }

    /** Обычная доля «голоса» в одной музыке: выше бывает лишь в пятой части кадров. Самые новые кадры не в счёт. */
    private fun usual(): Float {
        val n = pastCount - SKIP
        for (i in 0 until n) sorted[i] = past[Math.floorMod(pastPos - 1 - SKIP - i, PAST)]
        sorted.sort(0, n)
        return sorted[n * 4 / 5]
    }

    fun reset() { count = 0; pos = 0; strong = false; jump = false }

    companion object {
        const val NONE = -99f
        const val FRAMES = 8
        const val STRONG_DB = -5f
        const val QUIET_STRONG_DB = -12f
        const val JUMP_DB = 12f
        const val JUMP_FLOOR_DB = -18f
        const val MIN_POWER = 6e-7
        private const val PAST = 134 // около 2 с
        private const val PAST_MIN = 18
        private const val SKIP = 6
    }
}

/**
 * Слушает звук кадрами по 16 мс и, пока звучит музыка ([wanted]), сообщает о голосе за десятые доли секунды.
 * Основной модели для этого нужна почти целая секунда звука.
 *
 * Звук, из которого убрана музыка, отдаёт основной модели ([latest]): в нём она узнаёт речь, которую за музыкой не слышит.
 *
 * Модель помнит, что звучало раньше, и с этой памятью узнаёт голос в разы быстрее, чем с чистого листа. Поэтому она
 * слушает без перерыва всё время, пока может пригодиться ([useful]), если телевизору это по силам.
 */
class VoiceSpotter(
    private val context: Context,
    private val input: () -> Detector.Input?,
    private val useful: () -> Boolean,
    private val verdict: () -> Verdict,
    private val quiet: () -> Boolean,
    private val onVoice: (strong: Boolean) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Доля времени кадра, которую занимает обработка, в процентах. */
    @Volatile var load = 0
        private set
    /** Телевизор не успевает: быстрый признак на время отключён. */
    @Volatile var tooSlow = false
        private set

    /** Наибольшая доля голоса примерно за последнюю секунду, дБ: по ней видно, верно ли выбран порог. */
    val recentDb: Int get() = recent.max().toInt()
    private val recent = FloatArray(64) { VoiceGate.NONE }
    @Volatile private var recentPos = 0

    private val voice = FloatRing(16000)
    @Volatile private var ready = false
    /** Наибольшая доля голоса за последние 0,1 с, дБ. */
    val nearDb: Float get() { var m = VoiceGate.NONE; for (i in 1..NEAR) m = maxOf(m, recent[Math.floorMod(recentPos - i, recent.size)]); return m }

    /** Последние отсчёты звука без музыки; false, если выделение голоса сейчас не работает или отстало. */
    fun latest(out: FloatArray) = ready && voice.latest(out)

    fun start() {
        running = true
        thread = Thread({ loop() }, "voice").also { it.start() }
    }

    fun stop() {
        running = false
        ready = false
        thread?.join(1000)
        thread = null
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val sep = try { Separator(context) } catch (e: Exception) { Log.w("NoMusic", "voice: $e"); tooSlow = true; return }
        val gate = VoiceGate()
        val src = FloatArray(Separator.HOP)
        val dst = FloatArray(Separator.HOP)
        var ring: FloatRing? = null
        var pos = 0L
        var warmUp = 0
        var cost = 0f // мс на кадр
        var measured = 0
        var retryAt = 0L
        repeat(COLD) { sep.process(src, dst) } // первые запуски модели в разы медленнее обычных
        while (running) {
            if (tooSlow) {
                if (SystemClock.elapsedRealtime() < retryAt) { Thread.sleep(200); continue }
                tooSlow = false
                measured = 0
            }
            val now = input()?.ring
            if (now == null || !useful() || (verdict() == Verdict.CLEAN && cost > FRAME_MS * ALWAYS)) {
                ring = null
                ready = false
                Thread.sleep(IDLE_MS)
                continue
            }
            if (now !== ring) {
                // Модели нужен разбег: прогоняем уже накопленный звук, но выводов по нему не делаем.
                ring = now
                pos = maxOf(0, now.total - WARM_UP * Separator.HOP)
                warmUp = WARM_UP
                sep.reset()
                gate.reset()
            } else if (now.total - pos > MAX_LAG) {
                // Отстали: пропускаем кусок звука, но память модели не теряем.
                pos = now.total - VoiceGate.FRAMES * Separator.HOP
                gate.reset()
            }
            while (running && now.read(pos, src)) {
                pos += src.size
                if (src.all { it == 0f }) { // пауза: ничего не играет
                    gate.push(0.0, 0.0)
                    voice.write(src, src.size)
                    recent[recentPos] = VoiceGate.NONE
                    recentPos = (recentPos + 1) % recent.size
                    continue
                }
                val started = System.nanoTime()
                sep.process(src, dst)
                voice.write(dst, dst.size)
                val ms = (System.nanoTime() - started) / 1e6f
                measured++
                cost += (ms - cost) / minOf(measured, STEADY)
                val v = verdict()
                val heard = gate.push(sep.inPower, sep.voicePower, v == Verdict.MUSIC, quiet())
                recent[recentPos] = gate.shareDb
                recentPos = (recentPos + 1) % recent.size
                if (warmUp > 0) warmUp-- else if (heard && v == Verdict.MUSIC) onVoice(gate.strong)
            }
            ready = warmUp == 0
            load = (cost / FRAME_MS * 100).toInt()
            if (measured >= STEADY && cost > FRAME_MS * 0.9f) {
                // Несколько секунд подряд не успеваем: не отнимаем процессор у проигрывателя, скоро попробуем снова.
                tooSlow = true
                ready = false
                retryAt = SystemClock.elapsedRealtime() + RETRY_MS
                ring = null
                Log.w("NoMusic", "voice: слишком медленно, $cost мс на кадр")
            }
            Thread.sleep(POLL_MS)
        }
    }

    private companion object {
        const val FRAME_MS = 16f
        /** По скольким кадрам судим о скорости: короткая заминка, например после включения ТВ, не в счёт. */
        const val STEADY = 300
        /** Какую долю времени можно тратить постоянно. На более слабом ТВ слушаем, только пока звучит музыка. */
        const val ALWAYS = 0.4f
        const val RETRY_MS = 15_000L
        const val COLD = 60
        const val WARM_UP = 30
        const val NEAR = 7
        const val MAX_LAG = 8000 // полсекунды
        const val IDLE_MS = 40L
        const val POLL_MS = 8L
    }
}
