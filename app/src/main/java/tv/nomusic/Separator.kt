package tv.nomusic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/** GTCRN: выделяет голос из смеси кадрами по 16 мс. Задержка: один кадр ([HOP] отсчётов, 16 кГц). */
class Separator(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        context.assets.open("gtcrn.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
    )
    private val fft = Fft(N)
    private val win = FloatArray(N) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val frame = FloatArray(N)
    private val tail = FloatArray(HOP)
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val spec = FloatArray(BINS * 2)
    private var conv = FloatArray(2 * 16 * 16 * 33)
    private var tra = FloatArray(2 * 3 * 16)
    private var inter = FloatArray(2 * 33 * 16)

    fun reset() {
        frame.fill(0f); tail.fill(0f); conv.fill(0f); tra.fill(0f); inter.fill(0f)
    }

    fun process(src: FloatArray, dst: FloatArray) {
        System.arraycopy(frame, HOP, frame, 0, HOP)
        System.arraycopy(src, 0, frame, HOP, HOP)
        for (i in 0 until N) { re[i] = frame[i] * win[i]; im[i] = 0f }
        fft.forward(re, im)
        for (k in 0 until BINS) { spec[2 * k] = re[k]; spec[2 * k + 1] = im[k] }
        infer()
        for (k in 0 until BINS) { re[k] = spec[2 * k]; im[k] = spec[2 * k + 1] }
        im[0] = 0f; im[HOP] = 0f
        for (k in 1 until HOP) { re[N - k] = re[k]; im[N - k] = -im[k] }
        fft.inverse(re, im)
        for (i in 0 until HOP) {
            dst[i] = tail[i] + re[i] * win[i]
            tail[i] = re[HOP + i] * win[HOP + i]
        }
    }

    private fun infer() {
        val inputs = mapOf(
            "mix" to tensor(spec, 1, BINS.toLong(), 1, 2),
            "conv_cache" to tensor(conv, 2, 1, 16, 16, 33),
            "tra_cache" to tensor(tra, 2, 3, 1, 1, 16),
            "inter_cache" to tensor(inter, 2, 1, 33, 16),
        )
        try {
            session.run(inputs).use { r ->
                (r.get("enh").get() as OnnxTensor).floatBuffer.get(spec)
                (r.get("conv_cache_out").get() as OnnxTensor).floatBuffer.get(conv)
                (r.get("tra_cache_out").get() as OnnxTensor).floatBuffer.get(tra)
                (r.get("inter_cache_out").get() as OnnxTensor).floatBuffer.get(inter)
            }
        } finally { inputs.values.forEach { it.close() } }
    }

    private fun tensor(a: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(a), shape)

    override fun close() = session.close()

    companion object {
        const val N = 512
        const val HOP = 256
        const val BINS = 257
    }
}
