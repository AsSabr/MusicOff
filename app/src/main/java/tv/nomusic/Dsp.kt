package tv.nomusic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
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
