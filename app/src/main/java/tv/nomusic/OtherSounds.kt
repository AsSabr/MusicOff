package tv.nomusic

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Возвращает под музыку удары, посуду, животных, гром: без них пропадает атмосфера фильма. Берёт звук без голоса и для
 * каждой частоты помнит обычный уровень последней секунды. Музыка тянется и держится около него, а новый звук его
 * превышает и проходит. Отличить так любой звук от инструмента нельзя, поэтому пропускаем, только пока [open]:
 * распознаватель слышит, что звучит не одна музыка. Короткие удары, [Hits], проходят и без него.
 *
 * Решает сразу по полосе соседних частот и убавляет плавно. Если решать по каждой частоте отдельно, из музыки остаются
 * одиночные дрожащие пики, и всё звучит как через сломанную колонку.
 *
 * Голос простой модели готов раньше, чем голос сильной, и всё успевает посчитаться за это время: отставание не растёт.
 */
class OtherSounds(
    /** Насколько готовый звук отстаёт от захваченного, в отсчётах 48 кГц: столько же, сколько остальной звук. */
    delay: Int,
) {
    /** Слышны ли другие звуки и насколько мало рядом с ними музыки, 0..1. */
    @Volatile var open = false
    @Volatile var sure = 0f
    /** Пропускать ли короткие удары, даже когда распознаватель слышит одну музыку. */
    @Volatile var hits = false
    /** Готовый звук, стерео. */
    val out = FloatArray(HOP * 2)
    /** Есть ли что играть. */
    var active = false
        private set

    private val up = Fir3()
    private val early = Separator.HOP * 3 + 2 * up.delay
    private val line = FloatArray((early + HOP) * 2)
    private val ready = FloatArray((delay - early - (N - STEP) + HOP) * 2)
    private val voice48 = FloatArray(HOP)
    private val wait = FloatArray(N * 2)
    private val sum = FloatArray(N * 2)
    private val fft = Fft(N)
    private val win = FloatArray(N) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val power = FloatArray(BINS)
    private val mask = FloatArray(BINS)
    private val last = FloatArray(BINS)
    /** Обычная мощность каждой частоты. */
    private val usual = FloatArray(BINS)
    /** Суммы мощностей с первой частоты: по ним сумма любой полосы находится сразу. */
    private val found = Hits()
    private val powerTo = DoubleArray(BINS + 1)
    private val usualTo = DoubleArray(BINS + 1)
    /** Уровни каждой частоты за последнюю секунду, [PAST] на частоту подряд. */
    private val past = FloatArray(BINS * PAST)
    private val sorted = FloatArray(PAST)
    private var at = 0
    private var frames = 0
    private var tail = 0
    private var passed = false

    init { require(delay >= MIN_DELAY) }

    /** Новый захваченный звук, стерео. Вызывать до [run]. */
    fun push(stereo: FloatArray) {
        System.arraycopy(line, HOP * 2, line, 0, early * 2)
        System.arraycopy(stereo, 0, line, early * 2, HOP * 2)
    }

    /** [voice]: голос простой модели для того же кадра, 16 кГц. */
    fun run(voice: FloatArray) {
        up.up(voice, voice48)
        val block = ready.size - HOP * 2
        passed = false
        System.arraycopy(ready, HOP * 2, ready, 0, block)
        for (s in 0 until HOP / STEP) {
            System.arraycopy(wait, STEP * 2, wait, 0, (N - STEP) * 2)
            for (i in 0 until STEP) {
                val p = s * STEP + i
                wait[(N - STEP + i) * 2] = line[2 * p] - voice48[p]
                wait[(N - STEP + i) * 2 + 1] = line[2 * p + 1] - voice48[p]
            }
            frame()
            System.arraycopy(sum, 0, ready, block + s * STEP * 2, STEP * 2)
            System.arraycopy(sum, STEP * 2, sum, 0, (N - STEP) * 2)
            sum.fill(0f, (N - STEP) * 2)
        }
        System.arraycopy(ready, 0, out, 0, out.size)
        // После закрытия ещё доигрывает то, что уже посчитано.
        tail = if (passed) ready.size / (HOP * 2) + N / HOP + 1 else maxOf(0, tail - 1)
        active = tail > 0
    }

    private fun frame() {
        val n = frames++
        // Пока музыки почти нет, привыкаем втрое медленнее: иначе долгий звук сам станет «обычным» и пропадёт.
        val learn = n % (if (open && sure > 0.5f) LEARN * 3 else LEARN) == 0
        if (!open && !hits && !learn) { last.fill(0f); return }
        // Левый и правый канал считаем одним преобразованием: один в re, другой в im.
        for (i in 0 until N) { re[i] = wait[2 * i] * win[i]; im[i] = wait[2 * i + 1] * win[i] }
        fft.forward(re, im)
        for (k in 0 until BINS) {
            val j = (N - k) and (N - 1)
            power[k] = (re[k] * re[k] + im[k] * im[k] + re[j] * re[j] + im[j] * im[j]) / 2
        }
        if (learn) {
            for (k in 0 until BINS) past[k * PAST + at] = power[k]
            at = (at + 1) % PAST
            for (k in 0 until BINS) { usual[k] = often(k); usualTo[k + 1] = usualTo[k] + usual[k] }
        }
        for (k in 0 until BINS) powerTo[k + 1] = powerTo[k] + power[k]
        val hit = hits && found.add(powerTo, usualTo)
        if (!open && !hit) { last.fill(0f); return }
        passed = true
        val over = (OVER - (OVER - OVER_SURE) * sure).let { it * it }
        for (k in 0 until BINS) {
            val side = maxOf(NARROW, k * WIDE_PERCENT / 100)
            val a = maxOf(0, k - side)
            val b = minOf(BINS, k + side + 1)
            val p = powerTo[b] - powerTo[a]
            mask[k] = if (p > 1e-9) maxOf(0.0, 1 - over * (usualTo[b] - usualTo[a]) / p).toFloat() else 0f
        }
        for (k in 0 until BINS) {
            val now = (mask[maxOf(0, k - 1)] + 2 * mask[k] + mask[minOf(BINS - 1, k + 1)]) / 4
            val m = maxOf(now, last[k] * FALL)
            last[k] = m
            re[k] *= m; im[k] *= m
            if (k in 1 until N / 2) { re[N - k] *= m; im[N - k] *= m }
        }
        fft.inverse(re, im)
        for (i in 0 until N) { sum[2 * i] += re[i] * win[i] / 2; sum[2 * i + 1] += im[i] * win[i] / 2 }
    }

    /** Уровень, выше которого частота [k] в последнюю секунду бывала лишь треть времени. */
    private fun often(k: Int): Float {
        for (i in 0 until PAST) {
            val v = past[k * PAST + i]
            var j = i
            while (j > 0 && sorted[j - 1] > v) { sorted[j] = sorted[j - 1]; j-- }
            sorted[j] = v
        }
        return sorted[PAST * 2 / 3]
    }

    companion object {
        private const val HOP = Separator.HOP * 3
        private const val N = 1024
        private const val STEP = 256
        private const val BINS = N / 2 + 1
        private const val PAST = 31
        private const val LEARN = 6 // 31 уровень через 32 мс: одна секунда
        /** Во сколько раз звук должен быть громче обычного уровня, чтобы пройти; второе, когда музыки почти не слышно. */
        private const val OVER = 1.5f
        private const val OVER_SURE = 1f
        /** Полоса в каждую сторону: в процентах от самой частоты, но не уже стольких соседей. */
        private const val WIDE_PERCENT = 15
        private const val NARROW = 5
        /** Открывает сразу, а закрывает примерно за 40 мс: во столько раз за кадр в 5 мс. */
        private const val FALL = 0.875f
        /** Меньше этого отставания звук не успеет посчитаться. */
        const val MIN_DELAY = Separator.HOP * 3 + 48 + N - STEP
    }
}

/**
 * Находит короткие удары: копыта, шаги, прыжок. Распознаватель под музыкой принимает их за барабаны, да и отвечает позже,
 * чем удар прозвучал. Удар слышен сразу почти во всех полосах, а нота нет. Барабаны бьют через равный шаг, поэтому в
 * ритмичной музыке пропускаем только самые сильные удары.
 */
class Hits {
    /** Всплески последних кадров. Записаны дважды, чтобы от самого старого к новому читать подряд. */
    private val jumps = FloatArray(MEMORY * 2)
    private val before = FloatArray(BANDS)
    private var frames = 0
    private var hold = 0
    private var length = 0
    private var lag = FIRST_LAG
    private var mean = 0f
    private var best = 0f
    /** Насколько ровно повторяются удары последние 8 секунд, 0..1. */
    var beat = 0f
        private set

    /** Следующий кадр, 5 мс. [power], [usual]: суммы мощностей с первой частоты, сейчас и обычно. Идёт ли удар. */
    fun add(power: DoubleArray, usual: DoubleArray): Boolean {
        var jump = 0f
        var loud = 0
        val over = if (beat > BEAT) OVER_BEAT else OVER
        for (b in 0 until BANDS) {
            val p = power[EDGES[b + 1]] - power[EDGES[b]]
            if (p > 2e-6 && p > over * (usual[EDGES[b + 1]] - usual[EDGES[b]])) loud++
            val db = (10 * log10(p + 2e-5)).toFloat()
            jump += (db - before[b] - 1).coerceIn(0f, 15f) / BANDS
            before[b] = db
        }
        if (frames == 0) jump = 0f
        jumps[frames % MEMORY] = jump
        jumps[frames % MEMORY + MEMORY] = jump
        frames++
        listen()
        // Первую секунду обычный уровень ещё не известен.
        if (loud >= ENOUGH && frames > LEARNED) { if (hold == 0) length = 0; hold = HOLD } else if (hold > 0) hold--
        // Вступившая музыка тоже громче обычного, но удар короткий.
        return hold > 0 && ++length <= LONGEST
    }

    /** Ищет шаг, через который всё повторяется. За кадр проверяет несколько шагов, чтобы не задерживать звук. */
    private fun listen() {
        val n = minOf(frames, MEMORY)
        if (n < MEMORY / 4) return
        val from = if (frames < MEMORY) 0 else frames % MEMORY
        val to = from + n
        if (lag == FIRST_LAG) { mean = 0f; for (i in from until to) mean += jumps[i] / n; best = 0f }
        repeat(LAGS) {
            var all = 1e-9f
            var same = 0f
            for (i in from until to) { val v = jumps[i] - mean; all += v * v }
            for (i in from + lag + 1 until to) {
                val j = i - lag
                same += (jumps[i] - mean) * (jumps[j] / 2 + (jumps[j - 1] + jumps[j + 1]) / 4 - mean)
            }
            best = maxOf(best, same / all / (1 - lag / n.toFloat()))
            if (++lag == LAST_LAG) { beat = best; lag = FIRST_LAG; return }
        }
    }

    private companion object {
        const val BANDS = 8
        /** Границы полос: 47, 140, 280, 520 Гц, 1, 2, 4, 8 и 14 кГц. */
        val EDGES = intArrayOf(1, 3, 6, 11, 22, 43, 86, 171, 300)
        const val ENOUGH = 6
        /** Во сколько раз мощность полосы выше обычной; второе в ритмичной музыке. */
        const val OVER = 1.8
        const val OVER_BEAT = 4.0
        const val BEAT = 0.18f
        const val HOLD = 20 // 0,1 с
        const val LONGEST = 40 // 0,2 с
        const val LEARNED = 186
        const val MEMORY = 1500 // 8 с
        /** Шаг ритма от 0,18 до 1,2 с. */
        const val FIRST_LAG = 34
        const val LAST_LAG = 225
        const val LAGS = 2
    }
}

/** Копит слабые признаки по видам звуков примерно за секунду. Возвращает самый заметный вид, 1 на пороге. */
class Hints {
    private val sums = FloatArray(6)

    /** [a], [b]: признаки за последнюю секунду и полсекунды звука, см. [LabelGroups.hints]. */
    fun add(a: FloatArray?, b: FloatArray?): Float {
        for (g in sums.indices) {
            val x = a?.get(g) ?: 0f
            // Громкий звук не должен помниться дольше тихого, иначе после удара ещё несколько секунд проходит музыка.
            val now = (if (b == null) x else (x + b[g]) / 2).coerceAtMost(MOST)
            sums[g] += (now - sums[g]) * SPEED
        }
        return sums.max()
    }

    private companion object {
        const val MOST = 3f
        const val SPEED = 0.35f
    }
}

/**
 * Решает, пропускать ли под музыку другие звуки. Удары идут сериями, поэтому держит ещё немного после каждого. Но если
 * ясно слышна одна музыка, закрывает сразу: вступающая музыка для [OtherSounds] такой же новый звук, как удар.
 */
class OtherHold {
    private var untilMs = Long.MIN_VALUE / 2
    /** Насколько мало музыки рядом с другими звуками, 0..1. */
    var sure = 0f
        private set

    /**
     * [music], [other]: самые ясные из двух последних проверок, [surely]: музыка, в которой уверены обе, [hint]: слабые
     * признаки за последнюю секунду, 1 на пороге. Под музыкой каждый из них почти не виден, а вместе они заметны.
     */
    fun update(music: Float, other: Float, surely: Float, hint: Float, nowMs: Long): Boolean {
        if (other > HEARD && other > music * SHARE) untilMs = maxOf(untilMs, nowMs + if (other > music) LONG_MS else SHORT_MS)
        else if (hint > 1) untilMs = maxOf(untilMs, nowMs + HINT_MS)
        else if (surely > ONLY_MUSIC && other < HEARD) untilMs = minOf(untilMs, nowMs)
        val open = nowMs < untilMs
        sure = if (open) ((FAINT - music) / (FAINT - NONE)).coerceIn(0f, 1f) else 0f
        return open
    }

    private companion object {
        const val HEARD = 0.1f
        const val SHARE = 0.4f
        const val ONLY_MUSIC = 0.5f
        /** Музыки почти не слышно и не слышно совсем. */
        const val FAINT = 0.15f
        const val NONE = 0.05f
        const val LONG_MS = 2000L
        const val SHORT_MS = 1000L
        const val HINT_MS = 500L
    }
}
