package tv.nomusic

/** CLEAN: музыки нет. MUSIC: только музыка. MIXED: речь на фоне музыки. */
enum class Verdict { CLEAN, MUSIC, MIXED }

/**
 * Превращает оценки моделей в устойчивое решение. Уверенная музыка действует сразу, сомнительная
 * со второго раза. Выключается после паузы, чтобы звук не прорывался между нотами, но если
 * отчётливо заговорили, то сразу.
 *
 * Речь поверх музыки узнаём тремя способами:
 * [update] по обычному звуку: надёжно, но за громкой музыкой модель голоса почти не слышит;
 * [updateVoice] по звуку, из которого музыка уже убрана: за 0,1-0,3 с и даже когда музыка громче голоса;
 * [voice] по доле голоса в звуке: быстрее всех, но ошибается, поэтому звук возвращается на короткое испытание.
 */
class Decider(@Volatile var onThreshold: Float = 0.4f) {
    private var musicOn = false
    private var lastMusicMs = 0L
    private var musicSinceMs = 0L
    private var weakHits = 0
    private var speechOn = false
    private var lastSpeechMs = 0L
    private var speechOverMusic = false
    private var talkSinceMs = NEVER
    private var lastTalkMs = NEVER
    private var trialMs = NEVER
    private var trialChecks = 0
    private var trialPause: Pause? = null
    private var singingMs = NEVER
    private val strongPause = Pause(STRONG_PAUSE_MS)
    private val jumpPause = Pause(JUMP_PAUSE_MS)

    /** После каждой ошибки быстрого признака не верим ему всё дольше. */
    private class Pause(private val first: Long) {
        private var step = first
        private var until = NEVER
        fun over(nowMs: Long) = nowMs >= until
        fun begin(nowMs: Long) { until = maxOf(until, nowMs + step); step = minOf(step * 2, MAX_PAUSE_MS) }
        fun forgive() { step = first }
    }

    @get:Synchronized val verdict get() = when {
        !musicOn -> Verdict.CLEAN
        speechOn -> Verdict.MIXED
        else -> Verdict.MUSIC
    }

    /** Звук возвращён на пробу: голос пока только похож. */
    @get:Synchronized val onTrial get() = trialMs != NEVER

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
            noteSinging(speech, singing, nowMs)
        }
        // Музыка маскирует голос, поэтому под музыкой порог речи ниже. Но первую секунду в окне модели
        // ещё остаётся хвост прежней речи, и порог обычный. Пение речью не считаем.
        val settled = musicOn && nowMs - musicSinceMs > WINDOW_MS
        val threshold = if (settled) SPEECH_OVER_MUSIC else SPEECH_ON
        if (!silent && speech >= threshold && speech >= singing) confirm(nowMs) else fade(nowMs)
        if (!musicOn) trialMs = NEVER
        return verdict
    }

    /** Оценка последних [SHORT_MS] обычного звука. О музыке по ней не судим, только о речи поверх музыки. */
    @Synchronized
    fun updateShort(speech: Float, singing: Float, nowMs: Long): Verdict {
        if (!musicOn) return verdict
        // Сразу после начала музыки в этом отрезке ещё слышна речь, которая была до неё.
        if (speech >= SPEECH_OVER_MUSIC && speech > singing && nowMs - musicSinceMs > SHORT_MS) confirm(nowMs)
        else { trialChecks++; fade(nowMs) }
        return verdict
    }

    /** Оценка последних [SHORT_MS] звука, из которого убрана музыка. Без голоса она почти нулевая. */
    @Synchronized
    fun updateVoice(speech: Float, singing: Float, nowMs: Long): Verdict {
        if (!musicOn) return verdict
        noteSinging(speech, singing, nowMs)
        val threshold = when {
            sang(nowMs) -> VOICE_AFTER_SINGING
            trialMs != NEVER -> VOICE_ON_TRIAL
            else -> VOICE_ON
        }
        if (speech >= threshold && speech > singing) confirm(nowMs) else { trialChecks++; fade(nowMs) }
        return verdict
    }

    /**
     * Быстрый признак: похоже, поверх музыки заговорили. Вызывается на каждом кадре (16 мс), где слышен голос.
     * [strong]: голоса в звуке много. Иначе он лишь заметно прибавился на фоне музыки: так бывает в фильмах, но и ноты
     * порой похожи, поэтому после ошибки такому признаку не верим дольше.
     */
    @Synchronized
    fun voice(nowMs: Long, strong: Boolean = true): Verdict {
        if (!musicOn || speechOn || sang(nowMs)) return verdict
        val pause = if (strong) strongPause else jumpPause
        if (!pause.over(nowMs)) return verdict
        speechOn = true
        speechOverMusic = true
        lastSpeechMs = nowMs
        trialMs = nowMs
        trialChecks = 0
        trialPause = pause
        return verdict
    }

    private fun confirm(nowMs: Long) {
        if (nowMs - lastTalkMs > TALK_GAP_MS) talkSinceMs = nowMs
        lastTalkMs = nowMs
        speechOn = true
        speechOverMusic = musicOn
        lastSpeechMs = nowMs
        if (trialMs != NEVER) trialPause?.forgive()
        strongPause.forgive()
        trialMs = NEVER
    }

    /** Речи в этой проверке не слышно: пора ли снова глушить? */
    private fun fade(nowMs: Long) {
        if (trialMs != NEVER) {
            val tested = nowMs - trialMs
            if ((tested > TRIAL_MS && trialChecks >= TRIAL_CHECKS) || tested > MAX_TRIAL_MS) {
                speechOn = false
                trialMs = NEVER
                trialPause?.begin(nowMs)
                // Раз обманул даже сильный признак, слабому тем более не верим.
                if (trialPause === strongPause) jumpPause.begin(nowMs)
            }
        } else if (speechOn) {
            // Если говорили до музыки, долго не ждём: скорее всего, речь закончилась и началась песня.
            // В разговоре между фразами ждём дольше, иначе звук дёргается и теряются первые слова.
            val hold = when {
                !speechOverMusic -> SPEECH_BEFORE_MUSIC_HOLD_MS
                lastTalkMs - talkSinceMs >= TALK_MS -> TALK_HOLD_MS
                else -> SPEECH_HOLD_MS
            }
            if (nowMs - lastSpeechMs > hold) speechOn = false
        }
    }

    private fun noteSinging(speech: Float, singing: Float, nowMs: Long) {
        // На стыке речи и музыки модели тоже чудится пение, но речь она тогда слышит увереннее.
        if (singing >= SINGING_ON && singing > speech) singingMs = nowMs
    }

    private fun sang(nowMs: Long) = nowMs - singingMs <= SINGING_HOLD_MS

    /** Почему быстрому признаку сейчас не верим: ♪ слышно пение, ⏸ недавно ошибся. Для журнала. */
    @Synchronized
    fun doubts(nowMs: Long) = (if (sang(nowMs)) "♪" else "") + if (jumpPause.over(nowMs)) "" else "⏸"

    @Synchronized
    fun reset() { musicOn = false; speechOn = false; trialMs = NEVER; talkSinceMs = NEVER; lastTalkMs = NEVER }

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
        const val SPEECH_HOLD_MS = 800L
        /** Говорят хотя бы столько, с паузами не длиннее [TALK_GAP_MS]: это разговор, а не ошибка модели. */
        const val TALK_MS = 1000L
        const val TALK_GAP_MS = 2500L
        const val TALK_HOLD_MS = 1500L
        const val SPEECH_BEFORE_MUSIC_HOLD_MS = 250L
        const val SHORT_MS = 488L
        /** Музыка без голоса даёт по очищенному звуку до 0,04, речь через четверть секунды обычно больше 0,5. */
        const val VOICE_ON = 0.15f
        const val VOICE_ON_TRIAL = 0.06f
        /** После пения голос может оказаться той же песней: верим только отчётливой речи. */
        const val VOICE_AFTER_SINGING = 0.5f
        /** Сколько даём моделям, чтобы подтвердить быстрый признак голоса. */
        const val TRIAL_MS = 250L
        const val TRIAL_CHECKS = 2
        const val MAX_TRIAL_MS = 900L
        const val STRONG_PAUSE_MS = 1000L
        const val JUMP_PAUSE_MS = 2000L
        const val MAX_PAUSE_MS = 60_000L
        /** Обычную речь модель за пение не принимает, поэтому порог низкий. */
        const val SINGING_ON = 0.04f
        const val SINGING_HOLD_MS = 4000L
    }
}
