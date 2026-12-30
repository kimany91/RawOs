package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.max
import kotlin.math.min

/**
 * The menu of an app, held by its icon: what the app offers, then what can be done with it.
 * It opens while the finger is still down, and never goes under the keyboard.
 */
@SuppressLint("ViewConstructor")
class Bubble(c: Context) : FrameLayout(c) {
    class Item(val label: String, val icon: Drawable? = null, val glyph: Glyph? = null, val action: () -> Unit)

    var isOpen = false; private set
    private val panel = Panel(c)
    private var top = 0
    private var bottom = 0
    private var motion: ValueAnimator? = null
    private var veil = 0f

    init {
        visibility = GONE
        setWillNotDraw(false)
        isClickable = true
        clipChildren = false
        addView(panel, LayoutParams(-2, -2))
    }

    /** [b] is where the keyboard starts, when there is one. */
    fun setInsets(t: Int, b: Int) { top = t; bottom = b; if (isOpen) requestLayout() }

    private val frame = RectF()
    /** What is behind stays in reach: touching it closes the menu and counts. */
    private var light = false
    /** Whether this spot is empty: a finger there closes the menu and may open the wheel at once. */
    var free: (Float, Float) -> Boolean = { _, _ -> false }

    /** [at] is the frame of the icon and [under] the height of its name. */
    fun show(at: RectF, under: Float, title: String, links: List<Item>, actions: List<Item>, light: Boolean = false, info: (() -> Unit)? = null) {
        this.light = light
        frame.set(at.left, at.top, at.right, at.bottom + under)
        panel.fill(title, links, actions, info)
        isOpen = true
        visibility = VISIBLE
        motion?.cancel()
        panel.alpha = 0f
        requestLayout()
        val pop = OvershootInterpolator(1.4f)
        motion = animate(0f, 1f, 260, {
            veil = min(1f, it * 1.5f); panel.alpha = min(1f, it * 2.5f)
            val k = lerp(0.35f, 1f, pop.getInterpolation(it))
            panel.scaleX = k; panel.scaleY = k
            panel.enter(it)
            invalidate()
        })
        if (!ValueAnimator.areAnimatorsEnabled()) { motion?.cancel(); veil = 1f; panel.alpha = 1f; panel.scaleX = 1f; panel.scaleY = 1f; panel.enter(1f) }
    }

    fun close(animated: Boolean = true) {
        if (!isOpen) return
        isOpen = false
        motion?.cancel()
        if (!animated || !ValueAnimator.areAnimatorsEnabled()) { visibility = GONE; return }
        val v0 = veil; val a0 = panel.alpha; val s0 = panel.scaleX
        motion = animate(1f, 0f, 130, {
            veil = v0 * it; panel.alpha = a0 * it
            panel.scaleX = lerp(0.8f, s0, it); panel.scaleY = panel.scaleX
            invalidate()
        }) { visibility = GONE }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val gap = context.dp(8f); val m = context.dp(12f)
        val w = panel.measuredWidth.toFloat(); val h = panel.measuredHeight.toFloat()
        val floor = height - bottom - gap
        val x = (frame.left - context.dp(6f)).coerceIn(m, max(m, width - m - w))
        // Under the icon, or over it, or wherever it can be seen whole
        val y = when {
            frame.bottom + gap + h <= floor -> frame.bottom + gap
            frame.top - gap - h >= top + gap -> frame.top - gap - h
            else -> max(top + gap, floor - h)
        }
        panel.layout(x.toInt(), y.toInt(), (x + w).toInt(), (y + h).toInt())
        // It comes out of the icon
        panel.pivotX = (frame.centerX() - x).coerceIn(0f, w)
        panel.pivotY = (frame.centerY() - y).coerceIn(0f, h)
    }

    override fun onDraw(canvas: Canvas) = canvas.drawColor((veil * if (light) 0 else 0x52).toInt() shl 24)

    @Suppress("ClickableViewAccessibility") // Going back does the same
    /** On its way out it is not there any more for the finger. */
    override fun dispatchTouchEvent(e: MotionEvent) = if (!isOpen && e.actionMasked == MotionEvent.ACTION_DOWN) false else super.dispatchTouchEvent(e)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { val through = light || free(e.x, e.y); close(); if (through) return false }
        return true
    }

    private inner class Panel(c: Context) : LinearLayout(c) {
        private val plate = Plate(c)
        private val area = RectF()

        init { orientation = VERTICAL; setWillNotDraw(false); isClickable = true; clipChildren = false }

        fun fill(title: String, links: List<Item>, actions: List<Item>, info: (() -> Unit)?) {
            removeAllViews()
            fun Item.done() = Item(label, icon, glyph) { close(); action() }
            val wide = context.dp(256)
            addView(Title(context, title, info?.let { Item(context.getString(R.string.menu_info), glyph = Glyph.INFO, action = it).done() }), LayoutParams(wide, context.dp(52)))
            links.forEach { addView(Shortcut(context, it.done()), LayoutParams(wide, context.dp(46))) }
            setPadding(0, 0, 0, context.dp(2))
            addView(LinearLayout(context).apply { actions.forEach { addView(Action(context, it.done()), LayoutParams(0, -1, 1f)) } }, LayoutParams(wide, context.dp(66)).apply { if (links.isNotEmpty()) topMargin = context.dp(6) })
        }

        /** The lines come in one after the other. */
        fun enter(t: Float) {
            for (i in 0 until childCount) getChildAt(i).run {
                val u = Skin.ease.getInterpolation(((t - 0.07f * i) / 0.6f).coerceIn(0f, 1f))
                alpha = u; translationY = (1 - u) * context.dp(12f)
            }
        }

        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            plate.draw(canvas, area, Skin.tile, false)
            plate.outline(canvas, false)
        }
    }

    private class Title(c: Context, private val text: String, info: Item?) : FrameLayout(c) {
        private val face = Skin.text(Skin.monoBold, c.sp(13.5f))

        init {
            setWillNotDraw(false)
            if (info != null) addView(Sign(c, info.glyph!!, R.string.menu_info) { Skin.dim }.apply { setOnClickListener { info.action() } }, LayoutParams(c.dp(48), -1, android.view.Gravity.END))
        }

        override fun onDraw(canvas: Canvas) {
            face.color = Skin.fg
            face.textSize = context.sp(13.5f)
            val room = width - context.dp(16f) - context.dp(if (childCount > 0) 50f else 16f)
            face.measureText(text).let { if (it > room) face.textSize = max(context.sp(10f), face.textSize * room / it) }
            val s = android.text.TextUtils.ellipsize(text, android.text.TextPaint(face), room, android.text.TextUtils.TruncateAt.END).toString()
            canvas.drawText(s, context.dp(16f), height / 2f - (face.ascent() + face.descent()) / 2, face)
        }
    }

    /** Something to press in the menu: it lights up as a whole. */
    private abstract class Part(c: Context, protected val item: Item) : Piece(c) {
        init { contentDescription = item.label; setOnClickListener { item.action() } }
        protected fun glow(canvas: Canvas) {
            if (!isPressed) return
            ink.color = Skin.line
            val g = context.dp(5f)
            canvas.drawRoundRect(g, context.dp(2f), width - g, height - context.dp(4f), plate.radius, plate.radius, ink)
        }
    }

    private class Shortcut(c: Context, item: Item) : Part(c, item) {
        private val face = Skin.text(Skin.mono, c.sp(12f))
        private val hole = Path()

        override fun onDraw(canvas: Canvas) {
            glow(canvas)
            val s = context.dp(30f); val x = context.dp(16f); val y = (height - s) / 2 - context.dp(1f)
            area.set(x, y, x + s, y + s)
            plate.draw(canvas, area, Skin.bg, false)
            item.icon?.let { d ->
                val save = canvas.save()
                hole.rewind(); hole.addRoundRect(plate.face, plate.radius, plate.radius, Path.Direction.CW)
                canvas.clipPath(hole)
                // Without the round mask of the system, as every icon here
                val layers = if (d is AdaptiveIconDrawable) listOfNotNull(d.background, d.foreground) else listOf(d)
                val more = if (d is AdaptiveIconDrawable) s * 0.25f else 0f
                for (p in layers) { p.setBounds((x - more).toInt(), (y - more).toInt(), (x + s + more).toInt(), (y + s + more).toInt()); p.draw(canvas) }
                canvas.restoreToCount(save)
            }
            plate.outline(canvas, false)
            face.color = Skin.fg
            write(canvas, item.label, x + s + context.dp(14f), y + s / 2 - (face.ascent() + face.descent()) / 2, face, context.sp(12f), width - x - s - context.dp(28f))
        }
    }

    private class Action(c: Context, item: Item) : Part(c, item) {
        private val face = Skin.text(Skin.mono, c.sp(9.5f), android.graphics.Paint.Align.CENTER)

        override fun onDraw(canvas: Canvas) {
            sign.color = Skin.line
            canvas.drawRect(0f, 0f, width.toFloat(), context.dp(1f), sign)
            glow(canvas)
            sign.color = if (isPressed) Skin.mark else Skin.fg
            item.glyph?.draw(canvas, width / 2f, context.dp(23f), context.dp(18f), sign)
            face.color = Skin.dim
            write(canvas, item.label, width / 2f, context.dp(49f), face, context.sp(9.5f), width - context.dp(12f))
        }
    }

    companion object {
        /** For icons that must stay black and white. */
        val GREY = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
}
