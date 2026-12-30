package com.rawos.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Memento mori: a whole life in weeks, this year in days, today in minutes. Opened by the
 * clock, it grows out of it and goes back into it.
 */
class MementoActivity : Activity() {
    private lateinit var memento: Memento

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = Prefs(this)
        Skin.load(this)
        Skin.dark = prefs.dark
        Skin.chosen = prefs.accent
        val b = intent.sourceBounds
        memento = Memento(this, prefs, b?.let { RectF(it) }) { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }
        setContentView(memento)
        @Suppress("DEPRECATION")
        run {
            var ui = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (!Skin.dark) ui = ui or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = ui
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            memento.setOnApplyWindowInsetsListener { _, i -> memento.setInsets(i.stableInsetTop, i.stableInsetBottom); i }
        }
    }

    override fun onResume() { super.onResume(); memento.awake(true) }
    override fun onPause() { memento.awake(false); super.onPause() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = memento.back()
}

/** The whole screen. [from] is what it grows out of. */
class Memento(c: Context, private val prefs: Prefs, private var from: RectF?, private val onEnd: () -> Unit) : FrameLayout(c) {
    val grid = MementoGrid(c)
    val front = MementoFront(c, grid)
    private val names = listOf(R.string.mm_life, R.string.mm_year, R.string.mm_day)
    private val tabs = names.mapIndexed { i, s -> word(s, 11f, Skin.monoBold).apply { gravity = Gravity.CENTER; setOnClickListener { grid.goTo(i) } } }
    private val born = word(null, 11f, Skin.monoBold).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; setOnClickListener { edit() } }

    // Date of birth
    private val thisYear = LocalDate.now().year
    val day = Wheel(c, 2, 0.25f) { "%02d".format(Locale.ROOT, it + 1) }
    val month = Wheel(c, 4, 0.25f) { Month.of(it + 1).getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase().trimEnd('.').take(4) }
    val year = Wheel(c, 4, 0.6f) { "${FIRST + it}" }
    private val title = word(R.string.mm_birth, 0f, Skin.dots)
    private val wheels = LinearLayout(c)
    private var hope = prefs.hope
    private val expect = word(null, 11.5f, Skin.mono)
    private val less = Key(c, false).apply { label = "−"; setOnClickListener { hope(-5) } }
    private val more = Key(c, false).apply { label = "+"; setOnClickListener { hope(5) } }
    val start = Key(c, true).apply { label = c.getString(R.string.mm_start); setOnClickListener { confirm() } }
    private val note = word(R.string.src_hint, 9.5f, Skin.mono)
    private val hopes = LinearLayout(c)
    val picker = LinearLayout(c)

    private var top = 0
    private var bottom = 0
    private var open = 0f
    private var begun = false
    private var closing = false
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)
    private val editing get() = picker.visibility == VISIBLE
    private val rest get() = listOf(title, hopes, start, note)

    init {
        // Arrived with a keyboard, the whole screen would turn grey
        defaultFocusHighlightEnabled = false
        setWillNotDraw(false)
        isClickable = true // nothing goes through to the home screen
        // Drawn before the first layout: what it grows out of, as it was
        grid.onClose = ::close
        addView(grid, LayoutParams(-1, -1))
        addView(front, LayoutParams(-1, -1))
        tabs.forEach { addView(it, LayoutParams(-2, context.dp(48), Gravity.BOTTOM)) }
        addView(born, LayoutParams(-2, context.dp(48), Gravity.TOP or Gravity.END))

        title.gravity = Gravity.CENTER
        title.setLineSpacing(0f, 1.05f)
        note.gravity = Gravity.CENTER
        wheels.gravity = Gravity.CENTER
        listOf(day, month, year).forEach { wheels.addView(it) }
        hopes.gravity = Gravity.CENTER_VERTICAL
        hopes.addView(expect, LinearLayout.LayoutParams(0, -2, 1f))
        hopes.addView(less, LinearLayout.LayoutParams(c.dp(44), c.dp(40)))
        hopes.addView(more, LinearLayout.LayoutParams(c.dp(44), c.dp(40)).apply { leftMargin = c.dp(10) })
        less.contentDescription = c.getString(R.string.mm_less); more.contentDescription = c.getString(R.string.mm_more)
        picker.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = INVISIBLE
            addView(title, LinearLayout.LayoutParams(-1, -2))
            addView(wheels, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(28); bottomMargin = c.dp(28) })
            addView(hopes, LinearLayout.LayoutParams(-1, -2))
            addView(start, LinearLayout.LayoutParams(-1, c.dp(54)).apply { topMargin = c.dp(18) })
            addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(16) })
        }
        addView(picker, LayoutParams(-1, -1))
        year.count = thisYear - FIRST + 1
        month.count = 12
        day.count = 31
        listOf(month, year).forEach { it.onChange = { day.count = YearMonth.of(FIRST + year.value, month.value + 1).lengthOfMonth() } }
        hope(0)
        front.onScale = { s -> tabs.forEachIndexed { i, t -> t.setTextColor(if (abs(s - i) < 0.5f) Skin.fg else Skin.dim); t.alpha = front.shown }; born.alpha = front.shown }
        front.shown = 0f
    }

    private fun word(s: Int?, size: Float, face: android.graphics.Typeface) = TextView(context).apply {
        if (s != null) setText(s)
        typeface = face; textSize = size; includeFontPadding = false
        setTextColor(if (face === Skin.dots) Skin.fg else Skin.dim)
    }

    private fun hope(by: Int) {
        hope = (hope + by).coerceIn(50, 120)
        expect.text = context.getString(R.string.mm_hope, hope)
    }

    fun setInsets(t: Int, b: Int) { if (t != top || b != bottom) { top = t; bottom = b; fitted = 0; requestLayout() } }
    fun awake(on: Boolean) { front.awake = on; if (on) grid.refresh() }

    /** Size the pieces were arranged for. Before they are measured, or they would keep the old one. */
    private var fitted = 0

    override fun onMeasure(w: Int, h: Int) {
        val pw = MeasureSpec.getSize(w); val ph = MeasureSpec.getSize(h)
        if (pw > 0 && ph > 0 && fitted != pw * 31 + ph) { fitted = pw * 31 + ph; arrange(pw, ph) }
        super.onMeasure(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (!begun) { begun = true; post(::begin) }
    }

    private fun arrange(w: Int, h: Int) {
        val m = context.dp(28)
        front.place(m.toFloat(), top + context.dp(20f), w - m.toFloat(), h - bottom - context.dp(14f))
        grid.setArea(m.toFloat(), front.floor + context.dp(18f), w - m.toFloat(), h - bottom - context.dp(66f))
        val third = (w - 2 * m) / 3
        tabs.forEachIndexed { i, t ->
            t.layoutParams = (t.layoutParams as LayoutParams).apply { width = third; gravity = Gravity.BOTTOM or Gravity.START; leftMargin = m + i * third; bottomMargin = bottom + context.dp(14) }
        }
        born.layoutParams = (born.layoutParams as LayoutParams).apply { topMargin = top + context.dp(4); rightMargin = m }
        val dot = ((w - 2 * m) / (10 * Dots.ADVANCE + 2 * GAP)).toFloat()
        listOf(day, month, year).forEachIndexed { i, v -> v.dot = dot; (v.layoutParams as LinearLayout.LayoutParams).leftMargin = if (i > 0) (GAP * dot).toInt() else 0; v.requestLayout() }
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, max(1f, (dot * 0.6f).toInt().toFloat()) * Dots.EM)
        picker.setPadding(m, top, m, bottom)
    }

    // ---- In and out -----------------------------------------------------------------------

    private fun source() = from ?: RectF(width * 0.4f, height / 2f - width * 0.1f, width * 0.6f, height / 2f + width * 0.1f)

    /** The sixty squares around the clock. */
    private fun rim(): FloatArray {
        val r = source()
        val pad = min(context.dp(11.5f), r.width() / 6)
        val w = r.width() - 2 * pad; val h = r.height() - 2 * pad
        return FloatArray(120) {
            val i = it / 2
            val k = i % 15 / 15f
            when (i / 15) {
                0 -> if (it % 2 == 0) k * w else 0f
                1 -> if (it % 2 == 0) w else k * h
                2 -> if (it % 2 == 0) w - k * w else h
                else -> if (it % 2 == 0) 0f else h - k * h
            } + pad + if (it % 2 == 0) r.left else r.top
        }
    }

    private fun begin() {
        animate(0f, 1f, 460, { open = it; invalidate() })
        val birth = prefs.birth
        if (birth == null) {
            grid.hide()
            picker.visibility = VISIBLE
            day.arrive(0, 7, 120); month.arrive(0, -6, 220); year.arrive(2000 - FIRST, 18, 320)
            enter(160)
        } else live(birth, rim(), context.dp(3f), 120, false)
    }

    /** Everything but the wheels comes up, one after the other. */
    private fun enter(wait: Long) {
        wheels.alpha = 1f
        for ((i, v) in rest.withIndex()) {
            v.alpha = 0f
            animate(0f, 1f, 420, { v.alpha = it; v.translationY = (1 - it) * context.dp(26f) }).startDelay = wait + 70L * i
        }
    }

    private fun live(birth: LocalDate, dots: FloatArray, side: Float, wait: Long, slow: Boolean) {
        born.text = birth.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(Locale.getDefault()))
        born.contentDescription = context.getString(R.string.mm_edit, born.text)
        grid.scale = 0f
        grid.setLife(Life(birth, prefs.hope))
        grid.arrive(dots, side, wait, slow) { front.shown = min(1f, grid.run * 6) }
    }

    private fun date(): LocalDate = LocalDate.of(FIRST + year.value, month.value + 1, day.value + 1)

    /** The dots of the chosen date, on this screen. */
    private fun ink() = listOf(day, month, year).flatMap { w ->
        val at = android.graphics.Rect(0, 0, w.width, w.height)
        offsetDescendantRectToMyCoords(w, at)
        w.dots().mapIndexed { i, v -> v + if (i % 2 == 0) at.left else at.top }
    }.toFloatArray()

    private fun confirm() {
        if (!editing || grid.busy) return
        val d = date()
        if (d > LocalDate.now()) { // spins back to today
            LocalDate.now().let { month.spin(it.monthValue - 1); day.spin(it.dayOfMonth - 1) }
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            return
        }
        prefs.birth = d; prefs.hope = hope
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val dots = ink()
        wheels.alpha = 0f
        for (v in rest) animate(v.alpha, 0f, 180, { v.alpha = it; v.translationY = -(1 - it) * context.dp(12f) })
        postDelayed({ picker.visibility = INVISIBLE }, 190)
        live(d, dots, day.dot * 0.9f, 60, true)
    }

    /** The squares become the date again. */
    fun edit() {
        val b = prefs.birth ?: return
        if (editing || closing || grid.busy) return
        year.arrive(b.year - FIRST, 0, 0); month.arrive(b.monthValue - 1, 0, 0)
        day.count = b.lengthOfMonth(); day.arrive(b.dayOfMonth - 1, 0, 0)
        hope = prefs.hope; hope(0)
        val shown = front.shown
        grid.leave(ink(), day.dot * 0.9f, 620, { front.shown = shown * max(0f, 1 - it * 4) }) {
            picker.visibility = VISIBLE
            grid.hide()
            enter(0)
        }
    }

    fun back() {
        if (closing) return
        val b = prefs.birth
        if (editing && b != null) {
            for (v in rest) v.alpha = 0f
            picker.visibility = INVISIBLE
            live(b, ink(), day.dot * 0.9f, 0, false)
        } else close()
    }

    fun close() {
        if (closing) return
        closing = true
        val o = open; val shown = front.shown
        if (editing) { animate(o, 0f, 340, { open = it; picker.alpha = max(0f, it * 2 - 1); invalidate() }, onEnd); return }
        grid.leave(rim(), context.dp(3f), 460, {
            front.shown = shown * max(0f, 1 - it * 5)
            open = o * (1 - smooth(((it - 0.25f) / 0.75f).coerceIn(0f, 1f)))
            invalidate()
        }, onEnd)
    }

    override fun onDraw(canvas: Canvas) {
        val r = source()
        plate.color = android.animation.ArgbEvaluator().evaluate(open, Skin.tile, Skin.bg) as Int
        val round = context.dp(5f) * (1 - open)
        canvas.drawRoundRect(lerp(r.left, 0f, open), lerp(r.top, 0f, open), lerp(r.right, width.toFloat(), open), lerp(r.bottom, height.toFloat(), open), round, round, plate)
    }

    private companion object {
        const val FIRST = 1900
        /** Dots between two wheels. */
        const val GAP = 4
    }
}

/** Numbers, words and marks above the squares. */
class MementoFront(c: Context, private val grid: MementoGrid) : View(c) {
    var onScale: (Float) -> Unit = {}
    var shown = 1f
    var awake = false
        set(v) { field = v; removeCallbacks(frame); if (v) postOnAnimation(frame) }
    /** Bottom of the numbers. */
    var floor = 0f; private set

    private val frame = Runnable { frame() }
    private var last = 0L
    private var minute = -1
    private var l = 0f
    private var t = 0f
    private var r = 0f
    private var b = 0f
    private var dot = 1f
    /** How lit each dot of the display is. */
    private val lit = FloatArray(LINES * COLUMNS)
    private val want = BooleanArray(lit.size)
    var number = ""; private set
    private val ink = Paint()
    private val ring = Paint().apply { style = Paint.Style.STROKE; strokeWidth = c.dp(1f) }
    private val bold = Skin.text(Skin.monoBold, c.sp(11f))
    private val mono = Skin.text(Skin.mono, c.sp(9.5f))
    private val big = Skin.text(Skin.monoBold, c.sp(12f), Paint.Align.CENTER)
    private val plate = Plate(c)
    private val area = RectF()
    private val share = DecimalFormat("0.00000000").apply { roundingMode = RoundingMode.DOWN }
    private val whole = NumberFormat.getIntegerInstance()

    init { isClickable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    fun place(l: Float, t: Float, r: Float, b: Float) {
        this.l = l; this.t = t; this.r = r; this.b = b
        dot = max(1f, ((r - l) / (COLUMNS - 1)).toInt().toFloat())
        floor = t + context.dp(30f) + 7 * dot + context.dp(42f)
        invalidate()
    }

    private fun frame() {
        if (!awake || !isAttachedToWindow) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        val dt = (now - last).coerceIn(1, 50) / 150f
        last = now
        val clock = LocalTime.now()
        if (clock.minute != minute) { minute = clock.minute; if (grid.atRest) grid.refresh() }
        grid.life?.let { write(it, clock) }
        for (i in lit.indices) lit[i] = if (want[i]) min(1f, lit[i] + dt) else max(0f, lit[i] - dt)
        onScale(grid.scale)
        invalidate()
        postOnAnimation(frame)
    }

    private fun write(life: Life, clock: LocalTime) {
        val s = when (grid.mode) {
            0 -> share.format(life.share(ZonedDateTime.now()) * 100 * grid.run)
            1 -> LocalDate.now().run { "$dayOfYear/${lengthOfYear()}" }
            else -> (86399 - clock.toSecondOfDay()).let { "%02d:%02d:%02d".format(Locale.ROOT, it / 3600, it / 60 % 60, it % 60) }
        }
        if (s == number) return
        number = s
        want.fill(false)
        s.forEachIndexed { i, ch ->
            // The lowest 7 lines above the baseline, and the tail of commas
            for (d in Dots.of(ch)) {
                val x = i * Dots.ADVANCE + d % Dots.ADVANCE; val y = d / Dots.ADVANCE - (Dots.ABOVE - 7)
                if (y in 0 until LINES && x < COLUMNS) want[y * COLUMNS + x] = true
            }
        }
    }

    /** Under the number: what it counts, what is gone, what is left. */
    private fun words(life: Life, mode: Int): Triple<String, String, String> {
        val today = LocalDate.now()
        fun s(id: Int, vararg a: Any) = context.getString(id, *a)
        return when (mode) {
            0 -> Triple(s(R.string.mm_of_life), s(R.string.mm_weeks, whole.format((ChronoUnit.DAYS.between(life.birth, today) / 7 * grid.run).toLong())), s(R.string.mm_left, whole.format(ChronoUnit.DAYS.between(today, life.end) / 7)))
            1 -> Triple(s(R.string.mm_of_year, today.year), s(R.string.mm_gone, today.dayOfYear * 100 / today.lengthOfYear()), s(R.string.mm_left, whole.format(today.lengthOfYear() - today.dayOfYear)))
            else -> LocalTime.now().toSecondOfDay().let { Triple(s(R.string.mm_of_day), s(R.string.mm_gone, it * 100 / 86400), s(R.string.mm_left, s(R.string.mm_minutes, whole.format(1439 - it / 60)))) }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val life = grid.life ?: return
        if (shown <= 0f) return
        fun Paint.tone(c: Int, a: Float) { color = c; alpha = (255 * a.coerceIn(0f, 1f) * shown).toInt() }

        bold.textAlign = Paint.Align.LEFT
        bold.tone(Skin.dim, 1f)
        canvas.drawText(context.getString(R.string.memento).uppercase(), l, t + context.dp(12f), bold)

        // The display: every dot swells or shrinks on its own
        val y0 = t + context.dp(30f)
        for (i in lit.indices) {
            val on = smooth(lit[i])
            if (on == 0f) continue
            val x = l + (i % COLUMNS + 0.5f) * dot; val y = y0 + (i / COLUMNS + 0.5f) * dot
            val h = dot * 0.45f * on
            ink.tone(Skin.fg, 1f)
            canvas.drawRect(x - h, y - h, x + h, y + h, ink)
        }

        val mode = grid.mode
        val near = 1 - 2.2f * abs(grid.scale - mode)
        val slip = (grid.scale - mode) * -context.dp(60f)
        val (what, gone, left) = words(life, mode)
        val y1 = y0 + 7 * dot + context.dp(22f)
        bold.tone(Skin.fg, near)
        canvas.drawText(what, l + slip, y1, bold)
        mono.textAlign = Paint.Align.LEFT; mono.tone(Skin.dim, near)
        canvas.drawText(gone, l + slip, y1 + context.dp(17f), mono)
        mono.textAlign = Paint.Align.RIGHT; mono.tone(Skin.mark, near)
        canvas.drawText(left, r + slip, y1 + context.dp(17f), mono)

        // Same red square as under the pages of the home screen
        val q = context.dp(5f)
        val third = (r - l) / 3
        val at = l + third * (grid.scale + 0.5f)
        val pull = abs(grid.scale - mode) * third * 0.5f
        ink.tone(Skin.accent, 1f)
        canvas.drawRect(at - q / 2 - pull / 2, b - q, at + q / 2 + pull / 2, b, ink)

        if (grid.atRest && grid.lens == 0f) beat(canvas)
        if (grid.lens > 0f && grid.aimed >= 0) tell(canvas, life)
    }

    /** The present beats like a heart, once a second. */
    private fun beat(canvas: Canvas) {
        val ms = (System.currentTimeMillis() % 1000).toFloat()
        val side = grid.side()
        for (start in floatArrayOf(0f, 190f)) {
            val u = (ms - start) / 620f
            if (u !in 0f..1f) continue
            val h = side / 2 + context.dp(if (start == 0f) 9f else 15f) * (1 - (1 - u) * (1 - u))
            ring.color = Skin.accent
            ring.alpha = (255 * (1 - u) * shown).toInt()
            canvas.drawRect(grid.nowX() - h, grid.nowY() - h, grid.nowX() + h, grid.nowY() + h, ring)
        }
    }

    /** What the square under the finger stands for. */
    private fun tell(canvas: Canvas, life: Life) {
        val i = grid.aimed
        val off = i - grid.nowIndex()
        fun sign(n: Int, s: String) = if (n == 0) context.getString(R.string.mm_now) else (if (n < 0) "−" else "+") + s
        val (one, two) = when (grid.mode) {
            0 -> life.start(i).run { "${month.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase().trimEnd('.')} $year" } to context.getString(R.string.mm_age, i / 52, i % 52 + 1)
            1 -> grid.day(i).run { "$dayOfMonth ${month.getDisplayName(TextStyle.FULL, Locale.getDefault()).uppercase()}" } to sign(off, context.getString(R.string.mm_days, abs(off)))
            else -> "%02d:%02d".format(Locale.ROOT, i / 60, i % 60) to sign(off, "%02d:%02d".format(Locale.ROOT, abs(off) / 60, abs(off) % 60))
        }
        val k = grid.lens
        mono.textAlign = Paint.Align.CENTER
        val w = max(big.measureText(one), mono.measureText(two)) + context.dp(28f)
        val h = context.dp(50f)
        val x = grid.lensX.coerceIn(l + w / 2, r - w / 2)
        val above = grid.lensY - context.dp(84f)
        val y = if (above - h / 2 > t) above else grid.lensY + context.dp(84f)
        val save = canvas.saveLayerAlpha(x - w, y - h, x + w, y + h, (255 * k).toInt())
        canvas.scale(lerp(0.8f, 1f, k), lerp(0.8f, 1f, k), x, grid.lensY)
        area.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        plate.draw(canvas, area, Skin.tile, false)
        big.color = Skin.fg
        canvas.drawText(one, x, y - context.dp(3f), big)
        mono.color = Skin.mark
        canvas.drawText(two, x, y + context.dp(13f), mono)
        plate.outline(canvas, false)
        canvas.restoreToCount(save)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (awake) postOnAnimation(frame) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(frame) }

    private companion object {
        const val LINES = 9
        /** Eleven characters: two digits, a comma and eight decimals. */
        const val COLUMNS = 11 * Dots.ADVANCE
    }
}
