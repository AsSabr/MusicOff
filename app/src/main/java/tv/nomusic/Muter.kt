package tv.nomusic

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.os.Process
import android.util.Log
import kotlin.math.abs
import kotlin.math.log10

enum class Action { PASS, VOICE_FILTER, MUTE }

interface Muter {
    /** Сколько миллисекунд заняло последнее переключение. */
    val switchMs: Int
    /** Насколько громко оставлять музыку: 0 (не слышно) .. 1. */
    var musicGain: Float
    /** [soft]: голос пока только похож, поэтому звук возвращаем не полностью. */
    fun apply(action: Action, soft: Boolean = false)
    fun release()
}

/**
 * Громкость во время перехода, 0..1. Возвращаем звук сразу почти весь, чтобы не потерять начало слова, и за
 * [RISE_MS] доводим до полного. После разговора убавляем медленно, с полной громкости до нуля за [FALL_MS]: короткая
 * ошибка тогда слышна как лёгкое притихание, а не как обрыв. После неудачной пробы звучала одна музыка, и её
 * убираем почти сразу, за [TRIAL_FALL_MS].
 */
class Fade {
    private var from = 1f
    private var startMs = 0L
    private var durationMs = 0L
    var target = 1f
        private set

    fun to(gain: Float, nowMs: Long, fallMs: Long = FALL_MS) {
        if (gain == target) return
        val now = at(nowMs)
        val up = gain > now
        from = if (up) maxOf(now, gain * JUMP) else now
        durationMs = if (up) RISE_MS else ((now - gain) * fallMs).toLong()
        startMs = nowMs
        target = gain
    }

    fun at(nowMs: Long): Float {
        val t = nowMs - startMs
        return if (t >= durationMs) target else from + (target - from) * t / durationMs
    }

    fun done(nowMs: Long) = nowMs - startMs >= durationMs

    companion object {
        const val JUMP = 0.7f
        const val RISE_MS = 120L
        const val FALL_MS = 400L
        const val TRIAL_FALL_MS = 60L
    }
}

/**
 * Убавляет общий звук эффектом DynamicsProcessing на сессии 0: без изменения громкости ТВ.
 * Каждая команда эффекту идёт через звуковой сервер, на ТВ это небыстро, поэтому возврат звука начинаем одной
 * командой, а эквалайзер для голоса ставим заранее, пока тихо. Остальные шаги перехода делает отдельный поток.
 */
class EffectMuter private constructor(private val dp: DynamicsProcessing) : Muter {
    private val lock = Object()
    private val fade = Fade()
    private var current = Action.PASS
    private var voiceBand = false
    private var trial = false
    private var sent = 1f
    private var released = false
    private var failure: RuntimeException? = null
    private var fader: Thread? = null
    /** Какой эквалайзер понадобится, когда под музыку заговорят. */
    @Volatile var prepareVoiceBand = false
    @Volatile override var musicGain = 0f
    @Volatile override var switchMs = 0
        private set

    override fun apply(action: Action, soft: Boolean): Unit = synchronized(lock) {
        failure?.let { failure = null; throw it }
        val gain = if (action == Action.MUTE) musicGain else if (soft) maxOf(SOFT, musicGain) else 1f
        val failed = trial && action == Action.MUTE
        trial = soft
        if (action == current && gain == fade.target) return
        val started = System.nanoTime()
        fade.to(gain, now(), if (failed) Fade.TRIAL_FALL_MS else Fade.FALL_MS)
        if (action != Action.MUTE) {
            send(fade.at(now())) // начало слова важнее плавности, поэтому первый шаг делаем здесь же
            equalize(action == Action.VOICE_FILTER)
        }
        if (action != current) switchMs = ((System.nanoTime() - started) / 1_000_000).toInt()
        current = action
        if (fader == null) fader = Thread({ loop() }, "fader").also { it.start() }
        lock.notifyAll()
    }

    /** Полная тишина сразу и навсегда: вместо этого звука играет наша копия. */
    fun silence() = synchronized(lock) { dp.setInputGainAllChannelsTo(MUTE_DB) }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        synchronized(lock) {
            while (!released) {
                val t = now()
                try {
                    send(fade.at(t))
                    // Тихую музыку оставляем с басом: иначе пропадут гром и другие низкие звуки.
                    if (fade.done(t) && current == Action.MUTE) equalize(prepareVoiceBand && fade.target == 0f)
                } catch (e: RuntimeException) {
                    failure = e // сообщим при следующем решении, и эффект откроют заново
                    lock.wait()
                    continue
                }
                if (fade.done(t)) lock.wait() else lock.wait(STEP_MS)
            }
        }
    }

    private fun send(gain: Float) {
        if (gain == sent) return
        dp.setInputGainAllChannelsTo(if (gain <= 0.001f) MUTE_DB else 20 * log10(gain))
        sent = gain
    }

    private fun equalize(voice: Boolean) {
        if (voice == voiceBand) return
        val from = if (voiceBand) VOICE else FLAT
        val to = if (voice) VOICE else FLAT
        for (i in to.indices) if (to[i] != from[i]) dp.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, CUTOFF[i], to[i]))
        voiceBand = voice
    }

    private fun now() = System.nanoTime() / 1_000_000

    override fun release() {
        synchronized(lock) { released = true; lock.notifyAll() }
        fader?.join(500)
        runCatching { dp.enabled = false }
        dp.release()
    }

    companion object {
        const val MUTE_DB = -120f
        /** Громкость на время пробы, пока голос не подтвердился. */
        const val SOFT = 0.7f
        private const val STEP_MS = 25L

        fun open(session: Int = 0): EffectMuter? = try {
            val cfg = DynamicsProcessing.Config.Builder(
                // Единственный вариант, который реализован в Android; второй при создании даёт ошибку.
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                true, 4, false, 0, false, 0, false
            ).setPreferredFrameDuration(10f).setPreEqAllChannelsTo(eq(FLAT)).build()
            val dp = DynamicsProcessing(1000, session, cfg)
            dp.enabled = true
            EffectMuter(dp)
        } catch (e: RuntimeException) {
            Log.w("NoMusic", "DynamicsProcessing недоступен (сессия $session): $e")
            null
        }

        private fun eq(gains: FloatArray) = DynamicsProcessing.Eq(true, true, gains.size).apply {
            gains.forEachIndexed { i, g -> setBand(i, DynamicsProcessing.EqBand(true, CUTOFF[i], g)) }
        }

        // Частоты выше последней полосы эффект не обрабатывает вовсе, даже общее усиление, поэтому берём с запасом.
        private val CUTOFF = floatArrayOf(160f, 4000f, 7000f, 100_000f)
        private val FLAT = floatArrayOf(0f, 0f, 0f, 0f)
        /** Оставляет полосу голоса: убирает бас, ударные и тарелки. */
        private val VOICE = floatArrayOf(-40f, 0f, -8f, -40f)
    }
}

/**
 * Запасной вариант, если на ТВ нет DynamicsProcessing: уменьшает громкость ТВ, но не до нуля, иначе анализатор
 * перестанет слышать звук. Через [onQuiet] заранее предупреждает анализатор, что звук станет тихим.
 */
class VolumeMuter(context: Context, private val prefs: Prefs, private val onQuiet: (Boolean) -> Unit) : Muter {
    private val am = context.getSystemService(AudioManager::class.java)

    @Volatile override var musicGain = 0f
    @Volatile override var switchMs = 0
        private set

    init { restore() } // если в прошлый раз нас закрыли посреди музыки

    override fun apply(action: Action, soft: Boolean) {
        val started = System.nanoTime()
        val was = prefs.savedVolume
        set(action)
        if (was != prefs.savedVolume) switchMs = ((System.nanoTime() - started) / 1_000_000).toInt()
    }

    private fun set(action: Action) {
        if (action == Action.MUTE) {
            if (prefs.savedVolume >= 0) return
            val v = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (v <= 1) return
            prefs.savedVolume = v
            onQuiet(true)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, lowered(v), 0)
        } else restore()
    }

    /** Ступень громкости, ближайшая к нужной. */
    private fun lowered(from: Int): Int {
        if (musicGain <= 0f) return 1
        fun db(step: Int) = am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, step, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val want = db(from) + 20 * log10(musicGain)
        return (1 until from).minByOrNull { abs(db(it) - want) } ?: 1
    }

    private fun restore() {
        val v = prefs.savedVolume
        if (v < 0) return
        am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        prefs.savedVolume = -1
        onQuiet(false)
    }

    override fun release() = restore()
}
