package tv.nomusic

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import tv.nomusic.GuardState.Phase
import tv.nomusic.GuardState.Screen

/**
 * Окна поверх других приложений: значок в углу (приложение работает), подпись рядом с ним (почему сейчас
 * нет звука) и окно отладки. Нажать их пультом нельзя, фокус они не забирают.
 */
class Overlay(private val context: Context) {
    class Look(val icon: Boolean, val badge: Boolean, val debug: Boolean)

    private val wm = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var ui: Context = context
    @Volatile private var look = Look(icon = false, badge = false, debug = false)
    private var chip: Chip? = null
    private var panel: TextView? = null
    private var greetUntil = 0L
    private var screen = Screen.NONE
    /** Наш экран в арабском зеркальный, а поверх чужих приложений углы не меняются. */
    private val mirrored get() = screen != Screen.NONE && ui.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    /** Текст окна отладки собираем, только если его видно. */
    val debug get() = look.debug

    fun configure(ui: Context, look: Look) = main.post {
        this.ui = ui
        this.look = look
        removeAll()
    }

    /** После запуска, в том числе вместе с ТВ, несколько секунд подсказываем, что приложение включено. */
    fun greet() = main.post {
        greetUntil = SystemClock.elapsedRealtime() + GREET_MS
    }

    fun show(phase: Phase, debugText: String?) = main.post {
        if (!Settings.canDrawOverlays(context)) return@post
        if (GuardState.screen != screen) {
            screen = GuardState.screen
            removeAll()
        }
        val text = when {
            screen != Screen.NONE -> 0 // на нашем экране всё и так написано
            look.badge && phase == Phase.MUTED -> R.string.overlay_muted
            look.badge && phase == Phase.FILTERED -> R.string.overlay_filtered
            look.badge && phase == Phase.CUTTING -> R.string.overlay_cutting
            look.icon && SystemClock.elapsedRealtime() < greetUntil -> R.string.overlay_hello
            else -> 0
        }
        if (phase == Phase.OFF || (!look.icon && text == 0)) { chip?.let { remove(it.view) }; chip = null }
        else (chip ?: Chip().also { chip = it }).set(text)

        if (look.debug && debugText != null && screen != Screen.OTHER) (panel ?: createPanel().also { panel = it }).let { if (it.text.toString() != debugText) it.text = debugText }
    }

    fun hide() { main.post { removeAll() } }

    private fun removeAll() {
        chip?.let { remove(it.view) }
        panel?.let { remove(it) }
        chip = null
        panel = null
    }

    private fun remove(v: View) { runCatching { wm.removeView(v) } }

    private inner class Chip {
        private val label = TextView(ui).apply { setTextColor(Color.WHITE); textSize = 14f; setPadding(dp(8), 0, dp(6), 0) }
        private val image = ImageView(ui).apply { setImageResource(R.mipmap.ic_launcher) }
        private val lp = params(Gravity.TOP or if (mirrored) Gravity.LEFT else Gravity.RIGHT, CHIP_X, CHIP_Y)
        private var shown = -1
        private var movedMs = SystemClock.elapsedRealtime()
        private var step = 0
        val view = LinearLayout(ui).apply {
            layoutDirection = ui.resources.configuration.layoutDirection
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            if (look.icon) addView(image, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(label)
        }

        init { add(view, lp) }

        fun set(text: Int) {
            if (text != shown) {
                shown = text
                label.visibility = if (text == 0) View.GONE else View.VISIBLE
                if (text != 0) label.setText(text)
                view.background = if (text == 0) null else pill(0xCC12142B.toInt(), 18)
                view.alpha = if (text == 0) IDLE_ALPHA else 1f
            }
            // Неподвижная картинка может выжечь экран OLED, поэтому значок раз в минуту чуть сдвигается.
            val now = SystemClock.elapsedRealtime()
            if (now - movedMs > SHIFT_MS) {
                movedMs = now
                step = (step + 1) % 4
                lp.x = dp(CHIP_X + if (step == 1 || step == 2) 6 else 0)
                lp.y = dp(CHIP_Y + if (step >= 2) 6 else 0)
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }
    }

    private fun createPanel() = TextView(ui).apply {
        layoutDirection = ui.resources.configuration.layoutDirection
        textDirection = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        setTextColor(Color.WHITE)
        textSize = 12f
        setLineSpacing(0f, 1.12f)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = pill(0xD910122A.toInt(), 12)
        width = dp(300)
        add(this, params((if (screen == Screen.MAIN) Gravity.BOTTOM else Gravity.TOP) or if (mirrored) Gravity.RIGHT else Gravity.LEFT, if (screen == Screen.MAIN) 40 else 24, 20))
    }

    private fun pill(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun dp(v: Int) = Ui.dp(context, v)

    private fun params(corner: Int, dx: Int, dy: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = corner; x = dp(dx); y = dp(dy) }

    private fun add(v: View, lp: WindowManager.LayoutParams) {
        runCatching { wm.addView(v, lp) }.onFailure { Log.w("NoMusic", "overlay: $it") }
    }

    private companion object {
        const val CHIP_X = 14
        const val CHIP_Y = 12
        const val IDLE_ALPHA = 0.5f
        const val GREET_MS = 8000L
        const val SHIFT_MS = 60_000L
    }
}
