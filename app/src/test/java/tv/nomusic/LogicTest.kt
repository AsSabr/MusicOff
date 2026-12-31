package tv.nomusic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class LogicTest {
    @Test fun `обход для TCL включается только на TCL`() {
        assertTrue(BootInput.isTcl("TCL", "TCL"))
        assertTrue(BootInput.isTcl("tcl", null))
        assertTrue(BootInput.isTcl("MediaTek", "TCL"))
        assertFalse(BootInput.isTcl("Sony", "BRAVIA"))
        assertFalse(BootInput.isTcl(null, null))
    }

    @Test fun `музыка включается сразу и выключается после паузы`() {
        val d = Decider(0.4f)
        assertEquals(Verdict.CLEAN, d.update(0.1f, 0.9f, 0f, false, 0))
        assertEquals(Verdict.MIXED, d.update(0.7f, 0.1f, 0f, false, 200)) // речь была только что
        assertEquals(Verdict.MUSIC, d.update(0.7f, 0.0f, 0f, false, 400)) // но быстро забывается
        assertEquals(Verdict.MUSIC, d.update(0.7f, 0.2f, 0f, false, 600)) // хвост прежней речи в окне
        assertEquals(Verdict.MIXED, d.update(0.7f, 0.2f, 0f, false, 3000)) // прежний разговор давно окончен, новая фраза
        assertEquals(Verdict.MIXED, d.update(0.7f, 0.0f, 0f, false, 3400)) // после отдельной фразы ждём недолго
        assertEquals(Verdict.MUSIC, d.update(0.7f, 0.0f, 0f, false, 3850))
        assertEquals(Verdict.MUSIC, d.update(0.3f, 0.0f, 0f, false, 4100)) // гистерезис
        assertEquals(Verdict.MUSIC, d.update(0.0f, 0.0f, 0f, false, 4400))
        assertEquals(Verdict.CLEAN, d.update(0.0f, 0.0f, 0f, false, 4600))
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

    /** Музыка: раз в 200 мс полная проверка, между ними раз в 50 мс проверка звука без музыки. */
    private class Film(val d: Decider = Decider(0.4f)) {
        var t = 0L
        fun play(ms: Int, voice: Float = 0f, singing: Float = 0f): Verdict {
            repeat(ms / 50) { t += 50; if (t % 200 == 0L) d.update(0.9f, 0f, 0f, false, t) else d.updateVoice(voice, singing, t) }
            return d.verdict
        }
    }

    @Test fun `речь за громкой музыкой видна по очищенному звуку`() {
        val f = Film()
        assertEquals(Verdict.CLEAN, f.d.updateVoice(0.9f, 0f, 0)) // музыки нет: решать нечего
        assertEquals(Verdict.MUSIC, f.play(2000, voice = 0.04f)) // столько бывает и в чистой музыке
        assertEquals(Verdict.MIXED, f.play(50, voice = 0.6f))
        assertEquals(Verdict.MIXED, f.play(700)) // пауза между словами
        assertEquals(Verdict.MUSIC, f.play(250))
    }

    @Test fun `в разговоре пауза между фразами может быть длиннее`() {
        val f = Film()
        f.play(2000)
        f.play(1200, voice = 0.6f)
        assertEquals(Verdict.MIXED, f.play(1400))
        assertEquals(Verdict.MIXED, f.play(50, voice = 0.6f)) // следующая фраза того же разговора
        assertEquals(Verdict.MIXED, f.play(1400))
        assertEquals(Verdict.MUSIC, f.play(250))
        f.play(3000) // разговор окончен: отдельное слово держит звук недолго
        f.play(50, voice = 0.6f)
        assertEquals(Verdict.MIXED, f.play(700))
        assertEquals(Verdict.MUSIC, f.play(250))
    }

    @Test fun `быстрый голос возвращает звук сразу, модель его подтверждает`() {
        val f = Film()
        assertEquals(Verdict.CLEAN, f.d.voice(0)) // музыки нет: нечего возвращать
        f.play(2000)
        assertEquals(Verdict.MIXED, f.d.voice(f.t))
        f.play(100)
        assertEquals(Verdict.MIXED, f.play(50, voice = 0.08f)) // на испытании хватает и слабого подтверждения
        assertEquals(Verdict.MIXED, f.play(700))
    }

    @Test fun `неподтверждённый быстрый голос отменяется и ждёт всё дольше`() {
        for ((strong, first) in listOf(true to 1000, false to 2000)) {
            val f = Film()
            f.play(2000)
            assertEquals(Verdict.MIXED, f.d.voice(f.t, strong))
            assertEquals(Verdict.MIXED, f.play(200))
            assertEquals(Verdict.MUSIC, f.play(150)) // прорыв музыки не длиннее трети секунды
            val failed = f.t
            f.play((failed + first - f.t).toInt() + 100)
            assertEquals(Verdict.MIXED, f.d.voice(f.t, strong))
            f.play(400)
            f.play(first)
            assertEquals(Verdict.MUSIC, f.d.verdict)
            assertEquals(Verdict.MUSIC, f.d.voice(f.t, strong)) // вторая пауза вдвое длиннее
        }
    }

    @Test fun `ошибка слабого признака не мешает сильному`() {
        val f = Film()
        f.play(2000)
        f.d.voice(f.t, strong = false)
        assertEquals(Verdict.MUSIC, f.play(400))
        assertEquals(Verdict.MUSIC, f.d.voice(f.t, strong = false))
        assertEquals("⏸", f.d.doubts(f.t))
        assertEquals(Verdict.MIXED, f.d.voice(f.t, strong = true))
    }

    @Test fun `ошибка сильного признака закрывает и слабый`() {
        val f = Film()
        f.play(2000)
        f.d.voice(f.t, strong = true)
        assertEquals(Verdict.MUSIC, f.play(400))
        assertEquals(Verdict.MUSIC, f.d.voice(f.t, strong = true)) // чужой паузой не пользуется
        f.play(1200)
        assertEquals(Verdict.MUSIC, f.d.voice(f.t, strong = false))
        assertEquals(Verdict.MIXED, f.d.voice(f.t, strong = true))
    }

    @Test fun `на медленном телевизоре испытание ждёт проверок, но не вечно`() {
        val d = Decider(0.4f)
        d.update(0.9f, 0f, 0f, false, 0)
        d.voice(2000)
        assertEquals(Verdict.MIXED, d.updateVoice(0f, 0f, 2300)) // одной проверки мало
        assertEquals(Verdict.MUSIC, d.updateVoice(0f, 0f, 2600))
        d.voice(5000)
        assertEquals(Verdict.MIXED, d.update(0.9f, 0f, 0f, false, 5800))
        assertEquals(Verdict.MUSIC, d.update(0.9f, 0f, 0f, false, 6000))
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

    @Test fun `опоздание звука растёт, только если есть пропуски`() {
        val lag = Lag()
        assertEquals(40, lag.ms)
        assertTrue(!lag.update(5, -1)) // перемотка
        assertTrue(!lag.update(10, -1))
        assertTrue(lag.update(60, -1))
        assertEquals(70, lag.ms)
        var gaps = 60
        repeat(10) { gaps += 100; lag.update(gaps, -1) }
        assertEquals(Lag.STEPS.last(), lag.ms)
    }

    @Test fun `опоздание звука не больше задержки тракта и возвращается, когда ТВ освободился`() {
        val lag = Lag()
        var gaps = 0
        repeat(10) { gaps += 100; lag.update(gaps, 91) }
        assertEquals(91, lag.ms)
        repeat(20) { lag.update(gaps, 91) }
        assertEquals(40, lag.ms)
        // Если от малого опоздания снова пропуски, следующая попытка будет вдвое позже.
        gaps += 100
        assertTrue(lag.update(gaps, 91))
        repeat(Lag.CALM_CHECKS * 2 - 1) { assertTrue(!lag.update(gaps, 91)) }
        assertTrue(lag.update(gaps, 91))
        assertEquals(40, lag.ms)
        repeat(10) { gaps += 100; lag.update(gaps, 25) } // тракт короче нашего наименьшего
        assertEquals(40, lag.ms)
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

    @Test fun `под пение верим только отчётливой речи`() {
        val d = Decider(0.4f)
        d.update(0.9f, 0.01f, 0.05f, false, 0)
        assertEquals(Verdict.MUSIC, d.voice(3900))
        assertEquals("♪", d.doubts(3900))
        assertEquals(Verdict.MUSIC, d.updateVoice(0.3f, 0.02f, 3900))
        assertEquals(Verdict.MIXED, d.updateVoice(0.6f, 0.02f, 3950))
        val e = Decider(0.4f)
        e.update(0.9f, 0.01f, 0.05f, false, 0)
        assertEquals(Verdict.MIXED, e.voice(4100))
        assertEquals("", e.doubts(4100))
        val g = Decider(0.4f)
        g.update(0.9f, 0.3f, 0.05f, false, 0) // стык речи и музыки, а не пение
        assertEquals(Verdict.MIXED, g.voice(500))
    }

    @Test fun `доля голоса считается по последним 128 мс`() {
        val g = VoiceGate()
        repeat(20) { assertTrue(!g.push(0.01, 0.0005)) } // музыка: модель её убирает
        val n = (1..20).first { g.push(0.02, 0.018) }
        assertTrue("сработал через $n кадров", n in 1..5 && g.strong)
        g.reset()
        repeat(20) { assertTrue(!g.push(1e-9, 1e-9)) } // почти тишина
        g.reset()
        repeat(20) { assertTrue(!g.push(0.1, 0.001, quiet = true)) } // убавленная нами музыка
        assertTrue((1..20).any { g.push(0.1, 0.012, quiet = true) })
    }

    @Test fun `тихий голос за музыкой заметен по скачку`() {
        fun gate(music: Double) = VoiceGate().also { g -> repeat(200) { assertTrue(!g.push(0.01, 0.01 * music, music = true)) } }
        val film = gate(0.0005) // -33 дБ: как в сериале на телевизоре
        val n = (1..20).first { film.push(0.011, 0.001, music = true) } // голос на 10 дБ тише музыки
        assertTrue("сработал через $n кадров", n in 1..5 && film.jump && !film.strong)
        val flute = gate(0.03) // -15 дБ: мелодия сама похожа на голос
        assertTrue((1..20).none { flute.push(0.011, 0.001, music = true) })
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
