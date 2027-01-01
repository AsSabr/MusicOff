package tv.nomusic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Кольцевой буфер последних [capacity] отсчётов. */
class FloatRing(val capacity: Int) {
    private val buf = FloatArray(capacity)
    private var pos = 0

    @get:Synchronized
    var total = 0L
        private set

    @Synchronized
    fun write(src: FloatArray, n: Int) {
        for (i in 0 until n) {
            buf[pos] = src[i]
            if (++pos == capacity) pos = 0
        }
        total += n
    }

    /** Копирует out.size отсчётов, начиная с отсчёта номер [from]; false, если они ещё не пришли или уже затёрты. */
    @Synchronized
    fun read(from: Long, out: FloatArray): Boolean {
        if (from + out.size > total || total - from > capacity) return false
        var p = Math.floorMod(pos - (total - from), capacity.toLong()).toInt()
        for (i in out.indices) {
            out[i] = buf[p]
            if (++p == capacity) p = 0
        }
        return true
    }

    /** Копирует последние out.size отсчётов; false, если столько ещё не накоплено. */
    @Synchronized
    fun latest(out: FloatArray): Boolean {
        if (total < out.size) return false
        var p = pos - out.size
        if (p < 0) p += capacity
        for (i in out.indices) {
            out[i] = buf[p]
            if (++p == capacity) p = 0
        }
        return true
    }
}

/** Потоковый передискретизатор с произвольным отношением частот (оконный sinc). */
class Resampler(srcRate: Double, dstRate: Double) {
    private val step = srcRate / dstRate
    private val half = ceil(8 * maxOf(1.0, step)).toInt()
    private val taps = half * 2
    private val table: Array<FloatArray>
    private var hist = FloatArray(taps * 4)
    private var count = half - 1 // начальная тишина, чтобы первый выход совпал с первым входом
    private var pos = (half - 1).toDouble()
    private var out = FloatArray(1024)

    init {
        val fc = 0.5 * 0.92 / maxOf(1.0, step)
        table = Array(PHASES) { p ->
            val frac = p.toDouble() / PHASES
            val h = FloatArray(taps)
            var sum = 0.0
            for (i in 0 until taps) {
                val t = i - half + 1 - frac
                val x = 2 * PI * fc * t
                val sinc = if (abs(x) < 1e-9) 1.0 else sin(x) / x
                val w = 0.5 + 0.5 * cos(PI * (t / half).coerceIn(-1.0, 1.0))
                val v = sinc * w
                h[i] = v.toFloat()
                sum += v
            }
            for (i in h.indices) h[i] = (h[i] / sum).toFloat()
            h
        }
    }

    fun process(src: FloatArray, n: Int, sink: (FloatArray, Int) -> Unit) {
        if (count + n > hist.size) hist = hist.copyOf((count + n) * 2)
        System.arraycopy(src, 0, hist, count, n)
        count += n
        val need = ((count - pos) / step).toInt() + 2
        if (out.size < need) out = FloatArray(need * 2)
        var m = 0
        while (true) {
            var base = floor(pos).toInt()
            var phase = ((pos - base) * PHASES + 0.5).toInt()
            if (phase == PHASES) { phase = 0; base++ }
            if (base + half >= count) break
            val h = table[phase]
            val s = base - half + 1
            var acc = 0f
            for (i in 0 until taps) acc += hist[s + i] * h[i]
            out[m++] = acc
            pos += step
        }
        val drop = min(floor(pos).toInt() - half + 1, count)
        if (drop > 0) {
            System.arraycopy(hist, drop, hist, 0, count - drop)
            count -= drop
            pos -= drop
        }
        if (m > 0) sink(out, m)
    }

    private companion object { const val PHASES = 160 }
}

/** КИХ-фильтр нижних частот с сохранением состояния: 48 кГц <-> 16 кГц. */
class Fir3(private val taps: Int = 48 + 1) {
    /** Задержка фильтра в отсчётах 48 кГц. */
    val delay = (taps - 1) / 2
    private val h = FloatArray(taps)
    private val line = FloatArray(taps)
    private var p = 0

    init {
        val fc = 7400.0 / 48000.0
        var sum = 0.0
        for (i in 0 until taps) {
            val t = (i - delay).toDouble()
            val sinc = if (t == 0.0) 2 * fc else sin(2 * PI * fc * t) / (PI * t)
            val w = 0.42 - 0.5 * cos(2 * PI * i / (taps - 1)) + 0.08 * cos(4 * PI * i / (taps - 1))
            h[i] = (sinc * w).toFloat()
            sum += h[i]
        }
        for (i in h.indices) h[i] = (h[i] / sum).toFloat()
    }

    private fun push(x: Float) { line[p] = x; if (++p == taps) p = 0 }

    private fun eval(): Float {
        var acc = 0f
        var k = p
        for (i in 0 until taps) { acc += h[i] * line[k]; if (++k == taps) k = 0 }
        return acc
    }

    fun down(src: FloatArray, dst: FloatArray) {
        for (i in dst.indices) {
            push(src[3 * i])
            dst[i] = eval()
            push(src[3 * i + 1])
            push(src[3 * i + 2])
        }
    }

    fun up(src: FloatArray, dst: FloatArray) {
        for (i in src.indices) for (j in 0 until 3) {
            push(if (j == 0) src[i] * 3f else 0f)
            dst[3 * i + j] = eval()
        }
    }
}

/** Комплексное БПФ по основанию 2. */
class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }

    fun forward(re: FloatArray, im: FloatArray) = run(re, im, -1f)

    fun inverse(re: FloatArray, im: FloatArray) {
        run(re, im, 1f)
        for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    private fun run(re: FloatArray, im: FloatArray, sign: Float) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val stride = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until len / 2) {
                    val wr = cosT[k * stride]
                    val wi = sign * sinT[k * stride]
                    val a = i + k
                    val b = a + len / 2
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/** Склейка перекрывающихся снимков Visualizer в непрерывный поток. */
object Stitcher {
    const val NO_MATCH = Int.MIN_VALUE
    private const val MIN_OVERLAP = 48
    private const val MAX_BACK = 512

    /**
     * На сколько отсчётов [cur] сдвинут вперёд относительно [prev]. Снимки берутся из одного буфера,
     * поэтому общая часть совпадает байт в байт. Из нескольких совпадений (тишина, чистый тон)
     * берётся ближайшее к [expected]. Отрицательное значение: снимок старее предыдущего.
     */
    fun shift(prev: ByteArray, cur: ByteArray, expected: Int): Int {
        val size = cur.size
        val lo = -MAX_BACK
        val hi = size - MIN_OVERLAP
        val e = expected.coerceIn(lo, hi)
        for (d in 0..(hi - lo)) {
            if (e + d <= hi && matches(prev, cur, e + d)) return e + d
            if (d > 0 && e - d >= lo && matches(prev, cur, e - d)) return e - d
        }
        return NO_MATCH
    }

    private fun matches(prev: ByteArray, cur: ByteArray, s: Int): Boolean {
        val from = maxOf(0, -s)
        val to = minOf(cur.size, prev.size - s)
        for (i in from until to) if (cur[i] != prev[i + s]) return false
        return true
    }
}

fun rms(x: FloatArray): Float {
    var s = 0.0
    for (v in x) s += v * v
    return sqrt(s / x.size).toFloat()
}

/** Громкие всплески плавно прижимает к единице, остальное не трогает. */
fun softLimit(x: Float): Float {
    val a = kotlin.math.abs(x)
    if (a <= LIMIT_FROM) return x
    return kotlin.math.sign(x) * (LIMIT_FROM + (1 - LIMIT_FROM) * kotlin.math.tanh((a - LIMIT_FROM) / (1 - LIMIT_FROM)))
}

private const val LIMIT_FROM = 0.6f

/**
 * Громкость отделённого голоса. Пока в нём слышен голос, подтягивает его к громкости исходного звука, но не больше чем
 * в [max] раз: иначе с музыкой всё звучало бы тише, чем без неё. Когда голоса почти нет, остаётся только след музыки,
 * и его прижимает. Решает по тому же кадру, который сейчас играет, поэтому начало слова не теряется.
 */
class Leveler(private val max: Float) {
    private var all = 0.0
    private var voice = 0.0
    private var fastAll = 0.0
    private var fastVoice = 0.0
    private var share = -40.0
    private var near = 0f

    /** [speech]: рядом слышна речь. Без неё голосом часто оказываются инструменты, и усиливать их нельзя. */
    fun gain(allPower: Double, voicePower: Double, speech: Boolean): Float {
        fastAll += (allPower - fastAll) * 0.5
        fastVoice += (voicePower - fastVoice) * 0.5
        val now = shareDb(fastVoice, fastAll)
        // Вверх идём и по одному кадру: слабые первые звуки слова иначе прижало бы вместе с музыкой.
        share = maxOf(now, shareDb(voicePower, allPower), share - FALL_DB)
        if (now > SURE_DB || voice == 0.0) {
            all += (allPower - all) * SPEED
            voice += (voicePower - voice) * SPEED
        }
        near += if (speech) (1 - near) * NEAR_UP else -near * NEAR_DOWN
        val loud = (if (voice <= 0.0) max else sqrt(all / voice).toFloat().coerceIn(1f, max)).pow(near)
        val open = ((share - TRACE_DB) / (VOICE_DB - TRACE_DB)).coerceIn(0.0, 1.0)
        return loud * 10.0.pow(FLOOR_DB * (1 - open) / 20).toFloat()
    }

    private fun shareDb(v: Double, a: Double) = 10 * log10((v + 1e-12) / (a + 1e-12))

    private companion object {
        const val SPEED = 0.03 // около половины секунды
        const val FALL_DB = 0.5 // за кадр в 16 мс
        const val NEAR_UP = 0.1f // усиление приходит примерно за 0,15 с
        const val NEAR_DOWN = 0.03f // и уходит за полсекунды
        /** Доля голоса во всём звуке: выше первой голос точно есть, ниже второй остался след музыки. */
        const val VOICE_DB = -18.0
        const val TRACE_DB = -24.0
        /** По звуку с такой долей голоса подбираем громкость. */
        const val SURE_DB = -16.0
        const val FLOOR_DB = -15.0
    }
}

/**
 * Держит вырезание ещё немного после музыки. Под разговор музыку слышно то лучше, то хуже, и без этого звук прыгал бы
 * между полным и одним голосом. Если музыка только что была, хватает и слабого признака, что она вернулась: речь при
 * вырезании не теряется, поэтому ошибка здесь стоит недорого. Если музыка шла долго, пара секунд без неё скорее всего
 * пауза между кусками, и держим дольше.
 */
class CutHold {
    private var musicMs = Long.MIN_VALUE / 2
    private var speechMs = Long.MIN_VALUE / 2
    private var sureMs = Long.MIN_VALUE / 2
    private var lastMs = 0L
    private var heavyMs = 0f
    private var pieceMs = 0f

    fun music(verdict: Verdict, score: Float, silent: Boolean, nowMs: Long): Boolean {
        val passed = (nowMs - lastMs).coerceIn(0, 500)
        lastMs = nowMs
        if (verdict != Verdict.CLEAN) {
            // Сколько длится этот кусок музыки: после трёх секунд без неё считаем заново.
            if (nowMs - sureMs > PIECE_MS) pieceMs = 0f
            pieceMs += passed
            sureMs = nowMs
            heavyMs = minOf(heavyMs + passed, HEAVY_MS * 2)
        } else heavyMs = maxOf(heavyMs - passed / 4f, 0f)
        val hold = if (heavyMs >= HEAVY_MS) LONG_MS else HOLD_MS
        if (verdict != Verdict.CLEAN || score >= AGAIN && nowMs - musicMs < RECENT_MS) musicMs = nowMs
        // После тишины ещё не известно, что заиграет: пока не узнали, ждём музыку, а речь слышна и так.
        else if (silent) musicMs = maxOf(musicMs, nowMs - hold + UNKNOWN_MS)
        return nowMs - musicMs <= hold
    }

    /** Говорят ли сейчас или только что: тогда отделённый голос можно усиливать. */
    fun speech(score: Float, nowMs: Long): Boolean {
        if (score >= SPEECH) speechMs = nowMs
        return nowMs - speechMs <= SPEECH_MS
    }

    /**
     * Насколько можно дополнять сильную модель простой: 0..1. Только рядом с речью и когда музыки давно не слышно,
     * иначе простая модель пропустит её нотки. Чем дольше играла музыка, тем дольше ждём: звон посуды на полсекунды
     * тоже бывает похож на музыку.
     * Вызывать после [music] и [speech].
     */
    fun help(music: Float, nowMs: Long): Float {
        if (nowMs - speechMs > SPEECH_MS || nowMs - sureMs < minOf(QUIET_MS, pieceMs * 2)) return 0f
        return ((FAINT - music) / (FAINT - NONE)).coerceIn(0f, 1f)
    }

    companion object {
        const val QUIET_MS = 5000f
        const val PIECE_MS = 3000L
        const val FAINT = 0.4f
        const val NONE = 0.15f
        const val HOLD_MS = 1500L
        const val LONG_MS = 3000L
        const val HEAVY_MS = 3000f // столько музыки за последнее время, чтобы держать дольше
        const val RECENT_MS = 15000L
        const val AGAIN = 0.2f
        const val UNKNOWN_MS = 1000L
        const val SPEECH_MS = 2000L
        const val SPEECH = 0.05f // в чистой музыке так не бывает, а речь под музыкой даёт и больше
    }
}

/**
 * Когда увеличивать запас вывода. Каждая прибавка уводит речь дальше от губ, а одиночное заикание длится сотые доли
 * секунды, поэтому прибавляем, только если они идут одно за другим.
 */
class Stutters {
    private var recent = 0f

    /** [count] новых заиканий за [hops] шагов. @return пора ли увеличить запас. */
    fun grow(count: Int, hops: Int): Boolean {
        recent = maxOf(recent - hops * FADE, 0f) + count
        if (recent < MANY) return false
        recent = 0f
        return true
    }

    private companion object {
        const val MANY = 2.5f
        const val FADE = 1f / 1250 // одно заикание забываем за 20 с
    }
}

/**
 * Успевает ли устройство считать сильную модель. Одиночная заминка ничего не решает: отказываемся, только если тяжело
 * несколько секунд подряд, и через некоторое время пробуем снова, каждый раз вдвое позже.
 */
class Workload {
    /** Сколько миллисекунд в среднем занимает шаг в 16 мс. */
    var usual = 0f
        private set
    private var rest = 0
    private var nextRest = REST_HOPS

    /** @return считать ли сильную модель на следующем шаге. */
    fun enough(spentMs: Float): Boolean {
        usual += (minOf(spentMs, STALL_MS) - usual) * SPEED
        if (rest > 0) { rest--; return rest == 0 }
        if (usual <= MAX_MS) return true
        rest = nextRest
        nextRest = minOf(nextRest * 2, REST_HOPS * 32)
        return false
    }

    companion object {
        const val MAX_MS = 14.5f
        const val STALL_MS = 32f
        const val SPEED = 0.003f // около пяти секунд
        const val REST_HOPS = 1875 // полминуты
    }
}

/**
 * Сколько захваченного звука накопилось сверх обычного. Запас всё время дышит, потому что система отдаёт звук порциями,
 * поэтому сравниваем наименьшие значения за несколько секунд с наименьшим за всё время.
 */
class Backlog(private val tolerance: Int) {
    private var usual = Int.MAX_VALUE
    private var least = Int.MAX_VALUE
    private var count = 0

    /** @return сколько отсчётов пора выбросить, обычно 0. */
    fun extra(waiting: Int): Int {
        least = minOf(least, waiting)
        if (++count < WINDOW) return 0
        val now = least
        least = Int.MAX_VALUE
        count = 0
        usual = minOf(usual, now)
        return if (now - usual > tolerance) now - usual else 0
    }

    companion object { const val WINDOW = 12 }
}
