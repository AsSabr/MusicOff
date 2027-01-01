package tv.nomusic

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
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
 * Пока есть музыка, всё время играет только отделённый голос. Решать, говорят ли сейчас, не нужно, поэтому речь
 * не запаздывает и не обрывается. Без музыки звук идёт целиком.
 * Приложения, запретившие захват, дают тишину; тогда [engaged] = false и работает обычное заглушение.
 */
@RequiresApi(29)
class CutEngine(
    private val context: Context,
    private val projection: MediaProjection,
    private val ring: FloatRing,
    /** Слышна ли музыка: тогда играет один голос, иначе звук целиком. */
    private val music: () -> Boolean,
    /** Говорят ли сейчас или только что. */
    private val speech: () -> Boolean,
    /** Насколько можно дополнять сильную модель простой: 0..1. */
    private val help: () -> Float,
    /** Насколько громко оставлять музыку: 0..1. */
    private val musicGain: () -> Float,
    /** Слышны ли под музыкой другие звуки: null, если нет, иначе насколько они увереннее неё, 0..1. */
    private val others: () -> Float?,
    /** Пропускать ли короткие удары и под одну музыку. */
    private val hits: () -> Boolean,
    /** Надо ли убирать музыку в том, что сейчас играет. */
    private val wanted: (List<PlayerSession>) -> Boolean,
    private val onEngaged: (Boolean) -> Unit,
) {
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
    }

    private fun wake() = synchronized(lock) { lock.notifyAll() }

    /** Следит за сессиями: оригинал глушим только тогда, когда его копия действительно захватывается. */
    private fun sessionLoop() {
        while (running) {
            val now = if (hasSound) Sessions.playing() else null
            if (now != null && wanted(now)) {
                setEngaged(sessions.sync(now) > 0)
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
        var voices: TwoVoices? = null
        try {
            val (v, sounds) = openVoices()
            voices = v
            rec = AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO))
                .setBufferSizeInBytes(HOP * 2 * 4 * 16).build()
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build()
                )
                .setAudioFormat(format(AudioFormat.CHANNEL_OUT_STEREO))
                .setBufferSizeInBytes(maxOf(min, HOP * 2 * 4 * MAX_BUFFER_HOPS))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
            rec.startRecording()
            pump(rec, track, v, sounds)
        } catch (e: RuntimeException) {
            Log.w("NoMusic", "cut: $e")
        } finally {
            hasSound = false
            runCatching { rec?.stop() }
            rec?.release()
            track?.release()
            voices?.close()
        }
    }

    /** Берёт обе модели, если устройство успевает их считать, иначе одну простую: с ней и отставание меньше. */
    private fun openVoices(): Pair<TwoVoices, OtherSounds> {
        if (!tooSlow) {
            val sounds = OtherSounds(DeepVoice.DELAY * 3 + FILTERS)
            val both = try { TwoVoices(Separator(context), DeepVoice(DpdfNet(context)), { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }, sounds::run) } catch (e: RuntimeException) { Log.w("NoMusic", "deep voice: $e"); null }
            if (both != null) {
                sounds.open = true // меряем самый тяжёлый случай
                sounds.hits = true
                val ms = both.usualMs()
                sounds.open = false
                Log.i("NoMusic", "deep voice: %.1f ms of 16".format(ms))
                if (ms <= START_WORK_MS) return both to sounds
                both.close()
                tooSlow = true
            }
        }
        val sounds = OtherSounds(OtherSounds.MIN_DELAY)
        return TwoVoices(Separator(context), null, beside = sounds::run) to sounds
    }

    private fun pump(rec: AudioRecord, track: AudioTrack, voices: TwoVoices, sounds: OtherSounds) {
        val stereo = FloatArray(HOP * 2)
        val mono = FloatArray(HOP)
        val low = FloatArray(Separator.HOP)
        val voice = FloatArray(Separator.HOP)
        val wet = FloatArray(HOP)
        val out = FloatArray(HOP * 2)
        val down = Fir3()
        val up = Fir3()
        // Исходный звук задерживаем ровно на столько же, сколько идёт обработка.
        val delay = voices.delay * 3 + down.delay + up.delay
        val dry = FloatArray((delay + HOP) * 2)
        var dryGain = 1f
        var wetGain = 0f
        var otherGain = 0f
        var silentHops = SILENT_HOPS
        var playing = false
        var levelAge = 0
        // Буфер вывода держим коротким: весь он добавляется к отставанию звука от картинки. Растёт при частых заиканиях.
        var buffer = track.setBufferSizeInFrames(START_BUFFER_HOPS * HOP)
        var underruns = 0
        val stutters = Stutters()
        var dropped = 0
        var hops = 0
        val load = Workload()
        val twoModels = !voices.deepOff
        var workMax = 0f
        val backlog = Backlog(2 * HOP)
        val leveler = Leveler(VOICE_GAIN)
        val recorded = Position()
        val played = Position()

        while (running) {
            var got = 0
            while (got < stereo.size) {
                val n = rec.read(stereo, got, stereo.size - got, AudioRecord.READ_BLOCKING)
                check(n > 0) { "read=$n" }
                got += n
            }
            val from = System.nanoTime()
            recorded.frames += HOP
            if (++hops % CHECK_HOPS == 0) {
                // После заминки захваченный звук копится и навсегда остаётся отставанием: лишнее выбрасываем.
                val waiting = recorded.ahead { rec.getTimestamp(it, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS }
                val extra = backlog.extra(waiting) / HOP * HOP
                if (extra > 0) {
                    val n = rec.read(FloatArray(extra * 2), 0, extra * 2, AudioRecord.READ_NON_BLOCKING)
                    if (n > 0) { recorded.frames += n / 2; dropped += n / 2 }
                }
                val stuttered = if (playing) track.underrunCount - underruns else 0
                underruns += stuttered
                if (stutters.grow(stuttered, CHECK_HOPS) && buffer < MAX_GROWN_HOPS * HOP) buffer = track.setBufferSizeInFrames(buffer + HOP)
                if (playing && hops % REPORT_HOPS == 0) {
                    val out = -played.ahead { track.getTimestamp(it) }
                    if (Log.isLoggable("NoMusicDet", Log.DEBUG)) Log.i("NoMusic", "cut delay: capture=${waiting / 48} out=${out / 48} buffer=${buffer / 48} underruns=$underruns dropped=${dropped / 48} work=%.1f/%.1f%s".format(load.usual, workMax, if (voices.deepOff) " simple" else ""))
                    workMax = 0f
                }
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
            val other = others()
            sounds.open = other != null
            sounds.sure = other ?: 0f
            sounds.hits = hits()
            sounds.push(stereo)
            voices.process(low, voice, help(), sound)
            val voiceGain = leveler.gain(voices.soundPower, voices.voicePower, speech() || voices.sure)
            up.up(voice, wet)
            System.arraycopy(dry, HOP * 2, dry, 0, delay * 2)
            System.arraycopy(stereo, 0, dry, delay * 2, HOP * 2)

            val spent = (System.nanoTime() - from) / 1e6f
            workMax = maxOf(workMax, spent)
            val off = !load.enough(spent)
            if (twoModels && off != voices.deepOff) {
                Log.w("NoMusic", "deep voice off=$off: ${load.usual} ms")
                voices.deepOff = off
            }

            if (!engaged) {
                // После паузы начинаем снова с короткого запаса.
                if (playing) { track.pause(); track.flush(); playing = false; played.frames = 0; buffer = track.setBufferSizeInFrames(START_BUFFER_HOPS * HOP) }
                continue
            }
            if (!playing) { track.play(); playing = true }
            val m = music()
            val dryTo = if (m) musicGain() else 1f
            val wetTo = if (m) voiceGain else 0f
            val otherTo = if (m && (other != null || sounds.hits)) OTHER_GAIN else 0f
            val rest = sounds.out
            val mixRest = sounds.active
            for (i in 0 until HOP) {
                dryGain += (dryTo - dryGain) * if (dryTo > dryGain) SMOOTH else SMOOTH_DOWN
                wetGain += (wetTo - wetGain) * if (wetTo > wetGain) SMOOTH_VOICE else if (m) SMOOTH else SMOOTH_DOWN
                otherGain += (otherTo - otherGain) * if (otherTo > otherGain) SMOOTH else SMOOTH_DOWN
                val w = wet[i] * wetGain
                // Сколько звука уже играет целиком, столько из других звуков не добавляем.
                val r = if (mixRest) otherGain * (1 - dryGain) else 0f
                out[2 * i] = (dry[2 * i] * dryGain + softLimit(w + rest[2 * i] * r)).coerceIn(-1f, 1f)
                out[2 * i + 1] = (dry[2 * i + 1] * dryGain + softLimit(w + rest[2 * i + 1] * r)).coerceIn(-1f, 1f)
            }
            val n = track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING)
            if (n > 0) played.frames += n / 2
        }
    }

    /** Сколько отсчётов прошло через запись или проигрывание и насколько устройство ушло вперёд. */
    private class Position {
        var frames = 0L
        private val ts = AudioTimestamp()

        inline fun ahead(read: (AudioTimestamp) -> Boolean): Int {
            if (!read(ts)) return 0
            return (ts.framePosition + (System.nanoTime() - ts.nanoTime) * RATE / 1_000_000_000 - frames).toInt()
        }
    }

    private fun format(mask: Int) = AudioFormat.Builder().setSampleRate(RATE)
        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(mask).build()

    private companion object {
        /** Устройство не успевает считать сильную модель. Помним до перезапуска приложения. */
        @Volatile var tooSlow = false
        const val RATE = 48000
        /** С сильной моделью начинаем, только если один шаг в 16 мс занимает не дольше. */
        const val START_WORK_MS = 11.0
        const val HOP = 768 // 16 мс, ровно один кадр GTCRN
        const val SILENT_HOPS = 95 // около 1,5 с
        const val LEVEL_HOPS = 62 // около 1 с
        const val START_BUFFER_HOPS = 3
        const val MAX_GROWN_HOPS = 5
        const val MAX_BUFFER_HOPS = 8
        const val CHECK_HOPS = 16 // около четверти секунды
        const val REPORT_HOPS = 320 // около 5 с
        /** Тихий голос из-под громкой музыки усиливаем не больше чем во столько раз. */
        const val VOICE_GAIN = 3.5f
        /** Отделяя другие звуки от музыки, теряем несколько децибел: возвращаем часть. */
        const val OTHER_GAIN = 1.3f
        /** Задержка двух фильтров, 48 -> 16 -> 48 кГц. */
        const val FILTERS = 48
        const val SMOOTH = 0.002f // переход примерно за 20 мс
        const val SMOOTH_VOICE = 0.006f // голос открываем ещё быстрее, чтобы не терять начало слова
        const val SMOOTH_DOWN = 0.0002f // убавляем не рывком, а примерно за 0,3 с
    }
}
