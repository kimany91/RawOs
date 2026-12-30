package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Eight apps around the finger that holds the home screen. The direction it goes is the choice,
 * letting go opens it. Slots are numbered clockwise from the top.
 */
@SuppressLint("ViewConstructor")
class RawWheel(c: Context) : View(c) {
    /** [auto] when RawOs chose it from what is used. */
    class Slot(val app: App?, val auto: Boolean = false)

    var slots = List(8) { Slot(null) }
        set(v) { field = v; invalidate() }
    var onOpen: (App) -> Unit = {}
    /** The slot was empty, or is to be changed. */
    var onChoose: (Int) -> Unit = {}
    var onClear: (Int) -> Unit = {}
    /** Let go without going anywhere. */
    var onIdle: (Float, Float) -> Unit = { _, _ -> }
    /** How much it hides what is behind, from 0 to 1. */
    var onProgress: (Float) -> Unit = {}

    var isOpen = false; private set
    /** Slots are touched one by one, to be changed. */
    var editing = false; private set
    var selected = -1; private set

    private val cell get() = min(context.dp(84f), (width - context.dp(48f)) / 3)
    private val gap = context.dp(7f)
    private var midX = 0f
    private var midY = 0f
    private var fromX = 0f
    private var fromY = 0f
    private var pullX = 0f
    private var pullY = 0f
    private var went = false
    /** From the centre to its place, corners a little later. */
    private val out = List(8) { Spring(if (it % 2 == 0) 46f else 38f, 0.74f) }
    private val lift = List(8) { Spring(52f, 0.66f) }
    private val dim = Spring(40f, 1f)
    private val stickX = Spring(60f, 0.8f)
    private val stickY = Spring(60f, 0.8f)
    private var shown = 0f
    private var ending: ValueAnimator? = null
    private var flight = 0f
    private var flown = -1

    private val plate = Plate(c)
    private val box = RectF()
    private val at = RectF()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val move = Matrix()
    private val title = android.text.TextPaint(Skin.text(Skin.dots, c.sp(30f), Paint.Align.CENTER))
    private val small = android.text.TextPaint(Skin.text(Skin.mono, c.sp(10.5f), Paint.Align.CENTER))
    private var last = 0L
    private var running = false
    private val step = Runnable { running = false; advance() }

    // Never gone: it must know its size the first time it opens
    init { visibility = INVISIBLE; contentDescription = c.getString(R.string.wheel) }

    /** Where the chosen one is on the screen. */
    fun place(): Rect { rect(selected.coerceAtLeast(0), box); val p = IntArray(2).also(::getLocationInWindow); return Rect(p[0] + box.left.toInt(), p[1] + box.top.toInt(), p[0] + box.right.toInt(), p[1] + box.bottom.toInt()) }

    /** Around ([x], [y]), as close as the edges allow. */
    fun open(x: Float, y: Float) = appear(false, x, y)
    fun edit() = appear(true, width / 2f, height * 0.5f)

    private fun appear(edit: Boolean, x: Float, y: Float) {
        ending?.cancel(); removeCallbacks(gone)
        editing = edit; isOpen = true; isClickable = edit
        selected = -1; went = false; flown = -1; flight = 0f
        val half = cell * 1.5f + gap + context.dp(12f)
        midX = x.coerceIn(half, max(half, width - half))
        midY = y.coerceIn(half + context.dp(84f), max(half + context.dp(84f), height - half - context.dp(24f)))
        fromX = x; fromY = y; pullX = 0f; pullY = 0f
        for (s in out) { s.at = 0f; s.to = 1f; s.speed = 0f }
        for (s in lift) { s.at = 0f; s.to = 0f; s.speed = 0f }
        dim.at = 0f; dim.to = 0f; dim.speed = 0f
        for (s in listOf(stickX, stickY)) { s.at = 0f; s.to = 0f; s.speed = 0f }
        visibility = VISIBLE; alpha = 1f
        last = SystemClock.uptimeMillis()
        ending = animate(shown, 1f, 110, ::show)
        run()
    }

    private fun show(k: Float) { shown = k; onProgress(k); invalidate() }

    // ---- Finger ---------------------------------------------------------------------------

    fun steer(x: Float, y: Float) {
        if (!isOpen || editing) return
        // Near an edge there is less way to go: it counts for more
        fun way(d: Float, before: Float, after: Float): Float { val room = min(REACH, max(context.dp(6f) / context.dp(1f), (if (d < 0) before else after) / context.dp(1f))); return d / context.dp(1f) * REACH / room }
        pullX = way(x - fromX, fromX, width - fromX); pullY = way(y - fromY, fromY, height - fromY)
        val far = hypot(pullX, pullY)
        val k = min(1f, far / REACH) / max(far, 0.01f) * cell * 0.26f
        stickX.to = pullX * k; stickY.to = pullY * k
        val was = selected
        if (far < if (selected < 0) DEAD else DEAD * 0.7f) choose(-1) else {
            went = true
            val a = atan2(pullY, pullX) * 180f / PI.toFloat() + 90f
            val n = Math.floorMod(Math.round(a / 45f), 8)
            // On the line between two, the one already chosen stays
            val off = abs(((a - selected * 45f) % 360f + 540f) % 360f - 180f)
            if (selected < 0 || off > 28f) choose(n)
        }
        if (was != selected && selected >= 0) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        run()
    }

    private fun choose(n: Int) {
        selected = n
        lift.forEachIndexed { i, s -> s.to = if (i == n) 1f else 0f }
        dim.to = if (n >= 0) 1f else 0f
    }

    /** The finger is gone; [up] when it was not taken away by something else. */
    fun drop(up: Boolean) {
        if (!isOpen || editing) return
        val s = slots.getOrNull(selected)
        if (!up) close()
        else if (s?.app != null) go(s.app)
        else if (s != null) { val n = selected; close(); onChoose(n) }
        else { close(); if (!went) onIdle(fromX, fromY) }
    }

    /** The app starts at once; its square grows over the screen meanwhile. */
    private fun go(a: App) {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        isOpen = false; flown = selected
        if (ValueAnimator.areAnimatorsEnabled()) animate(0f, 1f, 150, { flight = it; invalidate() }) else flight = 1f
        postDelayed(gone, 2500)
        onOpen(a)
    }

    private val gone = Runnable { hide() }

    /** Without any movement: something else covers the screen. */
    fun hide() {
        removeCallbacks(gone); removeCallbacks(step); running = false
        ending?.cancel()
        isOpen = false; editing = false; flown = -1; flight = 0f
        if (visibility != VISIBLE) return
        visibility = INVISIBLE
        show(0f)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false; isClickable = false
        ending?.cancel()
        ending = animate(shown, 0f, 110, ::show) { hide() }
    }

    private var downAt = -1
    private var held = false
    private val hold = Runnable { held = true; val n = downAt; if (n >= 0 && slots[n].app != null && !slots[n].auto) { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onClear(n) } }

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        if (flown < 0) hide()
        return false
    }

    @SuppressLint("ClickableViewAccessibility") // The home screen drives it; here slots are only chosen
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return isOpen
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = false; downAt = (0..7).firstOrNull { rect(it, box); box.contains(e.x, e.y) } ?: -1; choose(downAt); run(); if (downAt >= 0) postDelayed(hold, 420) }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold); choose(-1); run()
                if (!held) if (downAt < 0) close() else if (!slots[downAt].auto) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onChoose(downAt) }
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); choose(-1); run() }
        }
        return true
    }

    // ---- Movement -------------------------------------------------------------------------

    private fun run() {
        if (running) return
        if (!ValueAnimator.areAnimatorsEnabled()) { (out + lift + dim + stickX + stickY).forEach { it.rest() }; invalidate(); return }
        running = true; postOnAnimation(step)
    }

    private fun advance() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - last) / 1000f).coerceIn(0.001f, 0.05f)
        last = now
        val all = out + lift + dim + stickX + stickY
        all.forEach { it.advance(dt) }
        invalidate()
        if (all.any { !it.still(0.004f) }) run() else all.forEach { it.rest() }
    }

    // ---- Drawing --------------------------------------------------------------------------

    private fun rect(i: Int, r: RectF) {
        val x = X[i]; val y = Y[i]
        val o = out[i].at; val l = lift[i].at
        val d = (cell + gap) * o + context.dp(7f) * l
        val h = cell / 2 * (0.55f + 0.45f * o) * (1 + 0.1f * l - 0.05f * dim.at * (1 - l))
        val cx = midX + x * d; val cy = midY + y * d
        r.set(cx - h, cy - h, cx + h, cy + h)
    }

    private fun fill(a: App?, on: Float): Int {
        val i = a?.icon
        if (i != null && !i.mask && i.edge != 0) return i.edge
        return if (on > 0.5f) Skin.accent else Skin.tile
    }

    private fun logo(canvas: Canvas, i: Icon, r: RectF, radius: Float, on: Boolean, a: Float) {
        if (i.mask) {
            icon.shader = null; icon.color = if (on) Skin.on(Skin.accent) else Skin.fg; icon.alpha = (255 * a).toInt()
            canvas.drawBitmap(i.bitmap, null, r, icon)
        } else {
            val k = r.width() / i.bitmap.width
            move.setScale(k, k); move.postTranslate(r.left, r.centerY() - r.width() / 2)
            i.shader.setLocalMatrix(move)
            icon.color = Skin.fg; icon.alpha = (255 * a).toInt(); icon.shader = i.shader
            canvas.drawRoundRect(r, radius, radius, icon)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (shown <= 0f) return
        canvas.drawColor(Skin.bg and 0xFFFFFF or ((if (Skin.dark) 0xCC else 0xD6) * shown).toInt().shl(24))
        val rest = shown * (1 - flight)
        for (i in 0..7) if (i != flown && i != selected) square(canvas, i, rest)
        if (selected >= 0 && flown < 0) square(canvas, selected, rest)
        stick(canvas, rest)
        words(canvas, rest)
        if (flown >= 0) {
            val a = slots[flown].app ?: return
            rect(flown, box)
            val k = flight
            at.set(lerp(box.left, 0f, k), lerp(box.top, 0f, k), lerp(box.right, width.toFloat(), k), lerp(box.bottom, height.toFloat(), k))
            val whole = a.icon?.mask != false
            ink.shader = null; ink.color = if (whole) android.animation.ArgbEvaluator().evaluate(min(1f, k * 1.4f), Skin.accent, Skin.bg) as Int else fill(a, 1f)
            val r = plate.radius * (1 - k)
            canvas.drawRoundRect(at, r, r, ink)
            a.icon?.let { val h = box.width() / 2 * (1 + 0.25f * k); val cx = at.centerX(); val cy = at.centerY(); at.set(cx - h, cy - h, cx + h, cy + h); logo(canvas, it, at, 0f, k < 0.35f, 1f) }
        }
    }

    private fun square(canvas: Canvas, i: Int, alpha: Float) {
        val s = slots[i]
        val l = lift[i].at
        rect(i, box)
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.01f) return
        val save = if (a < 0.99f) canvas.saveLayerAlpha(box.left - 4, box.top - 4, box.right + 4, box.bottom + 4, (255 * a).toInt()) else canvas.save()
        canvas.translate(0f, 0f)
        val on = i == selected
        plate.draw(canvas, box, if (s.app == null) (if (on) Skin.accent else Skin.tile) else fill(s.app, if (on) 1f else 0f), false)
        val q = s.app?.icon
        if (q != null) { at.set(plate.face); val m = (at.width() - at.height()) / 2; at.inset(m, 0f); if (!q.mask) at.set(plate.face); logo(canvas, q, at, plate.radius, on, 1f) }
        else if (s.app == null) { ink.color = if (on) Skin.on(Skin.accent) else Skin.dim; Glyph.PLUS.draw(canvas, box.centerX(), box.centerY(), context.dp(15f), ink) }
        plate.outline(canvas, on)
        // Set back, without letting anything through
        val back = 0.55f * (dim.at * (1 - l)).coerceIn(0f, 1f)
        if (back > 0.01f) { ink.color = Skin.bg; ink.alpha = (255 * back).toInt(); at.set(plate.face); at.bottom += plate.depth; canvas.drawRoundRect(at, plate.radius, plate.radius, ink) }
        // Chosen by itself
        if (s.auto) { ink.color = if (on && q?.mask != false) Skin.on(Skin.accent) else Skin.accent; val d = context.dp(5f); val m = context.dp(7f); canvas.drawRect(plate.face.right - m - d, plate.face.top + m, plate.face.right - m, plate.face.top + m + d, ink) }
        canvas.restoreToCount(save)
    }

    /** What the finger does, in the middle. */
    private fun stick(canvas: Canvas, a: Float) {
        if (editing) return
        val o = out[0].at
        ink.shader = null
        val d = context.dp(5f)
        ink.color = Skin.line; ink.alpha = (255 * a).toInt()
        for (i in 0..7) { val x = midX + X[i] * cell * 0.32f * o; val y = midY + Y[i] * cell * 0.32f * o; ink.color = if (i == selected) Skin.accent else Skin.dim; ink.alpha = (255 * a * if (i == selected) 1f else 0.5f).toInt(); canvas.drawRect(x - d / 2, y - d / 2, x + d / 2, y + d / 2, ink) }
        ink.color = if (selected >= 0) Skin.accent else Skin.fg; ink.alpha = (255 * a).toInt()
        val h = context.dp(8f)
        val x = midX + stickX.at; val y = midY + stickY.at
        canvas.drawRoundRect(x - h, y - h, x + h, y + h, context.dp(2f), context.dp(2f), ink)
    }

    private fun words(canvas: Canvas, a: Float) {
        val s = slots.getOrNull(selected)
        val top = midY - cell * 1.5f - gap
        val room = width - context.dp(32f)
        title.color = Skin.fg; title.alpha = (255 * a).toInt()
        small.color = Skin.dim; small.alpha = (255 * a).toInt()
        val big = if (editing) context.getString(R.string.wheel) else s?.app?.label ?: ""
        if (big.isNotEmpty()) {
            title.textSize = context.sp(30f)
            title.measureText(big).let { if (it > room) title.textSize = max(context.sp(18f), title.textSize * room / it) }
            canvas.drawText(TextUtils.ellipsize(big, title, room, TextUtils.TruncateAt.END).toString(), width / 2f, top - context.dp(36f), title)
        }
        val note = if (editing) "" else context.getString(if (selected < 0) R.string.wheel_idle else if (s?.app == null) R.string.wheel_empty else if (s.auto) R.string.wheel_auto else return)
        if (note.isNotEmpty()) canvas.drawText(note, width / 2f, top - context.dp(18f), small)
        if (editing) context.getString(if (slots.any { it.auto }) R.string.wheel_note_auto else R.string.wheel_note).split('\n').forEachIndexed { i, l -> canvas.drawText(l, width / 2f, midY + cell * 1.5f + gap + context.dp(40f + 17 * i), small) }
    }

    private companion object {
        val X = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val Y = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
        /** In dp: what it takes to choose, and to be all the way. */
        const val DEAD = 16f
        const val REACH = 56f
    }
}
