package tv.nomusic

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/** Небольшая подпись в углу экрана: почему сейчас нет звука. */
class Overlay(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var view: TextView? = null
    private var shown: GuardState.Phase? = null

    fun show(phase: GuardState.Phase) = main.post {
        val text = when (phase) {
            GuardState.Phase.MUTED -> R.string.overlay_muted
            GuardState.Phase.FILTERED -> R.string.overlay_filtered
            GuardState.Phase.CUTTING -> R.string.overlay_cutting
            else -> 0
        }
        if (text == 0) return@post remove()
        if (phase == shown || !Settings.canDrawOverlays(context)) return@post
        shown = phase
        val v = view ?: create()
        v.setText(text)
    }

    fun hide() { main.post { remove() } }

    private fun remove() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        shown = null
    }

    private fun create(): TextView {
        val d = context.resources.displayMetrics.density
        val v = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
            background = GradientDrawable().apply { setColor(0xB3000000.toInt()); cornerRadius = 20 * d }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = (32 * d).toInt(); y = (24 * d).toInt() }
        runCatching { wm.addView(v, lp) }
        view = v
        return v
    }
}
