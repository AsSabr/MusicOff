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

    /** Доля голоса за последние 128 мс, дБ. */
    var shareDb = -99f
        private set

    /**
     * Средние квадраты кадра до и после выделения голоса. true, если за последние 128 мс голос заметен.
     * [quiet]: громкость убавлена нами. Такой звук приходит искажённым, и голоса модель находит в нём меньше.
     */
    fun push(inPower: Double, voicePower: Double, quiet: Boolean = false): Boolean {
        input[pos] = inPower
        voice[pos] = voicePower
        pos = (pos + 1) % FRAMES
        if (count < FRAMES) count++
        val a = input.sum()
        val b = voice.sum()
        shareDb = if (a > 0 && b > 0) (10 * log10(b / a)).toFloat() else -99f
        return count == FRAMES && a / FRAMES > MIN_POWER && b > a * if (quiet) QUIET_SHARE else SHARE
    }

    fun reset() { count = 0; pos = 0 }

    companion object {
        const val FRAMES = 8
        /** −5 дБ. В фильмах музыка часто не тише голоса, и с порогом −3 дБ такие реплики пропускались. */
        const val SHARE = 0.316
        const val QUIET_SHARE = 0.063 // −12 дБ
        const val MIN_POWER = 6e-7
    }
}

/**
 * Слушает звук кадрами по 16 мс и, пока звучит музыка ([wanted]), сообщает о голосе за десятые доли секунды.
 * Основной модели для этого нужна почти целая секунда звука.
 *
 * Модель помнит, что звучало раньше, и с этой памятью узнаёт голос в разы быстрее, чем с чистого листа. Поэтому она
 * слушает без перерыва всё время, пока может пригодиться ([useful]), если телевизору это по силам.
 */
class VoiceSpotter(
    private val context: Context,
    private val input: () -> Detector.Input?,
    private val useful: () -> Boolean,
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

    /** Наибольшая доля голоса примерно за последнюю секунду, дБ: по ней видно, верно ли выбран порог. */
    val recentDb: Int get() = recent.max().toInt()
    private val recent = FloatArray(64) { -99f }
    private var recentPos = 0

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
        var ring: FloatRing? = null
        var pos = 0L
        var warmUp = 0
        var cost = 0f // мс на кадр
        var measured = 0
        var retryAt = 0L
        repeat(COLD) { sep.measure(src) } // первые запуски модели в разы медленнее обычных
        while (running) {
            if (tooSlow) {
                if (SystemClock.elapsedRealtime() < retryAt) { Thread.sleep(200); continue }
                tooSlow = false
                measured = 0
            }
            val now = input()?.ring
            val listen = wanted()
            if (now == null || !(listen || useful() && cost < FRAME_MS * ALWAYS)) { ring = null; Thread.sleep(IDLE_MS); continue }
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
                if (src.all { it == 0f }) { gate.push(0.0, 0.0); continue } // пауза: ничего не играет
                val started = System.nanoTime()
                sep.measure(src)
                val ms = (System.nanoTime() - started) / 1e6f
                measured++
                cost += (ms - cost) / minOf(measured, STEADY)
                val voice = gate.push(sep.inPower, sep.voicePower, quiet())
                recent[recentPos] = gate.shareDb
                recentPos = (recentPos + 1) % recent.size
                if (warmUp > 0) warmUp-- else if (voice && listen) onVoice()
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

    private companion object {
        const val FRAME_MS = 16f
        /** По скольким кадрам судим о скорости: короткая заминка, например после включения ТВ, не в счёт. */
        const val STEADY = 300
        /** Какую долю времени можно тратить постоянно. На более слабом ТВ слушаем, только пока звучит музыка. */
        const val ALWAYS = 0.4f
        const val RETRY_MS = 15_000L
        const val COLD = 60
        const val WARM_UP = 30
        const val MAX_LAG = 8000 // полсекунды
        const val IDLE_MS = 40L
        const val POLL_MS = 8L
    }
}
