package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/** Pages of square frames plus the dock. Owns paging, drag and drop and the pull towards search. */
class HomeView(c: Context) : ViewGroup(c) {
    interface Listener {
        fun open(app: App, tile: View)
        /** Long press, with the finger still down. */
        fun menu(app: App, tile: TileView)
        /** The finger moved: it was to carry the tile. */
        fun menuAway()
        fun settings()
        fun arranged(pages: List<List<App>>, dock: List<App>)
        fun sized(tile: Int, gap: Int)
        fun searchDrag(distance: Float)
        fun searchRelease(distance: Float, velocity: Float)
        fun openSearch()
        /** The page on the left, pulled in by the finger. */
        fun taskDrag(distance: Float)
        fun taskRelease(distance: Float, velocity: Float)
        fun openTasks()
        /** [app] was dropped on [target], another app or a drawer. */
        fun merged(app: App, target: App, pages: List<List<App>>, dock: List<App>)
    }

    var listener: Listener? = null

    // Grid
    var columns = 4; private set
    var size = 0; private set
    var margin = 0; private set
    /** Space between frames. Generous on purpose: this is the room they have to move. */
    var gap = 0; private set
    private val inner = c.dp(12)
    private val label = TileView.labelHeight(c)
    private var rowStep = 0f
    private var firstRow = 0f
    private var gridTop = 0f
    private var rows = 1
    private var rowsFirst = 1
    private var dockTop = 0f
    private var insetTop = 0
    private var insetBottom = 0

    // Content
    /** Apps of each page, in reading order. */
    private var home = arrayListOf(ArrayList<App>())
    private var dock = ArrayList<App>()
    private val tiles = HashMap<App, TileView>()
    private val clock = ClockWidget(c)
    private val date = DateWidget(c)
    private val battery = BatteryWidget(c)
    val widgets = listOf(clock, date, battery)

    // Paging. Every column of the strip of pages has a scroll position of its own. The one
    // under the finger sticks to it and the others follow, the further the later, so that a
    // movement spreads out from the finger and dies down in a small swing.
    private var page = 0
    private var pages = 1
    private var scroll = FloatArray(0)
    private var speed = FloatArray(0)
    /** Column of the strip where the movement starts. */
    private var anchor = 0
    /** Where the finger wants the page, relative to the current one. Only while it is down. */
    private var pull = 0f
    private var pulled = false
    /** What was left to travel when the finger caught the page. */
    private var caught = 0f
    private var ticking = false
    private var lastTick = 0L
    private val ticker = Choreographer.FrameCallback { tick(it) }
    private val dots = Paint()

    // Touch
    private enum class Mode { NONE, PAGE, SEARCH, TASK, DRAG, DONE }
    private var mode = Mode.NONE
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var velocity: VelocityTracker? = null
    private var held: TileView? = null
    private var lastX = 0f
    private var lastY = 0f
    private var grabX = 0f
    private var grabY = 0f
    private val holdEmpty = Runnable {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        listener?.settings()
    }
    private val flipEdge = object : Runnable {
        override fun run() {
            val dir = edge()
            val app = held?.app
            if (app == null || dir == 0) return
            // Carrying an app past the last page makes a new one
            if (dir > 0 && page == pages - 1 && home[page].any { it !== app }) { home += ArrayList<App>(); arrange(true) }
            turn(dir)
            postDelayed(this, 750)
        }
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        widgets.forEach { addView(it) }
    }

    fun setInsets(top: Int, bottom: Int) {
        if (top == insetTop && bottom == insetBottom) return
        insetTop = top; insetBottom = bottom
        measureGrid()
        requestLayout()
    }

    /** A flame has to be fed today. */
    var calls = false
        set(v) { field = v; invalidate() }

    /** Key of the drawer that is open: its tile has become the panel. */
    var opened: String? = null
        set(v) { field = v; place() }

    fun setContent(pages: List<List<App>>, dock: List<App>) {
        endDrag()
        home = pages.mapTo(ArrayList()) { ArrayList(it) }
        if (home.isEmpty()) home += ArrayList<App>()
        this.dock = ArrayList(dock)
        val keep = (home.flatten() + dock).toSet()
        tiles.keys.filter { it !in keep }.forEach { removeView(tiles.remove(it)) }
        for (a in keep) if (a !in tiles) add(a)
        arrange(false)
        requestLayout()
    }

    private fun add(a: App) = TileView(context, size).also { t ->
        t.app = a
        t.setOnClickListener { listener?.open(a, t) }
        t.setOnLongClickListener { lift(t); true }
        tiles[a] = t
        addView(t)
    }

    fun iconReady(app: App) { for ((a, t) in tiles) if (a === app || a.folder?.apps?.contains(app) == true) t.invalidate() }

    /** A drawer has just been made or filled: its icons fall into place. */
    fun pop(key: String) {
        val t = tiles.entries.firstOrNull { it.key.key == key }?.value ?: return
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        t.swellBy(420, { t.gather = 1f; t.swell = 0f }) { t.gather = Skin.ease.getInterpolation(it); t.swell = (1 - it) * (1 - it) * cos(it * 7f) }
    }

    /** Takes [app] from an open drawer, already under the finger. */
    fun take(app: App, x: Float, y: Float) {
        home[page].add(app)
        val t = tiles[app] ?: add(app)
        arrange(true)
        held = t
        t.lifted = true
        // It may be new here: ready before the next layout, or it would be missing under the finger
        fun exact(n: Int) = MeasureSpec.makeMeasureSpec(n, MeasureSpec.EXACTLY)
        t.measure(exact(size + gap), exact(size + label.toInt()))
        t.layout(0, 0, t.measuredWidth, t.measuredHeight)
        t.visibility = VISIBLE
        t.bringToFront()
        mode = Mode.DRAG
        grabX = (size + gap) / 2f; grabY = size / 2f
        haul(x, y)
    }

    fun haul(x: Float, y: Float) = dragTo(x, y)
    fun land() { mode = Mode.NONE; drop() }

    // ---- Geometry -------------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = measureGrid()

    private fun measureGrid() {
        if (width == 0 || height == 0) return
        columns = if (width / resources.displayMetrics.density >= 600) 7 else 4
        // Same proportions as a stock phone home screen: icons 16.2% of the width, margins 7.2%
        margin = Math.round(width * 0.0722f)
        val room0 = width - 2 * margin
        size = min(if (columns == 4) Math.round(width * 0.162f) else context.dp(68), (room0 - (columns - 1) * context.dp(16)) / columns)
        gap = (room0 - columns * size) / (columns - 1)
        val cell = size + label
        dockTop = height - insetBottom - context.dp(18f) - size
        gridTop = insetTop + context.dp(16f)
        val room = dockTop - context.dp(38f) - gridTop
        val block = 2 * size + gap + context.dp(24f)
        val minGap = context.dp(12f)
        rows = max(1, floor((room + minGap) / (cell + minGap)).toInt())
        rowsFirst = max(1, floor((room - block + minGap) / (cell + minGap)).toInt())
        // Share the spare height so both kinds of page breathe, within reason
        val spare = min(room - rows * cell, room - block - rowsFirst * cell)
        rowStep = cell + (spare / max(1, rows - 1)).coerceIn(minGap, context.dp(26f))
        firstRow = gridTop + block
        for (t in tiles.values) t.size = size
        arrange(false)
        listener?.sized(size, gap)
    }

    private fun capacityFirst() = columns * rowsFirst
    private fun capacity() = columns * rows

    private fun arrange(animated: Boolean) {
        if (size == 0) return
        // What does not fit on a page moves on to the next one
        var n = 0
        while (n < home.size) {
            val room = if (n == 0) capacityFirst() else capacity()
            while (home[n].size > room) {
                if (n == home.size - 1) home += ArrayList<App>()
                home[n + 1].add(0, home[n].removeAt(home[n].size - 1))
            }
            n++
        }
        pages = home.size
        val step = (size + gap).toFloat()

        fun put(v: FrameView, page: Int, col: Int, span: Int, y: Float) {
            v.col = col; v.span = span; v.page = page; v.docked = false
            // Tiles are as wide as their cell, widgets as wide as their frame
            val x = margin + col * step - if (v is TileView) gap / 2f else 0f
            move(v, page * width + x, y, animated)
        }
        put(clock, 0, 0, 2, gridTop)
        put(date, 0, 2, 2, gridTop)
        put(battery, 0, 2, 2, gridTop + clock().toFloat() - half())

        home.forEachIndexed { p, apps ->
            apps.forEachIndexed { i, a ->
                tiles[a]?.let { put(it, p, i % columns, 1, (if (p == 0) firstRow else gridTop) + i / columns * rowStep) }
            }
        }
        val left = if (dock.size == columns) margin.toFloat() else (width - dock.size * step + gap) / 2f
        dock.forEachIndexed { i, a ->
            val t = tiles[a] ?: return@forEachIndexed
            t.docked = true
            t.invalidate()
            move(t, left + i * step - gap / 2f, dockTop, animated)
        }
        if (page > pages - 1 && held == null) page = pages - 1
        if (!ticking && !pulled) rest(page)
        place()
    }

    private fun move(v: FrameView, x: Float, y: Float, animated: Boolean) {
        (v.tag as? ValueAnimator)?.cancel()
        if (!animated || v === held || (v.gx == x && v.gy == y)) { v.gx = x; v.gy = y; return }
        val fx = v.gx; val fy = v.gy
        v.tag = animate(0f, 1f, 180, { v.gx = lerp(fx, x, it); v.gy = lerp(fy, y, it); place() })
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        fun exact(n: Int) = MeasureSpec.makeMeasureSpec(max(0, n), MeasureSpec.EXACTLY)
        clock.measure(exact(clock()), exact(clock()))
        date.measure(exact(clock()), exact(half()))
        battery.measure(exact(clock()), exact(half()))
        for (t in tiles.values) t.measure(exact(size + gap), exact(size + label.toInt()))
    }

    private fun clock() = 2 * size + gap
    private fun half() = (clock() - inner) / 2

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).run { layout(0, 0, measuredWidth, measuredHeight) }
        place()
    }

    // ---- Motion ---------------------------------------------------------------------------

    private fun page(from: Int, dir: Int) = (from + dir).takeIf { it in 0 until pages && dir != 0 }

    /** Makes room for new pages while something moves. */
    private fun columnsReady() {
        val n = pages * columns
        if (scroll.size == n) return
        val was = scroll.size
        scroll = scroll.copyOf(n); speed = speed.copyOf(n)
        for (i in was until n) scroll[i] = if (was > 0) scroll[was - 1] else page * width.toFloat()
    }

    private fun tick(now: Long) {
        ticking = false
        val dt = if (lastTick == 0L) 1 / 60f else ((now - lastTick) / 1e9f).coerceIn(0f, 0.05f)
        lastTick = now
        columnsReady()
        // Small equal steps, so that it feels the same at 60 and at 120 Hz
        val steps = max(1, ceil(dt / 0.004f).toInt())
        repeat(steps) { advance(dt / steps) }
        if (scroll.indices.all { abs(scroll[it] - goal(it)) < 0.5f && abs(speed[it]) < 20f }) {
            lastTick = 0
            if (!pulled) rest(page)
        } else keepMoving()
        place()
    }

    private fun keepMoving() {
        if (ticking) return
        ticking = true
        Choreographer.getInstance().postFrameCallback(ticker)
    }

    private fun advance(dt: Float) {
        if (dt <= 0f) return
        for (i in scroll.indices) {
            val far = min(abs(i - anchor), 2 * columns - 1)
            val to = goal(i)
            if (pulled) {
                val was = scroll[i]
                scroll[i] = if (far == 0) to else to + (was - to) * exp(-dt / (far * LAG))
                speed[i] = lerp(speed[i], (scroll[i] - was) / dt, 0.25f)
            } else {
                val w = max(SLOWEST, QUICKEST - far * CASCADE)
                speed[i] += (w * w * (to - scroll[i]) - 2 * SWING * w * speed[i]) * dt
                scroll[i] += speed[i] * dt
            }
        }
        // Neighbours never touch, however fast it goes
        val most = gap * 0.8f
        for (i in anchor + 1 until scroll.size) scroll[i] = min(scroll[i], scroll[i - 1] + most)
        for (i in min(anchor, scroll.size) - 1 downTo 0) scroll[i] = max(scroll[i], scroll[i + 1] - most)
    }

    /** Where column [i] of the strip is heading. */
    private fun goal(i: Int): Float {
        val at = page * width.toFloat()
        if (!pulled || pull == 0f) return at
        if (page(page, sign(pull).toInt()) != null) return at + pull
        // Nothing on that side: the columns close up against the edge
        val col = i % columns
        val wall = if (pull > 0) col else columns - 1 - col
        return at + sign(pull) * margin * (1 - exp(-abs(pull) / (width * 0.35f))) * (0.45f + 0.2f * wall)
    }

    private fun place() {
        if (width == 0 || size == 0) return
        columnsReady()
        for (i in 0 until childCount) {
            val v = getChildAt(i) as FrameView
            if (v === held && mode == Mode.DRAG) continue
            v.translationY = v.gy
            if (v.docked) { v.pose(0f); v.translationX = v.gx; v.visibility = if (v.gone()) INVISIBLE else VISIBLE; continue }
            val first = v.page * columns + v.col
            val last = first + v.span - 1
            if (last >= scroll.size) { v.visibility = INVISIBLE; continue }
            val at = (scroll[first] + scroll[last]) / 2
            v.translationX = v.gx - at
            v.pose(min(1f, abs(v.page * width - at) / width))
            v.visibility = if (!v.gone() && v.translationX + v.measuredWidth > 0 && v.translationX < width) VISIBLE else INVISIBLE
        }
        invalidate()
    }

    private fun FrameView.gone() = opened != null && (this as? TileView)?.app?.key == opened

    /** Everything still, on page [at]. */
    private fun rest(at: Int) {
        Choreographer.getInstance().removeFrameCallback(ticker)
        ticking = false; lastTick = 0
        page = at; pull = 0f; pulled = false
        columnsReady()
        scroll.fill(at * width.toFloat()); speed.fill(0f)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        rest(page)
    }

    override fun onDraw(canvas: Canvas) {
        if (size == 0 || width == 0) return
        val q = context.dp(5f)
        val step = q * 2.2f
        val x = (width - (pages - 1) * step - q) / 2
        val y = dockTop - context.dp(24f)
        // The way to the torches. It takes the colour of the fire when one of them waits
        dots.color = if (calls) Skin.accent else Skin.dim
        Glyph.FLAME.draw(canvas, x - context.dp(12f), y + q / 2 - context.dp(1f), context.dp(9f), dots)
        dots.color = Skin.dim
        for (i in 0 until pages) canvas.drawRect(x + i * step, y, x + i * step + q, y + q, dots)
        // The marker is as long as the first and the last column are apart
        val a = scroll[page * columns] / width
        val z = scroll[page * columns + columns - 1] / width
        dots.color = Skin.accent
        canvas.drawRect(x + min(a, z) * step, y, x + max(a, z) * step + q, y + q, dots)
    }

    // ---- Paging ---------------------------------------------------------------------------

    /** Turns one page. Without a page on that side, the tiles bump and come back. */
    fun turn(dir: Int): Boolean {
        val next = page(page, dir)
        if (next == null && dir < 0) { listener?.openTasks(); return true }
        // The side it turns towards goes first
        anchor = page * columns + if (dir > 0) 0 else columns - 1
        columnsReady()
        if (next == null) speed.indices.forEach { speed[it] = dir * width * 1.1f }
        release(next ?: page)
        return next != null
    }

    fun toFirstPage() {
        if (page == 0) return
        anchor = page * columns + columns - 1
        release(0)
    }

    private fun release(to: Int) {
        page = to
        pulled = false; pull = 0f
        if (ValueAnimator.areAnimatorsEnabled()) keepMoving() else { rest(to); place() }
    }

    /** The finger takes hold of the strip, even in full flight. */
    private fun grab(x: Float) {
        columnsReady()
        val col = floor((x - margin + gap / 2f) / (size + gap)).toInt().coerceIn(0, columns - 1)
        // The page on screen, not the one it was heading for
        val shown = Math.round(scroll[page * columns + col] / width).coerceIn(0, pages - 1)
        anchor = shown * columns + col
        caught = scroll[anchor] - page * width
        pull = caught
        pulled = true
    }

    private fun pullTo(distance: Float) {
        pull = (caught + distance).coerceIn(-width.toFloat(), width.toFloat())
        keepMoving()
    }

    private fun letGo(vx: Float) {
        val flick = abs(vx) > context.dp(300f)
        val dir = if (flick) -sign(vx) else sign(pull)
        // A flick back towards the current page only cancels
        val turns = if (flick) pull * dir > 0 || caught != 0f else abs(pull) > width * 0.25f
        val next = if (turns) page(page, dir.toInt()) else null
        if (next != null) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        release(next ?: page)
    }

    // ---- Touch ----------------------------------------------------------------------------

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> { decide(e); return mode != Mode.NONE }
            MotionEvent.ACTION_UP -> if (held != null) {
                // Long press without moving: the menu stays
                endDrag()
                return true
            }
            MotionEvent.ACTION_CANCEL -> endDrag()
        }
        return false
    }

    private fun begin(e: MotionEvent) {
        downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
        mode = Mode.NONE
    }

    private fun track(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { velocity?.recycle(); velocity = VelocityTracker.obtain() }
        // The home screen itself moves when the torches come in: only the screen is a fixed reference
        val copy = MotionEvent.obtain(e)
        copy.setLocation(e.rawX, e.rawY)
        velocity?.addMovement(copy)
        copy.recycle()
    }

    private fun decide(e: MotionEvent) {
        lastX = e.x; lastY = e.y
        if (mode != Mode.NONE) return
        val dx = e.x - downX
        val dy = e.y - downY
        if (held != null) {
            if (abs(dx) > slop || abs(dy) > slop) { mode = Mode.DRAG; held!!.bringToFront(); listener?.menuAway() }
            return
        }
        if (abs(dx) > slop && abs(dx) > abs(dy)) {
            downX = e.x
            // On the left of the first page burn the torches
            if (dx > 0 && page == 0 && !ticking) { mode = Mode.TASK; downX = e.rawX } else { mode = Mode.PAGE; grab(e.x) }
        } else if (-dy > slop && -dy > abs(dx)) {
            mode = Mode.SEARCH
            downY = e.y
        } else if (dy > slop) {
            removeCallbacks(holdEmpty)
            return
        }
        if (mode != Mode.NONE) removeCallbacks(holdEmpty)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // onIntercept already tracked the first DOWN
        if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (mode == Mode.NONE) postDelayed(holdEmpty, ViewConfiguration.getLongPressTimeout().toLong())
            MotionEvent.ACTION_MOVE -> {
                decide(e)
                when (mode) {
                    Mode.PAGE -> pullTo(downX - e.x)
                    Mode.TASK -> listener?.taskDrag(max(0f, e.rawX - downX))
                    Mode.SEARCH -> listener?.searchDrag(max(0f, downY - e.y))
                    Mode.DRAG -> dragTo(e.x, e.y)
                    Mode.NONE, Mode.DONE -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(holdEmpty)
                velocity?.computeCurrentVelocity(1000)
                val vx = velocity?.xVelocity ?: 0f
                val vy = velocity?.yVelocity ?: 0f
                val done = mode
                mode = Mode.NONE
                when (done) {
                    Mode.PAGE -> if (e.actionMasked == MotionEvent.ACTION_UP) letGo(vx) else release(page)
                    Mode.TASK -> listener?.taskRelease(max(0f, e.rawX - downX), if (e.actionMasked == MotionEvent.ACTION_UP) vx else 0f)
                    Mode.SEARCH -> listener?.searchRelease(max(0f, downY - e.y), vy)
                    Mode.DRAG -> drop()
                    Mode.NONE, Mode.DONE -> endDrag()
                }
                velocity?.recycle(); velocity = null
            }
        }
        return true
    }

    // ---- Drag and drop --------------------------------------------------------------------

    private fun lift(t: TileView) {
        held = t
        t.lifted = true
        grabX = lastX - t.translationX
        grabY = lastY - t.translationY
        t.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        t.app?.let { listener?.menu(it, t) }
    }

    private fun edge() = when {
        lastX < context.dp(22f) -> -1
        lastX > width - context.dp(22f) -> 1
        else -> 0
    }

    private fun dragTo(x: Float, y: Float) {
        val t = held ?: return
        val wasEdge = edge()
        lastX = x; lastY = y
        t.translationX = x - grabX
        t.translationY = y - grabY
        t.pose(0f)
        t.scaleX = shrink; t.scaleY = shrink
        if (edge() == 0) removeCallbacks(flipEdge)
        else if (wasEdge == 0 || !flipPending) { flipPending = true; removeCallbacks(flipEdge); postDelayed(flipEdge, 450) }
        if (edge() == 0) flipPending = false
        if (ticking || edge() != 0) { aim(null); return }
        val over = under(t)
        aim(over)
        if (over != null) { removeCallbacks(shift); slot = -1; return }
        // Tiles make way only once the finger stops: slowing down towards one must not scare it off
        val s = slot(t)
        if (s == slot && hypot(x - stopX, y - stopY) < context.dp(4f)) return
        slot = s; stopX = x; stopY = y
        removeCallbacks(shift); postDelayed(shift, 320)
    }

    /** The tile that would take the held one in. */
    private var into: TileView? = null
    private var shrink = 1f
    private var shrinking: ValueAnimator? = null
    private var slot = -1
    private var stopX = 0f
    private var stopY = 0f
    private val shift = Runnable { if (mode == Mode.DRAG && into == null && !ticking) held?.let { reorder(it, false) } }

    private fun under(t: TileView): TileView? {
        if (t.app?.folder != null) return null
        val x = t.translationX + t.width / 2f; val y = t.translationY + size / 2f
        return tiles.values.firstOrNull {
            it !== t && it.visibility == VISIBLE && (it.docked || it.page == page) && (it.app?.folder?.apps?.size ?: 0) < Box.MOST &&
                hypot(it.translationX + it.width / 2f - x, it.translationY + size / 2f - y) < size * 0.44f
        }
    }

    private fun slot(t: TileView): Int {
        val col = floor((t.translationX + t.width / 2f - margin + gap / 2f) / (size + gap)).toInt()
        val y = t.translationY + size / 2f
        return if (y > dockTop - context.dp(12f)) 1000 + col else floor((y - if (page == 0) firstRow else gridTop) / rowStep).toInt() * columns + col
    }

    /** The target swells and the held tile gets small enough to fit in. */
    private fun aim(over: TileView?) {
        val was = into
        if (over === was) return
        into = over
        was?.swellTo(0f)
        over?.let { it.swellTo(1f); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        shrinking?.cancel()
        shrinking = animate(shrink, if (over != null) 0.62f else 1f, 180, { shrink = it; held?.run { scaleX = it; scaleY = it } })
    }

    private var flipPending = false

    private fun reorder(t: TileView, dropping: Boolean) {
        val app = t.app ?: return
        val cx = t.translationX + t.width / 2f
        val cy = t.translationY + size / 2f
        val step = (size + gap).toFloat()

        if (cy > dockTop - context.dp(12f)) {
            val inDock = app in dock
            val n = dock.size + if (inDock) 0 else 1
            if (n > columns) {
                if (!dropping) return
                // Dock is full: trade places
                val i = ((cx - margin) / step).toInt().coerceIn(0, dock.size - 1)
                val from = home.first { app in it }
                from[from.indexOf(app)] = dock[i]
                dock[i] = app
            } else {
                val left = (width - n * step + gap) / 2f
                val i = floor((cx - left) / step).toInt().coerceIn(0, n - 1)
                if (inDock && dock.indexOf(app) == i) return
                dock.remove(app)
                home.forEach { it.remove(app) }
                dock.add(i, app)
            }
        } else {
            val col = floor((cx - margin + gap / 2f) / step).toInt().coerceIn(0, columns - 1)
            val top = if (page == 0) firstRow else gridTop
            val row = floor((cy - top) / rowStep).toInt().coerceIn(0, (if (page == 0) rowsFirst else rows) - 1)
            val apps = home[page]
            val was = apps.indexOf(app)
            val i = (row * columns + col).coerceIn(0, if (was >= 0) apps.size - 1 else apps.size)
            if (was == i) return
            dock.remove(app)
            home.forEach { it.remove(app) }
            apps.add(i, app)
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        arrange(true)
    }

    private fun drop() {
        val t = held ?: return
        removeCallbacks(shift)
        val target = into?.app
        val app = t.app
        if (target != null && app != null) {
            endDrag()
            home.forEach { it.remove(app) }
            dock.remove(app)
            listener?.merged(app, target, home.filterIndexed { i, p -> i == 0 || p.isNotEmpty() }.map { it.toList() }, dock.toList())
            return
        }
        reorder(t, true)
        // Glide from under the finger to the slot
        val x = t.translationX + if (t.docked) 0f else page * width.toFloat()
        val y = t.translationY
        endDrag()
        t.gx = x; t.gy = y
        val empty = (1 until home.size).filter { home[it].isEmpty() }
        if (empty.isEmpty()) arrange(true) else {
            page -= empty.count { it <= page }
            home = home.filterIndexedTo(ArrayList()) { i, _ -> i !in empty }
            rest(page)
            arrange(false)
        }
        listener?.arranged(home.map { it.toList() }, dock.toList())
    }

    private fun endDrag() {
        removeCallbacks(flipEdge)
        flipPending = false
        removeCallbacks(shift)
        slot = -1
        aim(null)
        shrinking?.cancel(); shrink = 1f
        held?.run { lifted = false; pose(0f) }
        held = null
    }

    private companion object {
        /** Seconds each column is late on the previous one while the finger leads. */
        const val LAG = 0.007f
        /** Springs, in radians per second: the column let go of, what each next one loses, the least. */
        const val QUICKEST = 25f
        const val CASCADE = 1.3f
        const val SLOWEST = 15f
        /** Damping. Under 1 it swings: here by about 2%. */
        const val SWING = 0.78f
    }

    // ---- Accessibility --------------------------------------------------------------------

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.contentDescription = context.getString(R.string.cd_home)
        info.isScrollable = pages > 1
        info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.addAction(AccessibilityAction(R.id.open_search, context.getString(R.string.cd_open_search)))
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> turn(1)
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> turn(-1)
        R.id.open_search -> { listener?.openSearch(); true }
        else -> super.performAccessibilityAction(action, args)
    }
}
