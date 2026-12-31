package tv.nomusic

import android.app.Activity
import android.os.Bundle
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.concurrent.thread

/**
 * am start -n tv.nomusic/.BenchActivity --es file trans.wav
 * Каждые 50 мс звука оценивает его целым окном и короткими хвостами; результат в files/<имя>.csv.
 * С ключом --ez all true вместо этого пишет все классы модели в files/<имя>.all: по байту на класс, подряд
 * для обычного звука целым окном, для голоса целым окном и для голоса полуокном; сам голос пишет в files/<имя>.voice.
 */
class BenchActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val name = intent.getStringExtra("file") ?: return
        thread {
            val started = System.nanoTime()
            val x = read16k(File(filesDir, name))
            val ends = (Classifier.WINDOW..x.size step STEP).toList()
            val voice = extract(x)
            if (intent.getBooleanExtra("all", false)) return@thread everything(name, x, voice, ends)
            val some = FloatArray(x.size) { voice[it] + 0.2f * x[it] }
            // Обычный звук, выделенный голос и выделенный голос с каплей исходного; целым окном и короткими хвостами.
            val sets = listOf("x" to x, "v" to voice, "w" to some).flatMap { (n, y) -> TAILS.map { Triple("$n$it", y, it) } }
            val columns = arrayOfNulls<List<String>>(sets.size)
            sets.mapIndexed { c, (_, y, k) -> thread { columns[c] = classify(y, ends, k) } }.forEach { it.join() }
            File(filesDir, "$name.csv").printWriter().use { w ->
                w.println("t" + sets.joinToString("") { ",m${it.first},s${it.first},g${it.first}" })
                for (i in ends.indices) w.println("%.2f".format(Locale.US, ends[i] / 16000f) + columns.joinToString("") { it!![i] })
            }
            File(filesDir, "$name.hops").printWriter().use { w -> hops.forEach { w.println("%.1f %.1f".format(Locale.US, it.first, it.second)) } }
            Log.i("NoMusicBench", "DONE $name ${(System.nanoTime() - started) / 1_000_000} ms")
            runOnUiThread { finish() }
        }
    }

    private fun everything(name: String, x: FloatArray, voice: FloatArray, ends: List<Int>) {
        val parts = listOf(x to 1, voice to 1, voice to 2).map { (y, k) ->
            val out = java.io.ByteArrayOutputStream()
            out to thread {
                Classifier(this).use { cls ->
                    for (end in ends) {
                        cls.classify(y.copyOfRange(end - Classifier.WINDOW / k, end))
                        for (v in cls.all) out.write((v * 255).toInt())
                    }
                }
            }
        }
        parts.forEach { it.second.join() }
        File(filesDir, "$name.all").outputStream().use { f -> parts.forEach { it.first.writeTo(f) } }
        File(filesDir, "$name.hops").printWriter().use { w -> hops.forEach { w.println("%.1f %.1f".format(Locale.US, it.first, it.second)) } }
        val pcm = ByteBuffer.allocate(voice.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in voice) pcm.putShort((v * 32767).toInt().coerceIn(-32768, 32767).toShort())
        File(filesDir, "$name.voice").writeBytes(pcm.array())
        Log.i("NoMusicBench", "DONE $name")
        runOnUiThread { finish() }
    }

    /** Последняя 1/[k] окна, повторённая [k] раз. */
    private fun classify(x: FloatArray, ends: List<Int>, k: Int) = Classifier(this).use { cls ->
        val w = FloatArray(Classifier.WINDOW)
        val n = Classifier.WINDOW / k
        ends.map { end ->
            for (i in w.indices) w[i] = x[end - n + i % n]
            val s = cls.classify(w)
            ",%.3f,%.3f,%.3f".format(Locale.US, s.music, s.speech, s.singing)
        }
    }

    /** Голос, выделенный из всей записи; заодно мощности кадров до и после. */
    private fun extract(x: FloatArray): FloatArray {
        val sep = Separator(this)
        val src = FloatArray(Separator.HOP)
        val dst = FloatArray(Separator.HOP)
        val out = FloatArray(x.size)
        var p = 0
        while (p + Separator.HOP <= x.size) {
            System.arraycopy(x, p, src, 0, Separator.HOP)
            sep.process(src, dst)
            System.arraycopy(dst, 0, out, p, Separator.HOP)
            hops += db(sep.inPower) to db(sep.voicePower)
            p += Separator.HOP
        }
        return out
    }

    private val hops = ArrayList<Pair<Double, Double>>()
    private fun db(e: Double) = 10 * Math.log10(e + 1e-10)

    private fun read16k(f: File): FloatArray {
        val size = ((f.length() - 44) / 4).toInt()
        val out = FloatArray(size / 3 + 1024)
        var p = 0
        val r = Resampler(48.0, 16.0)
        val bytes = ByteArray(4 * 4800)
        val mono = FloatArray(4800)
        f.inputStream().buffered().use { s ->
            s.skip(44)
            while (true) {
                val n = s.readNBytes2(bytes) / 4
                if (n == 0) break
                val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) mono[i] = (b.getShort(4 * i) + b.getShort(4 * i + 2)) / 65536f
                r.process(mono, n) { a, c -> System.arraycopy(a, 0, out, p, c); p += c }
            }
        }
        return out.copyOf(p)
    }

    private fun java.io.InputStream.readNBytes2(b: ByteArray): Int {
        var got = 0
        while (got < b.size) { val n = read(b, got, b.size - got); if (n < 0) break; got += n }
        return got
    }

    private companion object {
        const val STEP = 800
        val TAILS = intArrayOf(1, 2, 3)
    }
}
