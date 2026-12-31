package tv.nomusic

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.util.Log

enum class Action { PASS, VOICE_FILTER, MUTE }

interface Muter {
    fun apply(action: Action)
    fun release()
}

/** Заглушает общий звук эффектом DynamicsProcessing на сессии 0: без изменения громкости ТВ. */
class EffectMuter private constructor(private val dp: DynamicsProcessing) : Muter {
    private var current = Action.PASS

    @Synchronized
    override fun apply(action: Action) {
        if (action == current) return
        val ramp = when {
            action == Action.MUTE -> floatArrayOf(-12f, -30f, -60f, MUTE_DB)
            current == Action.MUTE -> floatArrayOf(-30f, -12f, -4f, 0f)
            else -> floatArrayOf(0f)
        }
        if (action != Action.MUTE) dp.setPreEqAllChannelsTo(if (action == Action.VOICE_FILTER) voiceEq() else flatEq())
        for ((i, g) in ramp.withIndex()) {
            dp.setInputGainAllChannelsTo(g)
            if (i < ramp.size - 1) Thread.sleep(12)
        }
        current = action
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
            ).setPreferredFrameDuration(10f).setPreEqAllChannelsTo(flatEq()).build()
            val dp = DynamicsProcessing(1000, session, cfg)
            dp.enabled = true
            EffectMuter(dp)
        } catch (e: RuntimeException) {
            Log.w("NoMusic", "DynamicsProcessing недоступен (сессия $session): $e")
            null
        }

        private fun eq(vararg bands: Pair<Float, Float>) = DynamicsProcessing.Eq(true, true, bands.size).apply {
            bands.forEachIndexed { i, (cutoff, gain) -> setBand(i, DynamicsProcessing.EqBand(true, cutoff, gain)) }
        }

        // Частоты выше последней полосы эффект не обрабатывает вовсе, даже общее усиление, поэтому берём с запасом.
        private const val TOP = 100_000f

        private fun flatEq() = eq(160f to 0f, 4000f to 0f, 7000f to 0f, TOP to 0f)

        /** Оставляет полосу голоса: убирает бас, ударные и тарелки. */
        private fun voiceEq() = eq(160f to -40f, 4000f to 0f, 7000f to -8f, TOP to -40f)
    }
}

/**
 * Запасной вариант, если на ТВ нет DynamicsProcessing: уменьшает громкость до минимальной слышимой
 * ступени (не до нуля, иначе анализатор перестанет слышать звук). Через [onQuiet] заранее предупреждает
 * анализатор, что звук станет тихим.
 */
class VolumeMuter(context: Context, private val prefs: Prefs, private val onQuiet: (Boolean) -> Unit) : Muter {
    private val am = context.getSystemService(AudioManager::class.java)

    init { restore() } // если в прошлый раз нас закрыли посреди музыки

    override fun apply(action: Action) {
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
