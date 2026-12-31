package tv.nomusic

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView

/** Список приложений: где следить за музыкой, а где не трогать звук. */
class AppsActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = Prefs(this)
        val pad = Ui.dp(this, 40)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, Ui.dp(context, 28), pad, Ui.dp(context, 28))
            addView(Ui.text(context, getString(R.string.apps), 26f, bold = true))
            val hint = if (Apps.hasUsageAccess(context)) R.string.apps_hint else R.string.apps_hint_access
            addView(Ui.text(context, getString(hint), 14f, Ui.DIM).apply { setPadding(0, Ui.dp(context, 4), 0, Ui.dp(context, 14)) })
        }
        fun value(app: TvApp) = getString(if (app.pkg in prefs.excluded) R.string.app_skip else R.string.app_watch) +
            if (app.media) getString(R.string.app_media) else ""
        for (app in Apps.installed(this)) {
            lateinit var row: Row
            row = Row(this, app.label) {
                prefs.excluded = if (app.pkg in prefs.excluded) prefs.excluded - app.pkg else prefs.excluded + app.pkg
                row.value = value(app)
                if (GuardState.current.phase != GuardState.Phase.OFF) GuardService.reload(this)
            }
            row.value = value(app)
            list.addView(row)
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(list) })
        (0 until list.childCount).map(list::getChildAt).firstOrNull { it is Row }?.requestFocus()
    }
}
