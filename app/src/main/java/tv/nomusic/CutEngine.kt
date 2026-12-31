package tv.nomusic

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresApi
import kotlin.math.log10

/**
 * Режим вырезания: захватывает звук приложений, глушит оригинал и проигрывает обработанную копию.
 * Приложения, запретившие захват, дают тишину; тогда [engaged] = false и работает обычное заглушение.
 */
@RequiresApi(29)
class CutEngine(
    context: Context,
    private val projection: MediaProjection,
    private val ring: FloatRing,
    private val verdict: () -> Verdict,
    private val onEngaged: (Boolean) -> Unit,
) {
    private val separator = Separator(context)
    private val sessions = SessionMuter()
    private val am = context.getSystemService(AudioManager::class.java)
    private val lock = Object()
    @Volatile private var running = false
    @Volatile private var hasSound = false
    @Volatile var engaged = false
        private set
    @Volatile var levelDb = VisualizerSource.SILENCE_DB
        private set
    private var threads = emptyList<Thread>()

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = wake()
    }

    fun start() {
        running = true
        am.registerAudioPlaybackCallback(playback, Handler(Looper.getMainLooper()))
        threads = listOf(Thread({ audioLoop() }, "cut-audio"), Thread({ sessionLoop() }, "cut-sessions"))
        threads.forEach { it.start() }
    }

    fun stop() {
        running = false
        am.unregisterAudioPlaybackCallback(playback)
        wake()
        threads.forEach { it.join(2000) }
        sessions.release()
        separator.close()
    }

    private fun wake() = synchronized(lock) { lock.notifyAll() }

    /** Следит за сессиями: оригинал глушим только тогда, когда его копия действительно захватывается. */
    private fun sessionLoop() {
        while (running) {
            if (hasSound) {
                setEngaged(sessions.sync(Sessions.playing()) > 0)
            } else if (engaged) {
                setEngaged(false)
                sessions.release()
            }
            synchronized(lock) { if (running) lock.wait(if (hasSound) 700 else 200) }
        }
    }

    private fun setEngaged(v: Boolean) {
        if (engaged == v) return
        engaged = v
        Log.i("NoMusic", "cut engaged=$v")
        onEngaged(v)
    }

    @SuppressLint("MissingPermission")
    private fun audioLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid())
            .build()
        var rec: AudioRecord? = null
        var track: AudioTrack? = null
        try {
            rec = AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO))
                .setBufferSizeInBytes(HOP * 2 * 4 * 8).build()
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build()
                )
                .setAudioFormat(format(AudioFormat.CHANNEL_OUT_STEREO))
                .setBufferSizeInBytes(maxOf(min, HOP * 2 * 4 * 3))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
            rec.startRecording()
            pump(rec, track)
        } catch (e: RuntimeException) {
            Log.w("NoMusic", "cut: $e")
        } finally {
            hasSound = false
            runCatching { rec?.stop() }
            rec?.release()
            track?.release()
        }
    }

    private fun pump(rec: AudioRecord, track: AudioTrack) {
        val stereo = FloatArray(HOP * 2)
        val mono = FloatArray(HOP)
        val low = FloatArray(Separator.HOP)
        val voice = FloatArray(Separator.HOP)
        val wet = FloatArray(HOP)
        val out = FloatArray(HOP * 2)
        val down = Fir3()
        val up = Fir3()
        // Исходный звук задерживаем ровно на столько же, сколько идёт обработка.
        val delay = HOP + down.delay + up.delay
        val dry = FloatArray((delay + HOP) * 2)
        var dryGain = 1f
        var wetGain = 0f
        var silentHops = SILENT_HOPS
        var playing = false
        var levelAge = 0

        while (running) {
            var got = 0
            while (got < stereo.size) {
                val n = rec.read(stereo, got, stereo.size - got, AudioRecord.READ_BLOCKING)
                check(n > 0) { "read=$n" }
                got += n
            }
            var energy = 0.0
            for (i in 0 until HOP) {
                mono[i] = (stereo[2 * i] + stereo[2 * i + 1]) * 0.5f
                energy += mono[i] * mono[i]
            }
            silentHops = if (energy > 0.0) 0 else silentHops + 1
            val sound = silentHops < SILENT_HOPS
            if (sound != hasSound) { hasSound = sound; wake() }
            // Держим самый громкий уровень около секунды, чтобы паузы в речи не считались тишиной.
            val now = if (energy > 0) (10 * log10(energy / HOP)).toFloat() else VisualizerSource.SILENCE_DB
            if (now >= levelDb || ++levelAge > LEVEL_HOPS) { levelDb = now; levelAge = 0 }

            down.down(mono, low)
            ring.write(low, low.size)
            separator.process(low, voice)
            up.up(voice, wet)
            System.arraycopy(dry, HOP * 2, dry, 0, delay * 2)
            System.arraycopy(stereo, 0, dry, delay * 2, HOP * 2)

            if (!engaged) {
                if (playing) { track.pause(); track.flush(); playing = false }
                continue
            }
            if (!playing) { track.play(); playing = true }
            val v = verdict()
            val dryTo = if (v == Verdict.CLEAN) 1f else 0f
            val wetTo = if (v == Verdict.MIXED) 1f else 0f
            for (i in 0 until HOP) {
                dryGain += (dryTo - dryGain) * SMOOTH
                wetGain += (wetTo - wetGain) * SMOOTH
                val w = wet[i] * wetGain
                out[2 * i] = (dry[2 * i] * dryGain + w).coerceIn(-1f, 1f)
                out[2 * i + 1] = (dry[2 * i + 1] * dryGain + w).coerceIn(-1f, 1f)
            }
            track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING)
        }
    }

    private fun format(mask: Int) = AudioFormat.Builder().setSampleRate(RATE)
        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(mask).build()

    private companion object {
        const val RATE = 48000
        const val HOP = 768 // 16 мс, ровно один кадр GTCRN
        const val SILENT_HOPS = 95 // около 1,5 с
        const val LEVEL_HOPS = 62 // около 1 с
        const val SMOOTH = 0.002f // переход примерно за 20 мс
    }
}
