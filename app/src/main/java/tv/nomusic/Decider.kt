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
 * Между полными проверками модель слушает короткое окно ([updateShort]): начало речи в нём видно раньше.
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
    private var trialHits = 0
    private var lastVoiceMs = NEVER
    private var trialSpeech = 0f
    private var extensions = 0
    private var confirmedMs = NEVER
    private var singingMs = NEVER
    private var blockedUntil = NEVER
    private var block = FIRST_BLOCK_MS

    @get:Synchronized val verdict get() = when {
        !musicOn -> Verdict.CLEAN
        speechOn -> Verdict.MIXED
        else -> Verdict.MUSIC
    }

    @Synchronized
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
            // На стыке речи и музыки модели тоже чудится пение, но речь она тогда слышит увереннее.
            if (singing >= SINGING_ON && singing > speech) singingMs = nowMs
        }
        // Музыка маскирует голос, поэтому под музыкой порог речи ниже. Но первую секунду в окне модели
        // ещё остаётся хвост прежней речи, и порог обычный. Пение речью не считаем.
        val settled = musicOn && nowMs - musicSinceMs > WINDOW_MS
        val speechThreshold = if (settled) SPEECH_OVER_MUSIC else SPEECH_ON
        if (!silent && speech >= speechThreshold && speech >= singing) {
            confirm(nowMs)
        } else if (trialMs != NEVER) {
            doubt(if (speech > singing) speech else 0f, nowMs)
        } else if (speechOn) {
            // Если говорили до музыки, долго не ждём: скорее всего, речь закончилась и началась песня.
            val hold = if (speechOverMusic) SPEECH_HOLD_MS else SPEECH_BEFORE_MUSIC_HOLD_MS
            if (nowMs - lastSpeechMs > hold) speechOn = false
        }
        if (!musicOn) trialMs = NEVER
        return verdict
    }

    /** Оценка последних [SHORT_MS] звука. О музыке по ней не судим, только о речи поверх музыки. */
    @Synchronized
    fun updateShort(speech: Float, singing: Float, nowMs: Long): Verdict {
        if (!musicOn) return verdict
        val own = if (speech > singing) speech else 0f
        val threshold = if (trialMs != NEVER) SHORT_ON_TRIAL else SPEECH_OVER_MUSIC
        if (own >= threshold && nowMs - musicSinceMs > SHORT_MS) confirm(nowMs)
        else if (trialMs != NEVER) doubt(own, nowMs)
        return verdict
    }

    private fun confirm(nowMs: Long) {
        speechOn = true
        speechOverMusic = musicOn
        lastSpeechMs = nowMs
        confirmedMs = nowMs
        trialMs = NEVER
        block = FIRST_BLOCK_MS
    }

    /** Модель пока не подтвердила голос. Если он всё время слышен, а речь ей хотя бы чудится, даём ещё немного времени. */
    private fun doubt(speech: Float, nowMs: Long) {
        trialSpeech = maxOf(trialSpeech, speech)
        val tested = nowMs - trialMs
        // Голос мелькнул и пропал, а модель речи не слышит вовсе: это была нота, ждать дальше незачем.
        val blip = tested > BLIP_MS && nowMs - lastVoiceMs > GONE_MS && trialSpeech < HINT
        if (tested <= TRIAL_MS && !blip) return
        if (extensions < MAX_EXTENSIONS && trialHits >= STEADY_HITS && trialSpeech >= HINT && nowMs - singingMs > SINGING_HOLD_MS) {
            extensions++
            startTrial(nowMs)
        } else {
            speechOn = false
            trialMs = NEVER
            blockedUntil = nowMs + block
            block = minOf(block * 2, MAX_BLOCK_MS)
        }
    }

    private fun startTrial(nowMs: Long) { trialMs = nowMs; trialHits = 0; trialSpeech = 0f }

    /** Быстрый признак: похоже, поверх музыки заговорили. Вызывается на каждом кадре (16 мс), где слышен голос. */
    @Synchronized
    fun voice(nowMs: Long): Verdict {
        lastVoiceMs = nowMs
        if (musicOn && speechOn) {
            // Модель недавно подтверждала речь: не даём звуку пропасть посреди фразы.
            if (trialMs != NEVER) trialHits++ else if (nowMs - confirmedMs < CONFIRMED_MS) lastSpeechMs = nowMs
        } else if (musicOn && nowMs >= blockedUntil && nowMs - singingMs > SINGING_HOLD_MS) {
            speechOn = true
            speechOverMusic = true
            lastSpeechMs = nowMs
            extensions = 0
            startTrial(nowMs)
        }
        return verdict
    }

    /** Почему быстрому признаку сейчас не верим: ♪ слышно пение, ⏸ недавно ошибся. Для окна отладки. */
    @Synchronized
    fun doubts(nowMs: Long) = (if (nowMs - singingMs <= SINGING_HOLD_MS) "♪" else "") + if (nowMs < blockedUntil) "⏸" else ""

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
        const val BLIP_MS = 400L
        const val GONE_MS = 350L
        const val MAX_EXTENSIONS = 2
        /** Голос слышен хотя бы в 40% кадров испытательного срока. */
        const val STEADY_HITS = 22
        const val HINT = 0.02f
        const val SHORT_MS = 488L
        const val SHORT_ON_TRIAL = 0.06f
        const val CONFIRMED_MS = 3000L
        /** Обычную речь модель за пение не принимает, поэтому порог низкий. */
        const val SINGING_ON = 0.04f
        const val SINGING_HOLD_MS = 4000L
        const val FIRST_BLOCK_MS = 1000L
        const val MAX_BLOCK_MS = 60_000L
    }
}
