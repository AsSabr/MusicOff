package tv.nomusic

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView

/** Строка настройки, удобная для пульта: фокус подсвечивается, ОК переключает значение. */
class Row(context: Context, title: String, onClick: () -> Unit) : LinearLayout(context) {
    private val titleView = Ui.text(context, title, 17f)
    private val valueView = Ui.text(context, "", 14f, Ui.DIM)

    var title: CharSequence
        get() = titleView.text
        set(v) { titleView.text = v }
    var value: CharSequence
        get() = valueView.text
        set(v) { valueView.text = v; valueView.visibility = if (v.isEmpty()) View.GONE else View.VISIBLE }

    init {
        orientation = VERTICAL
        isFocusable = true
        isClickable = true
        background = Ui.rowBackground(context)
        val p = Ui.dp(context, 12)
        setPadding(Ui.dp(context, 18), p, Ui.dp(context, 18), p)
        addView(titleView)
        addView(valueView)
        value = ""
        setOnClickListener { onClick() }
        layoutParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = Ui.dp(context, 6) }
    }
}

object Ui {
    const val BG = 0xFF0D1024.toInt()
    const val CARD = 0xFF1A1F3D.toInt()
    const val ACCENT = 0xFF6A3DF0.toInt()
    const val DIM = 0xFFB4B9D6.toInt()
    const val WARN = 0xFFFFC46B.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun text(c: Context, s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(c).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun card(c: Context, color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(c, 12).toFloat() }

    fun rowBackground(c: Context) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), card(c, ACCENT))
        addState(intArrayOf(android.R.attr.state_pressed), card(c, ACCENT))
        addState(intArrayOf(), card(c, CARD))
    }
}
