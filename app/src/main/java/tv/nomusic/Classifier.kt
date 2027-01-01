package tv.nomusic

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** [other]: самый слышный звук, который не музыка и не речь. [hints]: слабые признаки по видам звуков, [LabelGroups.hints]. */
data class Scores(val music: Float, val speech: Float, val singing: Float, val top: String, val other: Float = 0f, val hints: FloatArray? = null)

/** YAMNet: 0,975 с звука (16 кГц, моно) -> вероятности 521 класса звуков. */
class Classifier(context: Context) : AutoCloseable {
    private val labels = context.assets.open("yamnet_labels.txt").bufferedReader().readLines().filter { it.isNotBlank() }
    private val musicWeights = LabelGroups.musicWeights(labels)
    private val speechIdx = LabelGroups.speech(labels)
    private val singingIdx = LabelGroups.singing(labels)
    private val otherIdx = LabelGroups.other(labels)
    private val hintIdx = LabelGroups.hints(labels)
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
        return Scores(s.indices.maxOf { s[it] * musicWeights[it] }, speechIdx.maxOf { s[it] }, singingIdx.maxOf { s[it] }, labels[best], otherIdx.maxOf { s[it] },
            FloatArray(hintIdx.size) { g -> hintIdx[g].first.fold(0f) { a, i -> a + s[i] } / hintIdx[g].second })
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

    private val effects = setOf("Electronic tuner", "Effects unit", "Chorus effect", "Hum", "Zing")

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

    /** Люди без слов, животные, колокола, природа, транспорт, дом, удары. Обработку звука и гул сюда не берём: это часто музыка. */
    fun other(labels: List<String>): IntArray =
        range(labels, "Laughter", "Sigh") + range(labels, "Groan", "Whale vocalization") + labels.indices.filter { labels[it] in notMusic } +
            range(labels, "Wind", "Crunch").filter { labels[it] !in effects }

    /**
     * Виды звуков и порог для каждого. Под громкой музыкой ни один класс не виден, но все классы одного вида вместе за
     * секунду набирают заметно больше, чем на чистой музыке. Пороги подобраны так, что на ней ошибается 3-5 % проверок.
     */
    fun hints(labels: List<String>): List<Pair<IntArray, Float>> = listOf(
        range(labels, "Animal", "Whale vocalization") to 0.06f,
        range(labels, "Wind", "Crackle") + range(labels, "Liquid", "Boiling") to 0.14f,
        range(labels, "Vehicle", "Accelerating, revving, vroom") to 0.07f,
        // Дом, инструменты, удары, посуда.
        range(labels, "Door", "Writing") + range(labels, "Tools", "Shatter") + range(labels, "Whoosh, swoosh, swish", "Thunk") +
            range(labels, "Basketball bounce", "Tearing") + range(labels, "Creak", "Rustle") +
            range(labels, "Clatter", "Jingle, tinkle") + labels.indexOf("Clang") + labels.indexOf("Crunch") to 0.065f,
        // Люди без слов: смех, плач, шаги, кашель, толпа.
        range(labels, "Laughter", "Sigh") + range(labels, "Groan", "Hubbub, speech noise, speech babble") to 0.05f,
        labels.indices.filter { labels[it] in notMusic }.toIntArray() + range(labels, "Alarm", "Steam whistle") +
            range(labels, "Beep, bleep", "Ding") to 0.03f,
    )

    private fun range(labels: List<String>, from: String, to: String): IntArray {
        val a = labels.indexOf(from)
        val b = labels.indexOf(to)
        require(a in 0..b) { "Нет классов $from..$to" }
        return (a..b).toList().toIntArray()
    }
}
