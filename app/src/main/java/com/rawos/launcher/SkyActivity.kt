package com.rawos.launcher

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.OverScroller
import java.time.Instant
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The weather: what the sky does, hour after hour, and what to wear under it. */
class SkyActivity : Activity() {
    private lateinit var sky: SkyView
    private lateinit var sheet: Sheet
    private lateinit var ask: Ask
    private lateinit var root: Growing
    private val weather by lazy { Weather.of(this) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = Prefs(this)
        Skin.load(this)
        Skin.dark = prefs.dark
        Skin.chosen = prefs.accent
        sky = SkyView(this, weather).apply { onPlace = ::places; onAllow = ::allow; onLink = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } } }
        sheet = Sheet(this); ask = Ask(this)
        root = Growing(this, intent.sourceBounds?.let { RectF(it) })
        for (v in listOf(sky, sheet, ask)) root.addView(v, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        @Suppress("DEPRECATION")
        run {
            var ui = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (!Skin.dark) ui = ui or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = ui
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            root.setOnApplyWindowInsetsListener { _, i ->
                sky.setInsets(i.stableInsetTop, i.stableInsetBottom)
                sheet.setInsets(i.stableInsetTop, max(i.systemWindowInsetBottom, i.stableInsetBottom)); ask.setInsets(max(i.systemWindowInsetBottom, i.stableInsetBottom))
                i
            }
        }
        if (state == null) root.grow()
    }

    override fun onResume() { super.onResume(); sky.awake(true); weather.refresh() }
    override fun onPause() { sky.awake(false); super.onPause() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (ask.isOpen) ask.close() else if (sheet.isOpen) sheet.close() else if (!sky.back()) root.shrink { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }
    }

    private fun allow() = requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 1)

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        if (weather.allowed()) { weather.chosen = null; return }
        // Refused for good: only Android's own page can change that. A town does as well.
        if (names.isNotEmpty() && !shouldShowRequestPermissionRationale(names[0])) town()
    }

    private fun town() = ask.show(getString(R.string.sky_town), hint = getString(R.string.sky_town_hint), search = { q ->
        weather.find(q).map { (p, where) -> Ask.Answer(p.name, where) { weather.remember(p); weather.chosen = p } }
    }) {}

    private fun places() {
        val rows = mutableListOf(Sheet.Row(getString(R.string.sky_here), { if (weather.chosen == null && weather.allowed()) "●" else "" }, closes = true) { if (weather.allowed()) weather.chosen = null else allow() })
        for (p in weather.places) rows += Sheet.Row(p.name, { if (weather.chosen?.same(p) == true) "●" else "" }, closes = true) { weather.chosen = p }
        rows += Sheet.Row(getString(R.string.sky_other)) { root.postDelayed({ town() }, 180) }
        sheet.show(getString(R.string.sky), rows, getString(R.string.sky_where_note))
    }

    /** Opens out of what was touched, and goes back into it. */
    private class Growing(c: Context, private val from: RectF?) : FrameLayout(c) {
        private var k = 1f
        private val shape = Path()
        private val box = RectF()
        private val back = Paint()
        init { setWillNotDraw(false) }
        fun grow() { if (from == null || !ValueAnimator.areAnimatorsEnabled()) return; k = 0f; post { animate(0f, 1f, 340, { k = it; invalidate() }) } }
        fun shrink(end: () -> Unit) { if (from == null || !ValueAnimator.areAnimatorsEnabled()) { end(); return }; animate(1f, 0f, 260, { k = it; invalidate() }, end) }
        override fun draw(canvas: Canvas) {
            back.color = Skin.bg
            val f = from
            if (k >= 1f || f == null) { canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), back); super.draw(canvas); return }
            box.set(lerp(f.left, 0f, k), lerp(f.top, 0f, k), lerp(f.right, width.toFloat(), k), lerp(f.bottom, height.toFloat(), k))
            shape.rewind(); shape.addRoundRect(box, context.dp(5f) * (1 - k), context.dp(5f) * (1 - k), Path.Direction.CW)
            canvas.save(); canvas.clipPath(shape)
            canvas.drawRect(box, back)
            val s = max(box.width() / width, 0.6f)
            canvas.translate(box.centerX() - width * s / 2, box.top); canvas.scale(s, s)
            super.draw(canvas)
            canvas.restore()
        }
    }
}

/** Everything about the weather on one page. The ribbon of hours rules it: what it stops on is what all the rest shows. */
@SuppressLint("ViewConstructor")
class SkyView(c: Context, private val weather: Weather) : View(c) {
    var onPlace: () -> Unit = {}
    var onAllow: () -> Unit = {}
    var onLink: (String) -> Unit = {}

    private val scene = Scene()
    private val figure = Figure()
    private val plate = Plate(c)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val area = RectF()
    private var top = 0
    private var bottom = 0
    private fun dp(v: Float) = context.dp(v)
    private fun sp(v: Float) = context.sp(v)
    private fun str(id: Int, vararg a: Any): String = if (a.isEmpty()) context.getString(id) else context.getString(id, *a)

    // The report, and the hour being looked at
    private var report: Report? = null
    private var hours = emptyList<Hour>()
    private var now: Hour? = null
    private var nowAt = 0L
    /** Hours from now. */
    private val ride = Spring(15f, 1f)
    private var index = 0
    private var looks = emptyList<Look>()
    private var look: Look? = null
    private var was: Look? = null
    private var worn = 1f
    /** The temperature on screen runs after the right one. */
    private var shown = Float.NaN
    private var arc = 0f

    // Movement
    private val scroller = OverScroller(c)
    private var y = 0f
    private var running = false
    private var awake = false
    private var last = 0L
    private var time = 0f
    private var frame = 0f
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var speed: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private enum class Mode { NONE, SCROLL, RIDE }
    private var mode = Mode.NONE

    private class Zone(val r: RectF, val name: String?, val action: () -> Unit)
    private val zones = ArrayList<Zone>()
    private var pressed: RectF? = null

    /** A part of the page: how tall it is, and how much of it has come in. */
    private inner class Card(val height: () -> Float, val half: Boolean = false, val draw: (Canvas, Float, Float, Float) -> Unit) { var at = RectF(); var k = 0f; var seen = false }
    private var cards = emptyList<Card>()
    private var length = 0f

    private val hero get() = min(height * 0.64f, dp(580f)).coerceAtLeast(dp(420f))
    private val pad = c.dp(16f)

    private val changed = { bring() }

    init { isClickable = true; contentDescription = c.getString(R.string.sky) }

    fun setInsets(t: Int, b: Int) { top = t; bottom = b; arrange(); invalidate() }

    fun awake(on: Boolean) {
        awake = on
        if (on) { weather.listen(changed); bring(); run() } else weather.forget(changed)
    }

    /** False when there is nothing left to undo. */
    fun back(): Boolean {
        if (index > 0) { ride.to = 0f; run(); return true }
        if (y > dp(40f)) { scroller.startScroll(0, y.toInt(), 0, -y.toInt(), 420); run(); return true }
        return false
    }

    // ---- What is shown --------------------------------------------------------------------

    private fun bring() {
        report = weather.report
        val r = report
        if (r != null) {
            nowAt = Weather.clock()
            now = r.now(nowAt)
            hours = listOfNotNull(now) + r.hours.filter { it.time > nowAt }.take(48)
            looks = hours.indices.map { i -> Dress.look(hours.subList(i, min(hours.size, i + 4)), weather.shy) }
            index = index.coerceIn(0, max(0, hours.size - 1))
            dress(false)
        }
        arrange()
        invalidate(); run()
    }

    private fun hour(): Hour? = hours.getOrNull(index)

    private fun dress(move: Boolean) {
        val l = looks.getOrNull(index) ?: return
        if (l == look) { look = l; return }
        was = look; look = l
        worn = if (move && was != null && ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    }

    /** To the hour number [i], as if the ribbon had been pulled there. */
    fun goTo(i: Int, now: Boolean = false) { ride.to = i.coerceIn(0, max(0, hours.size - 1)).toFloat(); if (now) { ride.rest(); settle() }; run() }
    /** Moves the page by [d] pixels. */
    fun scrollFor(d: Float) { y = (y + d).coerceIn(0f, reach()); invalidate(); run() }
    val shownHour get() = index
    internal val scrolled get() = y
    val outfit get() = look
    /** What is on the screen has finished coming in. */
    internal val settled get() = cards.isNotEmpty() && cards.all { it.at.top - y > height - dp(30f) || it.k == 1f } && abs(shown - (hour()?.t ?: Float.NaN)) < 0.1f

    private fun settle() {
        val i = Math.round(ride.at).coerceIn(0, max(0, hours.size - 1))
        if (i == index) return
        index = i
        if (mode == Mode.RIDE) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        dress(true)
    }

    private fun arrange() {
        val r = report
        val w = width - 2 * pad
        if (width == 0) return
        val old = cards
        cards = if (r == null || hours.isEmpty()) emptyList() else listOfNotNull(
            Card({ dp(232f) }) { c, a, b, k -> outfitCard(c, a, b, k) },
            if (r.radar.size > 1 && r.covered) Card({ w + dp(50f) }) { c, a, b, k -> radarCard(c, a, b, k) } else null,
            Card({ dp(54f) + r.days.size * dp(44f) }) { c, a, b, k -> daysCard(c, a, b, k) },
            Card({ dp(154f) }, true) { c, a, b, k -> windCard(c, a, b, k) },
            Card({ dp(154f) }, true) { c, a, b, k -> dampCard(c, a, b, k) },
            Card({ dp(154f) }, true) { c, a, b, k -> uvCard(c, a, b, k) },
            Card({ dp(154f) }, true) { c, a, b, k -> pressureCard(c, a, b, k) },
            Card({ dp(154f) }, true) { c, a, b, k -> seeCard(c, a, b, k) },
            Card({ dp(154f) }, true) { c, a, b, k -> moonCard(c, a, b, k) },
            r.air?.let { a -> Card({ if (a.pollen.isEmpty()) dp(112f) else dp(196f) }) { c, x, b, k -> airCard(c, x, b, k, a) } },
            Card({ dp(150f) }) { c, a, b, k -> sunCard(c, a, b, k) },
            Card({ dp(96f) + (if (r.score != null) r.score.errors.size * dp(24f) + dp(24f) else 0f) + dp(20f) }) { c, a, b, k -> trustCard(c, a, b, k) },
        )
        var at = hero + RIBBON() + dp(12f)
        var left: Card? = null
        val g = dp(10f)
        cards.forEachIndexed { i, card ->
            old.getOrNull(i)?.let { if (old.size == cards.size) { card.k = it.k; card.seen = it.seen } }
            val h = card.height()
            val l = left
            if (card.half && l != null) { card.at.set(pad + w / 2 + g / 2, l.at.top, pad + w, l.at.bottom); left = null }
            else { card.at.set(pad, at, if (card.half) pad + w / 2 - g / 2 else pad + w, at + h); at += h + g; left = if (card.half) card else null }
        }
        length = at + dp(64f) + bottom
        y = y.coerceIn(0f, reach())
    }

    @Suppress("FunctionName") private fun RIBBON() = dp(196f)
    private fun reach() = max(0f, length - height)
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = arrange()

    // ---- Movement -------------------------------------------------------------------------

    private val step = Runnable { running = false; advance(); run() }

    private fun run() {
        if (running || !awake || !isAttachedToWindow) return
        running = true
        if (last == 0L) last = AnimationUtils.currentAnimationTimeMillis()
        // Without animations: only what the finger does
        if (ValueAnimator.areAnimatorsEnabled()) postOnAnimation(step) else { running = false; ride.rest(); settle(); shown = hour()?.t ?: shown; cards.forEach { it.k = 1f }; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); run() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(step); running = false }

    private fun advance() {
        val t = AnimationUtils.currentAnimationTimeMillis()
        val dt = ((t - last) / 1000f).coerceIn(0f, 0.05f)
        last = t
        var still = true
        if (scroller.computeScrollOffset()) { y = scroller.currY.toFloat().coerceIn(-dp(60f), reach() + dp(60f)); still = false }
        if (mode != Mode.RIDE && !ride.still(0.002f)) { ride.advance(dt); if (ride.still(0.002f)) ride.rest(); settle(); still = false }
        if (worn < 1f) { worn = min(1f, worn + dt / 0.55f); still = false }
        val aim = hour()?.t
        if (aim != null) { if (shown.isNaN()) shown = aim - 6; if (abs(aim - shown) > 0.02f) { shown += (aim - shown) * min(1f, dt * 9); still = false } else shown = aim }
        for (c in cards) {
            if (c.k < 1f && c.at.top - y < height - dp(30f)) c.seen = true
            if (c.seen && c.k < 1f) { c.k = min(1f, c.k + dt / 0.7f); still = false }
        }
        val sky = y < hero + RIBBON()
        val radar = cards.getOrNull(1)?.let { (report?.radar?.size ?: 0) > 1 && it.at.bottom > y && it.at.top < y + height } == true
        time += dt
        if (radar) frame += dt
        // Nothing moves further down: the page rests
        if (sky || radar || !still || report == null) invalidate()
    }

    private fun drag(e: MotionEvent) {
        val far = hypot(e.x - downX, e.y - downY)
        if (mode == Mode.NONE && far > slop) {
            pressed = null
            val across = abs(e.x - downX) > abs(e.y - downY) && downY + y < hero + RIBBON() && hours.isNotEmpty()
            mode = if (across) Mode.RIDE else Mode.SCROLL
            // Only what it took to be sure is left out
            lastX = downX + (e.x - downX) * slop / far; lastY = downY + (e.y - downY) * slop / far
        }
        if (mode == Mode.SCROLL) {
            val d = lastY - e.y
            // Harder and harder past the end
            y += if (y < 0 && d < 0 || y > reach() && d > 0) d * 0.35f else d
        } else if (mode == Mode.RIDE) {
            val d = (lastX - e.x) / column()
            ride.at += if (ride.at < 0 && d < 0 || ride.at > hours.size - 1 && d > 0) d * 0.3f else d
            ride.to = ride.at
            settle()
        }
        lastX = e.x; lastY = e.y
    }

    @SuppressLint("ClickableViewAccessibility") // Everything it does has an accessibility action
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = speed ?: VelocityTracker.obtain().also { speed = it }
        v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; mode = Mode.NONE
                pressed = zones.lastOrNull { it.r.contains(e.x, e.y) }?.r
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> { drag(e); invalidate(); run() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.computeCurrentVelocity(1000)
                val up = e.actionMasked == MotionEvent.ACTION_UP
                // A quick finger may have moved since the last time
                if (up) drag(e)
                when (mode) {
                    Mode.SCROLL -> if (y < 0 || y > reach()) scroller.springBack(0, y.toInt(), 0, 0, 0, reach().toInt()) else scroller.fling(0, y.toInt(), 0, -v.yVelocity.toInt(), 0, 0, 0, reach().toInt(), 0, dp(40f).toInt())
                    Mode.RIDE -> { val s = -v.xVelocity / column(); ride.speed = s; ride.to = Math.round(ride.at + s * 0.18f).coerceIn(0, max(0, hours.size - 1)).toFloat() }
                    Mode.NONE -> if (up) { performClick(); zones.lastOrNull { it.r.contains(e.x, e.y) }?.action?.invoke() }
                }
                mode = Mode.NONE; pressed = null
                v.recycle(); speed = null
                invalidate(); run()
            }
        }
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val h = hour() ?: return
        info.contentDescription = listOfNotNull(report?.place?.name, moment(), "${Math.round(h.t)}°", str(h.sky.label), str(R.string.sky_feels, Math.round(h.feels)), headline(), look?.items?.joinToString(", ") { str(it.label) }).joinToString(". ")
        info.isScrollable = true
        info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD); info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { goTo(index + 1); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { goTo(index - 1); true }
        else -> super.performAccessibilityAction(action, args)
    }

    // ---- Words ----------------------------------------------------------------------------

    private fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(report!!.zone)
    private fun clock(ms: Long) = at(ms).let { "%02d:%02d".format(Locale.ROOT, it.hour, it.minute) }

    /** Which moment is shown: now, or a day and an hour. */
    private fun moment(): String {
        val h = hour() ?: return ""
        if (index == 0) return str(R.string.sky_now)
        val d = at(h.time).toLocalDate()
        val today = at(nowAt).toLocalDate()
        val day = if (d == today) "" else if (d == today.plusDays(1)) str(R.string.w_tomorrow) + " " else d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " "
        return day + clock(h.time)
    }

    /** What the rain will do, which is what one wants to know first. */
    fun headline(): String {
        val r = report ?: return ""
        val (on, turn) = r.turn(nowAt)
        val kind = if (hours.take(6).any { it.sky == Sky.SNOW }) R.string.sky_snow else R.string.sky_rain
        if (turn == null) return str(if (on) R.string.sky_wet_on else R.string.sky_dry_on)
        val ten = 600_000L
        val near = turn - nowAt < 6 * 3_600_000L
        val d = at(turn).toLocalDate(); val today = at(nowAt).toLocalDate()
        val time = (if (near || d == today) "" else if (d == today.plusDays(1)) str(R.string.w_tomorrow) + " " else d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " ") + clock((turn + ten / 2) / ten * ten)
        val minutes = (turn - nowAt) / 60_000
        return if (on) str(R.string.sky_until, str(kind), time) else if (minutes < 60) str(R.string.sky_in, str(kind), (minutes + 5) / 10 * 10) else str(R.string.sky_dry_until, time)
    }

    private fun say(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = Skin.fg, face: android.graphics.Typeface = Skin.mono, align: Paint.Align = Paint.Align.LEFT, room: Float = Float.MAX_VALUE, alpha: Float = 1f): Float {
        pen.typeface = face; pen.textSize = size; pen.color = color; pen.textAlign = align; pen.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        var w = pen.measureText(s); var t = s
        if (w > room) { pen.textSize = max(size * 0.78f, size * room / w); if (pen.measureText(s) > room) t = TextUtils.ellipsize(s, pen, room, TextUtils.TruncateAt.END).toString(); w = pen.measureText(t) }
        canvas.drawText(t, x, y, pen)
        return w
    }
    private fun number(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = Skin.fg, align: Paint.Align = Paint.Align.LEFT, room: Float = Float.MAX_VALUE): Float {
        pen.typeface = Skin.dots; pen.textSize = size; pen.color = color; pen.textAlign = align
        pen.measureText(s).let { if (it > room) pen.textSize = size * room / it }
        canvas.drawText(s, x, y, pen)
        return pen.measureText(s)
    }
    private fun glyph(canvas: Canvas, g: Glyph, x: Float, y: Float, s: Float, color: Int) { ink.color = color; g.draw(canvas, x, y, s, ink) }
    private fun zone(l: Float, t: Float, r: Float, b: Float, name: String?, action: () -> Unit) { zones += Zone(RectF(l, t, r, b), name, action) }

    // ---- Drawing --------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        zones.clear()
        val r = report; val h = hour()
        if (r == null || h == null) { empty(canvas); return }
        canvas.save()
        canvas.translate(0f, -y)
        if (y < hero) top(canvas, r, h)
        if (y < hero + RIBBON()) ribbon(canvas, r)
        for (c in cards) {
            if (c.at.bottom < y || c.at.top > y + height || c.k <= 0f) continue
            val k = Skin.ease.getInterpolation(c.k)
            canvas.save()
            canvas.translate(c.at.left, c.at.top + (1 - k) * dp(36f))
            area.set(0f, 0f, c.at.width(), c.at.height())
            plate.draw(canvas, area, Skin.tile, false)
            path.rewind(); path.addRoundRect(plate.face, plate.radius, plate.radius, Path.Direction.CW)
            canvas.save(); canvas.clipPath(path)
            c.draw(canvas, c.at.width(), plate.face.height(), k)
            canvas.restore()
            plate.outline(canvas, false)
            canvas.restore()
        }
        // Who said all this
        val f = length - bottom - dp(40f)
        if (f < y + height) {
            say(canvas, str(R.string.sky_updated, clock(r.read)), pad, f, sp(9f), Skin.dim)
            say(canvas, "Open-Meteo · aviationweather.gov · RainViewer · GeoNames", pad, f + dp(15f), sp(8f), Skin.dim, room = width - 2 * pad)
            zone(pad, f - y - dp(12f), width - pad, f - y + dp(24f), str(R.string.sky_sources)) { onLink("https://open-meteo.com/en/license") }
        }
        canvas.restore()
        // The hour stays in sight further down
        val past = ((y - hero * 0.62f) / dp(60f)).coerceIn(0f, 1f)
        if (past > 0f) {
            ink.color = Skin.bg; ink.alpha = (240 * past).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), top + dp(44f), ink)
            ink.color = Skin.line; ink.alpha = (255 * past).toInt()
            canvas.drawRect(0f, top + dp(43f), width.toFloat(), top + dp(44f), ink)
            say(canvas, "${Math.round(shown)}° ${str(h.sky.label)}", pad, top + dp(28f), sp(13f), Skin.fg, room = width * 0.6f, alpha = past)
            say(canvas, moment().uppercase(), width - pad, top + dp(28f), sp(10f), Skin.mark, Skin.monoBold, Paint.Align.RIGHT, width * 0.34f, past)
        }
    }

    private fun empty(canvas: Canvas) {
        val cell = dp(3f)
        val sample = Hour(0, 8f, 6f, 90f, 7f, 1f, 90, 0f, 100f, 4f, 8f, 210f, 1003f, 5f, 0f, 0f, 1f, 5, Sky.RAIN, false)
        val floor = height * 0.52f
        scene.draw(canvas, sample, width.toFloat(), height.toFloat(), floor, cell, time, 0.3f, 0.3f, null, 0.5f)
        val s = weather
        val (big, small) = if (!s.ready) R.string.sky_ask to R.string.sky_ask_note else if (s.failed) R.string.sky_none to R.string.sky_none_note else R.string.sky_wait to R.string.sky_wait_note
        say(canvas, str(big), width / 2f, floor + dp(64f), sp(17f), align = Paint.Align.CENTER, room = width - 2 * pad)
        str(small).split('\n').forEachIndexed { i, l -> say(canvas, l, width / 2f, floor + dp(90f + 16 * i), sp(10.5f), Skin.dim, align = Paint.Align.CENTER, room = width - 2 * pad) }
        val t = floor + dp(150f)
        if (!s.ready) { key(canvas, pad, t, width - pad, str(R.string.sky_use), true) { onAllow() }; key(canvas, pad, t + dp(62f), width - pad, str(R.string.sky_town), false) { onPlace() } }
        else if (s.failed) key(canvas, pad, t, width - pad, str(R.string.sky_again), true) { s.refresh(true); invalidate() }
    }

    /** A key: coordinates on the screen, whatever the canvas was moved by. */
    private fun key(canvas: Canvas, l: Float, t: Float, r: Float, s: String, strong: Boolean, dx: Float = 0f, dy: Float = 0f, tap: () -> Unit) {
        val on = pressed?.let { it.left == l + dx && it.top == t + dy } == true
        val keep = RectF(plate.face)
        area.set(l, t, r, t + dp(50f))
        val c = if (strong) Skin.accent else Skin.tile
        plate.draw(canvas, area, c, on)
        plate.outline(canvas, false)
        say(canvas, s, plate.face.centerX(), plate.face.centerY() + sp(4f), sp(11f), if (strong) Skin.on(c) else Skin.fg, Skin.monoBold, Paint.Align.CENTER, r - l - dp(12f))
        plate.face.set(keep)
        zone(l + dx, t + dy, r + dx, t + dp(50f) + dy, s, tap)
    }

    private fun top(canvas: Canvas, r: Report, h: Hour) {
        val w = width.toFloat()
        val cell = max(2f, Math.round(dp(2.5f)).toFloat())
        val floor = hero - dp(26f)
        val sunrise = sunOf(h)
        val aim = sunrise
        // The sun slides to its new place
        arc += (aim - arc) * if (ValueAnimator.areAnimatorsEnabled()) 0.12f else 1f
        val l = look ?: return
        val x = w * 0.72f
        val cover = if (Wear.UMBRELLA in l && worn > 0.4f) Scene.Cover(x + Figure.COVER_X * cell, Figure.COVER_W * cell, floor - Figure.COVER_Y * cell) else null
        canvas.save()
        canvas.translate(0f, min(0f, y) + max(0f, y) * 0.35f)
        val light = (1 - y / hero * 1.2f).coerceIn(0f, 1f)
        scene.draw(canvas, h, w, hero, floor, cell, time, arc, Stars.phase(h.time).toFloat(), cover, light, null)
        // Ground
        ink.color = Skin.line
        var gx = 0f; while (gx < w) { canvas.drawRect(gx, floor, gx + cell * 0.84f, floor + cell * 0.84f, ink); gx += cell }
        figure.draw(canvas, l, x, floor + cell * 0.5f, cell, time, h.wind, was, worn, light)

        val name = r.place.name.ifEmpty { str(R.string.sky_somewhere) }
        glyph(canvas, Glyph.PLACE, pad + dp(8f), top + dp(33f), dp(17f), Skin.mark)
        val nw = say(canvas, name, pad + dp(24f), top + dp(38f), sp(16f), room = w - 2 * pad - dp(24f), alpha = light)
        zone(0f, top + dp(8f) - y, pad + dp(50f) + nw, top + dp(58f) - y, name) { onPlace() }
        if (weather.busy) for (i in 0..2) { ink.color = Skin.dim; ink.alpha = (255 * (0.3f + 0.7f * abs(sin(time * 4 - i * 0.6f)))).toInt(); canvas.drawRect(w - pad - dp(8f) * (3 - i), top + dp(31f), w - pad - dp(8f) * (3 - i) + dp(4f), top + dp(35f), ink) }

        val t0 = top + dp(82f)
        say(canvas, moment().uppercase(), pad, t0, sp(11f), if (index == 0) Skin.dim else Skin.mark, Skin.monoBold, room = w * 0.5f, alpha = light)
        number(canvas, "${Math.round(if (shown.isNaN()) h.t else shown)}°", pad - dp(4f), t0 + dp(104f), dp(132f), room = w * 0.56f)
        say(canvas, str(h.sky.label), pad, t0 + dp(140f), sp(18f), room = w * 0.5f, alpha = light)
        r.day(h.time)?.let { say(canvas, "↑ ${Math.round(it.high)}°  ↓ ${Math.round(it.low)}°", pad, t0 + dp(166f), sp(12f), Skin.dim, room = w * 0.48f, alpha = light) }
        say(canvas, str(R.string.sky_feels, Math.round(h.feels)), pad, t0 + dp(185f), sp(12f), Skin.dim, room = w * 0.48f, alpha = light)
        // As sure as it is
        val sure = "± ${"%.0f".format(max(1f, h.margin))}°"
        ink.color = Skin.dim
        say(canvas, str(R.string.sky_margin, sure), pad, t0 + dp(204f), sp(10f), Skin.dim, room = w * 0.48f, alpha = light)
        canvas.restore()
    }

    /** From 0, rising, to 1, setting, for the sun by day and the moon by night. */
    private fun sunOf(h: Hour): Float {
        val r = report!!
        val noon = at(h.time).toLocalDate().atStartOfDay(r.zone).toInstant().toEpochMilli()
        val (up, down) = Stars.sunTimes(noon, noon + 86_400_000, r.place.lat, r.place.lon)
        if (up == null || down == null) return 0.5f
        return if (h.day) ((h.time - up).toFloat() / (down - up)).coerceIn(0f, 1f)
        else if (h.time >= down) ((h.time - down).toFloat() / (86_400_000 - (down - up))).coerceIn(0f, 1f) else (1 - (up - h.time).toFloat() / (86_400_000 - (down - up))).coerceIn(0f, 1f)
    }

    private fun column() = dp(54f)

    private fun sign(h: Hour) = when (h.sky) {
        Sky.CLEAR -> if (h.day) Glyph.SUN else Glyph.MOON
        Sky.FAIR -> if (h.day) Glyph.FAIR else Glyph.MOON
        Sky.CLOUDY, Sky.OVERCAST -> Glyph.CLOUD
        Sky.FOG -> Glyph.FOG
        Sky.SNOW, Sky.SLEET -> Glyph.SNOW
        Sky.STORM -> Glyph.STORM
        else -> Glyph.RAIN
    }

    private fun ribbon(canvas: Canvas, r: Report) {
        val t = hero
        val w = width.toFloat()
        val needle = pad + column() / 2
        ink.color = Skin.bg; ink.alpha = 255
        canvas.drawRect(0f, t - dp(1f), w, t + RIBBON(), ink)
        say(canvas, headline(), pad, t + dp(15f), sp(13f), room = w - 2 * pad)
        // The needle: what is under it is what is shown
        ink.color = Skin.tile
        canvas.drawRoundRect(needle - column() / 2, t + dp(30f), needle + column() / 2, t + RIBBON() - dp(8f), plate.radius, plate.radius, ink)
        ink.color = Skin.accent
        canvas.drawRect(needle - dp(9f), t + dp(30f), needle + dp(9f), t + dp(32.5f), ink)
        val low = hours.minOf { it.t }; val high = max(hours.maxOf { it.t }, low + 4)
        fun py(v: Float) = t + dp(128f) - (v - low) / (high - low) * dp(34f)
        fun px(i: Int) = needle + (i - ride.at) * column()
        val first = max(0, ride.at.toInt() - 1); val end = min(hours.size - 1, first + (w / column()).toInt() + 3)
        // The curve, square by square
        val q = max(2f, dp(2f))
        for (i in first until end) for (k in 0 until 9) {
            val f = k / 9f; val s = f * f * (3 - 2 * f)
            val x = px(i) + f * column(); if (x < -q || x > w) continue
            ink.color = Skin.fg; ink.alpha = (255 * (0.35f + 0.65f * (1 - abs(x - needle) / w)).coerceIn(0.25f, 1f)).toInt()
            val yy = lerp(py(hours[i].t), py(hours[i + 1].t), s)
            canvas.drawRect(x - q / 2, yy - q / 2, x + q / 2, yy + q / 2, ink)
        }
        var day = -1
        for (i in first..end) {
            val h = hours[i]; val x = px(i)
            if (x < -column() || x > w + column()) continue
            val on = i == index
            val z = at(h.time)
            // The day changes here
            if (i > 0 && z.hour == 0 && day != z.dayOfYear) { day = z.dayOfYear; ink.color = Skin.line; canvas.drawRect(x - column() / 2, t + dp(38f), x - column() / 2 + dp(1f), t + RIBBON() - dp(14f), ink) }
            val top = if (i == 0) str(R.string.sky_now_short) else if (z.hour == 0) z.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase().trimEnd('.') else "%02d H".format(Locale.ROOT, z.hour)
            say(canvas, top, x, t + dp(48f), sp(9f), if (on) Skin.mark else Skin.dim, Skin.monoBold, Paint.Align.CENTER)
            glyph(canvas, sign(h), x, t + dp(68f), dp(18f), if (on) Skin.fg else if (h.sky.wet) Skin.fg else Skin.dim)
            ink.color = if (on) Skin.accent else Skin.fg
            val p = if (on) dp(3.4f) else dp(2.2f)
            canvas.drawRect(x - p, py(h.t) - p, x + p, py(h.t) + p, ink)
            say(canvas, "${Math.round(h.t)}°", x, py(h.t) - dp(8f), sp(if (on) 13f else 11f), Skin.fg, align = Paint.Align.CENTER)
            // Rain, in squares: one more each time it doubles
            val bars = if (h.mm < 0.1f || h.chance < 20) 0 else (1 + (Math.log(h.mm / 0.1) / Math.log(2.0) * 0.85).toInt()).coerceIn(1, 6)
            for (b in 0 until 6) { ink.color = if (b < bars) (if (b >= 4) Skin.accent else Skin.fg) else Skin.line; if (b >= bars && b > 0) continue; canvas.drawRect(x - dp(8f), t + dp(163f) - b * dp(4.6f), x + dp(8f), t + dp(163f) - b * dp(4.6f) + dp(3.2f), ink) }
            say(canvas, "${h.chance}%", x, t + dp(180f), sp(9f), if (h.chance >= 50) Skin.fg else Skin.dim, align = Paint.Align.CENTER)
        }
        zone(0f, t + dp(34f) - y, w, t + RIBBON() - y, null) { val i = Math.round(ride.at + (downX - needle) / column()); if (i in hours.indices) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); goTo(i) } }
    }

    // ---- Cards ----------------------------------------------------------------------------

    private fun title(canvas: Canvas, g: Glyph, s: String, w: Float, end: String = "") {
        glyph(canvas, g, dp(21f), dp(21f), dp(14f), Skin.mark)
        val e = if (end.isEmpty()) 0f else say(canvas, end, w - dp(14f), dp(25f), sp(9f), Skin.dim, align = Paint.Align.RIGHT, room = w * 0.5f)
        say(canvas, s.uppercase(), dp(36f), dp(25f), sp(9.5f), Skin.dim, Skin.monoBold, room = w - dp(56f) - e)
    }

    private fun squares(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, n: Int, lit: Float, color: Int = Skin.fg, last: Int = Skin.accent) {
        val g = min(dp(2.5f), w / n * 0.3f); val s = (w - (n - 1) * g) / n
        for (i in 0 until n) { ink.color = if (i >= lit) Skin.line else if (i + 1 >= lit) last else color; canvas.drawRect(x + i * (s + g), y, x + i * (s + g) + s, y + h, ink) }
    }

    private fun name(l: Look): String {
        val o = l.outer; val m = l.mid
        return listOfNotNull(if (m == null && o == null) str(Wear.TEE.label) else null, m?.let { str(it.label) }, o?.let { str(it.label) }).joinToString(" + ")
    }

    private fun outfitCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val l = look ?: return; val hour = hour() ?: return
        val c = cards[0]
        title(canvas, Glyph.SHIRT, str(R.string.sky_wear), w, moment())
        say(canvas, name(l), dp(14f), dp(54f), sp(17f), room = w - dp(28f))
        val rest = l.items.filter { it != l.outer && it != l.mid && (it != Wear.TEE || l.outer != null || l.mid != null) }
        say(canvas, rest.joinToString(" · ") { str(it.label) }, dp(14f), dp(73f), sp(10.5f), Skin.dim, room = w - dp(28f))
        // Warmth of the clothes, and what is needed
        val x = dp(14f); val full = w - dp(28f)
        fun part(v: Float) = ((v + 0.2f) / 3f).coerceIn(0.02f, 1f)
        squares(canvas, x, dp(88f), full, dp(9f), 30, part(l.clo) * 30 * k, Skin.fg, Skin.fg)
        val nx = x + full * part(l.need) * k
        ink.color = Skin.accent; canvas.drawRect(nx - dp(1.5f), dp(84f), nx + dp(1.5f), dp(101f), ink)
        val need = str(R.string.sky_need)
        say(canvas, need, nx.coerceIn(x + dp(40f), x + full - dp(40f)), dp(115f), sp(8.5f), Skin.mark, Skin.monoBold, Paint.Align.CENTER)
        // The next changes of clothes, from the hour shown
        var y0 = dp(134f)
        val next = later()
        if (next.isEmpty()) say(canvas, str(R.string.sky_same), x, y0, sp(11f), Skin.fg, room = full)
        for ((time, text) in next.take(2)) { val tw = say(canvas, clock(time), x, y0, sp(10.5f), Skin.mark, Skin.monoBold); say(canvas, text, x + tw + dp(10f), y0, sp(10.5f), Skin.fg, room = full - tw - dp(10f)); y0 += dp(18f) }
        val dx = c.at.left; val dy = c.at.top - y
        val mid = w / 2
        key(canvas, dp(12f), h - dp(60f), mid - dp(4f), str(R.string.sky_cold), false, dx, dy) { weather.shy += 0.12f; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); redress() }
        key(canvas, mid + dp(4f), h - dp(60f), w - dp(12f), str(R.string.sky_hot), false, dx, dy) { weather.shy -= 0.12f; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); redress() }
        contentDescription = "${Math.round(hour.t)}° ${name(l)}"
    }

    private fun redress() {
        val at = index
        looks = hours.indices.map { i -> Dress.look(hours.subList(i, min(hours.size, i + 4)), weather.shy) }
        index = at; dress(true); run(); invalidate()
    }

    /** What to change into, and when, in the fourteen hours that follow. Only what lasts two hours counts. */
    fun later(): List<Pair<Long, String>> {
        val out = ArrayList<Pair<Long, String>>()
        var l = looks.getOrNull(index) ?: return out
        for (i in index + 1 until min(looks.size - 1, index + 15)) {
            val n = looks[i]
            if (n == l || looks[i + 1] != n) continue
            // What goes on top, and the umbrella: the rest is a detail
            val drop = Wear.UMBRELLA in n && Wear.UMBRELLA !in l
            if (name(n) != name(l) || drop) out += hours[i].time to name(n) + if (drop) "  + " + str(Wear.UMBRELLA.label) else ""
            l = n
        }
        return out
    }

    private class Town(val name: String, val x: Float, val y: Float)
    private var towns: Pair<Place, List<Town>>? = null
    private var spots: Pair<Report, List<Array<ByteArray>>>? = null

    /** The biggest towns around, as they fall on the map, kept apart from one another. */
    private fun towns(p: Place): List<Town> {
        towns?.let { if (it.first === p) return it.second }
        val out = ArrayList<Town>()
        fun merc(lat: Double) = Math.log(Math.tan(PI / 4 + Math.toRadians(lat) / 2)) / (2 * PI)
        val span = 1 / 64.0
        context.resources.openRawResource(R.raw.cities).bufferedReader().useLines { all ->
            for (s in all) {
                val (n, a, o) = s.split('\t')
                val x = ((o.toDouble() - p.lon) / 360 / span + 0.5).toFloat(); val y = ((merc(p.lat) - merc(a.toDouble())) / span + 0.5).toFloat()
                if (x < 0.06f || x > 0.94f || y < 0.05f || y > 0.93f || hypot(x - 0.5f, y - 0.5f) < 0.07f || out.any { hypot((it.x - x) * 0.6f, it.y - y) < 0.13f }) continue
                out += Town(n, x, y); if (out.size == 9) break
            }
        }
        towns = p to out
        return out
    }

    /** Each map of the radar in 64 by 64 squares, then the coming ones, moved along. */
    private fun spots(r: Report): List<Array<ByteArray>> {
        spots?.let { if (it.first === r) return it.second }
        val n = 64; val q = r.radar[0].side / n
        fun small(m: RadarMap, dx: Int, dy: Int) = Array(n) { y -> ByteArray(n) { x -> var s = 0; var k = 0; for (j in 0 until q step 2) for (i in 0 until q step 2) { val d = m[x * q + i - dx, y * q + j - dy]; if (d > 0) { s += d; k++ } }; if (k * 8 >= q * q) (s / k).toByte() else 0 } }
        val span = (r.radar.last().time - r.radar.first().time).coerceAtLeast(1)
        val list = r.radar.map { small(it, 0, 0) } + (1..6).map { k -> val f = k * 600_000f / span; small(r.radar.last(), Math.round(r.move.first * f), Math.round(r.move.second * f)) }
        spots = r to list
        return list
    }

    private fun radarCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val r = report ?: return
        val all = spots(r)
        val past = r.radar.size
        // It waits a little on the last one
        val i = if (!ValueAnimator.areAnimatorsEnabled()) past - 1 else ((frame / 0.28f).toInt() % (all.size + 5)).coerceAtMost(all.size - 1)
        val time = if (i < past) r.radar[i].time else r.radar.last().time + (i - past + 1) * 600_000L
        title(canvas, Glyph.RAIN, "Radar", w, clock(time) + if (i >= past) " · " + str(R.string.sky_planned) else "")
        val t = dp(38f); val s = w / 64
        for (level in 0..4) {
            ink.color = when (level) { 0 -> Skin.line; 1 -> Skin.dim; 2 -> Skin.fg; else -> Skin.accent }
            val z = s * (0.34f + 0.15f * level) / 2 * k
            for (yy in 0 until 64) for (x in 0 until 64) {
                val d = all[i][yy][x].toInt()
                if (d == 0 || ((d - 15) / 7).coerceIn(0, 4) != level) continue
                val cx = (x + 0.5f) * s; val cy = t + (yy + 0.5f) * s
                canvas.drawRect(cx - z, cy - z, cx + z, cy + z, ink)
            }
        }
        for (c in towns(r.place)) {
            val x = c.x * w; val yy = t + c.y * w
            pen.typeface = Skin.monoBold; pen.textSize = sp(8f)
            val tw = pen.measureText(c.name)
            val left = (x + dp(5f)).coerceAtMost(w - tw - dp(6f))
            ink.color = Skin.tile; ink.alpha = 190; canvas.drawRect(left - dp(2f), yy - dp(6f), left + tw + dp(2f), yy + dp(5f), ink)
            ink.color = Skin.fg; canvas.drawRect(x - dp(1.5f), yy - dp(1.5f), x + dp(1.5f), yy + dp(1.5f), ink)
            say(canvas, c.name, left, yy + dp(3f), sp(8f), Skin.fg, Skin.monoBold)
        }
        // Here
        val cx = w / 2; val cy = t + w / 2; val b = dp(6f) + dp(3f) * (frame * 0.9f % 1f)
        ink.color = Skin.tile; canvas.drawRect(cx - dp(5f), cy - dp(5f), cx + dp(5f), cy + dp(5f), ink)
        ink.color = Skin.accent; canvas.drawRect(cx - dp(3f), cy - dp(3f), cx + dp(3f), cy + dp(3f), ink)
        ink.style = Paint.Style.STROKE; ink.strokeWidth = dp(1.5f); ink.alpha = (255 * (1 - frame * 0.9f % 1f)).toInt(); canvas.drawRect(cx - b, cy - b, cx + b, cy + b, ink); ink.style = Paint.Style.FILL; ink.alpha = 255
        squares(canvas, 0f, h - dp(4f), w, dp(4f), all.size, i + 1f, Skin.dim)
    }

    private fun daysCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val r = report ?: return
        title(canvas, Glyph.CALENDAR, str(R.string.sky_days, r.days.size), w)
        val low = r.days.minOf { it.low }; val high = r.days.maxOf { it.high }
        val today = at(nowAt).toLocalDate()
        val shownDay = hour()?.let { at(it.time).toLocalDate() }
        r.days.forEachIndexed { i, d ->
            val yy = dp(54f) + i * dp(44f) + dp(16f)
            val on = d.date == shownDay
            val name = if (d.date == today) str(R.string.today_short) else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).trimEnd('.') + " " + d.date.dayOfMonth
            say(canvas, name.replaceFirstChar { it.uppercase() }, dp(14f), yy + dp(4f), sp(11.5f), if (on) Skin.mark else Skin.fg, room = dp(62f))
            glyph(canvas, when (d.sky) { Sky.CLEAR -> Glyph.SUN; Sky.FAIR -> Glyph.FAIR; Sky.CLOUDY, Sky.OVERCAST -> Glyph.CLOUD; Sky.FOG -> Glyph.FOG; Sky.SNOW, Sky.SLEET -> Glyph.SNOW; Sky.STORM -> Glyph.STORM; else -> Glyph.RAIN }, dp(94f), yy, dp(18f), Skin.fg)
            say(canvas, "${d.chance}%", dp(144f), yy + dp(4f), sp(9f), if (d.chance >= 50) Skin.mark else Skin.dim, align = Paint.Align.RIGHT)
            say(canvas, "${Math.round(d.low)}°", dp(180f), yy + dp(4f), sp(11.5f), Skin.dim, align = Paint.Align.RIGHT)
            say(canvas, "${Math.round(d.high)}°", w - dp(14f), yy + dp(4f), sp(11.5f), align = Paint.Align.RIGHT)
            val x0 = dp(190f); val x1 = w - dp(50f); val n = 14; val g = dp(2f); val s = (x1 - x0 - g * (n - 1)) / n
            val kk = ((k * 1.6f - i * 0.05f)).coerceIn(0f, 1f)
            for (j in 0 until n) {
                val a = low + (high - low) * j / n; val b = low + (high - low) * (j + 1) / n
                val in0 = b > d.low && a < lerp(d.low, d.high, kk)
                ink.color = if (!in0) Skin.line else if (b >= d.high && kk >= 1f) Skin.accent else Skin.fg
                // Paler as it is less sure
                if (in0) ink.alpha = (255 * (1.25f - d.margin * 0.12f).coerceIn(0.4f, 1f)).toInt()
                canvas.drawRect(x0 + j * (s + g), yy - dp(3f), x0 + j * (s + g) + s, yy + dp(3f), ink)
            }
            val c = cards.firstOrNull { it.at.width() == w && it.height() == dp(54f) + r.days.size * dp(44f) }
            val first = hours.indexOfFirst { at(it.time).toLocalDate() == d.date && (d.date == today || at(it.time).hour >= 12) }
            if (c != null && first >= 0) zone(c.at.left, c.at.top - y + yy - dp(22f), c.at.right, c.at.top - y + yy + dp(22f), name) { goTo(first); scroller.startScroll(0, y.toInt(), 0, -y.toInt(), 500) }
        }
    }

    private fun big(canvas: Canvas, s: String, unit: String, h: Float) { val n = number(canvas, s, dp(13f), h - dp(34f), dp(40f)); say(canvas, unit, dp(17f) + n, h - dp(34f), sp(10f), Skin.dim, Skin.monoBold) }

    private fun windCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return
        title(canvas, Glyph.WIND, str(R.string.sky_wind), w)
        val cx = w - dp(42f); val cy = dp(74f); val r = dp(28f)
        for (i in 0 until 24) { val a = i * PI.toFloat() / 12; val q = dp(if (i % 6 == 0) 2f else 1f); ink.color = if (i == 0) Skin.accent else if (i % 6 == 0) Skin.fg else Skin.dim; val x = cx + sin(a) * r; val yy = cy - cos(a) * r; canvas.drawRect(x - q, yy - q, x + q, yy + q, ink) }
        // Where it goes, trembling with the gusts
        canvas.save(); canvas.rotate(hour.dir + 180 + (1 - k) * 140 + sin(time * 5) * min(7f, (hour.gust - hour.wind)), cx, cy)
        ink.color = Skin.fg; val q = dp(1.6f)
        var yy = -7; while (yy <= 7) { canvas.drawRect(cx - q, cy + yy * dp(2.4f) - q, cx + q, cy + yy * dp(2.4f) + q, ink); yy += 2 }
        ink.color = Skin.accent
        for (j in 0..2) for (i in -j..j) canvas.drawRect(cx + i * dp(3.2f) - q, cy - dp(17f) + j * dp(3.2f) - q, cx + i * dp(3.2f) + q, cy - dp(17f) + j * dp(3.2f) + q, ink)
        canvas.restore()
        big(canvas, "${Math.round(hour.wind * 3.6f)}", "KM/H", h)
        val names = str(R.string.sky_compass).split(' ')
        say(canvas, names[Math.round(hour.dir / 45) % 8] + " · " + str(R.string.sky_gusts, Math.round(hour.gust * 3.6f)), dp(14f), h - dp(14f), sp(9.5f), Skin.dim, room = w - dp(24f))
    }

    private fun dampCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return
        title(canvas, Glyph.DROP, str(R.string.sky_damp), w)
        val s = dp(4.4f)
        for (i in 0 until 50) { val x = w - dp(14f) - (5 - i % 5) * s * 1.3f; val yy = dp(100f) - (i / 5) * s * 1.3f; ink.color = if (i < hour.rh * k / 2) Skin.fg else Skin.line; canvas.drawRect(x, yy, x + s, yy + s, ink) }
        big(canvas, "${Math.round(hour.rh)}", "%", h)
        say(canvas, str(R.string.sky_dew, Math.round(hour.dew)), dp(14f), h - dp(14f), sp(9.5f), Skin.dim, room = w - dp(24f))
    }

    private fun uvCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return
        title(canvas, Glyph.SUN, str(R.string.sky_uv), w)
        squares(canvas, dp(14f), dp(48f), w - dp(28f), dp(12f), 11, hour.uv * k, Skin.fg)
        big(canvas, "${Math.round(hour.uv)}", "/ 11", h)
        val u = Math.round(hour.uv)
        say(canvas, str(if (u < 3) R.string.sky_uv0 else if (u < 6) R.string.sky_uv1 else R.string.sky_uv2), dp(14f), h - dp(14f), sp(9.5f), if (u >= 6) Skin.mark else Skin.dim, room = w - dp(24f))
    }

    private fun pressureCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return; val r = report ?: return
        title(canvas, Glyph.GAUGE, str(R.string.sky_pressure), w)
        // Three hours before, and the line it draws through the day
        val before = r.hours.lastOrNull { it.time <= hour.time - 3 * 3_600_000L }?.hpa ?: hour.hpa
        val change = hour.hpa - before
        val line = r.hours.filter { abs(it.time - hour.time) <= 12 * 3_600_000L }
        val lo = line.minOf { it.hpa }; val hi = max(line.maxOf { it.hpa }, lo + 6)
        line.forEachIndexed { i, p -> if (i > line.size * k) return@forEachIndexed; val x = dp(16f) + (w - dp(32f)) * i / line.size; val yy = dp(72f) - (p.hpa - lo) / (hi - lo) * dp(28f); val on = abs(p.time - hour.time) < 1_800_001; val q = dp(if (on) 3f else 1.5f); ink.color = if (on) Skin.accent else if (p.time > hour.time) Skin.dim else Skin.fg; canvas.drawRect(x - q, yy - q, x + q, yy + q, ink) }
        big(canvas, "${Math.round(hour.hpa)}", "HPA", h)
        say(canvas, str(if (change < -3) R.string.sky_falls2 else if (change < -1) R.string.sky_falls else if (change > 1) R.string.sky_rises else R.string.sky_steady), dp(14f), h - dp(14f), sp(9.5f), if (change < -3) Skin.mark else Skin.dim, room = w - dp(24f))
    }

    private fun seeCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return
        title(canvas, Glyph.SEARCH, str(R.string.sky_see), w)
        // Hills, one behind another, that fade as it gets worse
        for (row in 0..3) { val far = row * 7f + 1; val a = (hour.km / far / 1.2f).coerceIn(0.08f, 1f) * (1 - row * 0.18f) * k; ink.color = Skin.fg; ink.alpha = (255 * a).toInt(); var x = dp(14f); val s = dp(3f); while (x < w - dp(14f)) { val up = (Noise.of(x / dp(16f) + row * 9, row * 3f) * 5).toInt() + row * 2; canvas.drawRect(x, dp(80f) - up * s * 1.2f, x + s * 0.8f, dp(80f) - up * s * 1.2f + s * 0.8f, ink); x += s * 1.2f } }
        ink.alpha = 255
        big(canvas, if (hour.km < 10) "%.1f".format(hour.km) else "${min(30, Math.round(hour.km))}", if (hour.km >= 30) "KM +" else "KM", h)
        say(canvas, str(if (hour.km < 1) R.string.sky_see0 else if (hour.km < 5) R.string.sky_see1 else if (hour.km < 12) R.string.sky_see2 else R.string.sky_see3), dp(14f), h - dp(14f), sp(9.5f), Skin.dim, room = w - dp(24f))
    }

    private fun moonCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return; val r = report ?: return
        title(canvas, Glyph.MOON, str(R.string.sky_moon), w)
        val p = Stars.phase(hour.time).toFloat()
        scene.moon(canvas, w - dp(40f), dp(70f), dp(3f), lerp(0f, p, k), 1f)
        val lit = Math.round((1 - cos(2 * PI * p)) / 2 * 100)
        big(canvas, "$lit", "%", h)
        val names = str(R.string.sky_moons).split('|')
        say(canvas, names[Math.round(p * 8) % 8], dp(14f), h - dp(20f), sp(9.5f), room = w - dp(24f))
        val start = at(hour.time).toLocalDate().atStartOfDay(r.zone).toInstant().toEpochMilli()
        val (up, down) = Stars.moonTimes(start, start + 86_400_000, r.place.lat, r.place.lon)
        say(canvas, listOfNotNull(up?.let { "↑ " + clock(it) }, down?.let { "↓ " + clock(it) }).joinToString("  "), dp(14f), h - dp(8f), sp(8.5f), Skin.dim, room = w - dp(24f))
    }

    private fun airCard(canvas: Canvas, w: Float, h: Float, k: Float, a: Air) {
        title(canvas, Glyph.LUNG, str(R.string.sky_air), w, "PM2.5 ${Math.round(a.pm25)} · NO₂ ${Math.round(a.no2)} · O₃ ${Math.round(a.o3)}")
        val names = str(R.string.sky_airs).split('|')
        val i = if (a.index <= 20) 0 else if (a.index <= 40) 1 else if (a.index <= 60) 2 else if (a.index <= 80) 3 else if (a.index <= 100) 4 else 5
        say(canvas, "${names[i]} (${a.index})", dp(14f), dp(58f), sp(17f), room = w - dp(28f))
        squares(canvas, dp(14f), dp(74f), w - dp(28f), dp(9f), 25, a.index / 4f * k)
        if (a.pollen.isEmpty()) return
        ink.color = Skin.line; canvas.drawRect(dp(14f), dp(100f), w - dp(14f), dp(101f), ink)
        glyph(canvas, Glyph.LEAF, dp(21f), dp(119f), dp(14f), Skin.mark)
        val worst = a.pollen.maxOf { it.second }
        say(canvas, str(R.string.sky_pollen).uppercase(), dp(36f), dp(123f), sp(9.5f), Skin.dim, Skin.monoBold)
        say(canvas, str(listOf(R.string.po_none, R.string.po_low, R.string.po_mid, R.string.po_high)[worst]), w - dp(14f), dp(123f), sp(10f), if (worst > 1) Skin.mark else Skin.dim, align = Paint.Align.RIGHT)
        val cw = (w - dp(28f)) / a.pollen.size
        a.pollen.forEachIndexed { n, (label, level) ->
            val x = dp(14f) + n * cw
            for (j in 0..2) { ink.color = if (j < level * k) (if (level == 3) Skin.accent else Skin.fg) else Skin.line; canvas.drawRect(x, dp(158f) - j * dp(7f), x + cw - dp(6f), dp(158f) - j * dp(7f) + dp(5f), ink) }
            say(canvas, str(label), x, dp(177f), sp(8f), Skin.dim, room = cw - dp(4f))
        }
    }

    private fun sunCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val hour = hour() ?: return; val r = report ?: return
        val start = at(hour.time).toLocalDate().atStartOfDay(r.zone).toInstant().toEpochMilli()
        val (up, down) = Stars.sunTimes(start, start + 86_400_000, r.place.lat, r.place.lon)
        val long = if (up != null && down != null) (down - up) / 60_000 else 0
        title(canvas, Glyph.SUN, str(R.string.sky_sun), w, if (long > 0) str(R.string.sky_long, long / 60, long % 60) else "")
        val base = dp(92f); val n = 48
        val most = (0 until n).maxOf { abs(Stars.sunHeight(start + it * 1_800_000L, r.place.lat, r.place.lon)) }.coerceAtLeast(10.0)
        for (i in 0 until (n * k).toInt()) {
            val t = start + i * 1_800_000L
            val a = (Stars.sunHeight(t, r.place.lat, r.place.lon) / most).toFloat()
            val x = dp(16f) + (w - dp(32f)) * i / (n - 1); val yy = base - a * dp(if (a > 0) 46f else 20f); val q = dp(1.6f)
            ink.color = if (a < 0) Skin.line else if (t <= hour.time) Skin.fg else Skin.dim
            canvas.drawRect(x - q, yy - q, x + q, yy + q, ink)
        }
        ink.color = Skin.line; canvas.drawRect(dp(14f), base, w - dp(14f), base + dp(1f), ink)
        val a = (Stars.sunHeight(hour.time, r.place.lat, r.place.lon) / most).toFloat()
        val x = dp(16f) + (w - dp(32f)) * ((hour.time - start) / 86_400_000f).coerceIn(0f, 1f) * k; val yy = base - a * dp(if (a > 0) 46f else 20f); val q = dp(5f)
        ink.color = Skin.accent; canvas.drawRect(x - q, yy - q, x + q, yy + q, ink)
        up?.let { say(canvas, "↑ " + clock(it), dp(14f), h - dp(13f), sp(13f)) }
        down?.let { say(canvas, clock(it) + " ↓", w - dp(14f), h - dp(13f), sp(13f), align = Paint.Align.RIGHT) }
    }

    /** How it is worked out and how wrong it has been: better said than hidden. */
    private fun trustCard(canvas: Canvas, w: Float, h: Float, k: Float) {
        val r = report ?: return; val hour = hour() ?: return
        title(canvas, Glyph.CHECK, str(R.string.sky_trust), w, str(R.string.sky_models, hour.models))
        val m = r.measure
        say(canvas, if (m != null) str(R.string.sky_measured, "%.0f".format(m.t), m.station.substringAfter('|'), m.km) else str(R.string.sky_unmeasured), dp(14f), dp(54f), sp(11f), room = w - dp(28f))
        if (m != null) say(canvas, str(R.string.sky_measured_at, clock(m.time)), dp(14f), dp(71f), sp(9.5f), Skin.dim, room = w - dp(28f))
        val s = r.score
        var yy = dp(100f)
        if (s != null) {
            val all = s.errors.map { Blend.MODELS[it.key].orEmpty() to kotlin.math.sqrt(it.value) }.sortedBy { it.second }
            say(canvas, str(R.string.sky_checked, s.count), dp(14f), yy, sp(9.5f), Skin.mark, Skin.monoBold, room = w - dp(28f)); yy += dp(22f)
            val most = max(2f, all.maxOf { it.second })
            for ((n, e) in all) {
                say(canvas, n, dp(14f), yy, sp(10f), room = dp(110f))
                squares(canvas, dp(130f), yy - dp(8f), w - dp(190f), dp(8f), 16, e / most * 16 * k, Skin.fg, Skin.fg)
                say(canvas, "%.1f°".format(e), w - dp(14f), yy, sp(10f), Skin.dim, align = Paint.Align.RIGHT); yy += dp(24f)
            }
        }
        say(canvas, str(R.string.sky_never), dp(14f), h - dp(14f), sp(9f), Skin.dim, room = w - dp(28f))
    }
}
