package tv.nomusic

/** CLEAN: музыки нет. MUSIC: только музыка. MIXED: речь на фоне музыки. */
enum class Verdict { CLEAN, MUSIC, MIXED }

/**
 * Превращает оценки модели в устойчивое решение. Уверенная музыка действует сразу, сомнительная
 * со второго раза. Выключается после паузы, чтобы звук не прорывался между нотами, но если
 * отчётливо заговорили, то сразу.
 */
class Decider(var onThreshold: Float = 0.4f) {
    private var musicOn = false
    private var lastMusicMs = 0L
    private var musicSinceMs = 0L
    private var weakHits = 0
    private var speechOn = false
    private var lastSpeechMs = 0L
    private var speechOverMusic = false

    fun update(music: Float, speech: Float, singing: Float, silent: Boolean, nowMs: Long): Verdict {
        if (silent) {
            // Тишина ничего не говорит о музыке: держим решение недолго, на паузу между фразами.
            if (musicOn && nowMs - lastMusicMs > SILENCE_HOLD_MS) musicOn = false
        } else {
            weakHits = if (music >= onThreshold) weakHits + 1 else 0
            val on = music >= onThreshold + SURE || weakHits >= 2
            if (on || (musicOn && music >= onThreshold * OFF_RATIO)) {
                if (!musicOn) musicSinceMs = nowMs
                musicOn = true
                lastMusicMs = nowMs
            } else if (musicOn && (speech >= CLEAR_SPEECH || nowMs - lastMusicMs > RELEASE_MS)) {
                musicOn = false
            }
        }
        // Музыка маскирует голос, поэтому под музыкой порог речи ниже. Но первую секунду в окне модели
        // ещё остаётся хвост прежней речи, и порог обычный. Пение речью не считаем.
        val settled = musicOn && nowMs - musicSinceMs > WINDOW_MS
        val speechThreshold = if (settled) SPEECH_OVER_MUSIC else SPEECH_ON
        if (!silent && speech >= speechThreshold && speech > singing) {
            speechOn = true
            speechOverMusic = musicOn
            lastSpeechMs = nowMs
        } else if (speechOn) {
            // Если говорили до музыки, долго не ждём: скорее всего, речь закончилась и началась песня.
            val hold = if (speechOverMusic) SPEECH_HOLD_MS else SPEECH_BEFORE_MUSIC_HOLD_MS
            if (nowMs - lastSpeechMs > hold) speechOn = false
        }

        return when {
            !musicOn -> Verdict.CLEAN
            speechOn -> Verdict.MIXED
            else -> Verdict.MUSIC
        }
    }

    fun reset() { musicOn = false; speechOn = false }

    companion object {
        const val OFF_RATIO = 0.6f
        const val RELEASE_MS = 450L
        const val SILENCE_HOLD_MS = 2000L
        const val WINDOW_MS = 1000L
        const val SURE = 0.2f
        const val CLEAR_SPEECH = 0.5f
        const val SPEECH_ON = 0.35f
        const val SPEECH_OVER_MUSIC = 0.12f
        const val SPEECH_HOLD_MS = 900L
        const val SPEECH_BEFORE_MUSIC_HOLD_MS = 250L
    }
}
