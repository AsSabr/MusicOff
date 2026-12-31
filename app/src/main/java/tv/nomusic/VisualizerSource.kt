package tv.nomusic

import android.media.audiofx.Visualizer
import android.os.Process
import android.util.Log

/**
 * Слушает общий звук устройства через Visualizer на сессии 0. В цепочке эффектов Visualizer стоит
 * раньше DynamicsProcessing, поэтому слышит исходный звук, даже когда мы его заглушили.
 */
class VisualizerSource(private val ring: FloatRing) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Самый громкий уровень (RMS, дБ) за последнюю секунду, чтобы паузы в речи не считались тишиной. */
    @Volatile var levelDb = SILENCE_DB
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var gaps = 0
        private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "vis-source").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(1000)
        thread = null
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        while (running) {
            var vis: Visualizer? = null
            try {
                vis = open()
                error = null
                read(vis)
            } catch (e: RuntimeException) { // нет разрешения, эффект занят или перезапущен звуковой сервер
                Log.w(TAG, "Visualizer: $e")
                error = e.message ?: e.javaClass.simpleName
                levelDb = SILENCE_DB
            } finally {
                runCatching { vis?.release() }
            }
            if (running) Thread.sleep(1000)
        }
    }

    private fun open() = Visualizer(0).apply {
        enabled = false
        captureSize = Visualizer.getCaptureSizeRange()[1]
        scalingMode = Visualizer.SCALING_MODE_AS_PLAYED
        measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
        check(setEnabled(true) == Visualizer.SUCCESS) { "Visualizer не включился" }
    }

    private fun read(vis: Visualizer) {
        val size = vis.captureSize
        val rate = vis.samplingRate / 1000.0
        val periodNs = (size * 0.4 / rate * 1e9).toLong()
        val resampler = Resampler(rate, 16000.0)
        var prev = ByteArray(size)
        var cur = ByteArray(size)
        val fresh = FloatArray(size)
        val measure = Visualizer.MeasurementPeakRms()
        var prevT = 0L
        var nextMeasure = 0L
        val recent = FloatArray(10) { SILENCE_DB }
        var recentPos = 0
        var peakWindow = SILENCE_DB
        var peakSince = System.nanoTime()
        var normalized = false
        Log.i(TAG, "capture=$size rate=$rate")

        var next = System.nanoTime()
        while (running) {
            val t = System.nanoTime()
            val status = vis.getWaveForm(cur)
            check(status == Visualizer.SUCCESS) { "getWaveForm: $status" }
            val shift = if (prevT == 0L) size
            else Stitcher.shift(prev, cur, ((t - prevT) * rate / 1e9).toInt())
            if (shift == Stitcher.NO_MATCH) gaps++
            val n = if (shift == Stitcher.NO_MATCH) size else shift
            if (n > 0) {
                for (i in 0 until n) fresh[i] = ((cur[size - n + i].toInt() and 0xff) - 128) / 128f
                resampler.process(fresh, n, ring::write)
                val tmp = prev; prev = cur; cur = tmp
                prevT = t
            }

            if (t >= nextMeasure) {
                nextMeasure = t + 100_000_000L
                if (vis.getMeasurementPeakRms(measure) == Visualizer.SUCCESS) {
                    recent[recentPos] = measure.mRms / 100f
                    recentPos = (recentPos + 1) % recent.size
                    levelDb = recent.max()
                    peakWindow = maxOf(peakWindow, measure.mPeak / 100f)
                }
                if (t - peakSince > 3_000_000_000L) {
                    // На малой громкости 8 бит не хватает: включаем нормализацию самого Visualizer.
                    val want = if (normalized) peakWindow < -16f else peakWindow < -22f
                    if (want != normalized && peakWindow > SILENCE_DB) {
                        normalized = want
                        vis.scalingMode = if (want) Visualizer.SCALING_MODE_NORMALIZED
                        else Visualizer.SCALING_MODE_AS_PLAYED
                    }
                    peakWindow = SILENCE_DB
                    peakSince = t
                }
            }
            next = maxOf(next + periodNs, System.nanoTime() - periodNs)
            val sleep = next - System.nanoTime()
            if (sleep > 0) Thread.sleep(sleep / 1_000_000, (sleep % 1_000_000).toInt())
        }
    }

    companion object {
        private const val TAG = "NoMusic"
        const val SILENCE_DB = -96f
    }
}
