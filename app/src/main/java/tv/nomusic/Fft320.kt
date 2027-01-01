package tv.nomusic

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Преобразование длины 320 = 5 x 64: пять коротких БПФ, затем их сборка. Результат в [re], [im]. */
class Fft320 {
    private val fft = Fft(M)
    private val cs = FloatArray(N) { cos(2 * PI * it / N).toFloat() }
    private val sn = FloatArray(N) { -sin(2 * PI * it / N).toFloat() }
    private val a = Array(R) { FloatArray(M) }
    private val b = Array(R) { FloatArray(M) }
    val re = FloatArray(N)
    val im = FloatArray(N)

    /** Прямое преобразование вещественного кадра, первые [BINS] частот. */
    fun real(x: FloatArray) {
        for (r in 0 until R) { val p = a[r]; for (i in 0 until M) p[i] = x[i * R + r]; b[r].fill(0f); fft.forward(p, b[r]) }
        gather(BINS)
    }

    /** Обратное без деления на 320: в [re], [im] первые [BINS] частот, ответ в [out]. */
    fun inverse(out: FloatArray) {
        im[0] = 0f; im[N / 2] = 0f
        for (k in 1 until N / 2) { re[N - k] = re[k]; im[N - k] = im[k]; im[k] = -im[k] } // сопряжённый спектр
        for (r in 0 until R) { val p = a[r]; val q = b[r]; for (i in 0 until M) { p[i] = re[i * R + r]; q[i] = im[i * R + r] }; fft.forward(p, q) }
        gather(N); re.copyInto(out)
    }

    private fun gather(count: Int) {
        for (k in 0 until count) {
            val j = k and (M - 1); var x = a[0][j]; var y = b[0][j]; var t = 0
            for (r in 1 until R) { t += k; if (t >= N) t -= N; val c = cs[t]; val s = sn[t]; val u = a[r][j]; val v = b[r][j]; x += u * c - v * s; y += u * s + v * c }
            re[k] = x; im[k] = y
        }
    }

    companion object { const val N = 320; const val BINS = 161; private const val M = 64; private const val R = 5 }
}
