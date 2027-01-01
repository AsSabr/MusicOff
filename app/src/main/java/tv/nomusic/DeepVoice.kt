package tv.nomusic

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** Модель, которая по спектру звука считает спектр голоса: [Fft320.BINS] пар «re, im», кадр за кадром. */
interface SpectrumNet : AutoCloseable {
    val input: FloatBuffer
    val output: FloatBuffer
    fun run()
    fun reset()
    override fun close() {}
}

/**
 * DPDFNet: сильная модель. Музыку убирает почти до тишины и слышит голос под ней, но считать её в 2-3 раза дольше.
 * Большие матрицы сжаты до 8 бит (tools/quantize-dpdfnet.js): под видео ТВ не успевал читать 9 МБ каждые 10 мс.
 */
class DpdfNet(context: Context) : SpectrumNet {
    private val from = ByteBuffer.allocateDirect(Fft320.BINS * 8).order(ByteOrder.nativeOrder())
    private val to = ByteBuffer.allocateDirect(Fft320.BINS * 8).order(ByteOrder.nativeOrder())
    override val input: FloatBuffer = from.asFloatBuffer()
    override val output: FloatBuffer = to.asFloatBuffer()
    private val interpreter: Interpreter

    init {
        val bytes = context.assets.open("dpdfnet.q8").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        model.rewind()
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(1))
        interpreter.allocateTensors()
        reset()
    }

    override fun run() {
        from.rewind(); to.rewind()
        interpreter.run(from, to)
    }

    override fun reset() = interpreter.resetVariableTensors()
    override fun close() = interpreter.close()
}

/** Отделяет голос моделью [net]: принимает и отдаёт по 16 мс, а внутри считает кадры по 10 мс. */
class DeepVoice(private val net: SpectrumNet) : AutoCloseable {
    private val fft = Fft320()
    private val win = FloatArray(N) { val s = sin(0.5 * PI * (it + 0.5) / HOP); sin(0.5 * PI * s * s).toFloat() }
    private val frame = FloatArray(N)
    private val work = FloatArray(N)
    private val tail = FloatArray(HOP)
    private val wait = FloatArray(HOP + Separator.HOP)
    private val ready = FloatArray(LEAD + Separator.HOP + HOP)
    private var have = 0
    private var done = LEAD

    fun process(src: FloatArray, dst: FloatArray) {
        System.arraycopy(src, 0, wait, have, src.size)
        have += src.size
        var p = 0
        while (have - p >= HOP) { frame(p); p += HOP }
        have -= p
        System.arraycopy(wait, p, wait, 0, have)
        System.arraycopy(ready, 0, dst, 0, dst.size)
        done -= dst.size
        System.arraycopy(ready, dst.size, ready, 0, done)
    }

    private fun frame(from: Int) {
        System.arraycopy(frame, HOP, frame, 0, HOP)
        System.arraycopy(wait, from, frame, HOP, HOP)
        for (i in 0 until N) work[i] = frame[i] * win[i]
        fft.real(work)
        net.input.rewind(); net.output.rewind()
        for (k in 0 until Fft320.BINS) { net.input.put(fft.re[k] / N); net.input.put(fft.im[k] / N) }
        net.run()
        for (k in 0 until Fft320.BINS) { fft.re[k] = net.output.get(); fft.im[k] = net.output.get() }
        fft.inverse(work)
        for (i in 0 until HOP) {
            ready[done + i] = tail[i] + work[i] * win[i]
            tail[i] = work[HOP + i] * win[HOP + i]
        }
        done += HOP
    }

    /** Звука нет: ничего не считаем, но порядок отсчётов сохраняем. */
    fun skip(dst: FloatArray) {
        frame.fill(0f); tail.fill(0f); ready.fill(0f)
        have = 0; done = LEAD
        dst.fill(0f)
    }

    fun reset() { skip(work); net.reset() }
    override fun close() = net.close()

    companion object {
        private const val N = Fft320.N
        private const val HOP = N / 2
        /** Столько готового звука нужно держать, чтобы из кадров по 160 отсчётов всегда набиралось 256. */
        private const val LEAD = 128
        /** Модель отдаёт голос на столько отсчётов позже, чем получила. */
        private const val NET_DELAY = 4 * HOP
        /** Полное отставание голоса от звука в отсчётах 16 кГц. */
        const val DELAY = LEAD + HOP + NET_DELAY
    }
}

/**
 * Голос двумя моделями. Сильная ([deep]) убирает музыку, но в шуме без музыки иногда теряет слова; там её дополняет
 * простая ([simple]), которая слов не теряет, зато пропускает нотки музыки. Без сильной модели работает одна простая.
 * Вдвоём модели считают одновременно: под фильм одного ядра на обе не хватает. [onThread] настраивает второй поток.
 */
class TwoVoices(
    private val simple: Separator,
    private val deep: DeepVoice?,
    private val onThread: () -> Unit = {},
    /** Получает голос простой модели, как только он готов: пока считает сильная, есть время на другую работу. */
    private val beside: ((FloatArray) -> Unit)? = null,
) : AutoCloseable {
    /** Отставание голоса в отсчётах 16 кГц. Без сильной модели ради [beside] ждём ещё один кадр. */
    val delay = if (deep != null) DeepVoice.DELAY else if (beside != null) Separator.HOP * 2 else Separator.HOP
    /** Громкость звука и голоса в одном и том же месте записи. */
    var soundPower = 0.0
        private set
    var voicePower = 0.0
        private set
    /** Сильная модель уверенно слышит голос: инструменты она за голос почти не принимает. */
    var sure = false
        private set
    /** Сильная модель не успевает, пока обходимся без неё. Отставание остаётся прежним, поэтому вернуть её можно в любой момент. */
    var deepOff = deep == null

    private val raw = FloatArray(HOP)
    private val soundLine = FloatArray(DeepVoice.DELAY + HOP)
    private val simpleLine = FloatArray(DeepVoice.DELAY - Separator.HOP + HOP)
    private var lastSound = 0.0
    private var lastVoice = 0.0
    private var deepPower = 0.0
    private var nearSound = 0.0
    private var simplePower = 0.0
    private var trust = 0f
    private var weight = 0f

    private val go = Semaphore(0)
    private val ready = Semaphore(0)
    @Volatile private var open = true
    private var source = raw
    private val second = if (deep == null) null else thread(name = "cut-simple") {
        onThread()
        while (true) {
            go.acquireUninterruptibly()
            if (!open) break
            simple.process(source, raw)
            beside?.invoke(raw)
            ready.release()
        }
    }

    /** [help]: насколько можно добавлять простую модель, 0..1. [sound] = false, если звука давно нет. */
    fun process(src: FloatArray, dst: FloatArray, help: Float, sound: Boolean = true) {
        if (deep == null) {
            if (beside == null) simple.process(src, dst) else {
                raw.copyInto(dst)
                soundPower = simple.inPower
                voicePower = simple.voicePower
                simple.process(src, raw)
                beside.invoke(raw)
                return
            }
            soundPower = simple.inPower
            voicePower = simple.voicePower
            return
        }
        source = src
        go.release()
        push(soundLine, src)
        if (sound && !deepOff) deep.process(src, dst) else deep.skip(dst)
        ready.acquireUninterruptibly()
        push(simpleLine, raw)

        deepPower += (power(dst) - deepPower) * 0.3
        simplePower += (power(simpleLine) - simplePower) * 0.3
        val want = if (deepOff) 1f else help
        trust += (want - trust) * if (want > trust) 0.3f else 0.1f
        // Где сильная модель сама слышит голос, простая не нужна.
        val next = trust * (1 - sqrt(deepPower / (simplePower + 1e-12))).coerceIn(0.0, 1.0).toFloat()
        for (i in 0 until HOP) dst[i] += simpleLine[i] * (weight + (next - weight) * i / HOP)
        weight = next

        val s = power(soundLine)
        val v = power(dst)
        soundPower = (s + lastSound) / 2
        voicePower = (v + lastVoice) / 2
        lastSound = s
        lastVoice = v
        nearSound += (s - nearSound) * 0.3
        sure = !deepOff && deepPower > nearSound * SURE
    }

    /** Сколько миллисекунд обычно занимает один шаг в 16 мс. Вызывать до начала работы. */
    fun usualMs(): Double {
        val x = FloatArray(HOP)
        val y = FloatArray(HOP)
        val times = LongArray(TRIES)
        val noise = java.util.Random(1)
        for (k in times.indices) {
            for (i in x.indices) x[i] = (noise.nextFloat() - 0.5f) * 0.1f
            val t = System.nanoTime()
            process(x, y, 0f)
            times[k] = System.nanoTime() - t
        }
        reset()
        // Первая половина уходит на разогрев.
        return times.copyOfRange(TRIES / 2, TRIES).sorted()[TRIES / 4] / 1e6
    }

    private fun reset() {
        simple.reset(); deep?.reset()
        soundLine.fill(0f); simpleLine.fill(0f)
        lastSound = 0.0; lastVoice = 0.0; deepPower = 0.0; nearSound = 0.0; sure = false; simplePower = 0.0
        trust = 0f; weight = 0f
    }

    override fun close() {
        open = false
        go.release()
        second?.join()
        deep?.close()
    }

    /** Сдвигает линию задержки: самые старые отсчёты оказываются в начале. */
    private fun push(line: FloatArray, src: FloatArray) {
        System.arraycopy(line, HOP, line, 0, line.size - HOP)
        System.arraycopy(src, 0, line, line.size - HOP, HOP)
    }

    private fun power(x: FloatArray): Double {
        var s = 0f
        for (i in 0 until HOP) s += x[i] * x[i]
        return s.toDouble() / HOP
    }

    private companion object {
        const val HOP = Separator.HOP
        const val TRIES = 100
        const val SURE = 0.06 // голос не тише звука больше чем на 12 дБ
    }
}
