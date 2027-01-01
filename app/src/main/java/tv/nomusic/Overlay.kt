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
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import tv.nomusic.GuardState.Phase

/**
 * Поверх других приложений: значок в углу (приложение работает) и подпись рядом с ним (почему сейчас нет звука).
 * Нажать их пультом нельзя, фокус они не забирают. Отдельно от них: вопрос о новом приложении.
 */
class Overlay(private val context: Context) {
    class Look(val icon: Boolean, val badge: Boolean)

    private val wm = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var ui: Context = context
    @Volatile private var look = Look(icon = false, badge = false)
    private var chip: Chip? = null
    private var greetUntil = 0L
    private var own = false

    fun configure(ui: Context, look: Look) = main.post {
        this.ui = ui
        this.look = look
        removeAll()
    }

    /** После запуска, в том числе вместе с ТВ, несколько секунд подсказываем, что приложение включено. */
    fun greet() = main.post {
        greetUntil = SystemClock.elapsedRealtime() + GREET_MS
    }

    fun show(phase: Phase) = main.post {
        if (!Settings.canDrawOverlays(context)) return@post
        if (GuardState.ownScreen != own) {
            own = GuardState.ownScreen
            removeAll()
        }
        val text = when {
            look.badge && phase == Phase.MUTED -> R.string.overlay_muted
            look.badge && (phase == Phase.LOWERED || phase == Phase.FILTERED) -> R.string.overlay_filtered
            look.badge && phase == Phase.CUTTING -> R.string.overlay_cutting
            look.icon && SystemClock.elapsedRealtime() < greetUntil -> R.string.overlay_hello
            else -> 0
        }
        // На нашем экране всё и так написано.
        if (own || phase == Phase.OFF || (!look.icon && text == 0)) { chip?.let { remove(it.view) }; chip = null }
        else (chip ?: Chip().also { chip = it }).set(text)
    }

    fun hide() { main.post { removeAll(); closeQuestion() } }

    private var question: View? = null
    private val closeLater = Runnable { closeQuestion() }

    /** Вопрос о новом приложении. Единственное окно, которое забирает пульт; без ответа закроется и придёт в другой раз. */
    fun ask(app: String, answer: (Boolean) -> Unit) = main.post {
        closeQuestion()
        if (!Settings.canDrawOverlays(context)) return@post
        val v = object : LinearLayout(ui) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
                if (e.action == KeyEvent.ACTION_UP) closeQuestion()
                return true
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = ui.resources.configuration.layoutDirection
            background = pill(0xF212142B.toInt(), 16)
            setPadding(dp(24), dp(20), dp(24), dp(17))
            addView(Ui.text(ui, ui.getString(R.string.ask_title, app), 20f, bold = true))
            addView(Ui.text(ui, ui.getString(R.string.ask_text), 14f, Ui.DIM).apply { setPadding(0, dp(4), 0, dp(14)) })
            for ((text, on) in listOf(R.string.app_watch to true, R.string.app_skip to false))
                addView(Row(ui, ui.getString(text)) { closeQuestion(); answer(on) })
        }
        val lp = params(Gravity.CENTER, 0, 0).apply { width = dp(440); flags = WindowManager.LayoutParams.FLAG_DIM_BEHIND; dimAmount = 0.5f }
        add(v, lp)
        question = v
        v.getChildAt(2).requestFocus()
        main.postDelayed(closeLater, ASK_MS)
    }

    fun dropQuestion() { main.post { closeQuestion() } }

    private fun closeQuestion() {
        main.removeCallbacks(closeLater)
        question?.let(::remove)
        question = null
    }

    private fun removeAll() {
        chip?.let { remove(it.view) }
        chip = null
    }

    private fun remove(v: View) { runCatching { wm.removeView(v) } }

    private inner class Chip {
        private val label = TextView(ui).apply { setTextColor(Color.WHITE); textSize = 14f; setPadding(dp(8), 0, dp(6), 0) }
        private val image = ImageView(ui).apply { setImageResource(R.mipmap.ic_launcher) }
        private val lp = params(Gravity.TOP or Gravity.RIGHT, CHIP_X, CHIP_Y)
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
        const val ASK_MS = 30_000L
        const val SHIFT_MS = 60_000L
    }
}
