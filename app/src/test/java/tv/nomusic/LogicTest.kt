package tv.nomusic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class LogicTest {
    @Test fun `музыка включается сразу и выключается после паузы`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.CLEAN, d.update(0.1f, 0.9f, 0f, false, 0))
        assertEquals(Verdict.MIXED, d.update(0.7f, 0.1f, 0f, false, 200)) // речь была только что
        assertEquals(Verdict.MUSIC, d.update(0.7f, 0.0f, 0f, false, 400)) // но быстро забывается
        assertEquals(Verdict.MUSIC, d.update(0.7f, 0.2f, 0f, false, 600)) // хвост прежней речи в окне
        assertEquals(Verdict.MIXED, d.update(0.7f, 0.2f, 0f, false, 1400)) // заговорили под музыку
        assertEquals(Verdict.MIXED, d.update(0.7f, 0.0f, 0f, false, 1800)) // пауза между фразами
        assertEquals(Verdict.MUSIC, d.update(0.7f, 0.0f, 0f, false, 2350))
        assertEquals(Verdict.MUSIC, d.update(0.3f, 0.0f, 0f, false, 2500)) // гистерезис
        assertEquals(Verdict.MUSIC, d.update(0.0f, 0.0f, 0f, false, 2800))
        assertEquals(Verdict.CLEAN, d.update(0.0f, 0.0f, 0f, false, 3000))
    }

    @Test fun `одиночный сомнительный всплеск не трогает звук`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.CLEAN, d.update(0.5f, 0f, 0f, false, 0))
        assertEquals(Verdict.CLEAN, d.update(0.0f, 0f, 0f, false, 200))
        assertEquals(Verdict.CLEAN, d.update(0.5f, 0f, 0f, false, 400))
        assertEquals(Verdict.MUSIC, d.update(0.5f, 0f, 0f, false, 600))
    }

    @Test fun `отчётливая речь сразу возвращает звук, а пение нет`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.MUSIC, d.update(0.9f, 0f, 0f, false, 0))
        assertEquals(Verdict.CLEAN, d.update(0.1f, 0.8f, 0f, false, 200))
        assertEquals(Verdict.MUSIC, Decider(0.4f).update(0.9f, 0.3f, 0.6f, false, 0))
        assertEquals(Verdict.MIXED, Decider(0.4f).update(0.9f, 0.5f, 0.0f, false, 0))
    }

    @Test fun `сессии проигрывателей читаются из dumpsys`() {
        val dump = """
  AudioPlaybackConfiguration piid:135 deviceId:0 type:android.media.SoundPool u/pid:1000/511 state:idle attr:AudioAttributes: usage=USAGE_ASSISTANCE_SONIFICATION content=CONTENT_TYPE_SONIFICATION flags=0x800 tags= bundle=null sessionId:0 mutedState:none
  AudioPlaybackConfiguration piid:159 deviceId:2 type:android.media.MediaPlayer u/pid:10122/4247 state:started attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MOVIE flags=0x800 tags= bundle=null sessionId:153 mutedState:none"""
        assertEquals(listOf(PlayerSession(153, 10122, true)), Sessions.parse(dump))
    }

    @Test fun `короткая тишина не снимает заглушение, долгая снимает`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.MUSIC, d.update(0.9f, 0f, 0f, false, 0))
        assertEquals(Verdict.MUSIC, d.update(0f, 0f, 0f, true, 1500))
        assertEquals(Verdict.CLEAN, d.update(0f, 0f, 0f, true, 2100))
    }

    @Test fun `убавленный нами звук сразу слушаем с нормализацией`() {
        val s = AutoScale()
        var t = 0L
        fun run(ms: Int, db: Float, quiet: Boolean) = (0 until ms step 100).count { s.peak(db); t += 100; s.update(quiet, t) }
        assertEquals(0, run(10_000, -10f, false)) // громкий звук
        assertEquals(1, run(100, -10f, true)) // музыка: убавили громкость, переключились без ожидания
        assertTrue(s.normalized)
        assertEquals(0, run(1000, -10f, true)) // замер ещё помнит громкий звук
        assertEquals(0, run(10_000, -70f, true))
        assertEquals(0, run(2900, -10f, false)) // громкость вернули: обычная проверка раз в 3 с
        assertEquals(1, run(1000, -10f, false))
        assertEquals(0, run(6000, VisualizerSource.SILENCE_DB, false)) // тишина ничего не меняет
        assertEquals(1, run(6400, -40f, false)) // громкость убавил сам зритель
        assertTrue(s.normalized)
    }

    @Test fun `классы звуков разнесены верно`() {
        val labels = File("src/main/assets/yamnet_labels.txt").readLines().filter { it.isNotBlank() }
        assertEquals(521, labels.size)
        val music = LabelGroups.music(labels).map { labels[it] }.toSet()
        val speech = LabelGroups.speech(labels).map { labels[it] }.toSet()
        assertTrue(music.containsAll(listOf("Music", "Singing", "Guitar", "Piano", "Drum", "Scary music")))
        for (natural in listOf("Speech", "Wind", "Rain", "Bird", "Thunder", "Church bell", "Whistling", "Dog", "Ocean"))
            assertTrue(natural, natural !in music)
        val w = LabelGroups.musicWeights(labels)
        assertEquals(1f, w[labels.indexOf("Music")])
        assertEquals(0f, w[labels.indexOf("Rain")])
        assertTrue(w[labels.indexOf("Synthesizer")] < 1f)
        assertTrue("Speech" in speech && "Whispering" in speech && "Singing" !in speech)
    }

    @Test fun `снимки склеиваются без потерь`() {
        val r = Random(1)
        val signal = ByteArray(20000) { r.nextInt(256).toByte() }
        var prev = signal.copyOfRange(0, 1024)
        var end = 1024
        while (end + 700 < signal.size) {
            val step = r.nextInt(0, 700)
            val cur = signal.copyOfRange(end + step - 1024, end + step)
            assertEquals(step, Stitcher.shift(prev, cur, 410))
            prev = cur; end += step
        }
        assertEquals(-100, Stitcher.shift(prev, signal.copyOfRange(end - 1124, end - 100), 0))
        assertEquals(Stitcher.NO_MATCH, Stitcher.shift(prev, ByteArray(1024) { r.nextInt(256).toByte() }, 400))
        assertEquals(410, Stitcher.shift(ByteArray(1024) { -128 }, ByteArray(1024) { -128 }, 410))
    }

    @Test fun `передискретизация сохраняет тон и длину`() {
        for (rate in listOf(44100.0, 48000.0, 96000.0)) {
            val rs = Resampler(rate, 16000.0)
            val out = ArrayList<Float>()
            val n = rate.toInt()
            val x = FloatArray(n) { (0.5 * sin(2 * PI * 1000 * it / rate)).toFloat() }
            for (i in 0 until n step 333) {
                val b = x.copyOfRange(i, minOf(n, i + 333))
                rs.process(b, b.size) { a, m -> for (k in 0 until m) out += a[k] }
            }
            assertEquals(16000.0, out.size.toDouble(), 20.0)
            for (i in 200 until 15000) assertEquals(0.5 * sin(2 * PI * 1000 * i / 16000.0), out[i].toDouble(), 0.01)
        }
    }

    @Test fun `фильтры 48-16-48 дают известную задержку`() {
        val down = Fir3(); val up = Fir3()
        val delay = down.delay + up.delay
        val x = FloatArray(7680) { (0.5 * sin(2 * PI * 700 * it / 48000)).toFloat() }
        val low = FloatArray(2560); val y = FloatArray(7680)
        down.down(x, low); up.up(low, y)
        for (i in 500 until 7000) assertEquals(x[i - delay], y[i], 0.01f)
    }

    @Test fun `БПФ обратимо`() {
        val f = Fft(512)
        val r = Random(2)
        val x = FloatArray(512) { r.nextFloat() - 0.5f }
        val re = x.copyOf(); val im = FloatArray(512)
        f.forward(re, im)
        assertTrue(abs(re[0] - x.sum()) < 1e-2)
        f.inverse(re, im)
        assertArrayEquals(x, re, 1e-4f)
    }
}
