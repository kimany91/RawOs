package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Time as squares, at three scales: the weeks of a life, the days of this year, the minutes
 * of today. Going from one to the next opens the squares: the weeks of this year break up
 * into its days, and today into its minutes. Everything is a function of [scale], so the
 * finger can stop half way or go back.
 */
class MementoGrid(c: Context) : View(c) {
    /** Where the squares of one scale stand, by their centre. */
    private class Plan(n: Int, val side: Float) {
        val x = FloatArray(n)
        val y = FloatArray(n)
        val size get() = x.size
        var now = 0
        val signs = ArrayList<Sign>()
    }
    private class Sign(val text: String, val x: Float, val y: Float)

    var onClose: () -> Unit = {}
    /** 0 for life, 1 for the year, 2 for the day, anything in between on the way. */
    var scale = 0f
        set(v) { field = v; invalidate() }
    val mode get() = Math.round(scale)
    var life: Life? = null; private set

    /** Which week each day comes from. */
    private var weekOf = IntArray(0)
    private var fromWeek = 0
    private var toWeek = 0
    private var plans = emptyList<Plan>()
    private var area = floatArrayOf(0f, 0f, 0f, 0f)
    private var today = LocalDate.now()

    // Arrival: squares come out of the dots of something else, then time runs up to now
    private var seeds = FloatArray(0)
    private var seedSide = 0f
    /** 0 while everything is still in the seeds, 1 once in place. */
    private var spread = 1f
    /** Part of the past already coloured. */
    var run = 1f; private set
    private var show: ValueAnimator? = null
    private var slide: ValueAnimator? = null

    // Touch
    private enum class Mode { NONE, SCALE, PULL, LENS }
    private var touch = Mode.NONE
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var from = 0f
    private var velocity: VelocityTracker? = null
    var lensX = 0f; private set
    var lensY = 0f; private set
    /** Strength of the magnifying glass under the finger. */
    var lens = 0f; private set
    /** Square under the glass. */
    var aimed = -1; private set
    private var lensMove: ValueAnimator? = null
    private var ringX = 0f
    private var ringY = 0f
    private var ring = 1f
    private val hold = Runnable { if (touch == Mode.NONE && atRest) { touch = Mode.LENS; aim(downX, downY); glass(1f) } }

    val atRest get() = spread == 1f && run == 1f && scale == mode.toFloat() && plans.isNotEmpty()
    val busy get() = show?.isRunning == true

    // Drawing in bulk: squares of the same colour, strength and size go together
    private val dot = Paint().apply { strokeCap = Paint.Cap.SQUARE; style = Paint.Style.STROKE }
    private val sign = Skin.text(Skin.mono, c.sp(7f))
    private val lots = arrayOfNulls<FloatArray>(COLOURS * ALPHAS * SIZES)
    private val filled = IntArray(lots.size)

    init { isClickable = true }

    // ---- Geometry -------------------------------------------------------------------------

    fun setLife(l: Life) { life = l; plan() }

    fun setArea(l: Float, t: Float, r: Float, b: Float) {
        if (area[0] == l && area[1] == t && area[2] == r && area[3] == b) return
        area = floatArrayOf(l, t, r, b)
        plan()
    }

    /** Called every minute. */
    fun refresh() { if (LocalDate.now() != today) plan() else plans.getOrNull(2)?.let { it.now = minute(); invalidate() } }

    private fun minute() = LocalTime.now().run { hour * 60 + minute }

    private fun plan() {
        val l = life ?: return
        val (x0, y0, x1, y1) = area
        val w = x1 - x0; val h = y1 - y0
        if (w <= 0 || h <= 0) return
        today = LocalDate.now()

        fun side(pitch: Float) = max(1f, Math.round(pitch * 0.74f).toFloat())
        // Whole pixels, or some gaps would look wider than others
        fun whole(v: Float) = max(2f, v.toInt().toFloat())
        fun half(side: Float) = if (side.toInt() % 2 == 1) 0.5f else 0f
        val margin = context.dp(6f)

        // Weeks: a row per year
        val p0 = whole(min(w / 52, h / l.years))
        val life = Plan(l.years * 52, side(p0))
        val tall = p0 * l.years
        run {
            val left = Math.round(x0 + (w - p0 * 52) / 2) + (p0 / 2).toInt() + half(life.side)
            val top = Math.round(y0 + (h - tall) / 2) + (p0 / 2).toInt() + half(life.side)
            for (i in 0 until life.size) { life.x[i] = left + i % 52 * p0; life.y[i] = top + i / 52 * p0 }
            for (a in 10 until l.years step 10) life.signs += Sign("$a", left - p0 / 2 - margin, top + a * p0)
            life.now = l.week(today)
        }

        // Days: twelve small calendars
        val days = today.lengthOfYear()
        val p1 = whole(min(w / (21 + 2 * 1.6f), h / (4 * 7.5f + 3 * 0.8f)))
        val year = Plan(days, side(p1))
        run {
            val gapX = (w - 21 * p1) / 2
            val gapY = ((max(tall, h * 0.85f) - 4 * 7.5f * p1) / 3).coerceIn(0.8f * p1, 3f * p1)
            val top = y0 + (h - 4 * 7.5f * p1 - 3 * gapY) / 2
            for (i in 0 until days) {
                val d = LocalDate.ofYearDay(today.year, i + 1)
                val m = d.monthValue - 1
                val lead = d.withDayOfMonth(1).dayOfWeek.value - 1
                val n = lead + d.dayOfMonth - 1
                val left = Math.round(x0 + m % 3 * (7 * p1 + gapX)).toFloat()
                val up = Math.round(top + m / 3 * (7.5f * p1 + gapY)).toFloat()
                year.x[i] = left + n % 7 * p1 + (p1 / 2).toInt() + half(year.side)
                year.y[i] = up + (1.5f + n / 7) * p1 + half(year.side)
                if (d.dayOfMonth == 1) year.signs += Sign(d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase().trimEnd('.'), left + (p1 - year.side) / 2, up + p1 * 0.35f)
            }
            year.now = today.dayOfYear - 1
        }

        // Minutes: two rows per hour
        val p2 = whole(min(w / 30, h / (48 + 23 * 0.45f)))
        val day = Plan(1440, side(p2))
        run {
            val gap = Math.round(p2 * 0.45f)
            val left = Math.round(x0 + (w - 30 * p2) / 2) + (p2 / 2).toInt() + half(day.side)
            val top = Math.round(y0 + (h - 48 * p2 - 23 * gap) / 2) + (p2 / 2).toInt() + half(day.side)
            for (i in 0 until 1440) { day.x[i] = left + i % 30 * p2; day.y[i] = top + i / 30 * p2 + i / 60 * gap }
            for (a in 0 until 24 step 6) day.signs += Sign("%02d".format(Locale.ROOT, a), left - p2 / 2 - margin, top + a * (2 * p2 + gap))
            day.now = minute()
        }

        weekOf = IntArray(days) { l.week(LocalDate.ofYearDay(today.year, it + 1)) }
        fromWeek = weekOf.first(); toWeek = weekOf.last()
        plans = listOf(life, year, day)
        invalidate()
    }

    fun nowX() = plans[mode].run { x[now] }
    fun nowY() = plans[mode].run { y[now] }
    fun side() = plans[mode].side
    fun nowIndex() = plans[mode].now
    fun day(i: Int): LocalDate = LocalDate.ofYearDay(today.year, i + 1)

    // ---- Shows ----------------------------------------------------------------------------

    /** Squares pour out of [from], then the past fills up. [each] gets called on the way. */
    fun arrive(from: FloatArray, side: Float, wait: Long, slow: Boolean, each: () -> Unit) {
        seeds = from; seedSide = side
        lens = 0f; ring = 1f
        show?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) { spread = 1f; run = 1f; invalidate(); each(); return }
        spread = 0f; run = 0f
        val pour = if (slow) 1300f else 950f
        val fill = if (slow) 2400f else 1300f
        // Time starts to run before the last squares have landed
        val total = pour * 0.72f + fill
        var decade = 0
        show = animate(0f, total, total.toLong(), {
            spread = min(1f, it / pour)
            val u = ((it - pour * 0.72f) / fill).coerceIn(0f, 1f)
            run = smooth(u) * 0.6f + (1 - (1 - u) * (1 - u) * (1 - u)) * 0.4f
            plans.getOrNull(mode)?.let { p ->
                val d = (run * p.now / p.size * 8).toInt()
                if (d != decade) { decade = d; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            }
            each(); invalidate()
        }) {
            spread = 1f; run = 1f
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            ripple(nowX(), nowY())
            each()
        }.apply { interpolator = LinearInterpolator(); startDelay = wait }
    }

    /** The other way round: everything back into [to]. */
    fun leave(to: FloatArray, side: Float, ms: Long, each: (Float) -> Unit = {}, end: () -> Unit) {
        show?.cancel(); slide?.cancel(); lensMove?.cancel()
        scale = mode.toFloat()
        lens = 0f; ring = 1f
        seeds = to; seedSide = side
        val a = spread; val b = run
        show = animate(0f, 1f, ms, { spread = a * (1 - it); run = b * (1 - it); each(it); invalidate() }) { spread = 0f; run = 0f; end() }
            .apply { interpolator = LinearInterpolator() }
    }

    fun skip() { if (busy) show?.end() }

    fun hide() { show?.cancel(); spread = 0f; run = 0f; seeds = FloatArray(0); invalidate() }

    fun goTo(to: Int) {
        if (busy) return
        slide?.cancel()
        if (to.toFloat() == scale) return
        slide = animate(scale, to.toFloat(), (420 + 160 * abs(to - scale)).toLong(), { scale = it })
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun ripple(x: Float, y: Float) {
        ringX = x; ringY = y
        animate(0f, 1f, 900, { ring = it; invalidate() }).interpolator = LinearInterpolator()
    }

    private fun glass(to: Float) {
        lensMove?.cancel()
        lensMove = animate(lens, to, 220, { lens = it; invalidate() }) { if (to == 0f) aimed = -1 }
    }

    private fun aim(x: Float, y: Float) {
        lensX = x; lensY = y
        val p = plans[mode]
        var best = -1
        var far = context.dp(36f)
        for (i in 0 until p.size) { val d = abs(p.x[i] - x) + abs(p.y[i] - y); if (d < far) { far = d; best = i } }
        if (best >= 0 && best != aimed) { aimed = best; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        invalidate()
    }

    // ---- Drawing --------------------------------------------------------------------------

    private fun put(x: Float, y: Float, side: Float, colour: Int, alpha: Float) {
        val s = Math.round(side)
        val a = Math.round(alpha * ALPHAS)
        if (s <= 0 || a <= 0 || x < -side || y < -side || x > width + side || y > height + side) return
        val k = (colour * ALPHAS + min(a, ALPHAS) - 1) * SIZES + min(s, SIZES) - 1
        var lot = lots[k] ?: FloatArray(64).also { lots[k] = it }
        val n = filled[k]
        if (n + 2 > lot.size) { lot = lot.copyOf(lot.size * 2); lots[k] = lot }
        lot[n] = x; lot[n + 1] = y
        filled[k] = n + 2
    }

    private fun flush(canvas: Canvas) {
        for (k in lots.indices) {
            if (filled[k] == 0) continue
            val group = k / SIZES
            dot.color = when (group / ALPHAS) { 0 -> Skin.line; 1 -> Skin.fg; else -> Skin.accent }
            dot.alpha = 255 * (group % ALPHAS + 1) / ALPHAS
            dot.strokeWidth = (k % SIZES + 1).toFloat()
            canvas.drawPoints(lots[k]!!, 0, filled[k], dot)
            filled[k] = 0
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (plans.isEmpty()) return
        val k = scale.toInt().coerceIn(0, 2)
        val t = scale - k
        if (t == 0f) still(plans[k]) else between(plans[k], plans[k + 1], k, t)
        flush(canvas)
        for ((i, p) in plans.withIndex()) {
            val a = max(0f, 1 - 3 * abs(scale - i)) * smooth(run)
            if (a <= 0f) continue
            sign.color = Skin.dim
            sign.alpha = (255 * a).toInt()
            sign.textAlign = if (i == 1) Paint.Align.LEFT else Paint.Align.RIGHT
            for (s in p.signs) canvas.drawText(s.text, s.x, s.y + sign.textSize * 0.36f, sign)
        }
    }

    /** One scale on its own, with the arrival, the wave and the magnifying glass. */
    private fun still(p: Plan) {
        val n = p.size
        val seeds = seeds
        val sources = seeds.size / 2
        if (spread < 1f && sources == 0) return
        val front = run * p.now
        val head = max(10f, n * 0.012f)
        val radius = context.dp(64f)
        val reach = hypot(width.toFloat(), height.toFloat()) * 0.75f
        val band = context.dp(34f)
        for (i in 0 until n) {
            var x = p.x[i]; var y = p.y[i]
            var side = p.side
            var colour = LINE
            if (i == p.now && run == 1f) colour = RED
            else if (i < front) {
                val d = front - i
                // The head of the wave is red and swollen
                if (run < 1f && d < head * 4) side *= 1 + 0.9f * exp(-d / head)
                colour = if (run < 1f && d < head * 0.5f) RED else FULL
            }
            if (spread < 1f) {
                // Neighbours leave at different times but land together: it looks like pouring
                val late = i % 97 / 97f * 0.35f + i.toFloat() / n * 0.3f
                val u = smooth(((spread - late) / 0.35f).coerceIn(0f, 1f))
                val s = i * 7 % sources * 2
                val dx = p.x[i] - seeds[s]; val dy = p.y[i] - seeds[s + 1]
                val bow = sin(u * Math.PI).toFloat() * 0.16f * (if (i % 2 == 0) 1 else -1)
                x = seeds[s] + dx * u - dy * bow
                y = seeds[s + 1] + dy * u + dx * bow
                side = lerp(seedSide, side, u)
                if (colour == LINE && u < 0.75f) colour = FULL
            } else {
                if (ring < 1f) {
                    val d = (hypot(x - ringX, y - ringY) - ring * reach) / band
                    if (abs(d) < 3) side *= 1 + 0.75f * exp(-d * d) * (1 - ring)
                }
                if (lens > 0f) {
                    val dx = x - lensX; val dy = y - lensY
                    val d = hypot(dx, dy)
                    if (d < radius) {
                        val f = d / radius
                        val near = (1 - f) * (1 - f) * (1 + 2 * f) * lens
                        // Makes room, then grows into it
                        val push = 1 + 0.75f * near
                        x = lensX + dx * push; y = lensY + dy * push
                        side *= 1 + 0.95f * near
                    }
                    if (i == aimed && i != p.now) { colour = FULL; side *= 1 + 0.25f * lens }
                }
            }
            put(x, y, side, colour, 1f)
        }
    }

    /** From scale [k] to the next: its current squares break up, the others fly past us. */
    private fun between(a: Plan, b: Plan, k: Int, t: Float) {
        val first = if (k == 0) fromWeek else a.now
        val last = if (k == 0) toWeek else a.now
        val fx = (a.x[first] + a.x[last]) / 2; val fy = (a.y[first] + a.y[last]) / 2
        val out = min(1f, t / 0.72f)
        val zoom = 1 + 2.4f * out * out
        val fade = 1 - smooth(out)
        for (i in 0 until a.size) {
            if (i in first..last) continue
            val y = fy + (a.y[i] - fy) * zoom
            // Fades out before it gets to the words above and below
            val clear = (min(y - area[1], area[3] - y) / context.dp(40f) + 1).coerceIn(0f, 1f)
            put(fx + (a.x[i] - fx) * zoom, y, a.side * (1 + 0.6f * out), if (i < a.now) FULL else LINE, fade * clear)
        }
        for (i in 0 until b.size) {
            val s = if (k == 0) weekOf[i] else a.now
            val late = abs(i - b.now).toFloat() / b.size * 0.3f
            val u = smooth(((t - 0.04f - late) / 0.64f).coerceIn(0f, 1f))
            val dx = b.x[i] - a.x[s]; val dy = b.y[i] - a.y[s]
            val bow = sin(u * Math.PI).toFloat() * 0.12f
            val side = lerp(a.side, b.side, u) * (1 + 0.25f * sin(u * Math.PI).toFloat())
            put(a.x[s] + dx * u - dy * bow, a.y[s] + dy * u + dx * bow, side, if (i == b.now) RED else if (i < b.now) FULL else LINE, 1f)
        }
    }

    // ---- Touch ----------------------------------------------------------------------------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (plans.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; from = scale
                touch = Mode.NONE
                velocity = VelocityTracker.obtain()
                slide?.cancel()
                postDelayed(hold, 180)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX; val dy = e.y - downY
                if (touch == Mode.NONE && !busy && max(abs(dx), abs(dy)) > slop) {
                    removeCallbacks(hold)
                    touch = if (abs(dx) > abs(dy)) Mode.SCALE else Mode.PULL
                    if (touch == Mode.SCALE) downX = e.x
                }
                when (touch) {
                    Mode.SCALE -> scale = (from - (e.x - downX) / (width * 0.8f)).coerceIn(0f, 2f)
                    Mode.LENS -> aim(e.x, e.y)
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                velocity?.computeCurrentVelocity(1000)
                val v = velocity?.xVelocity ?: 0f
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when (touch) {
                    Mode.SCALE -> {
                        val base = Math.round(from)
                        val to = if (abs(v) > context.dp(250f)) (if (v < 0) scale.toInt() + 1 else scale.toInt()) else Math.round(scale)
                        goTo(to.coerceIn(max(0, base - 1), min(2, base + 1)))
                    }
                    Mode.PULL -> if (up && e.y - downY > context.dp(90f)) onClose()
                    Mode.LENS -> glass(0f)
                    Mode.NONE -> if (up) performClick()
                }
                // A finger that stopped a slide without moving it
                if (touch != Mode.SCALE && !atRest && !busy) goTo(mode)
                touch = Mode.NONE
                velocity?.recycle(); velocity = null
            }
        }
        velocity?.addMovement(e)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (busy) skip() else if (atRest) ripple(downX, downY)
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(hold)
        show?.cancel(); slide?.cancel(); lensMove?.cancel()
    }

    private companion object {
        const val LINE = 0
        const val FULL = 1
        const val RED = 2
        const val COLOURS = 3
        const val ALPHAS = 10
        const val SIZES = 96
    }
}

/** From 0 to 1 without a jolt at either end. */
fun smooth(t: Float) = t * t * (3 - 2 * t)
