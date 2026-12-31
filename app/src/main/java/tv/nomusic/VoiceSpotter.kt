package tv.nomusic

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Быстрый признак голоса: какая доля энергии остаётся после выделения голоса моделью GTCRN.
 * Чистую музыку она почти целиком убирает, а с первым словом доля резко растёт.
 */
class VoiceGate {
    private val input = DoubleArray(FRAMES)
    private val voice = DoubleArray(FRAMES)
    private var pos = 0
    private var count = 0

    /**
     * Средние квадраты кадра до и после выделения голоса. true, если за последние 128 мс звучит в основном голос.
     * [quiet]: громкость убавлена нами. Такой звук приходит искажённым, и голоса модель находит в нём меньше.
     */
    fun push(inPower: Double, voicePower: Double, quiet: Boolean = false): Boolean {
        input[pos] = inPower
        voice[pos] = voicePower
        pos = (pos + 1) % FRAMES
        if (count < FRAMES) count++
        val a = input.sum()
        return count == FRAMES && a / FRAMES > MIN_POWER && voice.sum() > a * if (quiet) QUIET_SHARE else SHARE
    }

    fun reset() { count = 0; pos = 0 }

    companion object {
        const val FRAMES = 8
        const val SHARE = 0.5 // −3 дБ
        const val QUIET_SHARE = 0.063 // −12 дБ
        const val MIN_POWER = 6e-7
    }
}

/**
 * Пока музыка заглушена, слушает звук кадрами по 16 мс и сообщает о голосе за десятые доли секунды.
 * Основной модели для этого нужна почти целая секунда звука.
 */
class VoiceSpotter(
    private val context: Context,
    private val input: () -> Detector.Input?,
    private val wanted: () -> Boolean,
    private val quiet: () -> Boolean,
    private val onVoice: () -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Доля времени кадра, которую занимает обработка, в процентах. */
    @Volatile var load = 0
        private set
    /** Телевизор не успевает: быстрый признак на время отключён. */
    @Volatile var tooSlow = false
        private set

    fun start() {
        running = true
        thread = Thread({ loop() }, "voice").also { it.start() }
    }

    fun stop() {
        running = false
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
        sep.use {
            repeat(COLD) { sep.process(src, dst) } // первые запуски модели в разы медленнее обычных
            while (running) {
                if (tooSlow) {
                    if (SystemClock.elapsedRealtime() < retryAt) { Thread.sleep(200); continue }
                    tooSlow = false
                    measured = 0
                }
                val now = input()?.ring
                if (now == null || !wanted()) { ring = null; Thread.sleep(IDLE_MS); continue }
                if (now !== ring || now.total - pos > MAX_LAG) {
                    // Модели нужен разбег: прогоняем уже накопленный звук, но выводов по нему не делаем.
                    ring = now
                    pos = maxOf(0, now.total - WARM_UP * Separator.HOP)
                    warmUp = WARM_UP
                    sep.reset()
                    gate.reset()
                }
                while (running && now.read(pos, src)) {
                    pos += src.size
                    val started = System.nanoTime()
                    sep.process(src, dst)
                    val ms = (System.nanoTime() - started) / 1e6f
                    measured++
                    cost += (ms - cost) / minOf(measured, STEADY)
                    val voice = gate.push(power(src), power(dst), quiet())
                    if (warmUp > 0) warmUp-- else if (voice) onVoice()
                }
                load = (cost / FRAME_MS * 100).toInt()
                if (measured >= STEADY && cost > FRAME_MS * 0.9f) {
                    // Несколько секунд подряд не успеваем: не отнимаем процессор у проигрывателя, скоро попробуем снова.
                    tooSlow = true
                    retryAt = SystemClock.elapsedRealtime() + RETRY_MS
                    ring = null
                    Log.w("NoMusic", "voice: слишком медленно, $cost мс на кадр")
                }
                Thread.sleep(POLL_MS)
            }
        }
    }

    private fun power(x: FloatArray): Double { var s = 0.0; for (v in x) s += v * v; return s / x.size }

    private companion object {
        const val FRAME_MS = 16f
        /** По скольким кадрам судим о скорости: короткая заминка, например после включения ТВ, не в счёт. */
        const val STEADY = 300
        const val RETRY_MS = 15_000L
        const val COLD = 20
        const val WARM_UP = 30
        const val MAX_LAG = 8000 // полсекунды
        const val IDLE_MS = 40L
        const val POLL_MS = 8L
    }
}
