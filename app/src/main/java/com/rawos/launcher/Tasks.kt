package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The page on the left of the home screen: one torch per screen, one above the other, and an
 * unlit one at the end to make another. At the top, how all of them are doing.
 */
@SuppressLint("ViewConstructor")
class Tasks(c: Context, val torches: Torches) : FrameLayout(c) {
    /** How far the page has come in, from 0 to 1. */
    var onProgress: (Float) -> Unit = {}
    /** Something was made, fed or taken away. */
    var onChange: () -> Unit = {}
    var onMenu: (Task) -> Unit = {}

    var isOpen = false; private set
    private val pages = ArrayList<View>()
    val views get() = pages.filterIsInstance<TorchView>()
    private val blank = NewTorch(c) { edit(null) }
    val form = TaskForm(c)
    private val head = Head(c)
    private var top = 0
    private var bottom = 0

    // Sideways: the page itself. Up and down: from torch to torch.
    private val slide = Spring(19f, 0.86f)
    private val at = Spring(15f, 0.8f)
    var index = 0; private set
    private var ticking = false
    private var last = 0L
    private var minute = -1L
    private var owed = 0f
    /** Pictures of the fire drawn so far. */
    var burns = 0; private set
    private val tick = Choreographer.FrameCallback { now -> tick(now) }

    init {
        // Not GONE: without a width, the first pull would have nothing to follow
        visibility = INVISIBLE
        addView(head); addView(form, LayoutParams(-1, -1))
        form.onDone = ::saved
        form.onShut = ::run
        rebuild()
    }

    fun setInsets(t: Int, b: Int, keyboard: Int) {
        top = t; bottom = b
        views.forEach { it.setInsets(t + head(), b) }
        blank.pad(t + head(), b)
        form.setInsets(t, b + keyboard)
        requestLayout()
    }

    private fun head() = context.dp(44)

    /** Pages in the order of the torches. What was on screen stays there. */
    private fun rebuild(show: Task? = (pages.getOrNull(index) as? TorchView)?.task) {
        val old = views.associateBy { it.task }
        pages.forEach { if (it !is TorchView || it.task !in torches.all) removeView(it) }
        pages.clear()
        for (task in torches.all) pages += old[task] ?: TorchView(context, task).also { v ->
            v.setInsets(top + head(), bottom)
            v.onSwear = { swear(v) }
            v.onMenu = { onMenu(task) }
            v.onPin = { pin(task) }
        }
        pages += blank
        for ((i, p) in pages.withIndex()) if (p.parent == null) addView(p, min(i, childCount), LayoutParams(-1, -1))
        head.bringToFront(); form.bringToFront()
        index = pages.indexOfFirst { it is TorchView && it.task === show }.takeIf { it >= 0 } ?: index.coerceIn(0, pages.size - 1)
        at.to = index.toFloat(); at.rest()
        refresh()
        place()
    }

    fun refresh() { views.forEach { it.refresh() }; blank.first = torches.all.isEmpty(); head.invalidate() }

    fun applySkin() { setBackgroundColor(Skin.bg); refresh(); form.applySkin(); blank.applySkin(); head.repaint() }

    // ---- What can be done -----------------------------------------------------------------

    private fun swear(v: TorchView) {
        v.task.swear(LocalDateTime.now())
        torches.save()
        v.celebrate()
        head.invalidate()
        onChange()
    }

    fun pin(task: Task) {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        torches.pin(task, !task.pinned)
        rebuild(task)
    }

    fun edit(task: Task?) { form.show(task) }

    private fun saved(task: Task?, title: String, oath: String, cadence: Cadence) {
        val t = if (task == null) torches.add(title, oath, cadence) else task.also { it.title = title; it.oath = oath; it.cadence = cadence; torches.save() }
        rebuild(t)
        if (task == null) views.first { it.task === t }.light()
        onChange()
    }

    fun remove(task: Task) {
        context.getSystemService(android.app.NotificationManager::class.java).cancel(task.id)
        torches.all -= task; torches.save(); rebuild(null); onChange()
    }

    /** Takes back an oath made by mistake. */
    fun unswear(task: Task) { task.done.remove(LocalDate.now()); torches.save(); refresh(); onChange() }

    // ---- In and out -----------------------------------------------------------------------

    private fun appear() {
        if (visibility == VISIBLE) return
        torches.load()
        index = 0; at.to = 0f; at.rest()
        rebuild(null)
        visibility = VISIBLE
        slide.at = 0f; slide.speed = 0f
    }

    /** Follows the finger, which has gone [distance] to the right. */
    fun drag(distance: Float) {
        if (width == 0) return
        appear(); slide.at = (distance / width).coerceIn(0f, 1f); slide.to = slide.at; slide.speed = 0f; place(); run()
    }

    fun release(distance: Float, vx: Float) {
        val fling = context.dp(300f)
        if (vx > fling || (vx > -fling && distance > width * 0.28f)) go(vx) else back(vx)
    }

    /** Straight to the torch [id], or to the first one. */
    fun open(id: Int? = null) {
        appear()
        pages.indexOfFirst { it is TorchView && it.task.id == id }.takeIf { it >= 0 }?.let { index = it; at.to = it.toFloat(); at.rest() }
        go(0f)
    }

    private fun go(vx: Float) {
        if (!isOpen) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        isOpen = true
        slide.to = 1f; slide.speed = if (width > 0) vx / width else 0f
        run()
    }

    private fun back(vx: Float) { isOpen = false; slide.to = 0f; slide.speed = if (width > 0) vx / width else 0f; run() }

    fun close(animated: Boolean = true) {
        if (visibility != VISIBLE) return
        form.close(animated)
        back(0f)
        if (!animated) { slide.rest(); place() }
    }

    // ---- Motion ---------------------------------------------------------------------------

    private fun run() {
        if (!ValueAnimator.areAnimatorsEnabled() && !dragging) { slide.rest(); at.rest(); place(); return }
        if (ticking || !isAttachedToWindow) return
        ticking = true; last = 0
        Choreographer.getInstance().postFrameCallback(tick)
    }

    /** The fire burns as long as it can be seen. */
    private fun tick(now: Long) {
        ticking = false
        if (visibility != VISIBLE || windowVisibility != VISIBLE) return
        val dt = if (last == 0L) 1 / 60f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        if (!dragging) {
            slide.advance(dt); at.advance(dt)
            if (slide.at > 1f) { slide.at = 1f; slide.speed = 0f }
            if (slide.still(0.0008f)) slide.rest()
            if (at.still(0.0008f)) at.rest()
        }
        val m = System.currentTimeMillis() / 60000
        if (m != minute) { minute = m; refresh() }
        place()
        if (visibility != VISIBLE) return
        // Fire on its own is as beautiful at 30 frames a second, and spares the battery
        val busy = dragging || slide.at != slide.to || at.at != at.to || views.any { it.visibility == VISIBLE && it.celebrating }
        owed += dt
        if (busy || owed > 0.03f) {
            val step = min(owed, 0.05f)
            owed = 0f
            burns++
            for (p in pages) {
                if (p.visibility != VISIBLE) continue
                if (p is TorchView) { p.wind = (slide.speed * -5f).coerceIn(-9f, 9f); p.frame(step) } else blank.frame(step)
            }
            head.beat(step)
        }
        // Nobody sees it burn behind the form
        if (form.covers && !busy) return
        ticking = true
        Choreographer.getInstance().postFrameCallback(tick)
    }

    private fun place() {
        val p = slide.at.coerceIn(0f, 1f)
        translationX = (p - 1) * width
        pages.forEachIndexed { i, v ->
            val away = i - at.at
            v.visibility = if (abs(away) < 1f) VISIBLE else INVISIBLE
            v.translationY = away * height
            // Steps back as it leaves, like the pages of the home screen
            val k = min(1f, abs(away))
            v.alpha = 1 - 0.6f * k
            v.scaleX = 1 - 0.08f * k; v.scaleY = v.scaleX
        }
        if (p == 0f && !isOpen && !dragging && slide.to == 0f) { visibility = INVISIBLE; form.close(false) }
        onProgress(if (visibility == VISIBLE) p else 0f)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        place()
    }

    override fun onMeasure(w: Int, h: Int) {
        head.layoutParams.height = top + head()
        super.onMeasure(w, h)
    }

    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); if (v == VISIBLE && visibility == VISIBLE) { refresh(); run() } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Choreographer.getInstance().removeFrameCallback(tick); ticking = false }

    // ---- Touch ----------------------------------------------------------------------------

    private enum class Way { NONE, UP, SIDE }
    private var way = Way.NONE
    private val dragging get() = way != Way.NONE
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var held = 0f
    private var velocity: VelocityTracker? = null

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        track(e)
        if (form.isOpen) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; way = Way.NONE }
            MotionEvent.ACTION_MOVE -> return decide(e)
        }
        return false
    }

    // The page moves under the finger: only the screen is a fixed reference
    private fun track(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { velocity?.recycle(); velocity = VelocityTracker.obtain() }
        val copy = MotionEvent.obtain(e)
        copy.setLocation(e.rawX, e.rawY)
        velocity?.addMovement(copy)
        copy.recycle()
    }

    private fun decide(e: MotionEvent): Boolean {
        if (way != Way.NONE) return true
        val dx = e.rawX - downX; val dy = e.rawY - downY
        if (abs(dy) > slop && abs(dy) > abs(dx)) { way = Way.UP; held = at.at; downY = e.rawY; at.speed = 0f }
        else if (-dx > slop && -dx > abs(dy)) { way = Way.SIDE; held = slide.at; downX = e.rawX; slide.speed = 0f }
        return way != Way.NONE
    }

    @Suppress("ClickableViewAccessibility") // Nothing here answers to a plain click
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (decide(e)) {
                if (way == Way.SIDE) { slide.at = (held + (e.rawX - downX) / width).coerceIn(0f, 1f); slide.to = slide.at }
                else {
                    val to = held - (e.rawY - downY) / height
                    // Resists past the ends
                    at.at = if (to < 0) to * 0.3f else if (to > pages.size - 1) pages.size - 1 + (to - pages.size + 1) * 0.3f else to
                }
                place(); run()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity?.computeCurrentVelocity(1000)
                val vx = velocity?.xVelocity ?: 0f; val vy = velocity?.yVelocity ?: 0f
                val was = way
                way = Way.NONE
                val fling = context.dp(260f)
                if (was == Way.SIDE) { if (vx < -fling || (vx < fling && slide.at < 0.72f)) back(vx) else go(vx) }
                else if (was == Way.UP) {
                    val moved = at.at - held
                    val by = if (abs(vy) > fling) (if (vy < 0 && moved > 0) 1 else if (vy > 0 && moved < 0) -1 else 0) else if (abs(moved) > 0.22f) (if (moved > 0) 1 else -1) else 0
                    turn(by, -vy / height)
                }
                velocity?.recycle(); velocity = null
            }
        }
        return true
    }

    /** Goes to the torch below or above. */
    fun turn(by: Int, speed: Float = 0f) {
        val to = (index + by).coerceIn(0, pages.size - 1)
        if (to != index) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        index = to
        head.invalidate()
        at.to = to.toFloat(); at.speed = speed.coerceIn(-9f, 9f)
        run()
    }

    // ---- The line at the top --------------------------------------------------------------

    /** Each torch in small, as high as its flame, and how many are lit. */
    private inner class Head(c: Context) : FrameLayout(c) {
        private val bold = Skin.text(Skin.monoBold, c.sp(11f))
        private val ink = Paint()
        private val add = Sign(c, Glyph.PLUS, R.string.tk_new) { Skin.fg }.apply { setOnClickListener { edit(null) } }
        private var t = 0f

        init {
            setWillNotDraw(false)
            addView(add, LayoutParams(c.dp(48), c.dp(44), android.view.Gravity.BOTTOM or android.view.Gravity.END).apply { marginEnd = c.dp(8) })
            layoutParams = LayoutParams(-1, c.dp(44))
        }

        fun repaint() { invalidate(); add.invalidate() }
        /** Only what waits for an oath moves. */
        fun beat(dt: Float) { t += dt; if (views.any { it.fire.canSwear }) invalidate() }

        override fun onDraw(canvas: Canvas) {
            // Torches go under it
            ink.color = Skin.bg
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), ink)
            val m = context.dp(24f)
            val y = height - context.dp(22f)
            bold.color = Skin.dim
            canvas.drawText("TASK", m, y + context.dp(4f), bold)
            val all = views
            if (all.isEmpty()) return
            var x = m + bold.measureText("TASK") + context.dp(16f)
            val end = width - context.dp(110f)
            val step = min(context.dp(9f), (end - x) / all.size)
            val w = step * 0.56f; val q = context.dp(3f)
            all.forEachIndexed { i, v ->
                val full = if (v.fire.alive) max(1, Math.round(v.fire.energy * 4)) else 0
                val waits = v.fire.canSwear
                for (k in 0 until 4) {
                    ink.color = if (k < full) Skin.accent else Skin.line
                    if (waits && k < max(1, full)) ink.alpha = (140 + 115 * kotlin.math.sin(t * 5 + i)).toInt().coerceIn(0, 255)
                    canvas.drawRect(x, y + context.dp(6f) - k * q * 1.35f - q, x + w, y + context.dp(6f) - k * q * 1.35f, ink)
                }
                if (i == Math.round(at.at)) { ink.color = Skin.fg; canvas.drawRect(x, y + context.dp(9.5f), x + w, y + context.dp(11f), ink) }
                x += step
            }
            val lit = all.count { it.fire.alive }
            bold.color = if (lit == all.size) Skin.mark else Skin.fg
            val s = "$lit/${all.size}"
            canvas.drawText(s, x + context.dp(10f), y + context.dp(4f), bold)
            // Nothing left to do today
            if (lit == all.size && all.none { it.fire.canSwear }) { ink.color = Skin.accent; Glyph.CHECK.draw(canvas, x + context.dp(22f) + bold.measureText(s), y, context.dp(10f), ink) }
        }
    }
}

/** The torch that does not exist yet. */
@SuppressLint("ViewConstructor")
class NewTorch(c: Context, onMake: () -> Unit) : FrameLayout(c) {
    var first = true
        set(v) { field = v; button.text = context.getString(if (v) R.string.tk_first else R.string.tk_new).uppercase(); invalidate() }
    val button = Slab(c).apply { setOnClickListener { onMake() } }
    private val flame = Flame(31, 46)
    private val ink = Paint()
    private val bold = Skin.text(Skin.dots, c.sp(26f), Paint.Align.CENTER)
    private val mono = Skin.text(Skin.mono, c.sp(11f), Paint.Align.CENTER)
    private var t = 0f
    private var bottom = 0

    init { setWillNotDraw(false); addView(button, LayoutParams(-1, c.dp(54), android.view.Gravity.BOTTOM)); first = true }

    fun pad(t: Int, b: Int) { bottom = b; val m = context.dp(24); (button.layoutParams as LayoutParams).setMargins(m, 0, m, b + context.dp(14)); button.requestLayout() }
    fun applySkin() { button.strong = true; invalidate() }
    fun frame(dt: Float) { t += dt; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f; val cell = context.dp(6f); val y = height * 0.5f
        // A flame of dots, only a promise: it breathes and goes away
        flame.draw(canvas, x, y, cell, t, 0.9f, 25f, 16f, 0f, 0.16f + 0.1f * kotlin.math.sin(t * 1.6f))
        intArrayOf(13, 13, 11, 9, 7, 5, 5, 5, 5, 5, 5, 5, 3, 3).forEachIndexed { j, w ->
            for (i in 0 until w) {
                if ((i + j) % 2 == 1 && i in 1 until w - 1) continue
                ink.color = Skin.line
                val l = x + (i - w / 2f) * cell
                canvas.drawRect(l + 1, y + j * cell + 1, l + cell - 1, y + (j + 1) * cell - 1, ink)
            }
        }
        bold.color = Skin.fg; mono.color = Skin.dim
        canvas.drawText(context.getString(if (first) R.string.tk_none else R.string.tk_another), x, y + cell * 14 + context.dp(46f), bold)
        canvas.drawText(context.getString(R.string.tk_pitch), x, y + cell * 14 + context.dp(70f), mono)
    }
}
