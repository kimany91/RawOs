package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The settings. They grow out of the frame of RawOs, then their tabs slide under the finger like
 * the pages of the home screen: each line on its own spring, the lower the later. The title is a
 * panel of dots that light up and go out.
 */
@SuppressLint("ViewConstructor")
class Console(c: Context) : FrameLayout(c) {
    /** One tab. The first view of [lines] is its top. */
    class Page(val name: String, val glyph: Glyph, val lines: List<View>)

    /** Covers everything, or not any more. */
    var onCover: (Boolean) -> Unit = {}
    var version = ""
    var isOpen = false; private set

    private var pages = emptyList<Page>()
    private val columns = ArrayList<ScrollView>()
    private val bar = Bar(c)
    private val head = Head(c)
    val dissolve = Dissolve(c)
    private var top = 0
    private var bottom = 0

    /** What it grows out of. */
    private var from: RectF? = null
    private var open = 0f
    private var opening: ValueAnimator? = null
    /** Milliseconds since the lines began to come in. */
    private var entered = 0f
    /** The window onto the wallpaper: 1 when it is still shut. */
    private var shut = 1f

    var index = 0; private set
    /** One spring for each line on the screen; the last serves all that follow. */
    private val lags = List(9) { Spring(25f - 1.7f * it, 0.86f) }
    private var ticking = false
    private var last = 0L
    private val tick = Choreographer.FrameCallback { tick(it) }
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        visibility = GONE
        setWillNotDraw(false)
        isClickable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        clipChildren = false
        addView(head); addView(bar); addView(dissolve, LayoutParams(-1, -1))
    }

    val preview get() = views().filterIsInstance<Preview>().firstOrNull()
    private fun views(v: View = this): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    fun setPages(all: List<Page>) {
        columns.forEach(::removeView); columns.clear()
        pages = all
        index = index.coerceIn(0, max(0, all.size - 1))
        for (p in all) {
            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
            for (v in p.lines) column.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(9) })
            columns += ScrollView(context).apply {
                isVerticalScrollBarEnabled = false; clipToPadding = false; clipChildren = false; overScrollMode = OVER_SCROLL_NEVER
                addView(column)
                setOnScrollChangeListener { _, _, _, _, _ -> this@Console.invalidate() }
            }
        }
        columns.forEachIndexed { i, s -> addView(s, i, LayoutParams(-1, -1)) }
        bar.fill()
        inset()
    }

    fun setInsets(t: Int, b: Int) { top = t; bottom = b; inset() }

    private fun inset() {
        val m = context.dp(24)
        for (s in columns) {
            (s.layoutParams as LayoutParams).setMargins(0, top + context.dp(HEAD), 0, bottom + context.dp(BAR))
            s.setPadding(m, context.dp(6), m, context.dp(12))
        }
        head.layoutParams = LayoutParams(-1, top + context.dp(HEAD), android.view.Gravity.TOP)
        bar.layoutParams = LayoutParams(-1, bottom + context.dp(BAR), android.view.Gravity.BOTTOM)
        preview?.setInsets(top)
        requestLayout()
    }

    // ---- State ----------------------------------------------------------------------------

    /** Something may have changed elsewhere. */
    fun refresh() { if (isOpen) views().forEach { (it as? Piece)?.bind() } }

    /** New colours everywhere. */
    fun repaint() { if (visibility != GONE) views().forEach { (it as? Palette)?.repaint(); it.invalidate() } }

    /** The look changes in a wave that starts from [v]. */
    fun wave(v: View, change: () -> Unit) {
        val at = IntArray(2).also(v::getLocationInWindow); val me = IntArray(2).also(::getLocationInWindow)
        dissolve.play(this, at[0] - me[0] + v.width / 2f, at[1] - me[1] + v.height / 2f) { change(); repaint() }
    }

    // ---- In and out -----------------------------------------------------------------------

    /** [frame] is where it comes from, on this screen. */
    fun open(frame: RectF?) {
        if (isOpen) return
        isOpen = true
        from = frame
        visibility = VISIBLE
        index = 0
        lags.forEach { it.to = 0f; it.rest() }
        entered = 0f; shut = 1f
        columns.forEach { it.scrollTo(0, 0) }
        head.show(pages.firstOrNull()?.name.orEmpty(), true)
        views().forEach { (it as? Piece)?.bind(true) }
        requestFocus()
        opening?.cancel()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (!ValueAnimator.areAnimatorsEnabled()) { open = 1f; entered = ENTER; shut = 0f; place(); onCover(true); return }
        place()
        opening = animate(open, 1f, 340, { open = it; place() }) { onCover(true) }
        run()
    }

    fun close(animated: Boolean = true) {
        if (!isOpen) return
        isOpen = false
        opening?.cancel()
        onCover(false)
        shut = 1f
        if (!animated || !ValueAnimator.areAnimatorsEnabled()) { gone(); return }
        opening = animate(open, 0f, 260, { open = it; place() }, ::gone)
    }

    private fun gone() { opening?.cancel(); visibility = GONE; open = 0f; from = null }

    // ---- Motion ---------------------------------------------------------------------------

    private fun run() {
        if (!ValueAnimator.areAnimatorsEnabled()) { lags.forEach { it.rest() }; head.settle(); place(); return }
        if (ticking || !isAttachedToWindow) return
        ticking = true; last = 0
        Choreographer.getInstance().postFrameCallback(tick)
    }

    private fun tick(now: Long) {
        ticking = false
        if (visibility != VISIBLE) return
        val dt = if (last == 0L) 1 / 60f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        var moving = held
        lags.forEachIndexed { i, s ->
            // The line under the finger does not lag
            if (held && i == 0) return@forEachIndexed
            s.advance(dt)
            if (s.still(0.0006f)) s.rest() else moving = true
        }
        if (open > 0.3f && entered < ENTER) { entered += dt * 1000; moving = true }
        if (open == 1f && isOpen && shut > 0f) { shut = max(0f, shut - dt / 0.25f); moving = true }
        if (head.step(dt)) moving = true
        if (open < 1f && isOpen) moving = true
        place()
        if (!moving) return
        ticking = true
        Choreographer.getInstance().postFrameCallback(tick)
    }

    private fun place() {
        val shown = ((open - 0.45f) / 0.55f).coerceIn(0f, 1f)
        columns.forEachIndexed { p, s ->
            val column = s.getChildAt(0) as LinearLayout
            var near = false
            for (i in 0 until column.childCount) {
                val v = column.getChildAt(i)
                val away = p - lags[min(i, lags.size - 1)].at
                if (abs(away) < 1f) near = true
                val u = Skin.ease.getInterpolation(((entered - 38f * i) / 300f).coerceIn(0f, 1f))
                v.translationX = away * width
                v.translationY = (1 - u) * context.dp(46f)
                v.alpha = u * shown * (1 - 0.7f * min(1f, abs(away)))
            }
            s.visibility = if (near && shown > 0f) VISIBLE else INVISIBLE
        }
        head.alpha = shown; bar.alpha = shown
        bar.translationY = (1 - Skin.ease.getInterpolation((entered / 340f).coerceIn(0f, 1f))) * context.dp(40f)
        bar.at = lags[0].at
        invalidate()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); place() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val k = open
        ground.color = Heat.mix(Skin.tile, Skin.bg, k)
        ground.alpha = (255 * min(1f, k * 6)).toInt()
        val round = context.dp(5f) * (1 - k)
        val hole = if (Skin.wallpaper && k == 1f) preview else null
        if (hole == null || hole.width == 0) {
            canvas.drawRoundRect(edge(), round, round, ground)
            return
        }
        // The real wallpaper is behind the window: nothing is painted where the small home screen goes
        val (x, y) = where(hole)
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.clipOutPath(hole.shape)
        canvas.translate(-x, -y)
        canvas.drawRect(0f, 0f, w, h, ground)
        canvas.restoreToCount(save)
        if (shut > 0f) { ground.alpha = (255 * shut).toInt(); canvas.drawRect(x, y, x + hole.width, y + hole.height, ground) }
    }

    private val rim = RectF()

    /** The square that grows, or the whole screen. */
    private fun edge(): RectF {
        val w = width.toFloat(); val h = height.toFloat(); val k = open
        val r = from ?: RectF(w * 0.4f, h / 2 - w * 0.1f, w * 0.6f, h / 2 + w * 0.1f)
        return rim.apply { set(lerp(r.left, 0f, k), lerp(r.top, 0f, k), lerp(r.right, w, k), lerp(r.bottom, h, k)) }
    }

    /** Nothing sticks out of the square while it grows. */
    override fun dispatchDraw(canvas: Canvas) {
        if (open >= 1f) return super.dispatchDraw(canvas)
        val save = canvas.save()
        canvas.clipRect(edge())
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
    }

    /** Top left corner of [v] as it is drawn, whatever has moved on the way. */
    private fun where(v: View): Pair<Float, Float> {
        var x = 0f; var y = 0f
        var at = v
        while (at !== this) {
            x += at.x; y += at.y
            val p = at.parent as View
            x -= p.scrollX; y -= p.scrollY
            at = p
        }
        return x to y
    }

    // ---- Touch ----------------------------------------------------------------------------

    private var held = false
    private var downX = 0f
    private var downY = 0f
    private var caught = 0f
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var velocity: VelocityTracker? = null

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        gone()
        return false
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; held = false }
            MotionEvent.ACTION_MOVE -> return decide(e)
            // A slow phone may only tell where it began and where it ended
            MotionEvent.ACTION_UP -> if (decide(e)) { follow(e); release(); return true }
        }
        return false
    }

    private fun track(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { velocity?.recycle(); velocity = VelocityTracker.obtain() }
        velocity?.addMovement(e)
    }

    private fun decide(e: MotionEvent): Boolean {
        if (held) return true
        val dx = e.x - downX
        if (abs(dx) > slop && abs(dx) > abs(e.y - downY)) { held = true; downX += if (dx > 0) slop else -slop; caught = lags[0].at; run() }
        return held
    }

    @Suppress("ClickableViewAccessibility") // Nothing here answers to a plain click
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (decide(e)) follow(e)
            MotionEvent.ACTION_UP -> if (decide(e)) { follow(e); release() }
            MotionEvent.ACTION_CANCEL -> if (held) release()
        }
        return true
    }

    private fun follow(e: MotionEvent) {
        val to = caught - (e.x - downX) / width
        val most = pages.size - 1f
        val at = if (to < 0) to * 0.25f else if (to > most) most + (to - most) * 0.25f else to
        lags.forEach { it.to = at }
        lags[0].at = at; lags[0].speed = 0f
        title(Math.round(at))
        place()
    }

    private fun release() {
        held = false
        velocity?.computeCurrentVelocity(1000)
        val vx = velocity?.xVelocity ?: 0f
        val at = lags[0].at
        // A flick always turns, even when it was so quick that nothing moved yet
        val to = when {
            abs(vx) <= context.dp(260f) -> Math.round(at)
            vx < 0 -> max(ceil(at), floor(caught + 0.02f) + 1).toInt()
            else -> min(floor(at), ceil(caught - 0.02f) - 1).toInt()
        }
        lags[0].speed = -vx / width
        go(to)
        velocity?.recycle(); velocity = null
    }

    /** The title follows what fills the screen most. */
    private fun title(i: Int) {
        val to = i.coerceIn(0, pages.size - 1)
        if (to == index) return
        index = to
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        head.show(pages[to].name, false)
    }

    fun go(to: Int) {
        val i = to.coerceIn(0, pages.size - 1)
        title(i)
        lags.forEach { it.to = i.toFloat() }
        run()
    }

    // ---- Top and bottom -------------------------------------------------------------------

    private inner class Head(c: Context) : FrameLayout(c) {
        private val board = Board(11 * Dots.ADVANCE)
        private val bold = Skin.text(Skin.monoBold, c.sp(11f))
        private val shutter = Sign(c, Glyph.MISSED, R.string.cs_close) { Skin.dim }.apply { setOnClickListener { close() } }

        init {
            setWillNotDraw(false)
            addView(shutter, LayoutParams(c.dp(48), c.dp(44), android.view.Gravity.BOTTOM or android.view.Gravity.END).apply { marginEnd = c.dp(9); bottomMargin = c.dp(62) })
        }

        fun show(s: String, now: Boolean) { board.text = s; contentDescription = s; if (now) board.settle(); invalidate(); if (!now) run() }
        fun step(dt: Float) = board.step(dt).also { if (it) invalidate() }
        fun settle() { board.settle(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            val m = context.dp(24f)
            bold.color = Skin.dim
            canvas.drawText("RAWOS $version", m, height - context.dp(80f), bold)
            board.draw(canvas, m, height - context.dp(58f), context.dp(4.6f), Skin.fg)
        }
    }

    private inner class Bar(c: Context) : LinearLayout(c) {
        private val paint = Paint()
        var at = 0f
            set(v) {
                if (v == field) return
                field = v
                for (i in 0 until childCount) (getChildAt(i) as Tab).near = (1 - abs(v - i)).coerceIn(0f, 1f)
                invalidate()
            }

        init { setWillNotDraw(false); setPadding(c.dp(14), 0, c.dp(14), 0); isClickable = true }

        fun fill() {
            removeAllViews()
            pages.forEachIndexed { i, p -> addView(Tab(context, p).apply { near = if (i == index) 1f else 0f; setOnClickListener { go(i) } }, LayoutParams(0, context.dp(BAR), 1f)) }
        }

        override fun onDraw(canvas: Canvas) {
            // Lines go under it
            paint.color = Skin.bg
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.color = Skin.line
            canvas.drawRect(context.dp(24f), 0f, width - context.dp(24f), context.dp(1f), paint)
            if (childCount == 0) return
            // As long as the first and the last line are apart
            val cell = (width - paddingLeft - paddingRight) / childCount.toFloat()
            val a = min(at, lags.last().at); val z = max(at, lags.last().at)
            val q = context.dp(5f)
            paint.color = Skin.accent
            val x = paddingLeft + cell / 2 - q / 2
            canvas.drawRect((x + a * cell).coerceAtLeast(0f), context.dp(57f), (x + z * cell + q).coerceAtMost(width.toFloat()), context.dp(57f) + q, paint)
        }
    }

    private class Tab(c: Context, private val page: Page) : View(c) {
        var near = 0f
            set(v) { if (v != field) { field = v; isSelected = v > 0.5f; invalidate() } }
        private val paint = Paint()
        private val text = Skin.text(Skin.monoBold, c.sp(9f), Paint.Align.CENTER)

        init { contentDescription = page.name; isClickable = true; isFocusable = true; defaultFocusHighlightEnabled = false }

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(info); info.isSelected = near > 0.5f }

        override fun onDraw(canvas: Canvas) {
            paint.color = Heat.mix(Skin.dim, Skin.fg, near)
            text.color = paint.color
            page.glyph.draw(canvas, width / 2f, context.dp(23f) - context.dp(2f) * near + if (isPressed) context.dp(2f) else 0f, context.dp(18f), paint)
            canvas.drawText(page.name, width / 2f, context.dp(48f), text)
        }
    }

    private companion object {
        const val HEAD = 106
        const val BAR = 70
        /** Milliseconds for the last line to be in place. */
        const val ENTER = 680f
    }
}
