package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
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
        /** Long press on a widget. */
        fun menu(widget: WidgetView)
        /** Long press on nothing, there. */
        fun desk(x: Float, y: Float)
        /** The wheel opens there, and follows the finger until it is gone. False when it is not wanted. */
        fun wheel(x: Float, y: Float): Boolean
        fun steer(x: Float, y: Float)
        fun drop(up: Boolean)
        /** Widgets were moved or resized. */
        fun widgets(all: List<Spot>)
        fun arranged(pages: List<List<App>>, dock: List<App>)
        fun sized(tile: Int, gap: Int)
        fun searchDrag(distance: Float)
        fun searchRelease(distance: Float, velocity: Float)
        fun openSearch()
        /** The system stopped a finger that was opening it. */
        fun searchCut()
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
    private val label = TileView.labelHeight(c)
    var rowStep = 0f; private set
    private var gridTop = 0f
    var rows = 1; private set
    private var dockTop = 0f
    private var insetTop = 0
    private var insetBottom = 0

    // Content
    /** Apps of each page, in reading order. */
    private var home = arrayListOf(ArrayList<App>())
    private var dock = ArrayList<App>()
    private val tiles = HashMap<App, TileView>()
    var widgets = emptyList<WidgetView>(); private set
    /** Where the widgets are, in the order of [widgets]. */
    private var laid = emptyList<Spot>()
    /** A place that is only being tried: the widget under the finger. */
    private var trial: Spot? = null
    /** Apps as they were before a widget began to move: they come back if it goes away. */
    private var base: List<List<App>>? = null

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
    private enum class Mode { NONE, PAGE, SEARCH, TASK, DRAG, SIZE, WHEEL, DONE }
    private var mode = Mode.NONE
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var velocity: VelocityTracker? = null
    /** On the screen, where the finger came down, and how much was heard of it since. */
    private var bornX = 0f
    private var bornY = 0f
    private var moves = 0
    /** The finger is on an empty spot and the wheel about to open: a thumb never stays quite still. */
    private var resting = false
    /** The finger is on the name of this one: touched it opens, held it is an empty spot. */
    private var named: TileView? = null
    /** The wheel does not wait as long as a menu would. */
    var quick = false
    private var held: FrameView? = null
    private var lastX = 0f
    private var lastY = 0f
    private var grabX = 0f
    private var grabY = 0f
    private fun again() = postDelayed(holdEmpty, 30)
    private var holdDue = 0L
    private var waits = 0
    private fun hold(ms: Long) { removeCallbacks(holdEmpty); holdDue = SystemClock.uptimeMillis() + ms; waits = 0; postDelayed(holdEmpty, ms) }

    private val holdEmpty: Runnable = Runnable {
        // The phone was busy: the finger may have gone further than what was heard of it
        if (SystemClock.uptimeMillis() - holdDue > 40 && waits < 3) { waits++; holdDue = SystemClock.uptimeMillis() + 30; again(); return@Runnable }
        if (listener?.wheel(downX, downY) == true) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            mode = Mode.WHEEL; resting = false
            named?.let { it.cancelLongPress(); it.isPressed = false }
            // It may be on its way already
            listener?.steer(lastX, lastY)
            return@Runnable
        }
        resting = false

        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        listener?.desk(downX, downY)
    }
    private val flipEdge = object : Runnable {
        override fun run() {
            val dir = edge()
            val t = held
            if (t == null || dir == 0) return
            // Carrying something past the last page makes a new one
            if (dir > 0 && page == pages - 1 && (home[page].any { it !== (t as? TileView)?.app } || laid.any { it.page == page && it.id != (t as? WidgetView)?.spot?.id })) {
                base = base?.let { it + listOf(emptyList()) }
                more = page + 2
                arrange(true)
            }
            if (t is WidgetView && dir < 0 && page == 0) return
            turn(dir)
            postDelayed(this, 750)
        }
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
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

    private fun add(a: App) = TileView(context, size).apply { tight = true }.also { t ->
        t.app = a
        t.setOnClickListener { listener?.open(a, t) }
        t.setOnLongClickListener { lift(t); true }
        tiles[a] = t
        addView(t)
    }

    /** Shows these widgets, in place of the previous ones. */
    fun setWidgets(all: List<WidgetView>) {
        endDrag(); editing = null; trial = null; base = null
        for (w in widgets) if (w !in all) removeView(w)
        for (w in all) if (w.parent == null) { w.setOnLongClickListener { lift(w); true }; addView(w) }
        widgets = all
        arrange(false)
        requestLayout()
    }

    /** The first free place for a widget of that size, from the page on screen on. */
    fun room(s: Spot): Spot {
        val here = laid.ifEmpty { widgets.map { it.spot } }
        s.w = min(s.w, columns)
        // Rather where there are few apps
        for (p in page until pages) {
            val on = here.filter { it.page == p }
            if (Grid.free(on, columns, rows).size - home.getOrNull(p).orEmpty().size < s.w * s.h) continue
            for (r in rows - s.h downTo 0) for (c in 0..columns - s.w) {
                val t = s.copy().apply { page = p; col = c; row = r }
                val taken = Grid.free(on, columns, rows).take(home[p].size).toSet()
                if (on.none(t::hits) && (0 until t.w * t.h).none { (t.row + it / t.w) * columns + t.col + it % t.w in taken }) {
                    // As high as the apps allow
                    var up = r
                    while (up > 0) { val u = t.copy().apply { row = up - 1 }; if (on.any(u::hits) || (0 until u.w * u.h).any { (u.row + it / u.w) * columns + u.col + it % u.w in taken }) break; up-- }
                    return t.apply { row = up }
                }
            }
        }
        return s.apply { page = pages; col = 0; row = 0 }
    }

    fun show(p: Int) { if (p in 0 until pages && p != page) { anchor = page * columns + if (p > page) 0 else columns - 1; columnsReady(); release(p) } }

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
        val minGap = context.dp(8f)
        rows = max(1, floor((room + minGap) / (cell + minGap)).toInt())
        // Share the spare height, within reason
        val spare = room - rows * cell
        rowStep = cell + (spare / max(1, rows - 1)).coerceIn(minGap, context.dp(26f))
        for (t in tiles.values) t.size = size
        arrange(false)
        listener?.sized(size, gap)
    }

    /** At least that many pages, while something is carried to a new one. */
    private var more = 0

    /** Where the widgets go. The one under the finger has priority, but may not chase another off the page. */
    private fun lay() {
        val all = widgets.map { it.spot }
        fun laid(t: Spot?): List<Spot> {
            val order = Grid.tidy(listOfNotNull(t) + all.filter { it.id != t?.id }, columns, rows).associateBy { it.id }
            return all.map { order.getValue(it.id) }
        }
        val t = trial
        val next = laid(t)
        val chased = t != null && next.any { n -> n.id != t.id && n.page != all.first { it.id == n.id }.page }
        if (!chased || laid.size != all.size) laid = next else trial = laid.first { it.id == t!!.id }.copy()
    }

    private fun wide(w: Int) = (w * size + (w - 1) * gap).toFloat()
    private fun high(h: Int) = (h - 1) * rowStep + size

    private fun arrange(animated: Boolean) {
        if (size == 0) return
        base?.let { b -> home = b.mapTo(ArrayList()) { ArrayList(it) } }
        lay()
        while (home.size < max(more, (laid.maxOfOrNull { it.page } ?: 0) + 1)) home += ArrayList<App>()
        val cells = ArrayList<List<Int>>()
        // What does not fit on a page moves on to the next one
        var n = 0
        while (n < home.size) {
            cells += Grid.free(laid.filter { it.page == n }, columns, rows)
            while (home[n].size > cells[n].size) {
                if (n == home.size - 1) home += ArrayList<App>()
                home[n + 1].add(0, home[n].removeAt(home[n].size - 1))
            }
            n++
        }
        pages = home.size
        val step = (size + gap).toFloat()

        widgets.forEachIndexed { i, v ->
            val s = laid[i]
            v.col = s.col; v.span = s.w; v.page = s.page
            v.cells(s.w, s.h)
            move(v, s.page * width + margin + s.col * step, gridTop + s.row * rowStep, animated, wide(s.w), high(s.h))
        }
        home.forEachIndexed { p, apps ->
            apps.forEachIndexed { i, a ->
                val cell = cells[p][i]
                tiles[a]?.let {
                    it.col = cell % columns; it.span = 1; it.page = p; it.docked = false
                    // Tiles are as wide as their cell, widgets as wide as their frame
                    move(it, p * width + margin + it.col * step - gap / 2f, gridTop + cell / columns * rowStep, animated)
                }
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

    private fun move(v: FrameView, x: Float, y: Float, animated: Boolean, w: Float = 0f, h: Float = 0f) {
        val widget = v as? WidgetView
        val sized = widget == null || widget.gw == w && widget.gh == h
        if (animated && v !== held && (v.gx == x && v.gy == y && sized || v === stretched)) return
        (v.tag as? ValueAnimator)?.cancel()
        if (!animated || v === held) { v.gx = x; v.gy = y; if (!sized) widget?.shape(w, h); return }
        val fx = v.gx; val fy = v.gy; val fw = widget?.gw ?: 0f; val fh = widget?.gh ?: 0f
        v.tag = animate(0f, 1f, if (sized) 180 else 300, {
            v.gx = lerp(fx, x, it); v.gy = lerp(fy, y, it)
            if (!sized) widget?.shape(lerp(fw, w, it), lerp(fh, h, it))
            place()
        }).apply { if (!sized) interpolator = android.view.animation.OvershootInterpolator(1.1f) }
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        fun exact(n: Int) = MeasureSpec.makeMeasureSpec(max(0, n), MeasureSpec.EXACTLY)
        for (v in widgets) v.measure(exact(v.gw.toInt()), exact(v.gh.toInt()))
        for (t in tiles.values) t.measure(exact(size + gap), exact(size + label.toInt()))
    }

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
            if (v.docked) { v.pose(0f); v.alpha = 1 - 0.55f * knobs; v.translationX = v.gx; v.visibility = if (v.gone()) INVISIBLE else VISIBLE; continue }
            val first = v.page * columns + v.col
            val last = first + v.span - 1
            if (last >= scroll.size) { v.visibility = INVISIBLE; continue }
            val at = (scroll[first] + scroll[last]) / 2
            v.translationX = v.gx - at
            v.pose(min(1f, abs(v.page * width - at) / width))
            if (v !== editing) v.alpha *= 1 - 0.55f * knobs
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
            MotionEvent.ACTION_DOWN -> { val busy = editing != null || quiet; quiet = false; begin(e); if (busy) return true; blank = true }
            MotionEvent.ACTION_MOVE -> { decide(e); return mode != Mode.NONE }
            MotionEvent.ACTION_UP -> if (mode == Mode.WHEEL) {
                mode = Mode.NONE; listener?.steer(e.x, e.y); listener?.drop(true)
                return true
            } else if (held != null) {
                // Long press without moving: the menu stays, and a widget shows how to resize it
                val w = held as? WidgetView
                endDrag()
                w?.let(::edit)
                return true
            } else {
                // All of it at once, without anything in between, when the phone is busy
                decide(e)
                if (mode != Mode.NONE) { finish(e); return true }
            }
            MotionEvent.ACTION_CANCEL -> { if (mode == Mode.WHEEL) { mode = Mode.NONE; listener?.drop(false) } else if (mode == Mode.NONE && held == null) cut(e); endDrag() }
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) removeCallbacks(holdEmpty)
        return false
    }

    /** The next touch closes a menu: it may hold, but opens nothing. */
    private var quiet = false

    /** Of that touch: no icon nor widget is there. */
    private var blank = true

    /** Whether the home screen may take this finger, that closes something else first. */
    fun free(x: Float, y: Float): Boolean {
        val on = (0 until childCount).map(::getChildAt).firstOrNull { it.isShown && x >= it.x && x < it.x + it.width && y >= it.y && y < it.y + it.height && (it !is TileView || abs(x - it.x - it.width / 2f) <= size / 2f + context.dp(2f)) }
        blank = on == null || on is TileView && !on.docked && y > on.y + size + context.dp(3f)
        quiet = editing == null
        return quiet
    }

    private fun begin(e: MotionEvent) {
        downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
        mode = Mode.NONE
        resting = false
        removeCallbacks(holdEmpty)
        named = if (!quick || editing != null) null else tiles.values.firstOrNull { it.isShown && !it.docked && e.x >= it.x && e.x < it.x + it.width && e.y > it.y + size + context.dp(3f) && e.y < it.y + it.height }
        if (named != null) hold(300)
        val w = editing ?: return
        side = grip(e.x, e.y)
        if (side >= 0) { mode = Mode.SIZE; stretched = w; (w.tag as? ValueAnimator)?.cancel(); sheer = floatArrayOf(w.gx, w.gy, w.gx + w.gw, w.gy + w.gh); startWidget(w); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        else if (e.x in w.translationX..w.translationX + w.width && e.y in w.translationY..w.translationY + w.height) { held = w; grabX = e.x - w.translationX; grabY = e.y - w.translationY }
        else { edit(null); mode = Mode.DONE }
    }

    private fun track(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { velocity?.recycle(); velocity = VelocityTracker.obtain(); moves = 0; bornX = e.rawX; bornY = e.rawY }
        if (e.actionMasked == MotionEvent.ACTION_MOVE) moves++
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
            if (abs(dx) > slop || abs(dy) > slop) { mode = Mode.DRAG; held!!.bringToFront(); (held as? WidgetView)?.let { it.lifted = true; startWidget(it); edit(null) }; listener?.menuAway() }
            return
        }
        val far = if (resting) context.dp(24f) else slop.toFloat()
        if (abs(dx) > far && abs(dx) > abs(dy)) {
            // Counted from where it became one, however late that is known
            val late = dx - sign(dx) * far
            downX = e.x - late
            // On the left of the first page burn the torches
            if (dx > 0 && page == 0 && !ticking) { mode = Mode.TASK; downX = e.rawX - late } else { mode = Mode.PAGE; grab(e.x) }
        } else if (-dy > far && -dy > abs(dx)) {
            mode = Mode.SEARCH
            downY -= far
        } else if (dy > far) {
            removeCallbacks(holdEmpty); resting = false
            return
        }
        if (mode != Mode.NONE) { removeCallbacks(holdEmpty); resting = false }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // onIntercept already tracked the first DOWN
        if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (mode == Mode.NONE && held == null && blank) { resting = quick; hold(if (quick) 180L else ViewConfiguration.getLongPressTimeout().toLong()) }
            MotionEvent.ACTION_MOVE -> {
                decide(e)
                when (mode) {
                    Mode.PAGE -> pullTo(downX - e.x)
                    Mode.TASK -> listener?.taskDrag(max(0f, e.rawX - downX))
                    Mode.SEARCH -> listener?.searchDrag(max(0f, downY - e.y))
                    Mode.DRAG -> dragTo(e.x, e.y)
                    Mode.SIZE -> stretch(e.x, e.y)
                    Mode.WHEEL -> listener?.steer(e.x, e.y)
                    Mode.NONE, Mode.DONE -> {}
                }
            }
            MotionEvent.ACTION_UP -> { if (held == null) decide(e); finish(e) }
            MotionEvent.ACTION_CANCEL -> finish(e)
        }
        return true
    }

    private fun finish(e: MotionEvent) {
        val up = e.actionMasked == MotionEvent.ACTION_UP
        removeCallbacks(holdEmpty); resting = false
        velocity?.computeCurrentVelocity(1000)
        var vx = velocity?.xVelocity ?: 0f
        var vy = velocity?.yVelocity ?: 0f
        // Only its two ends are known: no more than the average can be
        val s = max(1L, e.eventTime - e.downTime) / 1000f
        if (moves < 3) { vx = (e.rawX - bornX) / s; vy = (e.rawY - bornY) / s }
        val done = mode
        mode = Mode.NONE
        when (done) {
            Mode.PAGE -> { pullTo(downX - e.x); if (up) letGo(vx) else release(page) }
            Mode.TASK -> listener?.taskRelease(max(0f, e.rawX - downX), if (up) vx else 0f)
            Mode.SEARCH -> if (up || !cut(e)) listener?.searchRelease(max(0f, downY - e.y), if (up) vy else 0f)
            Mode.DRAG -> drop()
            Mode.SIZE -> { stretched = null; settleWidget() }
            Mode.WHEEL -> { if (up) listener?.steer(e.x, e.y); listener?.drop(up) }
            Mode.NONE, Mode.DONE -> { if (!up && done == Mode.NONE && held == null) cut(e); endDrag(); edit(null) }
        }
        velocity?.recycle(); velocity = null
    }

    /** The system took a finger that was going up from the very bottom of the screen: it meant the apps all the same. */
    private fun cut(e: MotionEvent): Boolean {
        val dy = bornY - e.rawY
        if (editing != null || bornY < rootView.height - context.dp(56f) || dy < 1f || abs(e.rawX - bornX) > dy) return false
        listener?.searchCut()
        return true
    }

    // ---- Drag and drop --------------------------------------------------------------------

    private fun lift(t: FrameView) {
        if (editing != null) return
        held = t
        t.lifted = true
        grabX = lastX - t.translationX
        grabY = lastY - t.translationY
        t.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (t is TileView) t.app?.let { listener?.menu(it, t) } else if (t is WidgetView) listener?.menu(t)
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
        if (t is WidgetView) { carry(t, x, y); return }
        if (t !is TileView) return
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
    private val shift = Runnable { if (mode == Mode.DRAG && into == null && !ticking) held?.let { t -> if (t is TileView) reorder(t, false) else if (t is WidgetView) { trial = target(t); arrange(true) } } }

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
        return if (y > dockTop - context.dp(12f)) 1000 + col else floor((y - gridTop) / rowStep).toInt() * columns + col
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
            val row = floor((cy - gridTop) / rowStep).toInt().coerceIn(0, rows - 1)
            val apps = home[page]
            val was = apps.indexOf(app)
            // Its place among the cells that widgets leave
            val i = Grid.free(laid.filter { it.page == page }, columns, rows).count { it < row * columns + col }.coerceIn(0, if (was >= 0) apps.size - 1 else apps.size)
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
        more = 0
        if (t is WidgetView) { trial = target(t); settleWidget(); return }
        if (t !is TileView) return
        val target = into?.app
        val app = t.app
        if (target != null && app != null) {
            endDrag()
            home.forEach { it.remove(app) }
            dock.remove(app)
            clean()
            listener?.merged(app, target, home.map { it.toList() }, dock.toList())
            return
        }
        reorder(t, true)
        glide(t)
        if (clean()) { rest(page); arrange(false) } else arrange(true)
        listener?.arranged(home.map { it.toList() }, dock.toList())
    }

    /** From under the finger to its place, which [arrange] will give. */
    private fun glide(t: FrameView) {
        val x = t.translationX + if (t.docked) 0f else page * width.toFloat()
        val y = t.translationY
        endDrag()
        t.gx = x; t.gy = y
    }

    /** Takes pages that have nothing left away. */
    private fun clean(): Boolean {
        val empty = (1 until home.size).filter { p -> home[p].isEmpty() && widgets.none { it.spot.page == p } }
        if (empty.isEmpty()) return false
        page -= empty.count { it <= page }
        home = home.filterIndexedTo(ArrayList()) { i, _ -> i !in empty }
        val before = widgets.map { it.spot.page }
        for (w in widgets) w.spot.page -= empty.count { it < w.spot.page }
        if (before != widgets.map { it.spot.page }) listener?.widgets(widgets.map { it.spot })
        return true
    }

    // ---- Widgets --------------------------------------------------------------------------

    /** The widget whose size can be changed, and how much its handles show. */
    var editing: WidgetView? = null; private set
    private var knobs = 0f
    private var knobbing: ValueAnimator? = null
    /** The one being stretched, its edges under the finger and which of them: left, top, right, bottom. */
    private var stretched: WidgetView? = null
    private var sheer = FloatArray(4)
    private var side = -1
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)

    fun edit(w: WidgetView?) {
        if (w == null && editing == null) return
        if (w != null) { editing = w; w.bringToFront() }
        knobbing?.cancel()
        knobbing = animate(knobs, if (w != null) 1f else 0f, if (w != null) 240 else 140, { knobs = it; place() }) { if (w == null) editing = null }
        if (w == null) editing = null
    }

    private fun startWidget(w: WidgetView) {
        base = home.map { it.toList() }
        trial = laid.first { it.id == w.spot.id }.copy()
    }

    /** Which handle is there, or -1. */
    private fun grip(x: Float, y: Float): Int {
        val w = editing ?: return -1
        val l = w.translationX; val t = w.translationY; val r = l + w.width; val b = t + w.height
        val at = listOf(l to (t + b) / 2, (l + r) / 2 to t, r to (t + b) / 2, (l + r) / 2 to b)
        val near = at.indices.minByOrNull { hypot(at[it].first - x, at[it].second - y) }!!
        return if (hypot(at[near].first - x, at[near].second - y) < context.dp(30f)) near else -1
    }

    /** An edge follows the finger; the cells it will take follow the edge. */
    private fun stretch(x: Float, y: Float) {
        val w = stretched ?: return
        val s = trial ?: return
        val step = (size + gap).toFloat()
        val left = page * width + margin
        when (side) {
            0 -> sheer[0] = (x + page * width).coerceIn(left - gap / 3f, sheer[2] - wide(w.spot.kind.leastW) * 0.8f)
            1 -> sheer[1] = y.coerceIn(gridTop - gap / 3f, sheer[3] - high(w.spot.kind.leastH) * 0.8f)
            2 -> sheer[2] = (x + page * width).coerceIn(sheer[0] + wide(w.spot.kind.leastW) * 0.8f, left + wide(columns) + gap / 3f)
            3 -> sheer[3] = y.coerceIn(sheer[1] + high(w.spot.kind.leastH) * 0.8f, gridTop + high(rows) + gap / 3f)
        }
        w.gx = sheer[0]; w.gy = sheer[1]
        w.shape(sheer[2] - sheer[0], sheer[3] - sheer[1])
        val n = s.copy()
        when (side) {
            0 -> { val end = s.col + s.w; n.col = Math.round((sheer[0] - left) / step).coerceIn(0, end - s.kind.leastW); n.w = end - n.col }
            1 -> { val end = s.row + s.h; n.row = Math.round((sheer[1] - gridTop) / rowStep).coerceIn(0, end - s.kind.leastH); n.h = end - n.row }
            2 -> n.w = Math.round((sheer[2] - left - s.col * step + gap) / step).coerceIn(s.kind.leastW, columns - s.col)
            3 -> n.h = (Math.round((sheer[3] - gridTop - s.row * rowStep - size) / rowStep) + 1).coerceIn(s.kind.leastH, rows - s.row)
        }
        if (n.w != s.w || n.h != s.h || n.col != s.col || n.row != s.row) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            trial = n
            arrange(true)
        }
        place()
    }

    /** The place under a carried widget. */
    private fun target(w: WidgetView): Spot {
        val s = laid.first { it.id == w.spot.id }.copy()
        s.page = page
        s.col = Math.round((w.translationX - margin) / (size + gap)).coerceIn(0, columns - s.w)
        s.row = Math.round((w.translationY - gridTop) / rowStep).coerceIn(0, max(0, rows - s.h))
        return s
    }

    private fun carry(w: WidgetView, x: Float, y: Float) {
        val s = target(w); val t = trial
        if (t != null && s.page == t.page && s.col == t.col && s.row == t.row) return
        if (hypot(x - stopX, y - stopY) < context.dp(4f)) return
        stopX = x; stopY = y
        removeCallbacks(shift); postDelayed(shift, 140)
    }

    /** The widget stays where it is now. */
    private fun settleWidget() {
        held?.let(::glide)
        arrange(true)
        for ((i, w) in widgets.withIndex()) w.spot.take(laid[i])
        trial = null; base = null
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (clean()) { rest(page); arrange(false) }
        listener?.widgets(widgets.map { it.spot })
        listener?.arranged(home.map { it.toList() }, dock.toList())
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val w = editing ?: return
        val l = w.translationX; val t = w.translationY; val r = l + w.width; val b = t + w.height
        val out = context.dp(5f) * knobs
        knob.color = Skin.accent
        knob.alpha = (255 * knobs).toInt()
        knob.style = Paint.Style.STROKE; knob.strokeWidth = context.dp(1.5f)
        val round = context.dp(5f) + out
        canvas.drawRoundRect(l - out, t - out, r + out, b + out, round, round, knob)
        knob.style = Paint.Style.FILL
        for (i in 0..3) {
            val x = if (i == 0) l - out else if (i == 2) r + out else (l + r) / 2
            val y = if (i == 1) t - out else if (i == 3) b + out else (t + b) / 2
            val q = context.dp(if (i == side && mode == Mode.SIZE) 9f else 6.5f) * knobs
            canvas.drawRoundRect(x - q, y - q, x + q, y + q, context.dp(2f), context.dp(2f), knob)
        }
    }

    private fun endDrag() {
        removeCallbacks(flipEdge)
        flipPending = false
        removeCallbacks(shift)
        slot = -1
        aim(null)
        shrinking?.cancel(); shrink = 1f
        more = 0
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
