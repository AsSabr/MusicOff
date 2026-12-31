package tv.nomusic

import android.media.audiofx.Visualizer
import android.os.Process
import android.util.Log

/**
 * Решает, когда просить Visualizer нормализовать звук: на малой громкости его 8 бит не хватает,
 * и вместо тихой музыки он отдаёт одни нули.
 */
class AutoScale {
    var normalized = false
        private set
    private var peak = VisualizerSource.SILENCE_DB
    private var sinceMs = -1L

    fun peak(db: Float) { peak = maxOf(peak, db) }

    /** [quiet]: громкость убавили мы сами, ждать замера нельзя. Возвращает true, если режим сменился. */
    fun update(quiet: Boolean, nowMs: Long): Boolean {
        val was = normalized
        if (sinceMs < 0) sinceMs = nowMs
        if (quiet) {
            normalized = true
        } else if (nowMs - sinceMs <= WINDOW_MS) {
            return false
        } else if (peak > VisualizerSource.SILENCE_DB) {
            normalized = peak < if (normalized) -16f else -22f
        }
        peak = VisualizerSource.SILENCE_DB
        sinceMs = nowMs
        return normalized != was
    }

    companion object { const val WINDOW_MS = 3000L }
}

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
    /** Громкость убавлена нами: сразу переходим на приём тихого звука, иначе он покажется тишиной. */
    @Volatile var quiet = false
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
        check(setEnabled(true) == Visualizer.SUCCESS) { "Visualizer did not start" }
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
        val scale = AutoScale()
        Log.i(TAG, "capture=$size rate=$rate")

        var next = System.nanoTime()
        while (running) {
            val t = System.nanoTime()
            if (scale.update(quiet, t / 1_000_000)) {
                vis.scalingMode = if (scale.normalized) Visualizer.SCALING_MODE_NORMALIZED
                else Visualizer.SCALING_MODE_AS_PLAYED
            }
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
                    scale.peak(measure.mPeak / 100f)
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
