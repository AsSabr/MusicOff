package tv.nomusic

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import tv.nomusic.GuardState.Phase

/** Фоновая служба: слушает звук ТВ, ищет музыку и глушит или вырезает её. */
class GuardService : Service() {
    private lateinit var prefs: Prefs
    private lateinit var overlay: Overlay
    private lateinit var audio: AudioManager
    private val decider = Decider()
    private val visRing = FloatRing(32000)
    private var source: VisualizerSource? = null
    private var classifier: Classifier? = null
    private var detector: Detector? = null
    private var muter: Muter? = null
    private var projection: MediaProjection? = null
    private var cut: CutEngine? = null
    private var worker: HandlerThread? = null
    @Volatile private var spotter: VoiceSpotter? = null
    private lateinit var diagnostics: Diagnostics
    /** Контекст на выбранном языке: из него берём все надписи. */
    @Volatile private lateinit var ui: Context
    private var lang = ""
    @Volatile private var verdict = Verdict.CLEAN
    @Volatile private var scores: Scores? = null
    @Volatile private var voiceScore = 0f
    @Volatile private var inferMs = 0
    @Volatile private var silent = true
    @Volatile private var shown = Phase.OFF
    @Volatile private var foreground: String? = null
    @Volatile private var excluded = emptySet<String>()
    @Volatile private var cutNote: String? = null
    private var lastHeardMs = 0L
    /** Задержка звукового тракта ТВ, для окна отладки. */
    @Volatile private var outputMs = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        overlay = Overlay(this)
        audio = getSystemService(AudioManager::class.java)
        diagnostics = Diagnostics(appVersion(this))
        lang = prefs.lang
        ui = Lang.wrap(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { prefs.enabled = false; Autostart.watch(this, false); stopSelf(); return START_NOT_STICKY }
            ACTION_RELOAD -> { if (detector == null) stopSelf() else applyPrefs(); return START_STICKY }
        }
        val consent = intent?.projectionData()
        try {
            goForeground(consent != null)
        } catch (e: RuntimeException) {
            // После перезапуска системой Android не даёт службе доступ к звуку без видимого экрана.
            Log.w("NoMusic", "startForeground: $e")
            Autostart.launch(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!prefs.enabled) Autostart.noteBoot(this) // было выключено, значит и запускаться само не должно было
        prefs.enabled = true
        if (detector == null) startEngine()
        setupCut(consent)
        applyPrefs()
        return START_STICKY
    }

    private fun startEngine() {
        lastHeardMs = SystemClock.elapsedRealtime()
        muter = openMuter()
        overlay.greet()
        val src = VisualizerSource(visRing) { outputMs }.also { it.start(); source = it }
        val cls = Classifier(this).also { classifier = it }
        detector = Detector(cls, decider, Detector.Input(visRing) { src.levelDb }, { spotter }, ::onResult).also { it.start() }
        spotter = VoiceSpotter(this, { detector?.input }, ::voiceUseful, { decider.verdict }, { src.quiet }, ::onVoice).also { it.start() }
        val t = HandlerThread("guard").also { it.start(); worker = it }
        val apps = ForegroundApp(this)
        val h = Handler(t.looper)
        h.post(object : Runnable {
            override fun run() {
                foreground = runCatching { apps.poll() }.getOrNull()
                watchSignal()
                outputMs = VisualizerLag.ofOutput(this@GuardService)
                h.postDelayed(this, 1500)
            }
        })
    }

    private fun setupCut(consent: Intent?) {
        cutNote = null
        if (prefs.mode != Mode.CUT) return closeCut()
        if (Build.VERSION.SDK_INT < 29) { cutNote = ui.getString(R.string.note_cut_old); return }
        if (!Sessions.allowed(this)) { cutNote = ui.getString(R.string.note_cut_dump); return }
        if (consent == null) { if (cut == null) cutNote = ui.getString(R.string.note_cut_consent); return }
        closeCut()
        try {
            val mp = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, consent)!!
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (projection === mp) { closeCut(); cutNote = ui.getString(R.string.note_cut_consent) }
                }
            }, Handler(mainLooper))
            projection = mp
            val ring = FloatRing(32000)
            cut = CutEngine(this, mp, ring, { if (isExcluded()) Verdict.CLEAN else verdict }) { engaged ->
                // Пока играет наша копия, решение принимаем по захваченному оригиналу.
                val c = cut
                val s = source
                if (engaged && c != null) detector?.input = Detector.Input(ring) { c.levelDb }
                else if (s != null) detector?.input = Detector.Input(visRing) { s.levelDb }
            }.also { it.start() }
        } catch (e: RuntimeException) {
            Log.w("NoMusic", "projection: $e")
            cutNote = ui.getString(R.string.note_cut_consent)
        }
    }

    private fun closeCut() {
        val c = cut
        cut = null
        if (c != null) {
            c.stop()
            source?.let { s -> detector?.input = Detector.Input(visRing) { s.levelDb } }
        }
        val p = projection
        projection = null
        p?.stop()
    }

    private fun applyPrefs() {
        Autostart.watch(this, prefs.autoStart)
        BootInput.set(this, prefs.autoStart)
        decider.onThreshold = prefs.threshold
        excluded = prefs.excluded
        if (prefs.mode != Mode.CUT && cut != null) closeCut()
        if (prefs.mode != Mode.CUT) cutNote = null
        (muter as? EffectMuter)?.prepareVoiceBand = prefs.mixedAction == Action.VOICE_FILTER
        fastVoice = prefs.fastVoice
        if (lang != prefs.lang) {
            lang = prefs.lang
            ui = Lang.wrap(this)
            goForeground(false)
            if (cutNote != null) setupCut(null)
        }
        overlay.configure(ui, Overlay.Look(prefs.icon, prefs.overlay, prefs.debug))
    }

    @Volatile private var fastVoice = true

    /** Быстрый признак голоса нужен, только когда музыка есть и речь под неё надо пропускать. */
    private fun voiceUseful() = fastVoice && !isExcluded() &&
        (prefs.mixedAction != Action.MUTE || cut?.engaged == true)

    private fun onVoice(strong: Boolean) {
        if (decider.voice(SystemClock.elapsedRealtime(), strong) != verdict) act(fast = true)
    }

    private fun isExcluded() = foreground?.let { it in excluded } ?: false

    private fun onResult(scores: Scores, voice: Float, inferMs: Int, silent: Boolean) {
        this.scores = scores
        voiceScore = voice
        this.inferMs = inferMs
        this.silent = silent
        act(fast = false)
    }

    /** Приводит звук в соответствие с последним решением. Вызывается из потоков распознавания и быстрого голоса. */
    @Synchronized
    private fun act(fast: Boolean) {
        val v = decider.verdict
        verdict = v
        val cutting = cut?.engaged == true
        val skip = isExcluded()
        val action = when {
            skip || cutting || v == Verdict.CLEAN -> Action.PASS
            v == Verdict.MUSIC -> Action.MUTE
            else -> prefs.mixedAction
        }
        try { muter?.apply(action) } catch (e: RuntimeException) { reopenMuter(e) }

        val phase = when {
            skip -> Phase.EXCLUDED
            cutting && v != Verdict.CLEAN -> if (v == Verdict.MIXED) Phase.CUTTING else Phase.MUTED
            action == Action.MUTE -> Phase.MUTED
            action == Action.VOICE_FILTER -> Phase.FILTERED
            v == Verdict.MIXED -> Phase.SPEECH
            silent -> Phase.IDLE
            else -> Phase.LISTENING
        }
        val s = scores
        if (phase != shown) {
            shown = phase
            Log.i("NoMusic", "phase=$phase music=${s?.music} speech=${s?.speech} fast=$fast${voiceFacts(v)} switch=${muter?.switchMs}")
            diagnostics.event(ui.getString(Diagnostics.phaseText(phase)) + (if (fast) " ⚡" else "") + voiceFacts(v))
        }
        publish(phase, s?.music ?: 0f, maxOf(s?.speech ?: 0f, voiceScore), inferMs)
    }

    /** Когда звук вернулся поверх музыки: насколько был слышен голос и что мешало ему поверить. */
    private fun voiceFacts(v: Verdict): String {
        val sp = spotter
        if (v != Verdict.MIXED || !fastVoice || sp == null || sp.tooSlow) return ""
        return " ${sp.recentDb}/${(voiceScore * 100).toInt()}${decider.doubts(SystemClock.elapsedRealtime())}"
    }

    @Volatile private var publishedMs = 0L

    /** Решения бывают до 20 раз в секунду, экрану столько не нужно. */
    private fun publish(phase: Phase, music: Float, speech: Float, inferMs: Int) {
        val now = SystemClock.elapsedRealtime()
        if (phase == GuardState.current.phase && now - publishedMs < PUBLISH_MS) return
        publishedMs = now
        val s = GuardState.Snapshot(phase, music, speech, foreground?.let { Apps.label(this, it) }, inferMs, signalNote ?: cutNote)
        GuardState.publish(s)
        overlay.show(phase, if (overlay.debug) diagnostics.text(ui, facts(s)) else null)
    }

    private fun facts(s: GuardState.Snapshot): Diagnostics.Facts {
        val sp = spotter
        return Diagnostics.Facts(
            s, scores, detector?.input?.levelDb?.invoke() ?: VisualizerSource.SILENCE_DB,
            when {
                cut?.engaged == true -> R.string.dbg_by_cut
                muter is VolumeMuter -> R.string.dbg_by_volume
                else -> R.string.dbg_by_effect
            },
            muter?.switchMs ?: 0,
            when {
                !fastVoice || sp == null -> ui.getString(R.string.off)
                sp.tooSlow -> ui.getString(R.string.dbg_fast_slow)
                else -> ui.getString(R.string.dbg_fast_load, sp.load)
            },
            outputMs, source?.lagMs ?: -1
        )
    }

    private fun reopenMuter(e: RuntimeException) {
        Log.w("NoMusic", "muter: $e")
        runCatching { muter?.release() }
        muter = openMuter()
    }

    /** Файл force_volume в папке приложения включает запасной способ: нужен только для проверки. */
    private fun openMuter(): Muter {
        val forced = java.io.File(filesDir, "force_volume").exists()
        return (if (forced) null else EffectMuter.open())?.also { it.prepareVoiceBand = prefs.mixedAction == Action.VOICE_FILTER }
            ?: VolumeMuter(this, prefs) { source?.quiet = it }
    }

    @Volatile private var signalNote: String? = null

    /** Звук играет, а мы его не слышим: скорее всего, он уходит на ресивер в Dolby/DTS. */
    private fun watchSignal() {
        val s = source ?: return
        val now = SystemClock.elapsedRealtime()
        if (s.levelDb > -90f || !audio.isMusicActive || cut?.engaged == true) lastHeardMs = now
        signalNote = when {
            s.error != null -> ui.getString(R.string.note_visualizer, s.error)
            now - lastHeardMs > 6000 -> ui.getString(R.string.note_no_signal)
            else -> null
        }
        val c = GuardState.current
        // Без звука решений нет, но значок и окно отладки должны быть на месте.
        if (c.phase == Phase.OFF || (c.phase == Phase.IDLE && silent)) publish(Phase.IDLE, 0f, 0f, inferMs)
        else if (c.note != (signalNote ?: cutNote)) publish(c.phase, c.music, c.speech, c.inferMs)
    }

    private fun goForeground(withProjection: Boolean) {
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_note_off)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(ui.getString(R.string.notification_text))
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, ui.getString(R.string.turn_off),
                PendingIntent.getService(this, 1, Intent(this, GuardService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        var type = 0
        if (Build.VERSION.SDK_INT >= 30) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (Build.VERSION.SDK_INT >= 29 && (withProjection || cut != null)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (type != 0) startForeground(1, n, type) else startForeground(1, n)
    }

    override fun onDestroy() {
        spotter?.stop()
        detector?.stop()
        detector = null
        closeCut()
        source?.stop()
        worker?.quitSafely()
        runCatching { muter?.release() }
        classifier?.close()
        overlay.hide()
        GuardState.publish(GuardState.Snapshot())
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun Intent.projectionData(): Intent? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(EXTRA_PROJECTION, Intent::class.java)
        else getParcelableExtra(EXTRA_PROJECTION)

    companion object {
        private const val CHANNEL = "guard"
        private const val PUBLISH_MS = 100L
        private const val ACTION_STOP = "stop"
        private const val ACTION_RELOAD = "reload"
        private const val EXTRA_PROJECTION = "projection"

        fun start(context: Context, projection: Intent? = null) {
            context.startForegroundService(Intent(context, GuardService::class.java).putExtra(EXTRA_PROJECTION, projection))
        }

        fun stop(context: Context) = send(context, ACTION_STOP)
        fun reload(context: Context) = send(context, ACTION_RELOAD)

        private fun send(context: Context, action: String) {
            context.startService(Intent(context, GuardService::class.java).setAction(action))
        }
    }
}
