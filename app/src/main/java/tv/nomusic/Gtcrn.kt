package tv.nomusic

import kotlin.math.sqrt

/**
 * GTCRN (github.com/Xiaobin-Rong/gtcrn), посчитанная напрямую. Модель крошечная, и универсальный движок
 * тратил на её 400 мелких операций в разы больше времени, чем на сами вычисления: телевизор не успевал.
 *
 * Все данные лежат строками «канал × частоты» с нулевыми полями по краям, а почти вся работа сведена
 * к [combine]: сумме сдвинутых строк с весами. Такой цикл среда Android умеет считать по четыре числа сразу.
 * Веса готовит tools/gtcrn.js, порядок чтения должен совпадать с порядком записи там.
 */
class Gtcrn(weights: FloatArray) {
    private class Reader(val all: FloatArray) {
        var pos = 0
        fun next(n: Int): FloatArray { pos += n; return all.copyOfRange(pos - n, pos) }
        fun one() = all[pos++]
    }

    private val r = Reader(weights)
    private val erb = Bands(r.next(HIGH * HIGH_BANDS), HIGH, HIGH_BANDS)
    private val conv0 = r.next(16 * 3 * 7)
    private val conv0Low = r.next(16 * 3)
    private val conv0High = r.next(16 * 3)
    private val bias0 = r.next(16)
    private val slope0 = r.one()
    private val conv1 = r.next(16 * 8 * 5)
    private val bias1 = r.next(16)
    private val slope1 = r.one()
    private val encoder = arrayOf(Block(r, 1), Block(r, 2), Block(r, 5))
    private val dual = arrayOf(DualPath(r), DualPath(r))
    private val decoder = arrayOf(Block(r, 5), Block(r, 2), Block(r, 1))
    private val deconv0 = r.next(16 * 8 * 5)
    private val deBias0 = r.next(16)
    private val deSlope0 = r.one()
    private val deconv1 = r.next(2 * 16 * 5)
    private val deBias1 = r.next(2)
    private val erbBack = Bands(r.next(HIGH_BANDS * HIGH), HIGH_BANDS, HIGH)

    init { require(r.pos == weights.size) { "веса: прочитано ${r.pos} из ${weights.size}" } }

    private val wide = FloatArray(HIGH)
    private val feat = FloatArray(3 * S129)
    private val split = FloatArray(16 * 2 * S65)
    private val e0 = FloatArray(16 * S65)
    private val e1 = FloatArray(16 * S33)
    private val skips = Array(3) { FloatArray(16 * S33) }
    private val x = FloatArray(16 * S33)
    private val y = FloatArray(16 * S33)
    private val d0 = FloatArray(16 * S65)
    private val halves = FloatArray(2 * S65)
    private val mask = FloatArray(2 * S129)
    private val offsets = IntArray(80)

    fun reset() {
        encoder.forEach { it.reset() }
        dual.forEach { it.reset() }
        decoder.forEach { it.reset() }
    }

    /** Умножает спектр кадра ([BINS] частот) на маску голоса, на месте. */
    fun process(re: FloatArray, im: FloatArray) {
        for (k in 0 until LOW) {
            feat[PAD + k] = sqrt(re[k] * re[k] + im[k] * im[k] + 1e-12f)
            feat[S129 + PAD + k] = re[k]
            feat[2 * S129 + PAD + k] = im[k]
        }
        for (k in 0 until HIGH) { val a = re[LOW + k]; val b = im[LOW + k]; wide[k] = sqrt(a * a + b * b + 1e-12f) }
        erb.apply(wide, 0, feat, PAD + LOW)
        erb.apply(re, LOW, feat, S129 + PAD + LOW)
        erb.apply(im, LOW, feat, 2 * S129 + PAD + LOW)

        encode()
        x.copyFrom(skips[2])
        dual[0].run(x)
        dual[1].run(x)
        for (i in 0..2) {
            add(x, skips[2 - i])
            decoder[i].run(x, y)
            x.copyFrom(y)
        }
        add(x, e1)
        expand(x, S33, 33, deconv0, 8, 2, deBias0, d0, S65)
        prelu(d0, deSlope0)
        add(d0, e0)
        expand(d0, S65, 65, deconv1, 16, 1, deBias1, mask, S129)

        for (c in 0..1) for (k in 0 until BANDS) { val i = c * S129 + PAD + k; mask[i] = tanh(mask[i]) }
        for (k in 0 until LOW) masked(re, im, k, mask[PAD + k], mask[S129 + PAD + k])
        erbBack.apply(mask, PAD + LOW, wide, 0)
        erbBack.apply(mask, S129 + PAD + LOW, wideIm, 0)
        for (k in 0 until HIGH) masked(re, im, LOW + k, wide[k], wideIm[k])
    }

    private val wideIm = FloatArray(HIGH)

    private fun masked(re: FloatArray, im: FloatArray, k: Int, a: Float, b: Float) {
        val u = re[k]
        val v = im[k]
        re[k] = u * a - v * b
        im[k] = v * a + u * b
    }

    private fun encode() {
        // Обе первые свёртки идут через одну частоту, поэтому чётные и нечётные разложены по своим строкам.
        deinterleave(feat, S129, BANDS, 3)
        for (c in 0 until 3) for (t in 0 until 7) offsets[c * 7 + t] = half(c, t - 3, S65)
        for (o in 0 until 16) {
            val d = o * S65 + PAD
            e0.fill(bias0[o], d, d + 65)
            combine(e0, d, 65, split, offsets, 0, conv0, o * 21, 21)
            for (c in 0 until 3) {
                e0[d] -= conv0Low[o * 3 + c] * feat[c * S129 + PAD]
                e0[d + 64] -= conv0High[o * 3 + c] * feat[c * S129 + PAD + BANDS - 1]
            }
        }
        prelu(e0, slope0)
        deinterleave(e0, S65, 65, 16)
        for (c in 0 until 16) for (t in 0 until 5) offsets[c * 5 + t] = half(c, t - 2, S33)
        for (o in 0 until 16) {
            val d = o * S33 + PAD
            e1.fill(bias1[o], d, d + F)
            combine(e1, d, F, split, offsets, if (o < 8) 0 else 40, conv1, o * 40, 40)
        }
        prelu(e1, slope1)
        encoder[0].run(e1, skips[0])
        encoder[1].run(skips[0], skips[1])
        encoder[2].run(skips[1], skips[2])
    }

    /** Строка канала [c] на 2 половины: чётные частоты, затем нечётные. Ширина половины вместе с полями [PAD]. */
    private fun deinterleave(src: FloatArray, stride: Int, n: Int, channels: Int) {
        val w = n / 2 + 1 + 2 * PAD
        for (c in 0 until channels) {
            val s = c * stride + PAD
            val even = 2 * c * w + PAD
            val odd = even + w
            for (i in 0 until n / 2) { split[even + i] = src[s + 2 * i]; split[odd + i] = src[s + 2 * i + 1] }
            split[even + n / 2] = src[s + n - 1]
            for (i in 0 until PAD) {
                split[even - 1 - i] = 0f; split[odd - 1 - i] = 0f
                split[even + n / 2 + 1 + i] = 0f; split[odd + n / 2 + i] = 0f
            }
            split[odd + n / 2 + PAD] = 0f
        }
    }

    /** Где в [split] лежит частота 2·i + [shift] канала [c] при i = 0. */
    private fun half(c: Int, shift: Int, w: Int) =
        if (shift and 1 == 0) 2 * c * w + PAD + shift / 2 else (2 * c + 1) * w + PAD + (shift - 1) / 2

    /** Транспонированная свёртка: [n] частот превращает в 2·n − 1. Чётные и нечётные выходы считаются порознь. */
    private fun expand(
        src: FloatArray, stride: Int, n: Int, w: FloatArray, inputs: Int, groups: Int, bias: FloatArray, dst: FloatArray, dstStride: Int,
    ) {
        for (o in bias.indices) {
            val from = if (groups > 1) o / (bias.size / groups) * inputs else 0
            for (parity in 0..1) {
                var m = 0
                for (c in 0 until inputs) {
                    var j = parity
                    while (j < 5) {
                        offsets[m] = (from + c) * stride + PAD + 1 - j / 2
                        tapWeights[m++] = w[(o * inputs + c) * 5 + j]
                        j += 2
                    }
                }
                val d = parity * S65 + PAD
                halves.fill(bias[o], d, d + n)
                combine(halves, d, n - parity, src, offsets, 0, tapWeights, 0, m)
            }
            val d = o * dstStride + PAD
            for (i in 0 until n - 1) { dst[d + 2 * i] = halves[PAD + i]; dst[d + 2 * i + 1] = halves[S65 + PAD + i] }
            dst[d + 2 * n - 2] = halves[PAD + n - 1]
        }
    }

    private val tapWeights = FloatArray(16 * 3)

    /** Умножение на матрицу полос слуха. Почти вся она из нулей, поэтому для каждого выхода помним только полезный участок. */
    private class Bands(w: FloatArray, inputs: Int, private val outputs: Int) {
        private val from = IntArray(outputs)
        private val start = IntArray(outputs + 1)
        private val used: FloatArray

        init {
            val list = ArrayList<Float>()
            for (o in 0 until outputs) {
                val row = (0 until inputs).filter { w[o * inputs + it] != 0f }
                if (row.isNotEmpty()) {
                    from[o] = row.first()
                    for (i in row.first()..row.last()) list += w[o * inputs + i]
                }
                start[o + 1] = list.size
            }
            used = list.toFloatArray()
        }

        fun apply(src: FloatArray, s: Int, dst: FloatArray, d: Int) {
            for (o in 0 until outputs) {
                var sum = 0f
                var p = s + from[o]
                for (k in start[o] until start[o + 1]) sum += used[k] * src[p++]
                dst[d + o] = sum
            }
        }
    }

    /** Половина каналов проходит свёртки с памятью на 2·[dilation] кадров, другая идёт мимо, затем каналы перемешиваются. */
    private class Block(r: Reader, private val dilation: Int) {
        private val point1 = r.next(16 * 24)
        private val bias1 = r.next(16)
        private val slope1 = r.one()
        private val depth = r.next(16 * 9)
        private val bias2 = r.next(16)
        private val slope2 = r.one()
        private val point2 = r.next(8 * 16)
        private val bias3 = r.next(8)
        private val attention = Attention(r)

        private val frames = 2 * dilation + 1
        private val history = FloatArray(frames * 16 * S33)
        private var newest = 0
        private val fresh = FloatArray(16 * S33)
        private val mid = FloatArray(16 * S33)
        private val low = FloatArray(8 * S33)
        private val gain = FloatArray(8)
        private val near = IntArray(24) { it / 3 * S33 + PAD + it % 3 - 1 }
        private val rows = IntArray(16) { it * S33 + PAD }
        private val past = IntArray(9)

        fun reset() { history.fill(0f); newest = 0; attention.reset() }

        fun run(src: FloatArray, dst: FloatArray) {
            for (o in 0 until 16) {
                val d = o * S33 + PAD
                fresh.fill(bias1[o], d, d + F)
                combine(fresh, d, F, src, near, 0, point1, o * 24, 24)
            }
            prelu(fresh, slope1)
            newest = (newest + 1) % frames
            System.arraycopy(fresh, 0, history, newest * 16 * S33, 16 * S33)
            for (o in 0 until 16) {
                for (t in 0..2) {
                    val slot = (newest + 1 + t * dilation) % frames // t = 0: самый старый кадр
                    for (j in 0..2) past[t * 3 + j] = (slot * 16 + o) * S33 + PAD + j - 1
                }
                val d = o * S33 + PAD
                mid.fill(bias2[o], d, d + F)
                combine(mid, d, F, history, past, 0, depth, o * 9, 9)
            }
            prelu(mid, slope2)
            for (o in 0 until 8) {
                val d = o * S33 + PAD
                low.fill(bias3[o], d, d + F)
                combine(low, d, F, mid, rows, 0, point2, o * 16, 16)
            }
            attention.run(low, gain)
            for (c in 0 until 8) {
                val g = gain[c]
                val s = c * S33 + PAD
                val d = 2 * c * S33 + PAD
                for (i in 0 until F) dst[d + i] = low[s + i] * g
                System.arraycopy(src, (8 + c) * S33, dst, (2 * c + 1) * S33, S33)
            }
        }
    }

    /** Громкость каждого из 8 каналов в зависимости от того, что в нём звучало раньше. */
    private class Attention(r: Reader) {
        private val w = r.next(48 * 8)
        private val u = r.next(48 * 16)
        private val b = r.next(96)
        private val out = r.next(8 * 16)
        private val outBias = r.next(8)
        private val h = FloatArray(16)
        private val a = FloatArray(48)
        private val energy = FloatArray(8)

        fun reset() = h.fill(0f)

        fun run(x: FloatArray, gain: FloatArray) {
            for (c in 0 until 8) {
                var s = 0f
                val p = c * S33 + PAD
                for (i in 0 until F) { val v = x[p + i]; s += v * v }
                energy[c] = s / F
            }
            for (i in 0 until 32) a[i] = sigmoid(b[i] + b[48 + i] + dot(w, i * 8, energy, 8) + dot(u, i * 16, h, 16))
            for (i in 32 until 48) a[i] = tanh(b[i] + dot(w, i * 8, energy, 8) + a[i - 16] * (b[48 + i] + dot(u, i * 16, h, 16)))
            for (i in 0 until 16) h[i] = a[32 + i] + a[i] * (h[i] - a[32 + i])
            for (c in 0 until 8) gain[c] = sigmoid(outBias[c] + dot(out, c * 16, h, 16))
        }
    }

    /** Два прохода с памятью: вдоль частот внутри кадра и вдоль времени на каждой частоте. */
    private class DualPath(r: Reader) {
        private val intra = Array(2) { Along(r) }
        private val intraOut = Mix(r)
        private val inter = Array(2) { Across(r) }
        private val interOut = Mix(r)
        private val t = FloatArray(16 * S33)

        fun reset() = inter.forEach { it.reset() }

        fun run(x: FloatArray) {
            for (g in 0..1) intra[g].run(x, g * 8, t)
            intraOut.addTo(x, t)
            for (g in 0..1) inter[g].run(x, g * 8, t)
            interOut.addTo(x, t)
        }
    }

    /** Полносвязный слой по каналам, нормировка кадра и прибавление к [DualPath.run]. */
    private class Mix(r: Reader) {
        private val w = r.next(16 * 16)
        private val b = r.next(16)
        private val scale = r.next(16 * F)
        private val shift = r.next(16 * F)
        private val v = FloatArray(16 * S33)
        private val rows = IntArray(16) { it * S33 + PAD }

        fun addTo(x: FloatArray, t: FloatArray) {
            var sum = 0f
            for (o in 0 until 16) {
                val d = o * S33 + PAD
                v.fill(b[o], d, d + F)
                combine(v, d, F, t, rows, 0, w, o * 16, 16)
                for (i in 0 until F) sum += v[d + i]
            }
            val mean = sum / (16 * F)
            var spread = 0f
            for (o in 0 until 16) {
                val d = o * S33 + PAD
                for (i in 0 until F) { val a = v[d + i] - mean; spread += a * a }
            }
            val k = 1f / sqrt(spread / (16 * F) + 1e-8f)
            for (o in 0 until 16) {
                val d = o * S33 + PAD
                val p = o * F
                for (i in 0 until F) x[d + i] += (v[d + i] - mean) * k * scale[p + i] + shift[p + i]
            }
        }
    }

    /** Двунаправленная GRU вдоль частот: 8 входов, по 4 выхода в каждую сторону. */
    private class Along(r: Reader) {
        private val w = r.next(2 * 12 * 8)
        private val u = r.next(2 * 12 * 4)
        private val b = r.next(2 * 24)
        private val a = FloatArray(12 * S33)
        private val z = FloatArray(4)
        private val g = FloatArray(4)
        private val h = FloatArray(4)
        private val rows = IntArray(8)

        fun run(x: FloatArray, from: Int, dst: FloatArray) {
            for (c in 0 until 8) rows[c] = (from + c) * S33 + PAD
            for (dir in 0..1) {
                for (o in 0 until 12) {
                    val d = o * S33 + PAD
                    val p = dir * 24 + o
                    a.fill(if (o < 8) b[p] + b[p + 12] else b[p], d, d + F)
                    combine(a, d, F, x, rows, 0, w, (dir * 12 + o) * 8, 8)
                }
                h.fill(0f)
                val q = dir * 48
                val out = (from + dir * 4) * S33 + PAD
                for (n in 0 until F) {
                    val f = if (dir == 0) n else F - 1 - n
                    for (i in 0..3) {
                        z[i] = sigmoid(a[i * S33 + PAD + f] + dot4(u, q + i * 4, h))
                        g[i] = sigmoid(a[(4 + i) * S33 + PAD + f] + dot4(u, q + 16 + i * 4, h))
                    }
                    for (i in 0..3) g[i] = tanh(a[(8 + i) * S33 + PAD + f] + g[i] * (b[dir * 24 + 20 + i] + dot4(u, q + 32 + i * 4, h)))
                    for (i in 0..3) { h[i] = g[i] + z[i] * (h[i] - g[i]); dst[out + i * S33 + f] = h[i] }
                }
            }
        }

        private fun dot4(w: FloatArray, p: Int, h: FloatArray) = w[p] * h[0] + w[p + 1] * h[1] + w[p + 2] * h[2] + w[p + 3] * h[3]
    }

    /** GRU вдоль времени, одна и та же для всех частот: 8 входов, 8 выходов, память между кадрами. */
    private class Across(r: Reader) {
        private val w = r.next(24 * 8)
        private val u = r.next(24 * 8)
        private val b = r.next(48)
        private val h = FloatArray(8 * S33)
        private val a = FloatArray(24 * S33)
        private val c = FloatArray(8 * S33)
        private val inputs = IntArray(8)
        private val rows = IntArray(8) { it * S33 + PAD }

        fun reset() = h.fill(0f)

        fun run(x: FloatArray, from: Int, dst: FloatArray) {
            for (i in 0 until 8) inputs[i] = (from + i) * S33 + PAD
            for (o in 0 until 24) {
                val d = o * S33 + PAD
                a.fill(if (o < 16) b[o] + b[24 + o] else b[o], d, d + F)
                combine(a, d, F, x, inputs, 0, w, o * 8, 8)
                if (o < 16) {
                    combine(a, d, F, h, rows, 0, u, o * 8, 8)
                    for (i in d until d + F) a[i] = sigmoid(a[i])
                }
            }
            for (o in 0 until 8) {
                val d = o * S33 + PAD
                c.fill(b[40 + o], d, d + F)
                combine(c, d, F, h, rows, 0, u, (16 + o) * 8, 8)
            }
            for (o in 0 until 8) {
                val d = o * S33 + PAD
                val reset = d + 8 * S33
                val fresh = d + 16 * S33
                val to = (from + o) * S33 + PAD
                for (i in 0 until F) {
                    val v = tanh(a[fresh + i] + a[reset + i] * c[d + i])
                    val s = v + a[d + i] * (h[d + i] - v)
                    h[d + i] = s
                    dst[to + i] = s
                }
            }
        }
    }

    companion object {
        const val BINS = 257
        private const val LOW = 65
        private const val HIGH = BINS - LOW
        private const val HIGH_BANDS = 64
        private const val BANDS = LOW + HIGH_BANDS
        private const val F = 33
        private const val PAD = 2
        private const val S129 = BANDS + 2 * PAD
        private const val S65 = 65 + 2 * PAD
        private const val S33 = F + 2 * PAD

        private fun FloatArray.copyFrom(src: FloatArray) = System.arraycopy(src, 0, this, 0, size)

        private fun add(x: FloatArray, y: FloatArray) { for (i in x.indices) x[i] += y[i] }

        /** Поля нулевые и такими остаются, поэтому проходим массив целиком. */
        private fun prelu(x: FloatArray, slope: Float) { for (i in x.indices) { val v = x[i]; if (v < 0f) x[i] = v * slope } }

        private fun dot(w: FloatArray, p: Int, x: FloatArray, n: Int): Float {
            var s = 0f
            for (i in 0 until n) s += w[p + i] * x[i]
            return s
        }

        /** dst[d + i] += сумма по k из [count]: w[wp + k] · src[off[op + k] + i], для i из [n]. */
        private fun combine(dst: FloatArray, d: Int, n: Int, src: FloatArray, off: IntArray, op: Int, w: FloatArray, wp: Int, count: Int) {
            var k = 0
            while (k + 4 <= count) {
                val o = op + k
                val p = wp + k
                four(dst, d, n, src, off[o], off[o + 1], off[o + 2], off[o + 3], w[p], w[p + 1], w[p + 2], w[p + 3])
                k += 4
            }
            while (k < count) { one(dst, d, n, src, off[op + k], w[wp + k]); k++ }
        }

        private fun four(
            dst: FloatArray, d: Int, n: Int, src: FloatArray, a: Int, b: Int, c: Int, e: Int, wa: Float, wb: Float, wc: Float, we: Float,
        ) {
            for (i in 0 until n) dst[d + i] = dst[d + i] + src[a + i] * wa + src[b + i] * wb + src[c + i] * wc + src[e + i] * we
        }

        private fun one(dst: FloatArray, d: Int, n: Int, src: FloatArray, a: Int, wa: Float) {
            for (i in 0 until n) dst[d + i] = dst[d + i] + src[a + i] * wa
        }

        /** Дробно-рациональное приближение, точность около 1e-7. */
        internal fun tanh(v: Float): Float {
            val x = if (v > 7.9f) 7.9f else if (v < -7.9f) -7.9f else v
            val q = x * x
            val p = (((((-2.76076847742355e-16f * q + 2.00018790482477e-13f) * q - 8.60467152213735e-11f) * q + 5.12229709037114e-08f) * q +
                1.48572235717979e-05f) * q + 6.37261928875436e-04f) * q + 4.89352455891786e-03f
            return x * p / (((1.19825839466702e-06f * q + 1.18534705686654e-04f) * q + 2.26843463243900e-03f) * q + 4.89352518554385e-03f)
        }

        internal fun sigmoid(v: Float) = 0.5f + 0.5f * tanh(0.5f * v)
    }
}
