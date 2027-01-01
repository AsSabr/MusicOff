package tv.nomusic

import android.os.Bundle
import android.widget.LinearLayout

/**
 * Выбор приложений, в которых убирать музыку: сначала выбранные, потом остальные, в каждой части по алфавиту.
 * Из остальных сразу видны только те, где смотрят видео.
 */
class AppsActivity : LocalActivity() {
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private lateinit var apps: List<TvApp>
    private var all = false
    /** Переключённые сейчас: из виду не пропадают, даже если видео в них не смотрят. */
    private val touched = HashSet<String>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        Apps.settle(this, prefs)
        apps = Apps.installed(this)
        val pad = Ui.dp(this, 40)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, Ui.dp(context, 28), pad, Ui.dp(context, 28))
            addView(Ui.text(context, getString(R.string.apps), 26f, bold = true))
            val hint = if (Apps.hasUsageAccess(context)) R.string.apps_hint else R.string.apps_hint_access
            addView(Ui.text(context, getString(hint), 14f, Ui.DIM).apply { setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 4)) })
            list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(list)
        }
        setContentView(Menu(this).apply { setBackgroundColor(Ui.BG); addView(page) })
        fill(null)
    }

    private fun on(app: TvApp) = app.pkg in prefs.chosen.orEmpty()

    /** [focus]: на какой строке остаться; null: на первой. */
    private fun fill(focus: String?) {
        list.removeAllViews()
        val (chosen, others) = apps.partition(::on)
        val (shown, hidden) = others.partition { all || it.watch || it.pkg in touched }
        val rows = HashMap<String, Row>()
        if (chosen.isNotEmpty()) section(R.string.apps_on)
        for (a in chosen) rows[a.pkg] = add(a, true)
        if (others.isNotEmpty()) section(R.string.apps_off)
        for (a in shown) rows[a.pkg] = add(a, false)
        val more = if (hidden.isEmpty()) null else Row(this, getString(R.string.apps_more)) { all = true; fill(hidden.first().pkg) }.also {
            it.value = hidden.size.toString()
            list.addView(it)
        }
        (rows[focus] ?: rows[(chosen + shown).firstOrNull()?.pkg] ?: more)?.requestFocus()
    }

    private fun section(title: Int) = list.addView(Ui.text(this, getString(title), 13f, Ui.DIM, bold = true).apply {
        setPadding(Ui.dp(context, 18), Ui.dp(context, 10), Ui.dp(context, 18), Ui.dp(context, 6))
    })

    /** Переключённая строка сразу переходит в свою часть, и выбор идёт за ней: случайное второе нажатие вернёт всё назад. */
    private fun add(app: TvApp, on: Boolean) = Row(this, app.label) {
        prefs.choose(app.pkg, !on)
        touched += app.pkg
        if (GuardState.current.phase != GuardState.Phase.OFF) GuardService.reload(this)
        fill(app.pkg)
    }.also {
        it.value = getString(if (on) R.string.app_watch else R.string.app_skip)
        it.faded = !on
        list.addView(it)
    }
}
