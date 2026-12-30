package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/** Pages of square frames plus the dock. Owns paging, drag and drop and the pull towards search. */
class HomeView(c: Context) : ViewGroup(c) {
    interface Listener {
        fun open(app: App, tile: View)
        fun menu(app: App)
        fun settings()
        fun arranged(pages: List<List<App>>, dock: List<App>)
        fun sized(tile: Int, gap: Int)
        fun searchDrag(distance: Float)
        fun searchRelease(distance: Float, velocity: Float)
        fun openSearch()
    }

    var listener: Listener? = null

    // Grid
    var columns = 4; private set
    var size = 0; private set
    var margin = 0; private set
    /** Space between frames. Generous on purpose: this is the room they have to stretch. */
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

    // Paging. While dragging, the page stays put and only [pull] grows. Then either a
    // release carries everything to the next page, or the tiles spring back.
    private var page = 0
    private var pages = 1
    /** Finger travel in pixels, positive towards the next page. */
    private var pull = 0f
    /** 1 while held, then swings back to 0 when the pull is abandoned. */
    private var spring = 1f
    private var from = 0
    /** Milliseconds since the tiles were let go, negative when there is no page turn. */
    private var clockMs = -1f
    private var pager: ValueAnimator? = null
    private val dots = Paint()

    // Touch
    private enum class Mode { NONE, PAGE, SEARCH, DRAG, DONE }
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

    fun setContent(pages: List<List<App>>, dock: List<App>) {
        endDrag()
        home = pages.mapTo(ArrayList()) { ArrayList(it) }
        if (home.isEmpty()) home += ArrayList<App>()
        this.dock = ArrayList(dock)
        val keep = (home.flatten() + dock).toSet()
        tiles.keys.filter { it !in keep }.forEach { removeView(tiles.remove(it)) }
        for (a in keep) if (a !in tiles) {
            val t = TileView(context, size)
            t.app = a
            t.setOnClickListener { listener?.open(a, t) }
            t.setOnLongClickListener { lift(t); true }
            tiles[a] = t
            addView(t)
        }
        arrange(false)
        requestLayout()
    }

    fun iconReady(app: App) { tiles[app]?.invalidate() }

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
        if (page > pages - 1 && held == null) { pager?.cancel(); rest(pages - 1) }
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

    /** How far a tile may reach: never past the edge of the screen. */
    private fun reach() = min(margin - context.dp(6f), gap * 0.8f)

    /** Position in the wave: tiles on the side the finger pulls towards move first. */
    private fun order(v: FrameView, dir: Int) = if (dir > 0) v.col else columns - v.col - v.span

    /** Stretch of a held tile. Firm at first, then it saturates like a rubber band. */
    private fun tension(order: Int): Float {
        val next = page(if (clockMs >= 0) from else page, sign(pull).toInt())
        val travel = max(0f, abs(pull) - order * width * 0.014f)
        val firm = if (next == null) 0.55f else 1f
        return reach() * firm * (1 - exp(-travel / (width * 0.13f))) * spring
    }

    private fun page(from: Int, dir: Int) = (from + dir).takeIf { it in 0 until pages && dir != 0 }

    /**
     * Stretch of a tile in flight, [u] going from 0 to 1: the hooked side holds on a bit
     * longer, then catches up, overshoots into a slight squash and settles.
     */
    private fun flight(u: Float, start: Float): Float {
        val most = gap * 0.85f
        if (u <= 0f) return start
        if (u < HOLD) return lerp(start, most, sin(u / HOLD * PI / 2).toFloat())
        val q = min(1f, (u - HOLD) / (1 - HOLD))
        return most * exp(-2.6f * q) * cos(1.5 * PI * q).toFloat()
    }

    private fun place() {
        if (width == 0) return
        val flying = clockMs >= 0
        val dir = if (flying) sign((page - from).toFloat()).toInt() else if (pull >= 0) 1 else -1
        for (i in 0 until childCount) {
            val v = getChildAt(i) as FrameView
            if (v === held && mode == Mode.DRAG) continue
            v.translationY = v.gy
            if (v.docked) {
                v.stretch(0f, 0f)
                v.translationX = v.gx
                v.visibility = VISIBLE
                continue
            }
            val order = order(v, dir)
            val x: Float
            val stretch: Float
            if (flying) {
                val arriving = v.page == page
                if (!arriving && v.page != from) { v.visibility = INVISIBLE; continue }
                val u = ((clockMs - (order + if (arriving) columns else 0) * STEP) / FLIGHT).coerceIn(0f, 1f)
                val start = if (arriving) 0f else tension(order)
                val lead = lerp(start, width.toFloat(), Skin.ease.getInterpolation(u))
                x = v.gx - v.page * width + dir * ((if (arriving) width else 0) - lead)
                stretch = flight(u, start)
            } else {
                stretch = tension(order)
                x = v.gx - page * width - dir * stretch
            }
            v.translationX = x
            // The leading side is where the view is, the other one trails behind
            if (dir > 0) v.stretch(0f, stretch) else v.stretch(stretch, 0f)
            val side = if (v is TileView) gap / 2f else 0f
            val l = x + side - if (dir > 0) 0f else stretch
            val r = x + v.measuredWidth - side + if (dir > 0) stretch else 0f
            v.visibility = if (r > 0 && l < width) VISIBLE else INVISIBLE
        }
        invalidate()
    }

    /** Skips to the end of whatever is moving. */
    private fun finish() {
        pager?.end()
        pager?.cancel() // ending a tug starts its way back
        if (clockMs < 0) rest(page)
    }

    private fun rest(at: Int) {
        page = at; from = at; pull = 0f; spring = 1f; clockMs = -1f
    }

    override fun onDraw(canvas: Canvas) {
        if (size == 0) return
        val q = context.dp(5f)
        val step = q * 2.2f
        val x = (width - (pages - 1) * step - q) / 2
        val y = dockTop - context.dp(24f)
        dots.color = Skin.dim
        for (i in 0 until pages) canvas.drawRect(x + i * step, y, x + i * step + q, y + q, dots)
        // The marker obeys the same rules: hooked, stretched, released
        val tug = sign(pull) * 0.5f * tension(0) / reach()
        val a: Float
        val z: Float
        if (clockMs >= 0) {
            fun at(start: Float, late: Float) = lerp(start, page.toFloat(), Skin.ease.getInterpolation(((clockMs - late) / FLIGHT).coerceIn(0f, 1f)))
            a = at(from + tug, 0f); z = at(from.toFloat(), 90f)
        } else {
            a = page + tug; z = page.toFloat()
        }
        dots.color = Skin.RED
        canvas.drawRect(x + min(a, z) * step, y, x + max(a, z) * step + q, y + q, dots)
    }

    // ---- Paging ---------------------------------------------------------------------------

    /** Turns one page. Without a page on that side, the tiles tug and come back. */
    fun turn(dir: Int): Boolean {
        finish()
        val next = page(page, dir)
        if (next == null) {
            pager = animate(0f, dir * width * 0.2f, 110, { pull = it; place() }) { letGo() }
            return false
        }
        release(next)
        return true
    }

    fun toFirstPage() {
        finish()
        if (page != 0) release(0)
    }

    /** Lets go of everything: both pages fly by, whatever the distance between them. */
    private fun release(to: Int) {
        pager?.cancel()
        from = page
        page = to
        spring = 1f
        val total = FLIGHT + STEP * (2 * columns - 1)
        clockMs = 0f
        pager = animate(0f, total, total.toLong(), { clockMs = it; place() }) { rest(to); place() }
            .apply { interpolator = LinearInterpolator() }
    }

    /** Not pulled far enough: back in place with a small swing. */
    private fun letGo() {
        pager?.cancel()
        if (pull == 0f) return
        pager = animate(0f, 1f, 300, { spring = exp(-3.5f * it) * cos(2.5 * PI * it).toFloat(); place() }) { rest(page); place() }
            .apply { interpolator = LinearInterpolator() }
    }

    // ---- Touch ----------------------------------------------------------------------------

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> { decide(e); return mode != Mode.NONE }
            MotionEvent.ACTION_UP -> held?.let { tile ->
                // Long press without moving: show the menu
                endDrag()
                tile.app?.let { listener?.menu(it) }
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
        velocity?.addMovement(e)
    }

    private fun decide(e: MotionEvent) {
        lastX = e.x; lastY = e.y
        if (mode != Mode.NONE) return
        val dx = e.x - downX
        val dy = e.y - downY
        if (held != null) {
            if (abs(dx) > slop || abs(dy) > slop) { mode = Mode.DRAG; held!!.bringToFront() }
            return
        }
        if (abs(dx) > slop && abs(dx) > abs(dy)) {
            mode = Mode.PAGE
            downX = e.x
            // Quick successive swipes: the previous turn is over
            finish()
            spring = 1f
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
                    Mode.PAGE -> {
                        pull = downX - e.x
                        place()
                        // Pulled as far as it goes: it slips out of your fingers
                        if (abs(pull) > width * 0.42f) page(page, sign(pull).toInt())?.let {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            mode = Mode.DONE
                            release(it)
                        }
                    }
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
                    Mode.PAGE -> {
                        val dir = sign(pull)
                        val speed = -vx * dir
                        val next = page(page, dir.toInt())
                        val enough = speed > context.dp(300f) || (abs(pull) > width * 0.16f && speed > -context.dp(150f))
                        if (next != null && enough && e.actionMasked == MotionEvent.ACTION_UP) release(next) else letGo()
                    }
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
        t.stretch(0f, 0f)
        if (edge() == 0) removeCallbacks(flipEdge)
        else if (wasEdge == 0 || !flipPending) { flipPending = true; removeCallbacks(flipEdge); postDelayed(flipEdge, 450) }
        if (edge() == 0) flipPending = false
        if (pager?.isRunning != true && edge() == 0) reorder(t, false)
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
        reorder(t, true)
        // Glide from under the finger to the slot
        val x = t.translationX + if (t.docked) 0f else page * width.toFloat()
        val y = t.translationY
        endDrag()
        t.gx = x; t.gy = y
        val empty = (1 until home.size).filter { home[it].isEmpty() }
        if (empty.isEmpty()) arrange(true) else {
            finish()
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
        held?.lifted = false
        held = null
    }

    private companion object {
        /** Time one tile takes to cross the screen, and the delay between two columns. */
        const val FLIGHT = 300f
        const val STEP = 10f
        /** Part of the flight during which the trailing side still holds on. */
        const val HOLD = 0.3f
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
