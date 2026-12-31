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
 * Каждые 100 мс звука оценивает его целым окном и короткими хвостами; результат в files/<имя>.csv.
 */
class BenchActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val name = intent.getStringExtra("file") ?: return
        thread {
            val started = System.nanoTime()
            val x = read16k(File(filesDir, name))
            val ends = (Classifier.WINDOW..x.size step STEP).toList()
            val columns = arrayOfNulls<List<String>>(TAILS.size + 1)
            val jobs = TAILS.mapIndexed { c, k -> thread { columns[c] = classify(x, ends, k) } } +
                thread { columns[TAILS.size] = separate(x, ends) }
            jobs.forEach { it.join() }
            File(filesDir, "$name.csv").printWriter().use { w ->
                w.println("t" + TAILS.joinToString("") { ",m$it,s$it,g$it" } + ",in,voice")
                for (i in ends.indices) w.println("%.2f".format(Locale.US, ends[i] / 16000f) + columns.joinToString("") { it!![i] })
            }
            File(filesDir, "$name.hops").printWriter().use { w -> hops.forEach { w.println("%.1f %.1f".format(Locale.US, it.first, it.second)) } }
            Log.i("NoMusicBench", "DONE $name ${(System.nanoTime() - started) / 1_000_000} ms")
            runOnUiThread { finish() }
        }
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

    private fun separate(x: FloatArray, ends: List<Int>) = Separator(this).let { sep ->
        val src = FloatArray(Separator.HOP)
        val dst = FloatArray(Separator.HOP)
        var fed = 0
        ends.map { end ->
            var eIn = 0.0
            var eOut = 0.0
            while (fed + Separator.HOP <= end) {
                System.arraycopy(x, fed, src, 0, Separator.HOP)
                sep.process(src, dst)
                fed += Separator.HOP
                val a = src.fold(0.0) { s, v -> s + v * v }
                val b = dst.fold(0.0) { s, v -> s + v * v }
                hops += db(sep.inPower * STEP) to db(sep.voicePower * STEP)
                eIn += a
                eOut += b
            }
            ",%.2f,%.2f".format(Locale.US, db(eIn), db(eOut))
        }
    }

    private val hops = ArrayList<Pair<Double, Double>>()
    private fun db(e: Double) = 10 * Math.log10(e / STEP + 1e-10)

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
        const val STEP = 1600
        val TAILS = intArrayOf(1, 2, 3, 4)
    }
}
