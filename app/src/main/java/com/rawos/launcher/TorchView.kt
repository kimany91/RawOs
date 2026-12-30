package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A small sign to touch. */
@SuppressLint("ViewConstructor")
class Sign(c: Context, private val glyph: Glyph, what: Int, private val tone: () -> Int) : View(c) {
    private val paint = Paint()
    init { contentDescription = c.getString(what); isClickable = true; isFocusable = true }
    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    override fun onDraw(canvas: Canvas) {
        paint.color = if (isPressed) Skin.mark else tone()
        glyph.draw(canvas, width / 2f, height / 2f, context.dp(13.5f), paint)
    }
}

/** A plate with words on it. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class Slab(c: Context) : TextView(c) {
    /** The one thing to do on the screen. */
    var strong = true
        set(v) { field = v; setTextColor(if (v) Skin.bg else Skin.dim); invalidate() }
    private val plate = Plate(c)
    private val area = RectF()

    init {
        typeface = Skin.monoBold; textSize = 12f; gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        setPadding(c.dp(14), 0, c.dp(14), c.dp(2))
        isClickable = true; isFocusable = true
    }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    override fun onDraw(canvas: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        plate.draw(canvas, area, if (strong) Skin.fg else Skin.tile, isPressed && isEnabled)
        plate.outline(canvas, false)
        super.onDraw(canvas)
    }
}

/** One promise on the whole screen: its torch, its count, its month, and the oath that feeds it. */
@SuppressLint("ViewConstructor")
class TorchView(c: Context, val task: Task) : FrameLayout(c) {
    var onSwear: () -> Unit = {}
    var onMenu: () -> Unit = {}
    var onPin: () -> Unit = {}

    var fire = task.fire(LocalDateTime.now()); private set
    private val title = TextView(c).apply { typeface = Skin.dots; textSize = 26f; isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
    val button = Slab(c)
    val pin = Sign(c, Glyph.PIN, R.string.tk_pin) { if (task.pinned) Skin.accent else Skin.dim }
    private val more = Sign(c, Glyph.MORE, R.string.tk_more) { Skin.dim }
    private val before = Sign(c, Glyph.LEFT, R.string.tk_before) { if (month > YearMonth.from(task.created)) Skin.dim else Skin.line }
    private val after = Sign(c, Glyph.RIGHT, R.string.tk_after) { if (month < YearMonth.now()) Skin.dim else Skin.line }

    private val bold = Skin.text(Skin.monoBold, c.sp(11f))
    private val mono = Skin.text(Skin.mono, c.sp(9.5f))
    private val tiny = Skin.text(Skin.mono, c.sp(9f), Paint.Align.CENTER)
    private val ink = Paint()
    private val flame = Flame(31, 46)
    private val spark = Flame(11, 13)
    private val board = Board(5 * Dots.ADVANCE)

    // Places, all from arrange()
    private var top = 0
    private var bottom = 0
    private val m = c.dp(24f)
    private var cell = 0f
    private var row = 0f
    /** Middle of the torch, and where its fire starts. */
    var hearth = 0f; private set
    private var foot = 0f
    private var monthTop = 0f

    /** Seconds, for everything that moves. */
    private var t = task.id * 3.7f
    private val power = Spring(9f, 0.42f)
    /** Seconds since the oath. Negative when there is nothing to celebrate. */
    private var since = -1f
    private var blown = false
    /** An ember on its way to today's square, and the square catching fire. */
    private var landed = true
    private val pop = Spring(16f, 0.4f).apply { at = 1f; to = 1f }
    var month: YearMonth = YearMonth.now(); private set
    private var present = month
    /** Sideways push on the flame, in cells, while the page moves. */
    var wind = 0f

    val celebrating get() = since >= 0
    private val sparks = Sparks()

    init {
        setWillNotDraw(false)
        clipChildren = false
        title.text = task.title
        addView(title); addView(pin); addView(more); addView(before); addView(after); addView(button)
        button.setOnClickListener { if (fire.canSwear) onSwear() }
        pin.setOnClickListener { onPin() }
        more.setOnClickListener { onMenu() }
        before.setOnClickListener { flip(-1) }
        after.setOnClickListener { flip(1) }
        refresh()
        board.settle()
        power.rest()
    }

    // ---- State ----------------------------------------------------------------------------

    private fun strength(e: Float) = if (e <= 0f) 0f else 0.2f + 0.8f * e

    /** The time has passed or the promise has changed. */
    fun refresh() {
        // A new month begins under our eyes
        if (YearMonth.now() != present) { present = YearMonth.now(); month = present }
        fire = task.fire(LocalDateTime.now())
        title.text = task.title
        if (!celebrating) { power.to = strength(fire.energy); board.text = fire.streak.toString() }
        title.setTextColor(Skin.fg)
        val sworn = LocalDate.now() in task.done
        button.strong = fire.canSwear
        button.isEnabled = fire.canSwear
        button.text = when {
            fire.canSwear -> context.getString(R.string.tk_swear, task.oath).uppercase()
            sworn -> context.getString(R.string.tk_sworn, day(fire.next)).uppercase()
            else -> context.getString(R.string.tk_wait, day(fire.next)).uppercase()
        }
        val left = left()
        contentDescription = "${task.title}, ${words(context, task.cadence)}, ${context.getString(R.string.tk_streak)} ${fire.streak}, ${left ?: context.getString(R.string.tk_out)}"
        invalidate()
        for (v in listOf(pin, more, before, after)) v.invalidate()
    }

    /** What is left before it goes out, in the most telling unit. */
    private fun left(): String? {
        if (!fire.alive) return null
        val end = fire.deadline.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val min = max(0, (end - System.currentTimeMillis()) / 60000).toInt()
        return when {
            min >= 48 * 60 -> context.getString(R.string.tk_days, min / 1440)
            min >= 60 -> context.getString(R.string.tk_hours, min / 60, min % 60)
            else -> context.getString(R.string.tk_minutes, min)
        }
    }

    private fun day(d: LocalDate): String {
        val here = Locale.getDefault()
        val away = d.toEpochDay() - LocalDate.now().toEpochDay()
        return when {
            away == 1L -> context.getString(R.string.tk_tomorrow)
            away < 7 -> d.dayOfWeek.getDisplayName(TextStyle.FULL, here)
            else -> "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, here)}"
        }
    }

    private fun flip(by: Long) {
        val to = month.plusMonths(by)
        if (to < YearMonth.from(task.created) || to > YearMonth.now()) return
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        month = to
        turned = 0f
        turning = by.toFloat()
        animate(0f, 1f, 240, { turned = it; invalidate() })
        before.invalidate(); after.invalidate()
    }
    private var turned = 1f
    private var turning = 0f

    // ---- The oath -------------------------------------------------------------------------

    /**
     * The flame holds its breath, then blows up: it shoots past its full size, a wave runs through
     * the dots, embers fly everywhere, the count goes up, and one ember sets today on fire.
     */
    fun celebrate() {
        month = YearMonth.now()
        if (!ValueAnimator.areAnimatorsEnabled() || height == 0) { refresh(); power.rest(); board.settle(); return }
        since = 0f; blown = false; landed = false
        power.to = 0.1f
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        refresh()
    }

    /** A new torch catches fire. */
    fun light() {
        if (!ValueAnimator.areAnimatorsEnabled()) { refresh(); power.rest(); board.settle(); return }
        power.at = 0f; power.speed = 0f
        since = 0f; blown = false; landed = true
        refresh()
    }

    private fun blow() {
        blown = true
        power.at = max(power.at, 0.3f); power.speed = 9f; power.to = strength(fire.energy)
        board.text = fire.streak.toString()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        for (d in longArrayOf(60, 120, 190, 280, 400)) postDelayed({ performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }, d)
        repeat(130) {
            val a = (Math.random() * PI).toFloat(); val v = context.dp(120f + 420f * Math.random().toFloat())
            sparks.add(width / 2f + cos(a) * cell * 5, hearth - sin(a) * cell * 8, cos(a) * v * 0.8f, -sin(a) * v - context.dp(80f), 0.7f + Math.random().toFloat() * 1.3f, cell * (0.35f + 0.6f * Math.random().toFloat()), (Math.random() * 3).toInt() + 1)
        }
    }

    private fun land() {
        landed = true
        pop.at = 2.4f; pop.speed = 0f; pop.to = 1f
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        place(LocalDate.now())?.let { (x, y) -> repeat(16) { val a = Math.random().toFloat() * 6.28f; val v = context.dp(40f + 90f * Math.random().toFloat()); sparks.add(x, y, cos(a) * v, sin(a) * v - context.dp(30f), 0.5f, cell * 0.4f, 1 + it % 3) } }
    }

    /** One step of [dt] seconds. */
    fun frame(dt: Float) {
        if (height == 0) return
        t += dt * (0.75f + 0.35f * power.at.coerceIn(0f, 2f))
        if (since >= 0) {
            since += dt
            if (!blown && since > INHALE) blow()
            if (!landed && since > INHALE + FLIGHT_AT + FLIGHT) land()
            if (since > 3.4f) { since = -1f; refresh() }
        }
        power.advance(dt)
        if (power.at < 0f) { power.at = 0f; power.speed = 0f }
        if (power.at > 1.75f) { power.at = 1.75f; power.speed = min(0f, power.speed) }
        pop.advance(dt)
        board.step(dt)
        // A few embers at any time, smoke when there is nothing left to burn
        val p = power.at
        if (Math.random() < dt * (1.2f + 7f * p)) {
            if (p > 0.05f) sparks.add(width / 2f + cell * (Math.random().toFloat() - 0.5f) * 9 * p, hearth - cell * 20 * p * (0.3f + 0.6f * Math.random().toFloat()), 0f, -context.dp(38f + 40f * p), 0.8f + Math.random().toFloat(), cell * (0.25f + 0.25f * Math.random().toFloat()), 1)
            else if (!celebrating) sparks.add(width / 2f + cell * (Math.random().toFloat() - 0.5f) * 3, hearth, 0f, -context.dp(20f), 2.6f, cell * 0.34f, SMOKE)
        }
        sparks.step(dt)
        invalidate()
    }

    // ---- Places ---------------------------------------------------------------------------

    fun setInsets(t: Int, b: Int) { if (top != t || bottom != b) { top = t; bottom = b; requestLayout() } }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        arrange(measuredWidth, measuredHeight)
        fun exact(v: View, w: Float, h: Float) = v.measure(MeasureSpec.makeMeasureSpec(w.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h.toInt(), MeasureSpec.EXACTLY))
        exact(title, measuredWidth - 2 * m - context.dp(100f), context.dp(36f))
        exact(button, measuredWidth - 2 * m, context.dp(54f))
        for (s in listOf(pin, more, before, after)) exact(s, context.dp(44f), context.dp(40f))
    }

    private fun arrange(w: Int, h: Int) {
        val room = h - top - bottom
        row = if (room < context.dp(680f)) context.dp(25f) else context.dp(29f)
        foot = h - bottom - context.dp(14f) - context.dp(54f)
        monthTop = foot - context.dp(12f) - 6 * row - context.dp(16f) - context.dp(30f)
        val ceiling = top + context.dp(84f)
        cell = ((monthTop - context.dp(6f) - ceiling) / 49f).coerceIn(1f, min(context.dp(6.4f), w / 46f))
        hearth = monthTop - context.dp(6f) - HANDLE.size * cell
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        fun put(v: View, x: Float, y: Float) = v.layout(x.toInt(), y.toInt(), x.toInt() + v.measuredWidth, y.toInt() + v.measuredHeight)
        put(title, m, top + context.dp(6f))
        put(button, m, foot)
        val edge = context.dp(15f)
        put(pin, m - edge, top + context.dp(62f))
        put(more, m - edge + context.dp(38f), top + context.dp(62f))
        put(after, width - m + edge - after.measuredWidth, monthTop - context.dp(12f))
        put(before, width - m + edge - after.measuredWidth - context.dp(40f), monthTop - context.dp(12f))
    }

    /** Middle of the square of [d] in the month on screen. */
    private fun place(d: LocalDate): Pair<Float, Float>? {
        if (YearMonth.from(d) != month) return null
        val n = d.dayOfMonth - 1 + month.atDay(1).dayOfWeek.value - 1
        val step = (width - 2 * m) / 7
        return m + (n % 7 + 0.5f) * step to monthTop + context.dp(46f) + (n / 7 + 0.5f) * row
    }

    // ---- Drawing --------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val p = power.at
        val blast = if (blown && since >= 0) since - INHALE else -1f
        val shaken = blast in 0f..0.8f
        if (shaken) { canvas.save(); val a = context.dp(7f) * exp(-blast * 6); canvas.translate(a * sin(blast * 83), a * cos(blast * 71)) }

        air(canvas, p, blast)
        handle(canvas)
        flame.draw(canvas, width / 2f, hearth + cell * 0.6f, cell, t, p, 30f, 18f, wind)

        // Words
        fun Paint.say(s: String, x: Float, y: Float, c: Int, side: Paint.Align = Paint.Align.LEFT) { color = c; textAlign = side; canvas.drawText(s, x, y, this) }
        mono.say(words(context, task.cadence).uppercase(), m, top + context.dp(54f), Skin.dim)
        val dot = context.dp(5f)
        board.draw(canvas, width - m - board.wide * dot, top + context.dp(8f), dot, if (fire.streak > 0 || celebrating) Skin.fg else Skin.dim)
        mono.say(context.getString(R.string.tk_streak).uppercase(), width - m, top + context.dp(57f), Skin.mark, Paint.Align.RIGHT)
        val low = hearth + cell * 13
        val left = left()
        mono.say(context.getString(if (left != null) R.string.tk_ends else R.string.tk_out).uppercase(), m, low, if (left != null) Skin.dim else Skin.alert)
        bold.say((left ?: context.getString(R.string.tk_again)).uppercase(), m, low + context.dp(16f), Skin.fg)
        mono.say(context.getString(R.string.tk_best).uppercase(), width - m, low, Skin.dim, Paint.Align.RIGHT)
        bold.say(fire.best.toString(), width - m, low + context.dp(16f), Skin.fg, Paint.Align.RIGHT)

        month(canvas)
        if (shaken) canvas.restore()
    }

    /** What flies goes over everything, buttons included. */
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        sparks.draw(canvas)
        val u = (since - INHALE - FLIGHT_AT) / FLIGHT
        if (u !in 0f..1f || !blown || landed) return
        val (x, y) = place(LocalDate.now()) ?: return
        val x0 = width / 2f; val y0 = hearth - cell * 14
        // Up first, then down onto its square, with a tail
        for (k in 0..7) {
            val v = smooth((u - k * 0.035f).coerceIn(0f, 1f))
            val cx = lerp(x0, x, v); val cy = lerp(y0, y, v) - sin(PI * v).toFloat() * context.dp(70f)
            val h = cell * (1.1f - k * 0.12f) / 2 * 1.5f
            ink.color = Heat[if (k < 2) 3 else if (k < 5) 2 else 1]
            canvas.drawRect(cx - h, cy - h, cx + h, cy + h, ink)
        }
    }

    /** The dots behind everything take the light of the fire, and carry the wave of the blast. */
    private fun air(canvas: Canvas, p: Float, blast: Float) {
        val step = context.dp(13f)
        val cx = width / 2f; val cy = hearth - cell * 9 * max(0.4f, p)
        val far = cell * 26 * (0.35f + 0.65f * p)
        val flicker = 0.86f + 0.28f * Noise.of(t * 5, 3f)
        val wave = blast * context.dp(760f)
        val force = if (blast >= 0) (1 - blast / 0.95f).coerceAtLeast(0f) else 0f
        val from = top + context.dp(100f); val to = if (blast >= 0) height.toFloat() else monthTop - context.dp(4f)
        val columns = ((width - context.dp(12f)) / step).toInt()
        // A wall of fire goes up the whole screen and burns down again
        val rise = if (blast in 0f..WALL) smooth((blast / 0.38f).coerceAtMost(1f)) * (1 - smooth(((blast - 0.6f) / (WALL - 0.6f)).coerceIn(0f, 1f))) else 0f
        val x0 = (width - (columns - 1) * step) / 2
        var y = if (blast >= 0) top + context.dp(4f) else from
        while (y < to) {
            for (i in 0 until columns) {
                val x = x0 + i * step
                val d = hypot(x - cx, (y - cy) * 0.86f)
                val glow = if (p > 0.02f) exp(-(d / far) * (d / far) * 1.6f) * min(1f, p) * flicker else 0f
                val ring = if (force > 0f) force * max(0f, 1 - abs(d - wave) / context.dp(56f)) else 0f
                if (rise > 0f) {
                    val v = (height - y) / height
                    val side = abs(x - cx) / cx
                    val n = Noise.of(i * 0.34f, y / step * 0.2f + t * 5.5f) * 0.65f + Noise.of(i * 0.8f + 9, y / step * 0.42f + t * 9f) * 0.35f
                    val heat = (rise * (0.72f + 0.45f * side) - v) * 2.1f + (n - 0.5f) * 1.5f * min(1f, rise * 3)
                    if (heat > 0.06f) {
                        val h = step * 0.46f * min(1f, 0.25f + heat * 1.1f)
                        ink.color = Heat[if (heat > 1.95f) 3 else if (heat > 1.2f) 2 else if (heat > 0.25f) 1 else 0]
                        canvas.drawRect(x - h, y - h, x + h, y + h, ink)
                        continue
                    }
                }
                val light = min(1f, glow + ring)
                if (light < 0.02f && (y < from || y > monthTop - context.dp(4f))) continue
                val h = context.dp(0.75f + 2.3f * light)
                ink.color = Heat.mix(Skin.line, if (ring > 0.5f) Heat[2] else Skin.accent, light * 1.25f)
                canvas.drawRect(x - h, y - h, x + h, y + h, ink)
            }
            y += step
        }
    }

    private fun handle(canvas: Canvas) {
        val gap = cell * 0.06f
        HANDLE.forEachIndexed { j, wide ->
            for (i in 0 until wide) {
                val x = width / 2f + (i - wide / 2f) * cell; val y = hearth + j * cell
                val shade = (i + 0.5f) / wide
                ink.color = if (j == BAND) Skin.accent else Heat.mix(Skin.fg, Skin.line, 0.12f + 0.7f * shade + if (j in 1..2) 0.1f else 0f)
                canvas.drawRect(x + gap, y + gap, x + cell - gap, y + cell - gap, ink)
            }
        }
    }

    private fun month(canvas: Canvas) {
        val here = Locale.getDefault()
        bold.color = Skin.fg; bold.textAlign = Paint.Align.LEFT
        canvas.drawText("${month.month.getDisplayName(TextStyle.FULL_STANDALONE, here)} ${month.year}".uppercase(), m, monthTop + context.dp(12f), bold)
        val step = (width - 2 * m) / 7
        for (d in DayOfWeek.entries) {
            tiny.color = Skin.dim
            canvas.drawText(d.getDisplayName(TextStyle.NARROW_STANDALONE, here).uppercase(), m + (d.value - 0.5f) * step, monthTop + context.dp(36f), tiny)
        }
        val today = LocalDate.now()
        val slip = (1 - turned) * turning * context.dp(40f)
        val c = row / 11.5f
        for (n in 1..month.lengthOfMonth()) {
            val d = month.atDay(n)
            val (x, y) = place(d)!!.let { it.first + slip to it.second }
            when {
                d in task.done && (d != today || landed) -> {
                    val k = if (d == today) pop.at.coerceAtLeast(0.2f) else 1f
                    ink.color = Skin.accent; ink.alpha = (40 * turned).toInt()
                    val h = row * 0.43f * min(1.25f, k)
                    canvas.drawRect(x - h, y - h, x + h, y + h, ink)
                    spark.draw(canvas, x, y + row * 0.36f, c * k, t * 0.8f + n * 1.7f, 1f, 9.6f, 8f, 0f, turned)
                }
                d in fire.missed -> {
                    ink.color = Skin.alert; ink.alpha = (255 * turned).toInt()
                    val q = context.dp(2.1f)
                    for (k in -2..2) for (s in intArrayOf(1, -1)) { if (k == 0 && s < 0) continue; val px = x + k * q * 1.15f; val py = y + s * k * q * 1.15f; canvas.drawRect(px - q / 2, py - q / 2, px + q / 2, py + q / 2, ink) }
                }
                else -> {
                    val rule = (task.eras.floorEntry(d) ?: task.eras.firstEntry()!!).value
                    val quiet = d < task.created.toLocalDate() || (rule.kind == Cadence.Kind.DAYS && !rule.on(d))
                    tiny.color = if (d == today) Skin.fg else if (quiet) Heat.mix(Skin.line, Skin.dim, 0.35f) else Skin.dim
                    tiny.alpha = (255 * turned).toInt()
                    canvas.drawText(n.toString(), x, y - (tiny.ascent() + tiny.descent()) / 2, tiny)
                }
            }
            if (d == today) {
                ink.color = Skin.accent
                val h = row * 0.43f; val q = context.dp(1.3f)
                canvas.drawRect(x - h, y - h, x + h, y - h + q, ink); canvas.drawRect(x - h, y + h - q, x + h, y + h, ink)
                canvas.drawRect(x - h, y - h, x - h + q, y + h, ink); canvas.drawRect(x + h - q, y - h, x + h, y + h, ink)
            }
        }
    }

    /** Embers and smoke. */
    private inner class Sparks {
        private val x = FloatArray(MOST); private val y = FloatArray(MOST); private val vx = FloatArray(MOST); private val vy = FloatArray(MOST)
        private val life = FloatArray(MOST); private val age = FloatArray(MOST); private val size = FloatArray(MOST); private val kind = IntArray(MOST)
        private var next = 0

        fun add(px: Float, py: Float, pvx: Float, pvy: Float, long: Float, big: Float, k: Int) {
            val i = next; next = (next + 1) % MOST
            x[i] = px; y[i] = py; vx[i] = pvx; vy[i] = pvy; life[i] = long; age[i] = 0f; size[i] = big; kind[i] = k
        }

        fun step(dt: Float) {
            val drag = exp(-1.9f * dt)
            for (i in 0 until MOST) {
                if (age[i] >= life[i]) continue
                age[i] += dt
                vx[i] = vx[i] * drag + (Noise.of(y[i] / context.dp(38f), i * 0.7f + t) - 0.5f) * context.dp(260f) * dt
                vy[i] = if (vy[i] < -context.dp(60f)) vy[i] * drag else vy[i] - context.dp(6f) * dt
                x[i] += vx[i] * dt; y[i] += vy[i] * dt
            }
        }

        fun draw(canvas: Canvas) {
            for (i in 0 until MOST) {
                if (age[i] >= life[i]) continue
                val u = age[i] / life[i]
                val h = size[i] / 2 * (if (kind[i] == SMOKE) 0.7f + u else 1 - 0.5f * u)
                ink.color = if (kind[i] == SMOKE) Skin.dim else Heat[max(1, kind[i] - (u * 2).toInt())]
                ink.alpha = (255 * (1 - u) * if (kind[i] == SMOKE) 0.5f else 1f).toInt()
                canvas.drawRect(x[i] - h, y[i] - h, x[i] + h, y[i] + h, ink)
            }
        }
    }

    companion object {
        private const val INHALE = 0.2f
        private const val FLIGHT_AT = 0.75f
        private const val FLIGHT = 0.5f
        private const val MOST = 220
        /** Seconds the wall of fire lasts. */
        private const val WALL = 1.55f
        private const val SMOKE = 9
        /** Squares in each line of the torch, from the bowl down. */
        private val HANDLE = intArrayOf(13, 13, 11, 9, 7, 5, 5, 5, 5, 5, 5, 5, 5, 5, 3, 3)
        private const val BAND = 4

        /** The cadence as it is said. */
        fun words(c: Context, r: Cadence): String = when {
            r == Cadence.DAILY -> c.getString(R.string.tk_daily)
            r.kind == Cadence.Kind.DAYS -> DayOfWeek.entries.filter { r.n shr (it.value - 1) and 1 == 1 }.joinToString(" · ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()).trimEnd('.') }
            r.kind == Cadence.Kind.WEEK -> c.getString(R.string.tk_weekly, r.n)
            else -> c.getString(R.string.tk_monthly, r.n)
        }
    }
}
