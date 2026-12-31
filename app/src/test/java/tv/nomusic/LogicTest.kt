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

    @Test fun `быстрый голос возвращает звук сразу, модель его подтверждает`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.CLEAN, d.voice(0)) // музыки нет: нечего возвращать
        assertEquals(Verdict.MUSIC, d.update(0.9f, 0f, 0f, false, 100))
        assertEquals(Verdict.MIXED, d.voice(2000))
        assertEquals(Verdict.MIXED, d.updateShort(0.07f, 0f, 2200))
        assertEquals(Verdict.MIXED, d.update(0.9f, 0f, 0f, false, 3000)) // пауза между словами
        assertEquals(Verdict.MIXED, d.voice(3000)) // голос ещё слышен
        assertEquals(Verdict.MIXED, d.update(0.9f, 0f, 0f, false, 3800))
        assertEquals(Verdict.MUSIC, d.update(0.9f, 0f, 0f, false, 4000))
    }

    @Test fun `неподтверждённый быстрый голос отменяется и ждёт всё дольше`() {
        val d = Decider(0.4f)
        var t = 0L
        fun music(ms: Int): Verdict { var v = d.verdict; repeat(ms / 200) { t += 200; v = d.update(0.9f, 0f, 0f, false, t) }; return v }
        music(2000)
        assertEquals(Verdict.MIXED, d.voice(t))
        assertEquals(Verdict.MUSIC, music(1000))
        assertEquals(Verdict.MUSIC, d.voice(t)) // первую секунду больше не верим
        music(2000)
        assertEquals(Verdict.MIXED, d.voice(t))
        music(2000)
        assertEquals(Verdict.MUSIC, d.voice(t)) // теперь ждём 2 с
        music(2000)
        assertEquals(Verdict.MIXED, d.voice(t))
    }

    @Test fun `слышный всё время голос получает отсрочку, но не бесконечную`() {
        fun muteAt(speech: Float, every: Int): Long {
            val d = Decider(0.4f)
            d.update(0.9f, 0f, 0f, false, 0)
            for (k in 125..1000) { // кадры по 16 мс, каждые 192 мс проверка моделью
                val t = k * 16L
                if (k % every == 0) d.voice(t)
                if (k % 12 == 0 && d.update(0.9f, speech, 0f, false, t) == Verdict.MUSIC && k > 130) return t - 2000
            }
            return -1
        }
        assertTrue(muteAt(0.03f, 1) in 2700..3500) // две отсрочки
        assertTrue(muteAt(0f, 1) in 900..1200) // модель речи совсем не слышит
        assertTrue(muteAt(0.03f, 5) in 900..1200) // голос лишь мелькает
        assertTrue(muteAt(0f, 125) in 400..600) // мелькнул один раз и пропал
    }

    @Test fun `начало речи видно по короткому окну, но хвост речи до музыки не в счёт`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.CLEAN, d.updateShort(0.9f, 0f, 0)) // музыки нет: решать нечего
        d.update(0.9f, 0f, 0f, false, 1000)
        assertEquals(Verdict.MUSIC, d.updateShort(0.9f, 0f, 1300))
        assertEquals(Verdict.MUSIC, d.updateShort(0.08f, 0f, 2000))
        assertEquals(Verdict.MUSIC, d.updateShort(0.3f, 0.4f, 2100)) // пение
        assertEquals(Verdict.MIXED, d.updateShort(0.3f, 0f, 2200))
        assertEquals(Verdict.MIXED, d.updateShort(0f, 0f, 2300))
        assertEquals(Verdict.MUSIC, d.update(0.9f, 0f, 0f, false, 3200))
    }

    @Test fun `выделение голоса совпадает с исходной моделью`() {
        // Вход и выход 40 кадров, посчитанные движком ONNX Runtime по исходному файлу модели.
        val b = java.nio.ByteBuffer.wrap(javaClass.getResource("/gtcrn.s16")!!.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val sep = Separator(Separator.floats(File("src/main/assets/gtcrn.bin").readBytes()))
        val src = FloatArray(Separator.HOP)
        val dst = FloatArray(Separator.HOP)
        repeat(2) { // второй раз: сброс возвращает модель в исходное состояние
            b.rewind(); sep.reset()
            var peak = 0
            repeat(40) {
                for (i in src.indices) src[i] = b.short / 32768f
                sep.process(src, dst)
                for (v in dst) { val e = b.short.toInt(); peak = maxOf(peak, abs(e)); assertEquals(e / 32768f, v, 4e-5f) }
            }
            assertTrue("в записи есть голос: $peak", peak > 1000)
        }
    }

    @Test fun `мощность голоса по спектру равна мощности по отсчётам`() {
        val sep = Separator(Separator.floats(File("src/main/assets/gtcrn.bin").readBytes()))
        val src = FloatArray(Separator.HOP)
        repeat(4) { k -> for (i in src.indices) src[i] = 0.2f * sin(2 * PI * 440 * (k * 256 + i) / 16000).toFloat(); sep.measure(src) }
        assertEquals(0.02, sep.inPower, 0.0005)
        for (v in listOf(-9f, -2f, -0.3f, 0f, 0.01f, 1f, 5f)) assertEquals(kotlin.math.tanh(v), Gtcrn.tanh(v), 2e-6f)
    }

    @Test fun `под пение быстрый голос не срабатывает`() {
        val d = Decider(0.4f)
        d.update(0.9f, 0.01f, 0.05f, false, 0)
        assertEquals(Verdict.MUSIC, d.voice(3900))
        assertEquals("♪", d.doubts(3900))
        assertEquals(Verdict.MIXED, d.voice(4100))
        assertEquals("", d.doubts(4100))
        val e = Decider(0.4f)
        e.update(0.9f, 0.3f, 0.05f, false, 0) // стык речи и музыки, а не пение
        assertEquals(Verdict.MIXED, e.voice(500))
    }

    @Test fun `доля голоса считается по последним 128 мс`() {
        val g = VoiceGate()
        repeat(20) { assertTrue(!g.push(0.01, 0.0005)) } // музыка: модель её убирает
        val n = (1..20).first { g.push(0.02, 0.018) }
        assertTrue("сработал через $n кадров", n in 1..4)
        g.reset()
        repeat(20) { assertTrue(!g.push(1e-9, 1e-9)) } // почти тишина
        g.reset()
        repeat(20) { assertTrue(!g.push(0.1, 0.001, quiet = true)) } // убавленная нами музыка
        assertTrue((1..20).any { g.push(0.1, 0.012, quiet = true) })
    }

    @Test fun `кольцевой буфер отдаёт отсчёты по номеру`() {
        val r = FloatRing(10)
        val out = FloatArray(4)
        r.write(FloatArray(7) { it.toFloat() }, 7)
        assertTrue(r.read(2, out))
        assertArrayEquals(floatArrayOf(2f, 3f, 4f, 5f), out, 0f)
        assertTrue(!r.read(4, out)) // ещё не пришли
        r.write(FloatArray(7) { 7f + it }, 7)
        assertTrue(!r.read(3, out)) // уже затёрты
        assertTrue(r.read(8, out))
        assertArrayEquals(floatArrayOf(8f, 9f, 10f, 11f), out, 0f)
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
