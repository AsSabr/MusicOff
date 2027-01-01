package tv.nomusic

import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import tv.nomusic.GuardState.Phase

class MainActivity : GuardActivity() {
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var dot: View
    private lateinit var note: TextView
    private lateinit var aboutTitle: TextView
    private lateinit var aboutText: TextView
    private lateinit var toggle: Row
    private lateinit var language: Row
    private lateinit var mode: Row
    private lateinit var level: Row
    private lateinit var sensitivity: Row
    private lateinit var mixed: Row
    private lateinit var others: Row
    private lateinit var apps: Row
    private lateinit var fastVoice: Row
    private lateinit var icon: Row
    private lateinit var badge: Row
    private lateinit var autostart: Row
    private lateinit var overlayAccess: Row
    private lateinit var usageAccess: Row
    private val observer: (GuardState.Snapshot) -> Unit = { render(it) }
    /** Строка, о которой рассказывает карточка слева. */
    private var selected: Row? = null
    private var opened = false
    private var wasOff: Boolean? = null
    /** Доступ дали или отняли, пока экран открыт (настройки ТВ бывают панелью сбоку). */
    private val accessWatch = AppOpsManager.OnOpChangedListener { _, _ -> runOnUiThread { refresh(); render(GuardState.current) } }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        Apps.settle(this, prefs)
        opened = state != null
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val pad = Ui.dp(this, if (wide) 40 else 20)
        val root = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(pad, Ui.dp(this@MainActivity, 28), pad, 0)
        }
        root.addView(statusPanel(), if (wide) LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginEnd = Ui.dp(this@MainActivity, 32) }
        else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = Ui.dp(this@MainActivity, 12) })
        root.addView(Menu(this).apply { addView(rows()) },
            if (wide) LinearLayout.LayoutParams(0, MATCH_PARENT, 1.2f) else LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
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
            addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(Ui.dp(context, 52), Ui.dp(context, 52)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0)
                addView(Ui.text(context, getString(R.string.app_name), 27f, bold = true))
                addView(Ui.text(context, getString(R.string.version, "\u2066${appVersion(context)}\u2069"), 13f, Ui.DIM))
            })
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            dot = Ui.dot(context).also { addView(it, LinearLayout.LayoutParams(Ui.dp(context, 11), Ui.dp(context, 11)).apply { marginEnd = Ui.dp(context, 10) }) }
            status = Ui.text(context, "", 19f, bold = true).also { addView(it) }
        }, top(18))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.card(context, Ui.CARD)
            val p = Ui.dp(context, 18)
            setPadding(p, Ui.dp(context, 15), p, Ui.dp(context, 17))
            // Высота меняется вместе с текстом, но на телефоне список под карточкой не должен прыгать на каждой строке.
            minimumHeight = Ui.dp(context, 138)
            aboutTitle = Ui.text(context, "", 18f, bold = true).also { addView(it) }
            aboutText = Ui.text(context, "", 16f, Ui.DIM).also { it.setLineSpacing(0f, 1.15f); addView(it, top(6)) }
        }, top(18))
        note = Ui.text(context, "", 14f, Ui.WARN).also { it.setLineSpacing(0f, 1.1f); addView(it, top(14)) }
    }

    private fun top(dp: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = Ui.dp(this@MainActivity, dp) }

    private fun rows() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, Ui.dp(context, 24))
        fun section(title: Int) = addView(Ui.text(context, getString(title), 13f, Ui.DIM, bold = true).apply { setPadding(Ui.dp(context, 18), Ui.dp(context, 10), Ui.dp(context, 18), Ui.dp(context, 6)) })
        fun row(title: Int, click: () -> Unit) = Row(context, getString(title), click).also { r -> r.onSelect = { selected = r; explain() }; addView(r) }
        toggle = row(R.string.turn_on) { if (GuardState.current.phase == Phase.OFF) startGuard() else GuardService.stop(context) }
        toggle.main = true
        language = row(R.string.language) { chooseLanguage() }
        section(R.string.sec_sound)
        mode = row(R.string.mode) {
            prefs.mode = if (prefs.mode == Mode.MUTE) Mode.CUT else Mode.MUTE
            changed()
            if (prefs.mode == Mode.CUT && GuardState.current.phase != Phase.OFF) startGuard()
        }
        level = row(R.string.music_level) { prefs.musicLevel = (prefs.musicLevel + 1) % Prefs.MUSIC_LEVELS.size; changed() }
        others = row(R.string.others) { prefs.keepOthers = !prefs.keepOthers; changed() }
        mixed = row(R.string.mixed) { prefs.mixedAction = Action.entries[(prefs.mixedAction.ordinal + 1) % 3]; changed() }
        fastVoice = row(R.string.fast_voice) { prefs.fastVoice = !prefs.fastVoice; changed() }
        sensitivity = row(R.string.sensitivity) { prefs.sensitivity = (prefs.sensitivity + 1) % 3; changed() }
        apps = row(R.string.apps) { startActivity(Intent(context, AppsActivity::class.java)) }
        section(R.string.sec_screen)
        icon = row(R.string.icon) { onScreenRow(prefs.icon) { prefs.icon = it } }
        badge = row(R.string.badge) { onScreenRow(prefs.overlay) { prefs.overlay = it } }
        section(R.string.sec_device)
        autostart = row(R.string.autostart) { onScreenRow(prefs.autoStart) { prefs.autoStart = it } }
        overlayAccess = row(R.string.access_overlay) { askOverlay() }
        usageAccess = row(R.string.access_usage) { openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS, "GET_USAGE_STATS") }
    }

    /** Карточка слева: что делает выбранная строка и что значит её нынешнее значение. */
    private fun explain() {
        val r = selected ?: return
        val cut = prefs.mode == Mode.CUT
        val blocked = !Autostart.allowed(this)
        aboutTitle.text = r.title
        aboutText.text = when (r) {
            toggle -> about(if (GuardState.current.phase == Phase.OFF) R.string.turn_on_about else R.string.turn_off_about)
            language -> about(R.string.language_about)
            mode -> about(R.string.mode_about, if (cut) R.string.mode_cut_about else R.string.mode_mute_about)
            level -> about(R.string.music_level_about, warn = if (cut) 0 else R.string.music_level_mute_about)
            others -> about(R.string.others_about, if (prefs.keepOthers) R.string.others_keep_about else R.string.others_drop_about, if (cut) 0 else R.string.others_cut_only)
            mixed -> about(R.string.mixed_about, each(R.array.mixed_about_each, prefs.mixedAction.ordinal))
            fastVoice -> about(R.string.fast_voice_about, if (prefs.fastVoice) R.string.fast_voice_on_about else R.string.fast_voice_off_about)
            sensitivity -> about(R.string.sensitivity_about, each(R.array.sensitivity_about_each, prefs.sensitivity))
            apps -> about(R.string.apps_about)
            icon -> about(R.string.icon_about, warn = if (prefs.icon && blocked) R.string.screen_blocked_about else 0)
            badge -> about(R.string.badge_about, warn = if (prefs.overlay && blocked) R.string.screen_blocked_about else 0)
            autostart -> about(R.string.autostart_about, warn = when (autostartState()) {
                R.string.autostart_blocked -> R.string.autostart_blocked_about
                R.string.autostart_wait -> R.string.autostart_off_about
                R.string.autostart_forbidden -> R.string.autostart_forbidden_about
                else -> 0
            })
            overlayAccess -> about(R.string.access_overlay_about)
            else -> about(R.string.access_usage_about)
        }
    }

    private fun each(list: Int, i: Int) = resources.getStringArray(list)[i]
    private fun about(what: Int, now: Int, warn: Int = 0) = about(what, getString(now), warn)
    private fun about(what: Int, now: String? = null, warn: Int = 0) = SpannableStringBuilder(getString(what)).apply {
        fun part(text: CharSequence, color: Int) = append(text, ForegroundColorSpan(color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (now != null) { append("\n\n"); part("${selected?.value}. ", Ui.VALUE); part(now, Color.WHITE) }
        if (warn != 0) { append("\n\n"); part(getString(warn), Ui.WARN) }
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
        level.value = if (prefs.musicLevel == 0) getString(R.string.music_level_off)
        else getString(R.string.music_level_percent, Prefs.MUSIC_LEVELS[prefs.musicLevel])
        sensitivity.value = each(R.array.sensitivity, prefs.sensitivity)
        others.value = getString(if (prefs.keepOthers) R.string.others_keep else R.string.others_drop)
        // Без вырезания эта настройка ни на что не влияет.
        others.alpha = if (prefs.mode == Mode.CUT) 1f else 0.55f
        mixed.value = each(R.array.mixed, prefs.mixedAction.ordinal)
        val n = Apps.present(this, prefs.chosen.orEmpty())
        apps.warn = n == 0
        apps.value = getString(R.string.apps_chosen, n)
        language.value = Lang.names[Lang.codes.indexOf(prefs.lang)]
        fastVoice.value = getString(if (prefs.fastVoice) R.string.fast_voice_on else R.string.fast_voice_off)
        onScreen(icon, prefs.icon)
        onScreen(badge, prefs.overlay)
        val auto = autostartState()
        autostart.value = getString(auto)
        autostart.warn = auto != R.string.on && auto != R.string.off
        access(overlayAccess, Settings.canDrawOverlays(this))
        access(usageAccess, Apps.hasUsageAccess(this))
        explain()
    }

    private fun autostartState() = when {
        !prefs.autoStart -> R.string.off
        !Autostart.allowed(this) -> R.string.autostart_blocked
        !prefs.enabled -> R.string.autostart_wait
        Autostart.blocked(this) -> R.string.autostart_forbidden
        else -> R.string.on
    }

    private fun onScreen(r: Row, v: Boolean) {
        r.warn = v && !Autostart.allowed(this)
        r.value = getString(if (r.warn) R.string.needed else if (v) R.string.on else R.string.off)
    }

    private fun access(r: Row, ok: Boolean) { r.warn = !ok; r.value = getString(if (ok) R.string.granted else R.string.needed) }
    private fun needOverlay() = !Autostart.allowed(this) && (prefs.icon || prefs.overlay || prefs.autoStart)

    private fun render(s: GuardState.Snapshot) {
        val off = s.phase == Phase.OFF
        toggle.title = getString(if (off) R.string.turn_on else R.string.turn_off)
        if (off != wasOff) { wasOff = off; refresh() } // строка автозапуска зависит от того, включено ли приложение
        status.setText(phaseText(s.phase))
        (dot.background as GradientDrawable).setColor(when (s.phase) {
            Phase.OFF, Phase.EXCLUDED -> Ui.DIM
            Phase.IDLE, Phase.LISTENING, Phase.SPEECH -> Ui.GOOD
            else -> Ui.VALUE
        })
        val warning = s.note ?: if (needOverlay()) getString(R.string.note_no_overlay) else null
        note.text = warning ?: if (off) getString(R.string.privacy) else ""
        note.setTextColor(if (warning != null) Ui.WARN else Ui.DIM)
    }

    private fun phaseText(p: Phase) = when (p) {
        Phase.OFF -> R.string.st_off
        Phase.IDLE -> R.string.st_idle
        Phase.LISTENING -> R.string.st_listening
        Phase.MUTED -> R.string.st_muted
        Phase.LOWERED -> R.string.st_lowered
        Phase.FILTERED -> R.string.st_filtered
        Phase.CUTTING -> R.string.st_cutting
        Phase.EXCLUDED -> R.string.st_excluded
        Phase.SPEECH -> R.string.st_speech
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
