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
import kotlin.math.sqrt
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

    @Test fun `пока голос не подтверждён, звук возвращён на пробу`() {
        val f = Film()
        f.play(2000)
        assertTrue(!f.d.onTrial)
        f.d.voice(f.t)
        assertTrue(f.d.onTrial)
        f.play(50, voice = 0.6f)
        assertTrue(!f.d.onTrial)
        assertEquals(Verdict.MIXED, f.d.verdict)
    }

    @Test fun `звук возвращается сразу почти весь, а убавляется плавно`() {
        val f = Fade()
        f.to(0f, 0)
        assertEquals(0.5f, f.at(200), 0.01f)
        assertEquals(0f, f.at(400), 0f)
        assertTrue(f.done(400))
        f.to(1f, 1000)
        assertEquals(0.7f, f.at(1000), 0.01f) // начало слова уже слышно
        assertEquals(1f, f.at(1120), 0f)
    }

    @Test fun `короткая ошибка слышна как притихание, а не обрыв`() {
        val f = Fade()
        f.to(0f, 0)
        f.to(1f, 150) // через 0,15 с нашёлся голос
        assertTrue(f.at(150) > 0.6f)
        assertEquals(1f, f.at(270), 0f)
    }

    @Test fun `усиленный голос не искажается и не выходит за единицу`() {
        for (x in listOf(-0.6f, -0.1f, 0f, 0.3f, 0.6f)) assertEquals(x, softLimit(x), 0f)
        assertEquals(0.7f, softLimit(0.7f), 0.01f)
        assertEquals(-softLimit(2.5f), softLimit(-2.5f), 0f)
        assertTrue(softLimit(2.5f) in 0.95f..1f)
    }

    @Test fun `голос из-под музыки усиливается, обычная речь нет, а след музыки прижат`() {
        val l = Leveler(3.5f)
        var g = 0f
        repeat(200) { g = l.gain(0.01, 0.0099, true) }
        assertEquals(1f, g, 0.02f)
        repeat(300) { g = l.gain(0.04, 0.01, true) }
        assertEquals(2f, g, 0.02f)
        repeat(200) { g = l.gain(0.04, 0.0001, true) } // голос замолчал, осталось -26 дБ музыки
        assertEquals(2f * 0.178f, g, 0.02f)
        g = l.gain(0.04, 0.0008, true) // первый же кадр слабого начала слова (-17 дБ) не прижат
        assertEquals(2f, g, 0.1f)
    }

    @Test fun `без речи рядом отделённый звук не усиливается`() {
        val l = Leveler(3.5f)
        var g = 0f
        repeat(300) { g = l.gain(0.04, 0.01, false) } // инструмент, похожий на голос
        assertEquals(1f, g, 0.02f)
        repeat(30) { g = l.gain(0.04, 0.01, true) } // заговорили: за полсекунды громкость полная
        assertEquals(2f, g, 0.1f)
        repeat(200) { g = l.gain(0.04, 0.01, false) }
        assertEquals(1f, g, 0.02f)
    }

    @Test fun `после тишины звук считается музыкой, пока не узнали`() {
        val h = CutHold()
        assertTrue(!h.music(Verdict.CLEAN, 0f, false, 100))
        assertTrue(h.music(Verdict.CLEAN, 0f, true, 5000))
        assertTrue(h.music(Verdict.CLEAN, 0f, false, 5900))
        assertTrue(!h.music(Verdict.CLEAN, 0f, false, 6100))
        assertTrue(h.music(Verdict.MUSIC, 0.9f, false, 7000))
        assertTrue(h.music(Verdict.CLEAN, 0f, true, 7100)) // тишина не сокращает обычное удержание
        assertTrue(h.music(Verdict.CLEAN, 0f, false, 8400))
    }

    @Test fun `речь помнится две секунды`() {
        val h = CutHold()
        assertTrue(!h.speech(0.04f, 0))
        assertTrue(h.speech(0.3f, 1000))
        assertTrue(h.speech(0f, 3000))
        assertTrue(!h.speech(0f, 3001))
    }

    @Test fun `простая модель помогает только рядом с речью и когда музыки давно нет`() {
        val h = CutHold()
        h.speech(0f, 0); assertEquals(0f, h.help(0f, 0), 0f) // никто не говорит
        h.speech(0.3f, 1000); assertEquals(1f, h.help(0.05f, 1000), 0f)
        assertEquals(0.5f, h.help(0.275f, 1100), 1e-4f) // музыка под вопросом
        assertEquals(0f, h.help(0.4f, 1200), 0f)
        assertEquals(1f, h.help(0f, 1400), 0f) // одна громкая оценка ничего не меняет
        // Полсекунды «музыки» закрывают помощь примерно на секунду, долгая музыка на пять.
        h.music(Verdict.MUSIC, 0.9f, false, 2000); h.speech(0.3f, 2000); assertEquals(0f, h.help(0f, 2000), 0f)
        h.music(Verdict.CLEAN, 0f, false, 2500); h.speech(0.3f, 2500); assertEquals(0f, h.help(0f, 2500), 0f)
        h.music(Verdict.CLEAN, 0f, false, 3000); h.speech(0.3f, 3000); assertEquals(1f, h.help(0f, 3000), 0f)
        for (t in 3200L..9000L step 200) h.music(Verdict.MUSIC, 0.9f, false, t)
        for (t in 9200L..13900L step 100) { h.music(Verdict.CLEAN, 0f, false, t); h.speech(0.3f, t); assertEquals(0f, h.help(0f, t), 0f) }
        h.speech(0.3f, 13900); assertEquals(0f, h.help(0f, 13900), 0f)
        h.speech(0.3f, 14000); assertEquals(1f, h.help(0f, 14000), 0f)
        // Звон после долгой, но давно кончившейся музыки снова закрывает только на секунду.
        h.music(Verdict.MUSIC, 0.7f, false, 15000); h.speech(0.3f, 15000); assertEquals(0f, h.help(0f, 15000), 0f)
        h.speech(0.3f, 16000); assertEquals(1f, h.help(0f, 16000), 0f)
        h.speech(0f, 18001); assertEquals(0f, h.help(0f, 18001), 0f) // замолчали
    }

    @Test fun `от одной заминки сильная модель не выключается, а выключенная возвращается`() {
        val w = Workload()
        repeat(2000) { assertTrue(w.enough(11f)) }
        assertTrue(w.enough(3000f)); repeat(30) { assertTrue(w.enough(20f)) }
        repeat(2000) { assertTrue(w.enough(11f)) }
        // Тяжело долго: выключаем не сразу, но за несколько секунд.
        var n = 0; while (w.enough(17f)) n++
        assertTrue("$n", n in 150..900)
        n = 0; while (!w.enough(4f)) n++
        assertEquals(Workload.REST_HOPS - 1, n)
        while (w.enough(17f)) Unit
        n = 0; while (!w.enough(4f)) n++
        assertEquals(Workload.REST_HOPS * 2 - 1, n) // во второй раз ждём вдвое дольше
    }

    /** Вместо модели: отдаёт спектр, умноженный на [gain], на четыре кадра позже, как настоящая. */
    private class FakeNet(private val gain: Float) : SpectrumNet {
        override val input: java.nio.FloatBuffer = java.nio.FloatBuffer.allocate(Fft320.BINS * 2)
        override val output: java.nio.FloatBuffer = java.nio.FloatBuffer.allocate(Fft320.BINS * 2)
        private val line = ArrayDeque(List(4) { FloatArray(Fft320.BINS * 2) })
        override fun run() {
            line.addLast(FloatArray(Fft320.BINS * 2) { input.get(it) * gain })
            val x = line.removeFirst()
            for (i in x.indices) output.put(i, x[i])
        }
        override fun reset() {}
    }

    @Test fun `сильная модель отдаёт звук без искажений и с известной задержкой`() {
        val rnd = Random(5)
        val x = FloatArray(256 * 60) { rnd.nextFloat() - 0.5f }
        val y = FloatArray(x.size)
        val v = DeepVoice(FakeNet(1f))
        val b = FloatArray(256)
        for (i in x.indices step 256) { v.process(x.copyOfRange(i, i + 256), b); b.copyInto(y, i) }
        for (i in DeepVoice.DELAY until x.size) assertEquals(x[i - DeepVoice.DELAY], y[i], 1e-5f)
        v.skip(b); assertTrue(b.all { it == 0f })
        // После тишины порядок отсчётов тот же.
        for (i in x.indices step 256) { v.process(x.copyOfRange(i, i + 256), b); b.copyInto(y, i) }
        for (i in DeepVoice.DELAY + 160 until x.size) assertEquals(x[i - DeepVoice.DELAY], y[i], 1e-5f)
    }

    @Test fun `две модели совпадают по времени и дополняют друг друга`() {
        fun separator() = Separator(Separator.floats(File("src/main/assets/gtcrn.bin").readBytes()))
        val rnd = Random(6)
        val x = FloatArray(256 * 120) { (0.2 * sin(2 * PI * 200 * it / 16000) * (1 + sin(2 * PI * 3 * it / 16000)) + 0.02 * rnd.nextFloat()).toFloat() }
        fun run(deep: Float, help: Float, drop: Boolean = false): Pair<FloatArray, TwoVoices> {
            val v = TwoVoices(separator(), DeepVoice(FakeNet(deep)))
            if (drop) v.deepOff = true
            val y = FloatArray(x.size); val b = FloatArray(256)
            for (i in x.indices step 256) { v.process(x.copyOfRange(i, i + 256), b, help); b.copyInto(y, i) }
            v.close()
            return y to v
        }
        val alone = FloatArray(x.size)
        separator().let { s -> val b = FloatArray(256); for (i in x.indices step 256) { s.process(x.copyOfRange(i, i + 256), b); b.copyInto(alone, i) } }
        val shift = DeepVoice.DELAY - Separator.HOP
        val from = 256 * 60
        // Сильная модель слышит голос: простая не нужна, громкость звука и голоса меряются в одном месте.
        val (full, v) = run(1f, 1f)
        for (i in from until x.size) assertEquals(x[i - DeepVoice.DELAY], full[i], 1e-4f)
        assertEquals(v.soundPower, v.voicePower, v.soundPower * 1e-3)
        assertTrue(v.sure)
        // Сильная молчит: рядом с речью слышна простая, иначе тихо. То же, когда сильную пришлось отключить.
        for ((y, _) in listOf(run(0f, 1f), run(0f, 0f, drop = true))) for (i in from until x.size) assertEquals(alone[i - shift], y[i], 1e-3f)
        assertTrue(run(0f, 0f).first.all { abs(it) < 1e-6f })
        // Без сильной модели всё как раньше.
        val one = TwoVoices(separator(), null); val b = FloatArray(256)
        for (i in 0 until from step 256) { one.process(x.copyOfRange(i, i + 256), b, 1f); for (k in 0 until 256) assertEquals(alone[i + k], b[k], 0f) }
        assertEquals(Separator.HOP, one.delay)
        // С обработкой других звуков голос приходит на кадр позже, а ей достаётся раньше.
        val got = FloatArray(256); val two = TwoVoices(separator(), null, beside = { it.copyInto(got) })
        for (i in 0 until from step 256) { two.process(x.copyOfRange(i, i + 256), b, 1f); for (k in 0 until 256) { assertEquals(alone[i + k], got[k], 0f); if (i >= 256) assertEquals(alone[i - 256 + k], b[k], 0f) } }
        assertEquals(Separator.HOP * 2, two.delay)
    }

    @Test fun `удар под музыку проходит на своём месте, а ровная музыка нет`() {
        val delay = DeepVoice.DELAY * 3 + 48
        val o = OtherSounds(delay)
        val rnd = Random(8)
        val hops = 220
        // Три тянущиеся ноты две секунды, потом поверх них удар в одном левом канале.
        val tone = FloatArray(768 * hops) { (0.05 * (sin(2 * PI * 220 * it / 48000) + sin(2 * PI * 331 * it / 48000) + sin(2 * PI * 1250 * it / 48000))).toFloat() }
        val at = 768 * 150
        val hit = FloatArray(tone.size) { if (it < at) 0f else (0.5f * (rnd.nextFloat() - 0.5f) * kotlin.math.exp(-(it - at) / 2400.0)).toFloat() }
        val y = FloatArray(tone.size * 2)
        val quiet = FloatArray(256)
        for (h in 0 until hops) {
            o.open = h >= 130; o.sure = 0f
            o.push(FloatArray(768 * 2) { val p = h * 768 + it / 2; tone[p] + if (it % 2 == 0) hit[p] else 0f })
            o.run(quiet)
            o.out.copyInto(y, h * 768 * 2)
            if (h < 130) assertTrue(!o.active)
        }
        fun power(from: Int, n: Int, side: Int) = (from until from + n).sumOf { (y[2 * it + side] * y[2 * it + side]).toDouble() } / n
        val music = (0 until 9600).sumOf { (tone[it] * tone[it]).toDouble() } / 9600
        assertTrue(power(768 * 140 + delay, 768 * 8, 0) < music * 1e-4) // одна музыка: тише хотя бы на 40 дБ
        // Удар слышен там же, где в исходном звуке, и похож на него.
        var xy = 0.0; var xx = 0.0; var yy = 0.0
        for (i in at until at + 4800) { val a = hit[i].toDouble(); val b = y[2 * (i + delay)].toDouble(); xy += a * b; xx += a * a; yy += b * b }
        assertTrue(xy / sqrt(xx * yy) > 0.9)
        assertTrue(yy > xx * 0.4)
        assertTrue(power(at + delay, 4800, 1) < xx / 4800 * 0.2) // в правом канале удара не было
        // Ещё через четверть секунды от удара ничего не осталось и музыка не вернулась.
        assertTrue(power(at + delay + 24000, 4800, 0) < music * 1e-3)
        // Голос вычитается и второй раз не звучит.
        val v = OtherSounds(delay); val up = Fir3(); val down = Fir3(); val low = FloatArray(256); val late = FloatArray(256); var left = 0.0; var all = 0.0
        v.open = true; v.sure = 1f
        for (h in 0 until 100) {
            val s = FloatArray(768) { (0.1 * sin(2 * PI * 500 * (h * 768 + it) / 48000) * (1 + sin(2 * PI * 4 * (h * 768 + it) / 48000))).toFloat() }
            v.push(FloatArray(768 * 2) { s[it / 2] })
            low.copyInto(late); down.down(s, low)
            v.run(late)
            if (h > 20) { left += v.out.sumOf { (it * it).toDouble() }; all += 2 * s.sumOf { (it * it).toDouble() } }
        }
        assertTrue(left < all * 1e-3)
    }

    @Test fun `короткие удары проходят и без распознавателя, а ровный ритм и вступившая музыка нет`() {
        // Мощность кадра: обычная 1 в каждой частоте, в ударе больше.
        val usual = DoubleArray(514) { it.toDouble() }
        fun run(h: Hits, power: Double) = h.add(DoubleArray(514) { it * power }, usual)
        val rnd = Random(3)
        val gallop = Hits(); var left = 200; var hits = 0; var got = 0
        for (t in 0 until 4000) {
            val hit = --left <= 0
            if (left <= -3) left = 40 + rnd.nextInt(90)
            val now = run(gallop, if (hit) 3.0 else 0.9 + rnd.nextDouble() / 5)
            if (left == 0) { hits++; if (now) got++ }
        }
        assertTrue("$got из $hits", hits > 30 && got > hits * 0.9)
        assertTrue(gallop.beat < 0.18f)
        // Барабан через равный шаг: первые секунды слышен, потом нет. Очень сильный удар проходит и тогда.
        val drum = Hits(); var early = 0; var late = 0
        for (t in 0 until 4000) { val now = run(drum, if (t % 90 < 3) 3.0 else 0.9 + rnd.nextDouble() / 5); if (now && t < 600) early++; if (now && t > 2000) late++ }
        assertTrue(early > 0); assertEquals(0, late); assertTrue("${drum.beat}", drum.beat > 0.3f)
        assertTrue(run(drum, 9.0))
        // Вступила музыка и не стихает: не дольше 0,2 с. Одна нота громче обычного: не удар.
        val loud = Hits(); repeat(300) { run(loud, 1.0) }
        assertEquals(40, (0 until 300).count { run(loud, 5.0) })
        val note = Hits(); repeat(300) { run(note, 1.0) }
        assertTrue((0 until 50).none { note.add(DoubleArray(514) { k -> k + if (k > 12) 500.0 else 0.0 }, usual) })
    }

    @Test fun `в списке приложений остаются только те, где смотрят видео`() {
        fun watch(pkg: String, label: String = "", marked: Boolean = false) = Apps.forWatching(pkg, label, marked)
        for (p in listOf("com.amazon.amazonvideo.livingroom", "com.beonetv.tod", "com.google.android.videos", "com.google.android.youtube.tv", "com.internet.tvbrowser",
            "com.mxtech.videoplayer.pro", "com.netflix.ninja", "com.tcl.browser", "com.tcl.tv", "com.tcl.ui_mediaCenter", "com.trt.tabii.android", "mobi.zona",
            "net.gtvbox.videoplayer", "org.smarttube.stable", "org.videolan.vlc", "ru.iptvremote.android.iptv.pro", "ru.tiardev.kinotrend", "top.rootu.lampa",
            "com.google.android.youtube.tvmusic", "com.spotify.tv.android", "tv.twitch.android.app", "ru.ivi.client", "ru.kinopoisk.tv", "org.xbmc.kodi", "com.disney.disneyplus")) assertTrue(p, watch(p))
        for (p in listOf("ch.protonvpn.android", "com.android.tv.settings", "com.android.vending", "com.google.android.play.games", "com.revanced.net.revancedmanager",
            "com.spocky.projengmenu", "com.tcl.dashboard", "com.tcl.exhibit", "com.tcl.gallery", "com.tcl.guard", "com.tcl.messagebox", "com.tcl.ocean.instructions",
            "com.tcl.smartalexa", "com.tcl.suspension", "com.tcl.t_solo", "com.tcl.tv.tclhome_passive", "com.tcl.usercenter", "ru.yourok.torrserve", "com.weather.androidtv")) assertTrue(p, !watch(p))
        assertTrue(!watch("nextapp.fx", "FX", marked = true))
        for ((p, l) in listOf("ru.more.play" to "Okko", "ru.mts.mtstv" to "KION", "ru.rt.video.app.tv" to "Wink", "com.teamsmart.videomanager.tv" to "SmartTube",
            "com.amazon.avod.thirdpartyclient" to "Prime Video", "com.apple.atve.androidtv.appletv" to "Apple TV", "com.turkcell.ott" to "TV+", "net.mbc.shahid" to "Shahid",
            "com.plexapp.android" to "Plex", "tv.pluto.android" to "Pluto TV", "com.vk.vkvideo" to "VK Видео", "ru.rutube.app" to "RUTUBE", "some.unknown.app" to "Онлайн-кинотеатр"))
            assertTrue(p, watch(p, l))
        for ((p, l) in listOf("com.lonelycatgames.Xplore" to "X-plore", "com.ghisler.android.TotalCommander" to "Total Commander"))
            assertTrue(p, !watch(p, l, marked = true)) // открывают видео, но это проводники
        assertTrue(watch("com.unknown.app", "Some app", marked = true))
        assertTrue(!watch("nextapp.fx", "FX File Explorer", marked = true)) // открывает видео, но это проводник
    }

    @Test fun `музыку убираем только в выбранных приложениях`() {
        val apps = listOf(TvApp("a.video", "A", true), TvApp("b.video", "B", true), TvApp("c.vpn", "C", false))
        assertEquals(setOf("a.video"), Apps.first(apps, excluded = setOf("b.video")))
        val on = setOf("a.video", Apps.CAST)
        assertTrue(Apps.wanted(on, "a.video", emptySet()))
        assertTrue(!Apps.wanted(on, "b.video", emptySet()))
        assertTrue(!Apps.wanted(on, "home", setOf("home")))
        assertTrue(Apps.wanted(on, "home", setOf("a.video"))) // фильм играет под панелью или в окошке
        assertTrue(!Apps.wanted(on, null, setOf("b.video"))) // доступа к статистике нет, но видно, чей звук
        assertTrue(Apps.wanted(on, null, emptySet())) // неизвестно ничего: убираем, как раньше
        assertTrue(Apps.wanted(on, Apps.key("com.google.android.apps.mediashell"), emptySet()))
    }

    @Test fun `виды звуков не пересекаются и не содержат музыки`() {
        val labels = File("src/main/assets/yamnet_labels.txt").readLines().filter { it.isNotBlank() }
        val groups = LabelGroups.hints(labels).map { g -> g.first.map { labels[it] } }
        assertEquals(6, groups.size)
        val all = groups.flatten()
        assertEquals(all.size, all.toSet().size)
        val music = LabelGroups.music(labels).map { labels[it] }.toSet()
        assertTrue(all.none { it in music || it == "Speech" || it == "Silence" })
        for ((g, name) in listOf(0 to "Clip-clop", 0 to "Bird", 1 to "Thunder", 1 to "Rain", 2 to "Train", 3 to "Dishes, pots, and pans", 3 to "Hammer", 3 to "Shatter", 3 to "Whack, thwack", 3 to "Clang", 4 to "Walk, footsteps", 4 to "Laughter", 5 to "Church bell")) assertTrue(name, name in groups[g])
    }

    @Test fun `слабые признаки складываются, а сильный звук быстро забывается`() {
        fun of(v: Float) = FloatArray(6).also { it[2] = v }
        val h = Hints()
        // Слабый, но постоянный признак набирает порог примерно за секунду, одна случайная оценка нет.
        assertTrue(h.add(of(2f), of(0f)) < 1); repeat(8) { h.add(null, null) }
        var n = 0; while (h.add(of(1.3f), of(1.3f)) <= 1) n++
        assertTrue(n in 2..5)
        // После ржания вплотную к микрофону всё забывается меньше чем за секунду: проверок четыре-пять в секунду.
        repeat(10) { h.add(of(46f), of(46f)) }
        n = 0; while (h.add(of(0f), of(0f)) > 1) n++
        assertTrue(n in 1..3)
    }

    @Test fun `другие звуки держатся между ударами и не открываются на одной музыке`() {
        val h = OtherHold()
        assertTrue(!h.update(0.9f, 0.05f, 0.8f, 0f, 0)) // одна музыка
        assertTrue(!h.update(0.9f, 0.3f, 0.8f, 0f, 200)) // барабаны
        assertTrue(h.update(0.2f, 0.11f, 0.1f, 0f, 1000)) // слабый признак: секунда
        assertTrue(h.update(0.6f, 0f, 0.3f, 0f, 1900)); assertTrue(!h.update(0.6f, 0f, 0.3f, 0f, 2000))
        assertTrue(h.update(0.05f, 0.5f, 0f, 0f, 3000)); assertEquals(1f, h.sure, 0f) // явный удар: две секунды
        assertTrue(h.update(0.6f, 0f, 0.3f, 0f, 4900)); assertEquals(0f, h.sure, 0f)
        assertTrue(!h.update(0.6f, 0f, 0.3f, 0f, 5000))
        // Вступила громкая музыка: не ждём. Если под неё ещё стучат, пропуск остаётся.
        assertTrue(h.update(0.1f, 0.4f, 0f, 0f, 6000)); assertTrue(h.update(0.7f, 0.15f, 0.6f, 0f, 6100)); assertTrue(!h.update(0.9f, 0.02f, 0.6f, 0f, 6200))
        assertTrue(!h.update(0.2f, 0f, 0f, 0f, 6300))
        // Копыта под громкой музыкой: каждый признак слабый, но вместе они держат пропуск, пока не стихнут.
        assertTrue(!h.update(0.9f, 0.04f, 0.8f, 0.6f, 7000)); assertTrue(h.update(0.9f, 0.04f, 0.8f, 1.6f, 7200)); assertTrue(h.update(0.9f, 0.04f, 0.8f, 1.2f, 9000))
        assertTrue(!h.update(0.9f, 0.01f, 0.8f, 0.4f, 9200))
    }

    @Test fun `вырезание не прыгает, когда музыку слышно через раз`() {
        val h = CutHold()
        assertTrue(!h.music(Verdict.CLEAN, 0.3f, false, 0)) // музыки ещё не было: слабому признаку не верим
        assertTrue(h.music(Verdict.MIXED, 0.6f, false, 5000))
        assertTrue(h.music(Verdict.CLEAN, 0f, false, 6000))
        assertTrue(h.music(Verdict.MUSIC, 0.9f, false, 6400))
        assertTrue(h.music(Verdict.CLEAN, 0.1f, false, 7900))
        assertTrue(!h.music(Verdict.CLEAN, 0.1f, false, 7901))
        assertTrue(h.music(Verdict.CLEAN, 0.2f, false, 15000)) // вернулась, хоть и тихо
        assertTrue(!h.music(Verdict.CLEAN, 0f, false, 17000))
        assertTrue(!h.music(Verdict.CLEAN, 0.3f, false, 30000)) // прошло 15 с: снова нужен уверенный признак
    }

    @Test fun `после долгой музыки вырезание держится дольше`() {
        val h = CutHold()
        for (t in 0L..3200L step 200) assertTrue(h.music(Verdict.MUSIC, 0.9f, false, t) || t == 0L)
        for (t in 3400L..4600L step 200) assertTrue("$t", h.music(Verdict.CLEAN, 0.1f, false, t))
        val long = CutHold()
        for (t in 0L..7000L step 200) long.music(Verdict.MUSIC, 0.9f, false, t)
        for (t in 7200L..10000L step 200) assertTrue("$t", long.music(Verdict.CLEAN, 0.1f, false, t))
        assertTrue(!long.music(Verdict.CLEAN, 0.1f, false, 10200))
    }

    @Test fun `запас вывода растёт только при частых заиканиях`() {
        val s = Stutters()
        fun run(at: Set<Int>, n: Int = 400) = (0 until n).count { s.grow(if (it in at) 1 else 0, 16) }
        assertEquals(0, run(setOf(0, 100, 200, 300))) // раз в 25 с
        assertEquals(1, run(setOf(10, 15, 20)))
        assertEquals(0, run(setOf(0)))
        assertTrue(s.grow(4, 16)) // сразу много
    }

    @Test fun `звук выбрасываем, только когда запас вырос надолго`() {
        val b = Backlog(1536)
        fun window(vararg v: Int) = (0 until Backlog.WINDOW).sumOf { b.extra(v[it % v.size]) }
        assertEquals(0, window(3100, 2100, 1000))
        assertEquals(0, window(3100, 9000, 1100)) // разовый скачок
        assertEquals(0, window(3400, 2500)) // чуть больше обычного
        assertEquals(3000, window(5000, 4000))
        assertEquals(0, window(3100, 1000))
    }

    @Test fun `после неудачной пробы музыка пропадает почти сразу`() {
        val f = Fade()
        f.to(0f, 0)
        f.to(0.7f, 1000)
        f.to(0f, 1300, Fade.TRIAL_FALL_MS)
        assertTrue(f.at(1320) < 0.4f)
        assertEquals(0f, f.at(1345), 0f)
    }

    @Test fun `тихая музыка убавляется до заданного уровня и проба слышна`() {
        val f = Fade()
        f.to(0.15f, 0)
        assertEquals(0.15f, f.at(1000), 0f)
        f.to(0.5f, 1000) // проба
        assertEquals(0.5f, f.at(1120), 0f)
        f.to(0.15f, 1400) // голос не подтвердился
        assertTrue(f.done(1400 + 140))
        assertEquals(0.15f, f.at(1600), 0f)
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
