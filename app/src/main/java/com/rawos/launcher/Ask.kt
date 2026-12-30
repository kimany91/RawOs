package com.rawos.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/** Asks for a few words, just above the keyboard, and may suggest answers as they are typed. */
class Ask(c: Context) : FrameLayout(c) {
    class Answer(val label: String, val more: String = "", val pick: () -> Unit)

    private val box = Plated(c)
    private val head = TextView(c)
    private val field = EditText(c)
    private val answers = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val ok = Slab(c)
    private var bottom = 0
    private var turn = 0
    private var done: (String) -> Unit = {}
    private var search: ((String) -> List<Answer>)? = null
    private val main = Handler(Looper.getMainLooper())
    private val look = Runnable { seek() }
    var isOpen = false; private set

    init {
        visibility = GONE
        isClickable = true
        head.apply { typeface = Skin.monoBold; textSize = 10f; setPadding(c.dp(16), c.dp(14), c.dp(16), 0) }
        field.apply {
            typeface = Skin.mono; textSize = 15f; background = null
            setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(12))
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { accept(); true } else false }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) { main.removeCallbacks(look); if (search != null) main.postDelayed(look, 260) }
            })
        }
        ok.apply { text = "OK"; setOnClickListener { accept() } }
        val column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(c).apply { gravity = Gravity.BOTTOM; isBaselineAligned = false }
        row.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(ok, LinearLayout.LayoutParams(c.dp(64), c.dp(44)).apply { setMargins(0, 0, c.dp(10), c.dp(10)) })
        column.addView(head); column.addView(answers); column.addView(row)
        box.addView(column)
        addView(box, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(c.dp(12), 0, c.dp(12), c.dp(10)) })
    }

    fun setInsets(b: Int) { if (b != bottom) { bottom = b; setPadding(0, 0, 0, b) } }

    fun show(title: String, text: String = "", hint: String = "", lines: Int = 1, search: ((String) -> List<Answer>)? = null, done: (String) -> Unit) {
        this.done = done; this.search = search
        isOpen = true
        head.text = title.uppercase(); head.setTextColor(Skin.mark)
        answers.removeAllViews()
        field.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
            typeface = Skin.mono
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            maxLines = lines; this.hint = hint
            setTextColor(Skin.fg); setHintTextColor(Skin.dim); Skin.paint(this)
            setText(text); setSelection(this.text.length)
        }
        ok.visibility = if (search == null) VISIBLE else GONE
        ok.strong = true
        visibility = VISIBLE
        setBackgroundColor(if (Skin.dark) 0xB3000000.toInt() else 0x99E4E4E1.toInt())
        motion?.cancel()
        motion = animate(0f, 1f, 200, { alpha = it; box.translationY = (1 - it) * context.dp(28f) })
        field.requestFocus()
        post { context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    private fun accept() { val s = field.text.toString().trim(); val d = done; close(); d(s) }

    private fun seek() {
        val f = search ?: return
        val q = field.text.toString()
        val mine = ++turn
        if (q.trim().length < 2) { answers.removeAllViews(); return }
        WidgetView.worker.execute {
            val found = runCatching { f(q) }.getOrDefault(emptyList())
            main.post { if (mine == turn && isOpen) fill(found) }
        }
    }

    private fun fill(found: List<Answer>) {
        answers.removeAllViews()
        for (a in found.take(5)) answers.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(9), context.dp(16), context.dp(9))
            addView(TextView(context).apply { text = a.label; typeface = Skin.mono; textSize = 14f; setTextColor(Skin.fg); maxLines = 1 })
            if (a.more.isNotEmpty()) addView(TextView(context).apply { text = a.more; typeface = Skin.mono; textSize = 9.5f; setTextColor(Skin.dim); maxLines = 1 })
            setOnClickListener { close(); a.pick() }
        })
    }

    fun close() {
        if (!isOpen) return
        isOpen = false; search = null; turn++
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        field.clearFocus()
        motion?.cancel()
        motion = animate(alpha, 0f, 140, { alpha = it }, ::gone)
    }

    private var motion: android.animation.ValueAnimator? = null
    private fun gone() { motion?.cancel(); visibility = GONE }

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        gone()
        return false
    }

    @SuppressLint("ClickableViewAccessibility") // Touching around it is only a shortcut for back
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) close(); return true }

    /** A plate that holds views. */
    private class Plated(c: Context) : FrameLayout(c) {
        private val plate = Plate(c)
        private val area = android.graphics.RectF()
        init { setWillNotDraw(false); isClickable = true }
        override fun onDraw(canvas: android.graphics.Canvas) { area.set(0f, 0f, width.toFloat(), height.toFloat()); plate.draw(canvas, area, Skin.tile, false); plate.outline(canvas, false) }
    }
}
