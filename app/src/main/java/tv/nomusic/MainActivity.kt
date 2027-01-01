package tv.nomusic

import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import tv.nomusic.GuardState.Phase

class MainActivity : GuardActivity() {
    override val screen = GuardState.Screen.MAIN
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var note: TextView
    private lateinit var musicBar: ProgressBar
    private lateinit var speechBar: ProgressBar
    private lateinit var toggle: Row
    private lateinit var language: Row
    private lateinit var mode: Row
    private lateinit var sensitivity: Row
    private lateinit var mixed: Row
    private lateinit var apps: Row
    private lateinit var fastVoice: Row
    private lateinit var icon: Row
    private lateinit var badge: Row
    private lateinit var debug: Row
    private lateinit var autostart: Row
    private lateinit var overlayAccess: Row
    private lateinit var usageAccess: Row
    private val observer: (GuardState.Snapshot) -> Unit = { render(it) }
    private var opened = false
    private var wasOff: Boolean? = null
    /** Доступ дали или отняли, пока экран открыт (настройки ТВ бывают панелью сбоку). */
    private val accessWatch = AppOpsManager.OnOpChangedListener { _, _ -> runOnUiThread { refresh(); render(GuardState.current) } }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        opened = state != null
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val pad = Ui.dp(this, if (wide) 40 else 20)
        val root = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(pad, Ui.dp(this@MainActivity, 28), pad, Ui.dp(this@MainActivity, 20))
        }
        root.addView(statusPanel(), if (wide) LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginEnd = pad }
        else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = pad })
        root.addView(ScrollView(this).apply { addView(rows()); isVerticalScrollBarEnabled = false },
            if (wide) LinearLayout.LayoutParams(0, MATCH_PARENT, 1.25f) else LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
        // Если приложение уже включено или сейчас включится само, первая кнопка значит «Выключить», и привычное
        // нажатие ОК выключило бы его. После смены языка экран создаётся заново: остаёмся на той же строке.
        val on = GuardState.current.phase != Phase.OFF || Autostart.needed(this, prefs)
        (if (state == null && !on) toggle else language).requestFocus()
    }

    private fun statusPanel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0)
                addView(Ui.text(context, getString(R.string.app_name), 27f, bold = true))
                addView(Ui.text(context, getString(R.string.version, appVersion(context)), 13f, Ui.DIM))
            })
        })
        status = Ui.text(context, "", 21f, bold = true).also { addView(it, top(18)) }
        detail = Ui.text(context, "", 14f, Ui.DIM).also { addView(it, top(4)) }
        addView(Ui.text(context, getString(R.string.music), 14f, Ui.DIM), top(18))
        musicBar = bar().also { addView(it, top(2)) }
        addView(Ui.text(context, getString(R.string.speech), 14f, Ui.DIM), top(8))
        speechBar = bar().also { addView(it, top(2)) }
        note = Ui.text(context, "", 14f, Ui.WARN).also { addView(it, top(16)) }
    }

    private fun top(dp: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, dp) }
    private fun bar() = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }

    private fun rows() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        fun row(title: Int, click: () -> Unit) = Row(context, getString(title), click).also { addView(it) }
        toggle = row(R.string.turn_on) { if (GuardState.current.phase == Phase.OFF) startGuard() else GuardService.stop(context) }
        language = row(R.string.language) { chooseLanguage() }
        mode = row(R.string.mode) {
            prefs.mode = if (prefs.mode == Mode.MUTE) Mode.CUT else Mode.MUTE
            changed()
            if (prefs.mode == Mode.CUT && GuardState.current.phase != Phase.OFF) startGuard()
        }
        sensitivity = row(R.string.sensitivity) { prefs.sensitivity = (prefs.sensitivity + 1) % 3; changed() }
        mixed = row(R.string.mixed) { prefs.mixedAction = Action.entries[(prefs.mixedAction.ordinal + 1) % 3]; changed() }
        fastVoice = row(R.string.fast_voice) { prefs.fastVoice = !prefs.fastVoice; changed() }
        apps = row(R.string.apps) { startActivity(Intent(context, AppsActivity::class.java)) }
        icon = row(R.string.icon) { onScreenRow(prefs.icon) { prefs.icon = it } }
        badge = row(R.string.badge) { onScreenRow(prefs.overlay) { prefs.overlay = it } }
        debug = row(R.string.debug) { onScreenRow(prefs.debug) { prefs.debug = it } }
        autostart = row(R.string.autostart) { onScreenRow(prefs.autoStart) { prefs.autoStart = it } }
        overlayAccess = row(R.string.access_overlay) { askOverlay() }
        usageAccess = row(R.string.access_usage) { openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS, "GET_USAGE_STATS") }
    }

    /** Без доступа переключать нечего: строка включена, но не действует. Тогда сразу ведём туда, где дают доступ. */
    private fun onScreenRow(on: Boolean, set: (Boolean) -> Unit) {
        if (on && !Autostart.allowed(this)) return askOverlay()
        set(!on)
        changed()
    }

    private fun askOverlay() = openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "SYSTEM_ALERT_WINDOW")

    private fun chooseLanguage() {
        AlertDialog.Builder(this)
            .setTitle(R.string.language)
            .setSingleChoiceItems(Lang.names.toTypedArray(), Lang.codes.indexOf(prefs.lang)) { dialog, i ->
                dialog.dismiss()
                if (prefs.lang != Lang.codes[i]) {
                    prefs.lang = Lang.codes[i]
                    if (GuardState.current.phase != Phase.OFF) GuardService.reload(this)
                    recreate()
                }
            }
            .show()
    }

    private fun changed() {
        refresh()
        if (GuardState.current.phase != Phase.OFF) GuardService.reload(this)
    }

    private fun refresh() {
        BootInput.set(this, prefs.autoStart)
        mode.value = getString(if (prefs.mode == Mode.MUTE) R.string.mode_mute else R.string.mode_cut)
        sensitivity.value = resources.getStringArray(R.array.sensitivity)[prefs.sensitivity]
        mixed.value = resources.getStringArray(R.array.mixed)[prefs.mixedAction.ordinal]
        val n = prefs.excluded.size
        apps.value = if (n == 0) getString(R.string.apps_all) else getString(R.string.apps_excluded, n)
        language.value = Lang.names[Lang.codes.indexOf(prefs.lang)]
        fastVoice.value = getString(if (prefs.fastVoice) R.string.fast_voice_on else R.string.fast_voice_off)
        icon.value = onScreen(prefs.icon)
        badge.value = onScreen(prefs.overlay)
        debug.value = onScreen(prefs.debug)
        autostart.value = when {
            prefs.autoStart && !Autostart.allowed(this) -> getString(R.string.autostart_blocked)
            prefs.autoStart && !prefs.enabled -> getString(R.string.autostart_off)
            prefs.autoStart && Autostart.blocked(this) -> getString(R.string.autostart_forbidden)
            else -> onOff(prefs.autoStart)
        }
        overlayAccess.value = access(Settings.canDrawOverlays(this), R.string.access_overlay_why)
        usageAccess.value = access(Apps.hasUsageAccess(this), R.string.access_usage_why)
    }

    private fun onScreen(v: Boolean) = if (v && !Autostart.allowed(this)) getString(R.string.autostart_blocked) else onOff(v)
    private fun needOverlay() = !Autostart.allowed(this) && (prefs.icon || prefs.overlay || prefs.debug || prefs.autoStart)
    private fun onOff(v: Boolean) = getString(if (v) R.string.on else R.string.off)
    private fun access(ok: Boolean, why: Int) = if (ok) getString(R.string.granted) else getString(why)

    private fun render(s: GuardState.Snapshot) {
        val off = s.phase == Phase.OFF
        if (off != wasOff) { wasOff = off; refresh() } // строка автозапуска зависит от того, включено ли приложение
        toggle.title = getString(if (off) R.string.turn_on else R.string.turn_off)
        status.setText(Diagnostics.phaseText(s.phase))
        detail.text = listOfNotNull(
            s.app?.let { getString(R.string.now_app, it) },
            if (s.inferMs > 0) getString(R.string.infer, s.inferMs) else null
        ).joinToString("  ·  ")
        musicBar.progress = (s.music * 100).toInt()
        speechBar.progress = (s.speech * 100).toInt()
        val warning = s.note ?: if (needOverlay()) getString(R.string.note_no_overlay) else null
        note.text = warning ?: if (s.phase == Phase.OFF) getString(R.string.privacy) else ""
        note.setTextColor(if (warning != null) Ui.WARN else Ui.DIM)
    }

    private fun openSettings(action: String, op: String) {
        val pkg = Uri.parse("package:$packageName")
        for (i in listOf(Intent(action, pkg), Intent(action), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))) {
            try { startActivity(i); return } catch (_: ActivityNotFoundException) { } catch (_: SecurityException) { }
        }
        Toast.makeText(this, "adb shell appops set $packageName $op allow", Toast.LENGTH_LONG).show()
    }

    override fun onStart() {
        super.onStart()
        val ops = getSystemService(AppOpsManager::class.java)
        for (op in listOf(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, AppOpsManager.OPSTR_GET_USAGE_STATS)) ops.startWatchingMode(op, packageName, accessWatch)
    }

    override fun onStop() {
        getSystemService(AppOpsManager::class.java).stopWatchingMode(accessWatch)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        GuardState.observe(observer)
        // Телевизор мог не дать нам запуститься самим: тогда хватит открыть приложение.
        if (!opened) { opened = true; if (Autostart.needed(this, prefs)) startGuard() }
    }
    override fun onPause() { GuardState.remove(observer); super.onPause() }

    override fun onGuardDenied() = Toast.makeText(
        this, if (Build.VERSION.SDK_INT >= 30) R.string.denied_settings else R.string.denied, Toast.LENGTH_LONG
    ).show()
}
