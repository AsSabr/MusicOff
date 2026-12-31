package tv.nomusic

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.util.Log

enum class Action { PASS, VOICE_FILTER, MUTE }

interface Muter {
    /** Сколько миллисекунд заняло последнее переключение. */
    val switchMs: Int
    fun apply(action: Action)
    fun release()
}

/**
 * Заглушает общий звук эффектом DynamicsProcessing на сессии 0: без изменения громкости ТВ.
 * Каждая команда эффекту идёт через звуковой сервер, на ТВ это небыстро, поэтому звук возвращаем одной
 * командой, а эквалайзер для голоса ставим заранее, пока тихо. Плавность даёт сам эффект: он обрабатывает
 * звук перекрывающимися отрезками.
 */
class EffectMuter private constructor(private val dp: DynamicsProcessing) : Muter {
    private var current = Action.PASS
    private var voiceBand = false
    /** Какой эквалайзер понадобится, когда под музыку заговорят. */
    @Volatile var prepareVoiceBand = false
    @Volatile override var switchMs = 0
        private set

    @Synchronized
    override fun apply(action: Action) {
        if (action == current) return
        val started = System.nanoTime()
        if (action == Action.MUTE) dp.setInputGainAllChannelsTo(MUTE_DB)
        else {
            if (current == Action.MUTE) dp.setInputGainAllChannelsTo(0f)
            equalize(action == Action.VOICE_FILTER)
        }
        current = action
        switchMs = ((System.nanoTime() - started) / 1_000_000).toInt()
        if (action == Action.MUTE) equalize(prepareVoiceBand)
    }

    private fun equalize(voice: Boolean) {
        if (voice == voiceBand) return
        val from = if (voiceBand) VOICE else FLAT
        val to = if (voice) VOICE else FLAT
        for (i in to.indices) if (to[i] != from[i]) dp.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, CUTOFF[i], to[i]))
        voiceBand = voice
    }

    @Synchronized
    override fun release() {
        runCatching { dp.enabled = false }
        dp.release()
    }

    companion object {
        const val MUTE_DB = -120f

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
 * Запасной вариант, если на ТВ нет DynamicsProcessing: уменьшает громкость до минимальной слышимой
 * ступени (не до нуля, иначе анализатор перестанет слышать звук). Через [onQuiet] заранее предупреждает
 * анализатор, что звук станет тихим.
 */
class VolumeMuter(context: Context, private val prefs: Prefs, private val onQuiet: (Boolean) -> Unit) : Muter {
    private val am = context.getSystemService(AudioManager::class.java)

    @Volatile override var switchMs = 0
        private set

    init { restore() } // если в прошлый раз нас закрыли посреди музыки

    override fun apply(action: Action) {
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
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
        } else restore()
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
