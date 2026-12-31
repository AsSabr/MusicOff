package tv.nomusic

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class Scores(val music: Float, val speech: Float, val singing: Float, val top: String)

/** YAMNet: 0,975 с звука (16 кГц, моно) -> вероятности 521 класса звуков. */
class Classifier(context: Context) : AutoCloseable {
    private val labels = context.assets.open("yamnet_labels.txt").bufferedReader().readLines().filter { it.isNotBlank() }
    private val musicWeights = LabelGroups.musicWeights(labels)
    private val speechIdx = LabelGroups.speech(labels)
    private val singingIdx = LabelGroups.singing(labels)
    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(WINDOW * 4).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(labels.size) }
    /** Все оценки последней проверки, для опытов. */
    internal val all: FloatArray get() = output[0]

    init {
        val bytes = context.assets.open("yamnet.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        model.rewind()
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
    }

    /** Отрезок короче окна повторяется, пока не заполнит его. */
    fun classify(window: FloatArray): Scores {
        // Приводим громкость к одному уровню: оценка не должна зависеть от громкости ТВ.
        var peak = 0f
        for (v in window) peak = maxOf(peak, abs(v))
        val gain = if (peak > 0f) (0.5f / peak).coerceAtMost(40f) else 1f
        input.rewind()
        for (i in 0 until WINDOW) input.putFloat(window[i % window.size] * gain)
        input.rewind()
        interpreter.run(input, output)
        val s = output[0]
        val best = s.indices.maxByOrNull { s[it] } ?: 0
        return Scores(s.indices.maxOf { s[it] * musicWeights[it] }, speechIdx.maxOf { s[it] }, singingIdx.maxOf { s[it] }, labels[best])
    }

    override fun close() = interpreter.close()

    companion object { const val WINDOW = 15600 }
}

object LabelGroups {
    // Колокола и звонки в AudioSet лежат среди инструментов, но это обычные звуки, а не музыка.
    private val notMusic = setOf(
        "Bell", "Church bell", "Jingle bell", "Bicycle bell", "Tuning fork", "Chime", "Wind chime",
        "Change ringing (campanology)"
    )

    fun singing(labels: List<String>): IntArray = range(labels, "Singing", "Humming")

    fun music(labels: List<String>): IntArray =
        singing(labels) +
            range(labels, "Music", "Scary music").filter { labels[it] !in notMusic }

    /**
     * Общему классу «Музыка» верим полностью, отдельным инструментам и жанрам меньше: гул и шум
     * модель иногда принимает за синтезатор, а настоящая музыка почти всегда даёт и общий класс.
     */
    fun musicWeights(labels: List<String>): FloatArray {
        val w = FloatArray(labels.size)
        for (i in music(labels)) w[i] = 0.6f
        for (i in singing(labels)) w[i] = 0.8f
        w[labels.indexOf("Music")] = 1f
        return w
    }

    fun speech(labels: List<String>): IntArray = range(labels, "Speech", "Whispering")

    private fun range(labels: List<String>, from: String, to: String): IntArray {
        val a = labels.indexOf(from)
        val b = labels.indexOf(to)
        require(a in 0..b) { "Нет классов $from..$to" }
        return (a..b).toList().toIntArray()
    }
}
