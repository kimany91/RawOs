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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Pages of square frames plus the dock. Owns paging, drag and drop and the pull towards search. */
class HomeView(c: Context) : ViewGroup(c) {
    interface Listener {
        fun open(app: App, tile: View)
        fun menu(app: App)
        fun settings()
        fun arranged(home: List<App>, dock: List<App>)
        fun sized(tile: Int, gap: Int)
        fun searchDrag(distance: Float)
        fun searchRelease(distance: Float, velocity: Float)
        fun openSearch()
    }

    var listener: Listener? = null

    // Grid
    var columns = 4; private set
    var size = 0; private set
    val margin = c.dp(26)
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
    private var home = ArrayList<App>()
    private var dock = ArrayList<App>()
    private val tiles = HashMap<App, TileView>()
    private val clock = ClockWidget(c)
    private val date = DateWidget(c)
    private val battery = BatteryWidget(c)
    val widgets = listOf(clock, date, battery)

    // Paging: scroll is measured in pages, origin is the page the gesture started from
    private var scroll = 0f
    private var origin = 0
    private var pages = 1
    private var pager: ValueAnimator? = null
    private val dots = Paint()

    // Touch
    private enum class Mode { NONE, PAGE, SEARCH, DRAG }
    private var mode = Mode.NONE
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startScroll = 0f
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
            if (held == null || dir == 0) return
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

    fun setContent(home: List<App>, dock: List<App>) {
        endDrag()
        this.home = ArrayList(home)
        this.dock = ArrayList(dock)
        val keep = (home + dock).toSet()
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
        val room0 = width - 2 * margin
        size = min(context.dp(58), (room0 - (columns - 1) * context.dp(16)) / columns)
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
        val first = capacityFirst()
        pages = 1 + max(0, home.size - first + capacity() - 1) / capacity()
        val step = (size + gap).toFloat()

        fun put(v: FrameView, page: Int, col: Int, span: Int, y: Float) {
            v.col = col; v.span = span; v.docked = false
            // Tiles are as wide as their cell, widgets as wide as their frame
            val x = margin + col * step - if (v is TileView) gap / 2f else 0f
            move(v, page * width + x, y, animated)
        }
        put(clock, 0, 0, 2, gridTop)
        put(date, 0, 2, 2, gridTop)
        put(battery, 0, 2, 2, gridTop + clock().toFloat() - half())

        home.forEachIndexed { i, a ->
            val t = tiles[a] ?: return@forEachIndexed
            if (i < first) put(t, 0, i % columns, 1, firstRow + i / columns * rowStep)
            else (i - first).let { n ->
                val c = n % capacity()
                put(t, 1 + n / capacity(), c % columns, 1, gridTop + c / columns * rowStep)
            }
        }
        val left = if (dock.size == columns) margin.toFloat() else (width - dock.size * step + gap) / 2f
        dock.forEachIndexed { i, a ->
            val t = tiles[a] ?: return@forEachIndexed
            t.docked = true
            t.invalidate()
            move(t, left + i * step - gap / 2f, dockTop, animated)
        }
        if (scroll > pages - 1 && held == null) { pager?.cancel(); scroll = pages - 1f; origin = pages - 1 }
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

    /** Applies the scroll position and pulls the frames in the direction they lag behind. */
    private fun place() {
        if (width == 0) return
        val travel = scroll - origin
        val pull = abs(sin(PI * travel)).toFloat().pow(0.75f) * gap * 0.8f
        val seen = scroll.coerceIn(-0.06f, pages - 1 + 0.06f)
        for (i in 0 until childCount) {
            val v = getChildAt(i) as FrameView
            if (v === held && mode == Mode.DRAG) continue
            if (v.docked) {
                v.stretch(0f, 0f)
                v.translationX = v.gx
            } else {
                val x = v.gx - seen * width
                val side = if (v is TileView) gap / 2f else 0f
                v.visibility = if (x + v.measuredWidth - side + pull > 0 && x + side - pull < width) VISIBLE else INVISIBLE
                v.translationX = x
                val from = v.col.toFloat() / max(1, columns - 1)
                val to = (v.col + v.span - 1f) / max(1, columns - 1)
                if (travel >= 0) v.stretch(0f, pull * (0.45f + 0.55f * to)) else v.stretch(pull * (1f - 0.55f * from), 0f)
            }
            v.translationY = v.gy
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (size == 0) return
        val q = context.dp(5f)
        val step = q * 2.2f
        val x = (width - (pages - 1) * step - q) / 2
        val y = dockTop - context.dp(24f)
        dots.color = Skin.dim
        for (i in 0 until pages) canvas.drawRect(x + i * step, y, x + i * step + q, y + q, dots)
        // The marker stretches across the gap the same way the frames do
        val s = scroll.coerceIn(0f, pages - 1f)
        val i = floor(s)
        val f = s - i
        dots.color = Skin.RED
        canvas.drawRect(x + (i + max(0f, 2 * f - 1)) * step, y, x + (i + min(1f, 2 * f)) * step + q, y + q, dots)
    }

    // ---- Paging ---------------------------------------------------------------------------

    fun turn(dir: Int): Boolean {
        val target = (if (pager?.isRunning == true) origin else scroll.roundToInt()) + dir
        if (target !in 0 until pages) { bump(dir); return false }
        settle(target)
        return true
    }

    fun toFirstPage() = settle(0)

    private fun settle(target: Int) {
        pager?.cancel()
        // Never cross more than one page of stretch at a time, whatever the distance
        val from = scroll
        if (from == target.toFloat()) { origin = target; place(); return }
        val far = abs(target - from)
        pager = animate(from, target.toFloat(), (300 + 90 * min(far, 2f)).toLong(), { scroll = it; place() }) {
            scroll = target.toFloat(); origin = target
            place()
        }
    }

    /** No page there: the frames stretch and come back. */
    private fun bump(dir: Int) {
        pager?.cancel()
        val base = scroll.roundToInt().coerceIn(0, pages - 1)
        origin = base
        pager = animate(0f, 1f, 300, { scroll = base + dir * 0.22f * sin(PI * it).toFloat(); place() }) { scroll = base.toFloat(); place() }
    }

    // ---- Touch ----------------------------------------------------------------------------

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { begin(e); return mode != Mode.NONE }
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
        if (pager?.isRunning == true) {
            // Catch the page in flight
            pager?.cancel()
            mode = Mode.PAGE
        }
        startScroll = scroll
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
            startScroll = scroll
            origin = scroll.roundToInt().coerceIn(0, pages - 1)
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
                        var s = startScroll - (e.x - downX) / width
                        if (s < 0) s = -resist(-s) else if (s > pages - 1) s = pages - 1 + resist(s - pages + 1)
                        scroll = s
                        place()
                    }
                    Mode.SEARCH -> listener?.searchDrag(max(0f, downY - e.y))
                    Mode.DRAG -> dragTo(e.x, e.y)
                    Mode.NONE -> {}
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
                        val fast = context.dp(350f)
                        val target = when {
                            vx < -fast -> floor(scroll).toInt() + 1
                            vx > fast -> kotlin.math.ceil(scroll).toInt() - 1
                            else -> (scroll + (scroll - origin) * 0.4f).roundToInt()
                        }
                        settle(target.coerceIn(0, pages - 1))
                    }
                    Mode.SEARCH -> listener?.searchRelease(max(0f, downY - e.y), vy)
                    Mode.DRAG -> drop()
                    Mode.NONE -> endDrag()
                }
                velocity?.recycle(); velocity = null
            }
        }
        return true
    }

    private fun resist(over: Float) = 0.3f * (1 - 1 / (over * 1.6f + 1))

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
                val j = home.indexOf(app)
                home[j] = dock[i]
                dock[i] = app
            } else {
                val left = (width - n * step + gap) / 2f
                val i = floor((cx - left) / step).toInt().coerceIn(0, n - 1)
                if (inDock && dock.indexOf(app) == i) return
                dock.remove(app); home.remove(app)
                dock.add(i, app)
            }
        } else {
            val page = scroll.roundToInt().coerceIn(0, pages - 1)
            val col = floor((cx - margin + gap / 2f) / step).toInt().coerceIn(0, columns - 1)
            val top = if (page == 0) firstRow else gridTop
            val row = floor((cy - top) / rowStep).toInt().coerceIn(0, (if (page == 0) rowsFirst else rows) - 1)
            val base = if (page == 0) 0 else capacityFirst() + (page - 1) * capacity()
            val was = home.indexOf(app)
            val i = (base + row * columns + col).coerceIn(0, if (was >= 0) home.size - 1 else home.size)
            if (was == i) return
            dock.remove(app); home.remove(app)
            home.add(i, app)
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        arrange(true)
    }

    private fun drop() {
        val t = held ?: return
        reorder(t, true)
        // Glide from under the finger to the slot
        val x = t.translationX + if (t.docked) 0f else scroll * width
        val y = t.translationY
        endDrag()
        t.gx = x; t.gy = y
        arrange(true)
        listener?.arranged(home.toList(), dock.toList())
    }

    private fun endDrag() {
        removeCallbacks(flipEdge)
        flipPending = false
        held?.lifted = false
        held = null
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
