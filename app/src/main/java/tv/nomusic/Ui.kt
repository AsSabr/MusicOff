package tv.nomusic

import android.content.Context
import android.view.Gravity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Строка настройки, удобная для пульта: слева название, справа значение. Фокус подсвечивается, ОК переключает значение. */
class Row(context: Context, title: String, onClick: () -> Unit) : LinearLayout(context) {
    private val titleView = Ui.text(context, title, 17f)
    private val valueView = Ui.text(context, "", 15f)

    var title: CharSequence
        get() = titleView.text
        set(v) { titleView.text = v }
    var value: CharSequence
        get() = valueView.text
        set(v) { valueView.text = v; valueView.visibility = if (v.isEmpty()) View.GONE else View.VISIBLE }
    /** Значение требует внимания: нет доступа, что-то не работает. */
    var warn = false
        set(v) { field = v; valueView.setTextColor(Ui.valueColor(if (v) Ui.WARN else Ui.VALUE)) }
    /** Значение значит «выключено»: не выделяем его цветом. */
    var faded = false
        set(v) { field = v; valueView.setTextColor(Ui.valueColor(if (v) Ui.DIM else Ui.VALUE)) }
    /** Главная кнопка заметнее остальных строк. */
    var main = false
        set(v) {
            field = v
            titleView.typeface = if (v) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = Ui.rowBackground(context, if (v) Ui.MAIN else Ui.CARD)
        }
    /** Вызывается, когда строку выбрали пультом или нажали. */
    var onSelect: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        background = Ui.rowBackground(context)
        minimumHeight = Ui.dp(context, 44)
        setPadding(Ui.dp(context, 18), Ui.dp(context, 9), Ui.dp(context, 18), Ui.dp(context, 9))
        addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))
        valueView.isDuplicateParentStateEnabled = true
        valueView.textAlignment = TEXT_ALIGNMENT_VIEW_END
        addView(valueView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = Ui.dp(context, 16) })
        value = ""
        warn = false
        setOnClickListener { onClick(); onSelect?.invoke() }
        layoutParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = Ui.dp(context, 5) }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (gainFocus) onSelect?.invoke()
    }
}

/** Список строк, который держит выбранную строку подальше от края: видно, что есть дальше, и ТВ её не обрежет. */
class Menu(context: Context) : ScrollView(context) {
    init {
        isVerticalScrollBarEnabled = false
        isFocusable = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(Ui.dp(context, 26))
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect): Int {
        val more = Ui.dp(context, 96)
        return super.computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect(rect.left, rect.top - more, rect.right, rect.bottom + more))
    }
}

object Ui {
    const val BG = 0xFF0D1024.toInt()
    const val CARD = 0xFF1A1F3D.toInt()
    const val ACCENT = 0xFF6A3DF0.toInt()
    const val DIM = 0xFFB4B9D6.toInt()
    const val WARN = 0xFFFFC46B.toInt()
    /** Выбранные значения и заголовки: светлее [ACCENT], чтобы текст читался на тёмном. */
    const val VALUE = 0xFFB7A3FF.toInt()
    const val MAIN = 0xFF33296B.toInt()
    const val GOOD = 0xFF5BD69A.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun text(c: Context, s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(c).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun card(c: Context, color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(c, 12).toFloat() }

    fun dot(c: Context) = View(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL } }

    /** На подсвеченной строке любое значение белое. */
    fun valueColor(color: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(Color.WHITE, Color.WHITE, color))

    fun rowBackground(c: Context, color: Int = CARD) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), card(c, ACCENT))
        addState(intArrayOf(android.R.attr.state_pressed), card(c, ACCENT))
        addState(intArrayOf(), card(c, color))
    }
}
