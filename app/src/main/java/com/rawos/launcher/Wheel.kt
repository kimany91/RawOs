package com.rawos.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.AnimationUtils
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/** A wheel of numbers or words to spin with the finger. It always stops on one of them. */
class Wheel(c: Context, private val letters: Int, private val reach: Float, private val text: (Int) -> String) : View(c) {
    var count = 1
        set(v) { field = v; if (value > v - 1) spin(v - 1) }
    var onChange: () -> Unit = {}
    /** The one it shows, or is about to stop on. */
    var value = 0; private set
    /** Size of one dot of the letters. */
    var dot = 0f
        set(v) { field = v; paint.textSize = v * Dots.EM }

    private val paint = Skin.text(Skin.dots, 10f)
    private var at = 0f
    private var speed = 0f
    private var last = 0L
    private var held = false
    private var downY = 0f
    private var from = 0f
    private var velocity: VelocityTracker? = null
    private val row get() = dot * 13
    private val step = Runnable { step() }

    init { isClickable = true; isFocusable = true }

    fun spin(to: Int) {
        val v = to.coerceIn(0, count - 1)
        if (v != value) { value = v; onChange(); announce() }
        if (!held) go()
    }

    /** Comes from [far] items away, as if someone had just spun it. */
    fun arrive(to: Int, far: Int, wait: Long) {
        value = to.coerceIn(0, count - 1)
        at = (value + far).toFloat()
        announce()
        postDelayed({ go() }, wait)
    }

    private fun announce() { contentDescription = text(value) }

    private fun go() {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { at = value.toFloat(); speed = 0f; invalidate(); return }
        last = AnimationUtils.currentAnimationTimeMillis()
        removeCallbacks(step)
        postOnAnimation(step)
    }

    private fun step() {
        if (held) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        val dt = ((now - last) / 1000f).coerceIn(0.001f, 0.05f)
        last = now
        val n = 1 + (dt / 0.004f).toInt()
        repeat(n) {
            speed += (STIFF * STIFF * (value - at) - 1.7f * STIFF * speed) * dt / n
            moveTo(at + speed * dt / n)
        }
        if (abs(value - at) < 0.002f && abs(speed) < 0.05f) { at = value.toFloat(); speed = 0f } else postOnAnimation(step)
        invalidate()
    }

    /** One tick for each item that goes by. */
    private fun moveTo(to: Float) {
        if (Math.round(to) != Math.round(at)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        at = to
    }

    /** Centre of every dot of the chosen item, one after the other, x then y. */
    fun dots(): List<Float> {
        val s = text(value)
        val x = (width - s.length * Dots.ADVANCE * dot) / 2 + dot / 2
        val y = base(height / 2f) - (Dots.ABOVE - 0.5f) * dot
        return s.flatMapIndexed { i, ch -> Dots.of(ch).flatMap { listOf(x + (i * Dots.ADVANCE + it % Dots.ADVANCE) * dot, y + it / Dots.ADVANCE * dot) } }
    }

    private fun base(center: Float) = center + 3.5f * dot

    override fun onDraw(canvas: Canvas) {
        val near = floor(at).toInt()
        for (i in near - 2..near + 3) {
            if (i !in 0 until count) continue
            val d = i - at
            val k = min(1f, abs(d))
            val size = 1 - 0.45f * k
            val s = text(i)
            paint.color = Skin.fg
            paint.alpha = (255 * (lerp(1f, 0.38f, k) * (1 - (abs(d) - 1).coerceIn(0f, 1f) * 0.75f))).toInt()
            val y = height / 2f + d * row * (1 - 0.06f * abs(d))
            val save = canvas.save()
            canvas.scale(size, size, width / 2f, y)
            canvas.drawText(s, (width - s.length * Dots.ADVANCE * dot) / 2, base(y), paint)
            canvas.restoreToCount(save)
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((letters * Dots.ADVANCE * dot).toInt(), (row * 4.4f).toInt())

    @Suppress("ClickableViewAccessibility") // Accessibility scrolls instead, see below
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                held = true; speed = 0f; downY = e.y; from = at
                velocity = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> {
                val to = from + (downY - e.y) / row
                // Firmer past either end
                moveTo(if (to < 0) to * 0.3f else if (to > count - 1) count - 1 + (to - count + 1) * 0.3f else to)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity?.computeCurrentVelocity(1000)
                held = false
                val moved = abs(e.y - downY) > context.dp(6f)
                speed = if (moved) -(velocity?.yVelocity ?: 0f) / row else 0f
                spin(if (moved) Math.round(at + speed * reach) else Math.round(at) + Math.round((e.y - height / 2f) / row))
                velocity?.recycle(); velocity = null
            }
        }
        velocity?.addMovement(e)
        return true
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(step) }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = true
        info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { spin(value + 1); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { spin(value - 1); true }
        else -> super.performAccessibilityAction(action, args)
    }

    private companion object { const val STIFF = 13f }
}

/** A flat button: a word on a plate. */
class Key(c: Context, private val strong: Boolean) : View(c) {
    var label = ""
        set(v) { field = v; contentDescription = v; invalidate() }
    private val plate = Plate(c)
    private val area = android.graphics.RectF()
    private val paint = Skin.text(Skin.monoBold, c.sp(12f), Paint.Align.CENTER)

    init { isClickable = true; isFocusable = true }

    override fun onDraw(canvas: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        plate.draw(canvas, area, if (strong) Skin.fg else Skin.tile, isPressed)
        paint.color = if (strong) Skin.bg else Skin.fg
        canvas.drawText(label, width / 2f, plate.face.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
        plate.outline(canvas, false)
    }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
}
