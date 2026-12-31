package tv.nomusic

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/** Выделяет голос из смеси кадрами по 16 мс ([HOP] отсчётов, 16 кГц). Задержка: один кадр. */
class Separator(weights: FloatArray) {
    constructor(context: Context) : this(context.assets.open("gtcrn.bin").use { floats(it.readBytes()) })

    private val net = Gtcrn(weights)
    private val fft = Fft(N)
    private val win = FloatArray(N) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val frame = FloatArray(N)
    private val tail = FloatArray(HOP)
    private val re = FloatArray(N)
    private val im = FloatArray(N)

    /** Средние квадраты последнего кадра до и после выделения голоса. */
    var inPower = 0.0
        private set
    var voicePower = 0.0
        private set

    fun reset() {
        frame.fill(0f); tail.fill(0f); net.reset()
    }

    /** Только измеряет [inPower] и [voicePower]: сам голос не восстанавливает. */
    fun measure(src: FloatArray) {
        System.arraycopy(frame, HOP, frame, 0, HOP)
        System.arraycopy(src, 0, frame, HOP, HOP)
        for (i in 0 until N) { re[i] = frame[i] * win[i]; im[i] = 0f }
        fft.forward(re, im)
        inPower = power()
        net.process(re, im)
        voicePower = power()
    }

    fun process(src: FloatArray, dst: FloatArray) {
        measure(src)
        im[0] = 0f; im[HOP] = 0f
        for (k in 1 until HOP) { re[N - k] = re[k]; im[N - k] = -im[k] }
        fft.inverse(re, im)
        for (i in 0 until HOP) {
            dst[i] = tail[i] + re[i] * win[i]
            tail[i] = re[HOP + i] * win[HOP + i]
        }
    }

    /** По спектру: половина частот дважды, окно в среднем пропускает половину энергии. */
    private fun power(): Double {
        var s = 0f
        for (k in 0 until BINS) s += re[k] * re[k] + im[k] * im[k]
        return s * 4.0 / N / N
    }

    companion object {
        const val N = 512
        const val HOP = 256
        const val BINS = 257

        fun floats(bytes: ByteArray) =
            FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
    }
}
