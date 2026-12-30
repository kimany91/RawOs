package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Bottom panel used for settings and for the menu of an app. */
class Sheet(c: Context) : FrameLayout(c) {
    class Row(val label: String, val value: (() -> String)? = null, val closes: Boolean = value == null, val action: () -> Unit)

    val isOpen get() = visibility == VISIBLE && !closing
    private var closing = false
    private val panel = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
    private val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(panel) }
    private var motion: ValueAnimator? = null
    private var bottomInset = 0
    private var restyle: () -> Unit = {}

    init {
        visibility = GONE
        setOnClickListener { close() }
        addView(scroll, LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    fun setInsets(top: Int, bottom: Int) {
        bottomInset = bottom
        setPadding(0, top, 0, 0)
        panel.setPadding(0, 0, 0, bottom + context.dp(8))
    }

    /** [note] explains what the rows are for. */
    fun show(title: String, rows: List<Row>, note: String? = null) {
        setBackgroundColor(0xB3000000.toInt())
        val again = isOpen
        // It needs the room of the keyboard
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        panel.removeAllViews()
        val m = context.dp(20)
        val head = TextView(context).apply {
            text = title.uppercase(); typeface = Skin.dots; textSize = 30f; isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END; setPadding(m, m, m, context.dp(12))
        }
        panel.addView(head)
        val text = TextView(context).apply { text = note; typeface = Skin.mono; textSize = 11.5f; setLineSpacing(0f, 1.35f); setPadding(m, 0, m, m) }
        if (note != null) panel.addView(text)
        val views = rows.map { RowView(context, it) { if (it.closes) close(); it.action(); restyle() } }
        views.forEach { panel.addView(it, LinearLayout.LayoutParams(-1, context.dp(56))) }
        restyle = {
            panel.setBackgroundColor(Skin.tile)
            head.setTextColor(Skin.fg)
            text.setTextColor(Skin.dim)
            views.forEach { it.bind() }
        }
        restyle()
        closing = false
        visibility = VISIBLE
        // From one panel to another, only the panel moves
        alpha = if (again) 1f else 0f
        motion?.cancel()
        post {
            val h = scroll.height.toFloat()
            motion = animate(1f, 0f, 220, { scroll.translationY = it * h; if (!again) alpha = 1 - it })
        }
    }

    fun close() {
        if (!isOpen) return
        closing = true
        motion?.cancel()
        val h = scroll.height.toFloat()
        val from = scroll.translationY / h.coerceAtLeast(1f)
        motion = animate(from, 1f, 160, { scroll.translationY = it * h; alpha = 1 - it }, ::gone)
    }

    private fun gone() { motion?.cancel(); visibility = GONE; closing = false }

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        gone()
        return false
    }

    private class RowView(c: Context, private val row: Row, onTap: () -> Unit) : LinearLayout(c) {
        private val label = TextView(c)
        private val value = Slab(c)
        private val line = Paint()

        init {
            setWillNotDraw(false)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(20), 0, c.dp(20), 0)
            label.apply { text = row.label; typeface = Skin.mono; textSize = 13f; maxLines = 2 }
            value.apply {
                textSize = 10f; minWidth = c.dp(56); strong = false; isClickable = false; isFocusable = false
                setPadding(c.dp(12), c.dp(9), c.dp(12), c.dp(11))
                visibility = if (row.value == null) View.GONE else View.VISIBLE
            }
            addView(label, LayoutParams(0, -2, 1f))
            addView(value)
            setOnClickListener { onTap() }
        }

        fun bind() {
            label.setTextColor(Skin.fg)
            value.text = row.value?.invoke()
            value.setTextColor(Skin.fg)
            invalidate()
        }

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            line.color = if (isPressed) Skin.accent else Skin.line
            canvas.drawRect(context.dp(20f), 0f, width - context.dp(20f), context.dp(1f), line)
        }
    }
}
