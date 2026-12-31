package tv.nomusic

/** CLEAN: музыки нет. MUSIC: только музыка. MIXED: речь на фоне музыки. */
enum class Verdict { CLEAN, MUSIC, MIXED }

/**
 * Превращает оценки модели в устойчивое решение. Уверенная музыка действует сразу, сомнительная
 * со второго раза. Выключается после паузы, чтобы звук не прорывался между нотами, но если
 * отчётливо заговорили, то сразу.
 *
 * Голос поверх музыки может раньше заметить [VoiceSpotter]: [voice] верит ему на слово, но если модель
 * вскоре не подтвердит речь (например, это запели), решение отменяется, и следующий раз ждём дольше.
 */
class Decider(@Volatile var onThreshold: Float = 0.4f) {
    private var musicOn = false
    private var lastMusicMs = 0L
    private var musicSinceMs = 0L
    private var weakHits = 0
    private var speechOn = false
    private var lastSpeechMs = 0L
    private var speechOverMusic = false
    private var trialMs = NEVER
    private var confirmedMs = NEVER
    private var singingMs = NEVER
    private var blockedUntil = NEVER
    private var block = FIRST_BLOCK_MS

    /** Голос принят по быстрому признаку и ждёт подтверждения модели. */
    @get:Synchronized val onTrial get() = trialMs != NEVER

    @get:Synchronized val verdict get() = when {
        !musicOn -> Verdict.CLEAN
        speechOn -> Verdict.MIXED
        else -> Verdict.MUSIC
    }

    /** [shortSpeech]: модель услышала речь в коротком окне; нужно, только пока [onTrial]. */
    @Synchronized
    fun update(music: Float, speech: Float, singing: Float, silent: Boolean, nowMs: Long, shortSpeech: Boolean = false): Verdict {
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
            if (singing >= SINGING_ON) singingMs = nowMs
        }
        // Музыка маскирует голос, поэтому под музыкой порог речи ниже. Но первую секунду в окне модели
        // ещё остаётся хвост прежней речи, и порог обычный. Пение речью не считаем.
        val settled = musicOn && nowMs - musicSinceMs > WINDOW_MS
        val speechThreshold = if (settled) SPEECH_OVER_MUSIC else SPEECH_ON
        if (!silent && (speech >= speechThreshold || shortSpeech) && speech >= singing) {
            speechOn = true
            speechOverMusic = musicOn
            lastSpeechMs = nowMs
            confirmedMs = nowMs
            trialMs = NEVER
            block = FIRST_BLOCK_MS
        } else if (trialMs != NEVER) {
            if (nowMs - trialMs > TRIAL_MS) {
                speechOn = false
                trialMs = NEVER
                blockedUntil = nowMs + block
                block = minOf(block * 2, MAX_BLOCK_MS)
            }
        } else if (speechOn) {
            // Если говорили до музыки, долго не ждём: скорее всего, речь закончилась и началась песня.
            val hold = if (speechOverMusic) SPEECH_HOLD_MS else SPEECH_BEFORE_MUSIC_HOLD_MS
            if (nowMs - lastSpeechMs > hold) speechOn = false
        }
        if (!musicOn) trialMs = NEVER
        return verdict
    }

    /** Быстрый признак: похоже, поверх музыки заговорили. */
    @Synchronized
    fun voice(nowMs: Long): Verdict {
        if (musicOn && speechOn) {
            // Модель недавно подтверждала речь: не даём звуку пропасть посреди фразы.
            if (trialMs == NEVER && nowMs - confirmedMs < CONFIRMED_MS) lastSpeechMs = nowMs
        } else if (musicOn && nowMs >= blockedUntil && nowMs - singingMs > SINGING_HOLD_MS) {
            speechOn = true
            speechOverMusic = true
            lastSpeechMs = nowMs
            trialMs = nowMs
        }
        return verdict
    }

    @Synchronized
    fun reset() { musicOn = false; speechOn = false; trialMs = NEVER }

    companion object {
        private const val NEVER = Long.MIN_VALUE / 2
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
        /** Сколько ждать, пока модель подтвердит быстрый признак голоса. */
        const val TRIAL_MS = 900L
        const val CONFIRMED_MS = 3000L
        /** Обычную речь модель за пение не принимает, поэтому порог низкий. */
        const val SINGING_ON = 0.04f
        const val SINGING_HOLD_MS = 8000L
        const val FIRST_BLOCK_MS = 4000L
        const val MAX_BLOCK_MS = 60_000L
    }
}
