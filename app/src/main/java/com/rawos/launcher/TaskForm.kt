package com.rawos.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Makes a torch or changes one: its name, what is sworn, and how often. */
@SuppressLint("ViewConstructor")
class TaskForm(c: Context) : FrameLayout(c) {
    var onDone: (Task?, String, String, Cadence) -> Unit = { _, _, _, _ -> }
    /** Starts to leave: what is behind can be seen again. */
    var onShut: () -> Unit = {}
    var isOpen = false; private set
    /** Hides everything behind it. */
    val covers get() = isOpen && alpha == 1f && translationY == 0f
    private var task: Task? = null

    private enum class Pace(val label: Int) { DAILY(R.string.tk_daily), DAYS(R.string.tk_days_of), WEEK(R.string.tk_per_week), MONTH(R.string.tk_per_month) }
    private var pace = Pace.DAILY
    private var mask = 1
    private var times = 1

    private val head = TextView(c).apply { typeface = Skin.dots; textSize = 28f }
    val title = field(24f, Skin.dots, 14, R.string.tk_title_hint).apply { filters = arrayOf(InputFilter.LengthFilter(14), InputFilter.AllCaps()); imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI }
    val oath = field(15f, Skin.mono, 60, R.string.tk_oath_hint).apply { imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI }
    private val captions = listOf(R.string.tk_title, R.string.tk_oath, R.string.tk_cadence).map { id -> TextView(c).apply { typeface = Skin.monoBold; textSize = 10.5f; text = c.getString(id).uppercase() } }
    val paces = Pace.entries.map { p -> chip(c.getString(p.label).uppercase()) { pace = p; if (p == Pace.WEEK) times = times.coerceAtMost(7); show() } }
    val days = DayOfWeek.entries.map { d ->
        chip(d.getDisplayName(TextStyle.NARROW_STANDALONE, Locale.getDefault()).uppercase()) {
            val next = mask xor (1 shl (d.value - 1))
            // One day at least
            if (next != 0) mask = next
            show()
        }.apply { contentDescription = d.getDisplayName(TextStyle.FULL, Locale.getDefault()) }
    }
    private val less = chip("−") { times = (times - 1).coerceAtLeast(1); show() }
    val more = chip("+") { times = (times + 1).coerceAtMost(if (pace == Pace.WEEK) 7 else 28); show() }
    private val count = TextView(c).apply { typeface = Skin.monoBold; textSize = 13f; gravity = Gravity.CENTER }
    private val dayRow = row(days, 40)
    private val countRow = LinearLayout(c).apply { addView(less, LinearLayout.LayoutParams(c.dp(56), c.dp(44))); addView(count, LinearLayout.LayoutParams(0, c.dp(44), 1f)); addView(more, LinearLayout.LayoutParams(c.dp(56), c.dp(44))) }
    val done = Slab(c).apply { setOnClickListener { submit() } }
    private val cancel = Slab(c).apply { strong = false; text = c.getString(R.string.tk_cancel).uppercase(); setOnClickListener { close() } }
    private val column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false; addView(column) }

    init {
        visibility = GONE
        isClickable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        fun add(v: View, h: Int, above: Int) = column.addView(v, LinearLayout.LayoutParams(-1, h).apply { topMargin = c.dp(above) })
        add(head, -2, 14)
        add(captions[0], -2, 26); add(title, c.dp(44), 2)
        add(captions[1], -2, 20); add(oath, c.dp(44), 2)
        add(captions[2], -2, 22)
        add(row(paces.take(2), 46), -2, 10); add(row(paces.drop(2), 46), -2, 8)
        add(FrameLayout(c).apply { addView(dayRow); addView(countRow) }, c.dp(46), 12)
        column.addView(View(c), LinearLayout.LayoutParams(-1, 0, 1f))
        add(done, c.dp(54), 24); add(cancel, c.dp(48), 8)
        addView(scroll, LayoutParams(-1, -1))
        oath.setOnEditorActionListener { _, _, _ -> typed(); true }
        applySkin()
    }

    private fun field(size: Float, face: android.graphics.Typeface, most: Int, hint: Int) = EditText(context, null, 0, R.style.SearchInput).apply {
        typeface = face; textSize = size; background = null; isSingleLine = true; setPadding(0, 0, 0, 0); gravity = Gravity.CENTER_VERTICAL
        filters = arrayOf(InputFilter.LengthFilter(most)); setHint(hint)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    }

    private fun chip(s: String, tap: () -> Unit) = Slab(context).apply { text = s; textSize = 11f; setPadding(0, 0, 0, context.dp(2)); setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); tap() } }

    private fun row(all: List<View>, h: Int) = LinearLayout(context).apply {
        all.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, context.dp(h), 1f).apply { if (i > 0) marginStart = context.dp(if (all.size > 4) 6 else 8) }) }
    }

    fun setInsets(t: Int, b: Int) { val m = context.dp(24); scroll.setPadding(m, t, m, b + context.dp(14)) }

    fun applySkin() {
        setBackgroundColor(Skin.bg)
        head.setTextColor(Skin.fg); count.setTextColor(Skin.fg)
        captions.forEach { it.setTextColor(Skin.dim) }
        for (f in listOf(title, oath)) { f.setTextColor(Skin.fg); f.setHintTextColor(Heat.mix(Skin.dim, Skin.bg, 0.45f)); Skin.paint(f) }
        cancel.strong = false
        done.strong = true
        show()
    }

    private fun show() {
        paces.forEachIndexed { i, s -> s.strong = i == pace.ordinal; s.isSelected = s.strong }
        days.forEachIndexed { i, s -> s.strong = mask shr i and 1 == 1; s.isSelected = s.strong }
        less.strong = false; more.strong = false
        dayRow.visibility = if (pace == Pace.DAYS) VISIBLE else GONE
        countRow.visibility = if (pace.ordinal > 1) VISIBLE else GONE
        count.text = context.getString(if (pace == Pace.WEEK) R.string.tk_weekly else R.string.tk_monthly, times).uppercase()
    }

    /** [task] is null for a new one. */
    fun show(task: Task?) {
        this.task = task
        title.setText(task?.title.orEmpty()); oath.setText(task?.oath.orEmpty())
        val r = task?.cadence ?: Cadence.DAILY
        pace = when { r == Cadence.DAILY -> Pace.DAILY; r.kind == Cadence.Kind.DAYS -> Pace.DAYS; r.kind == Cadence.Kind.WEEK -> Pace.WEEK; else -> Pace.MONTH }
        mask = if (pace == Pace.DAYS) r.n else 1 shl (java.time.LocalDate.now().dayOfWeek.value - 1)
        times = if (pace.ordinal > 1) r.n else 1
        head.text = context.getString(if (task == null) R.string.tk_new else R.string.tk_edit)
        done.text = context.getString(if (task == null) R.string.tk_light else R.string.tk_save).uppercase()
        applySkin()
        scroll.scrollTo(0, 0)
        isOpen = true
        visibility = VISIBLE
        alpha = 0f; translationY = context.dp(60f)
        animate().cancel()
        animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Skin.ease).withEndAction(null)
    }

    private fun submit() {
        val name = title.text.toString().replace(Regex("\\s+"), " ").trim()
        if (name.isEmpty()) {
            // Nothing can be sworn without a name
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            title.requestFocus()
            animate(0f, 1f, 340, { title.translationX = context.dp(9f) * (1 - it) * kotlin.math.sin(it * 25) })
            return
        }
        // "JE JURE AVOIR" is already on the button
        val said = oath.text.toString().replace(Regex("\\s+"), " ").trim().replace(Regex(context.getString(R.string.tk_prefix), RegexOption.IGNORE_CASE), "")
        val cadence = when (pace) {
            Pace.DAILY -> Cadence.DAILY
            Pace.DAYS -> Cadence(Cadence.Kind.DAYS, mask)
            Pace.WEEK -> if (times == 7) Cadence.DAILY else Cadence(Cadence.Kind.WEEK, times)
            Pace.MONTH -> Cadence(Cadence.Kind.MONTH, times)
        }
        val was = task
        close()
        onDone(was, name, said.ifEmpty { context.getString(R.string.tk_oath_usual, name.lowercase()) }, cadence)
    }

    /** Puts the keyboard away. */
    private fun typed() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        requestFocus()
    }

    fun close(animated: Boolean = true) {
        if (!isOpen) return
        isOpen = false
        onShut()
        typed()
        animate().cancel()
        if (!animated) { visibility = GONE; return }
        animate().alpha(0f).translationY(context.dp(40f)).setDuration(160).setInterpolator(Skin.ease).withEndAction { visibility = GONE }
    }

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        if (isOpen || e.actionMasked != android.view.MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        animate().cancel(); visibility = GONE
        return false
    }
}
