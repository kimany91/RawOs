package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AnimationUtils
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** A value on a spring, which redraws its view for as long as it moves. */
class Swing(private val view: View, firm: Float, calm: Float) {
    private val spring = Spring(firm, calm)
    val at get() = spring.at
    val speed get() = spring.speed
    private var last = 0L
    private var going = false
    private val step = object : Runnable {
        override fun run() {
            val now = AnimationUtils.currentAnimationTimeMillis()
            spring.advance(((now - last) / 1000f).coerceIn(0.001f, 0.05f))
            last = now
            going = !spring.still(0.002f) && view.isAttachedToWindow
            if (going) view.postOnAnimation(this) else spring.rest()
            view.invalidate()
        }
    }

    fun to(v: Float, now: Boolean = false) {
        spring.to = v
        if (now || !view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) { spring.rest(); view.invalidate(); return }
        if (going) return
        going = true
        last = AnimationUtils.currentAnimationTimeMillis()
        view.postOnAnimation(step)
    }
}

/** Something on a plate that can be pressed. */
abstract class Piece(c: Context) : View(c) {
    protected val plate = Plate(c)
    protected val area = RectF()
    protected val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val sign = Paint()

    init { isClickable = true; isFocusable = true; defaultFocusHighlightEnabled = false }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

    /** The state may have changed. */
    open fun bind(now: Boolean = false) {}

    /** Writes [s], smaller rather than cut when there is no [room] for it. */
    protected fun write(canvas: Canvas, s: String, x: Float, y: Float, p: Paint, size: Float, room: Float) {
        p.textSize = size
        p.measureText(s).let { if (it > room) p.textSize = size * room / it }
        canvas.drawText(s, x, y, p)
    }
}

/**
 * One line of the settings: a sign, what it is, how it stands. It ends with a switch if [on] is
 * given, with a word on a plate if [word] says something, or else with an arrow.
 */
@SuppressLint("ViewConstructor")
class Line(
    c: Context, private val glyph: Glyph, private val label: String,
    private val under: () -> String? = { null }, private val on: (() -> Boolean)? = null, private val word: () -> String? = { null }, tap: (Line) -> Unit,
) : Piece(c) {
    private val big = Skin.text(Skin.mono, c.sp(13f))
    private val small = Skin.text(Skin.mono, c.sp(9.5f))
    private val bold = Skin.text(Skin.monoBold, c.sp(10f), Paint.Align.CENTER)
    private val chip = Plate(c)
    private val knob = Swing(this, 26f, 0.62f)
    private var sub: String? = null
    private var end: String? = null
    var isOn = false; private set

    init { minimumHeight = c.dp(62); setOnClickListener { tap(this); bind() }; bind(true) }

    override fun bind(now: Boolean) {
        val s = under(); val w = word(); val o = on?.invoke() ?: false
        if (s == sub && w == end && o == isOn && !now) return
        sub = s; end = w
        if (o != isOn || now) { isOn = o; knob.to(if (o) 1f else 0f, now) }
        contentDescription = listOfNotNull(label, s, w).joinToString(", ")
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), minimumHeight)

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = on != null; info.isChecked = isOn
        info.className = if (on != null) "android.widget.Switch" else "android.widget.Button"
    }

    override fun onDraw(canvas: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        plate.draw(canvas, area, Skin.tile, isPressed)
        plate.outline(canvas, false)
        val y = plate.face.centerY()
        val m = context.dp(16f)
        sign.color = if (isPressed) Skin.mark else Skin.fg
        glyph.draw(canvas, m + context.dp(9f), y, context.dp(18f), sign)
        var right = width - m
        if (on != null) { toggle(canvas, right, y); right -= context.dp(58f) }
        else end?.let { w ->
            bold.textSize = context.sp(10f)
            val wide = bold.measureText(w) + context.dp(22f)
            area.set(right - wide, y - context.dp(15f), right, y + context.dp(17f))
            chip.draw(canvas, area, Skin.accent, isPressed)
            bold.color = Skin.on(Skin.accent)
            canvas.drawText(w, area.centerX(), chip.face.centerY() - (bold.ascent() + bold.descent()) / 2, bold)
            right -= wide + context.dp(12f)
        } ?: run {
            sign.color = Skin.dim
            Glyph.RIGHT.draw(canvas, right - context.dp(4f) + if (isPressed) context.dp(3f) else 0f, y, context.dp(13.5f), sign)
            right -= context.dp(20f)
        }
        val x = m + context.dp(34f)
        big.color = Skin.fg; small.color = Skin.dim
        val s = sub
        write(canvas, label, x, if (s == null) y + context.dp(4.5f) else y - context.dp(2.5f), big, context.sp(13f), right - x)
        if (s != null) write(canvas, s, x, y + context.dp(13.5f), small, context.sp(9.5f), right - x)
    }

    /** A square that slides from one side to the other, and stretches with its own speed. */
    private fun toggle(canvas: Canvas, right: Float, y: Float) {
        val w = context.dp(46f); val h = context.dp(26f)
        val k = knob.at
        ink.color = Heat.mix(Skin.line, Skin.accent, k)
        canvas.drawRoundRect(right - w, y - h / 2, right, y + h / 2, plate.radius, plate.radius, ink)
        val gap = context.dp(4f); val side = h - 2 * gap
        val stretch = min(abs(knob.speed) * context.dp(1.1f), side * 0.7f)
        val x = lerp(right - w + gap, right - gap - side, k.coerceIn(-0.08f, 1.08f))
        val l = (x - if (knob.speed > 0) stretch else 0f).coerceAtLeast(right - w + gap / 2)
        val r = (x + side + if (knob.speed < 0) stretch else 0f).coerceAtMost(right - gap / 2)
        ink.color = Heat.mix(Skin.dim, Skin.on(Skin.accent), k)
        canvas.drawRoundRect(l, y - side / 2, r, y + side / 2, context.dp(2.5f), context.dp(2.5f), ink)
    }
}

/** One of two: a plate slides under the word that is chosen. */
@SuppressLint("ViewConstructor")
class Choice(c: Context, private val label: String, private val first: String, private val second: String, private val get: () -> Boolean, private val set: (Boolean, View) -> Unit) : Piece(c) {
    private val small = Skin.text(Skin.monoBold, c.sp(9.5f))
    private val bold = Skin.text(Skin.monoBold, c.sp(10f), Paint.Align.CENTER)
    private val knob = Swing(this, 24f, 0.68f)
    private val slider = Plate(c)
    private var touched = -1f
    /** The first of the two is chosen. */
    var isFirst = true; private set

    init {
        setOnClickListener {
            val pick = if (touched < 0) !isFirst else touched < width / 2f
            touched = -1f
            if (pick == isFirst) return@setOnClickListener
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            set(pick, this)
            bind()
        }
        bind(true)
    }

    override fun bind(now: Boolean) {
        val v = get()
        if (v == isFirst && !now) return
        isFirst = v
        knob.to(if (v) 0f else 1f, now)
        contentDescription = "$label, ${if (v) first else second}"
    }

    @Suppress("ClickableViewAccessibility") // A click without a touch goes to the other one
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) touched = e.x
        return super.onTouchEvent(e).also { if (e.actionMasked == MotionEvent.ACTION_CANCEL) touched = -1f }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(64))

    override fun onDraw(canvas: Canvas) {
        small.color = Skin.dim
        canvas.drawText(label.uppercase(), context.dp(1f), context.dp(11f), small)
        area.set(0f, context.dp(20f), width.toFloat(), height.toFloat())
        plate.draw(canvas, area, Skin.tile, false)
        plate.outline(canvas, false)
        val g = context.dp(4f)
        val half = (width - 2 * g) / 2
        val stretch = min(abs(knob.speed) * context.dp(2.2f), half * 0.35f)
        val x = g + half * knob.at.coerceIn(-0.03f, 1.03f)
        area.set(x - if (knob.speed > 0) stretch else 0f, plate.face.top + g, x + half + if (knob.speed < 0) stretch else 0f, plate.face.bottom - g + context.dp(1f))
        area.left = area.left.coerceAtLeast(g * 0.6f); area.right = area.right.coerceAtMost(width - g * 0.6f)
        slider.draw(canvas, area, Skin.fg, isPressed)
        val y = slider.face.centerY()
        for (i in 0..1) {
            val s = if (i == 0) first else second
            bold.color = Heat.mix(Skin.dim, Skin.bg, (1 - abs(knob.at - i)).coerceIn(0f, 1f))
            bold.textSize = context.sp(10f)
            write(canvas, s, g + half * (i + 0.5f), y - (bold.ascent() + bold.descent()) / 2, bold, context.sp(10f), half - context.dp(8f))
        }
    }
}

/**
 * The home screen itself, in small. Nothing is painted behind it when the wallpaper shows:
 * the settings leave a window open at this place, see [Console].
 */
@SuppressLint("ViewConstructor")
class Preview(c: Context, private val home: View) : View(c) {
    private val plate = Plate(c)
    val shape = Path()
    private val area = RectF()
    private var top = 0

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun setInsets(t: Int) { top = t; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shape.reset()
        shape.addRoundRect(0f, 0f, w.toFloat(), h - plate.depth, plate.radius, plate.radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        val save = canvas.save()
        if (!Skin.wallpaper) plate.draw(canvas, area, Skin.bg, false) else plate.face.set(0f, 0f, width.toFloat(), height - plate.depth)
        canvas.clipPath(shape)
        if (home.width > 0) {
            val k = width / home.width.toFloat()
            canvas.scale(k, k)
            // The status bar is empty here: start a little lower
            canvas.translate(0f, -top * 0.75f)
            home.draw(canvas)
        }
        canvas.restoreToCount(save)
        plate.outline(canvas, false)
    }
}

/** What was on screen goes away square by square, in a wave that starts under the finger. */
class Dissolve(c: Context) : View(c) {
    private var old: Bitmap? = null
    private val paint = Paint()
    private var x = 0f
    private var y = 0f
    private var t = 0f
    private var motion: ValueAnimator? = null

    init { visibility = GONE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Keeps a picture of [view], lets [change] happen underneath, and leaves from [cx], [cy]. */
    fun play(view: View, cx: Float, cy: Float, change: () -> Unit) {
        motion?.cancel(); clear()
        if (!ValueAnimator.areAnimatorsEnabled() || view.width == 0) { change(); return }
        val b = runCatching { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888) }.getOrNull() ?: run { change(); return }
        view.draw(Canvas(b))
        change()
        old = b
        paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        x = cx; y = cy; t = 0f
        visibility = VISIBLE
        motion = animate(0f, 1f, 620, { t = it; invalidate() }) { clear() }.apply { interpolator = android.view.animation.LinearInterpolator() }
    }

    private fun clear() { visibility = GONE; paint.shader = null; old = null }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); motion?.cancel(); clear() }

    override fun onDraw(canvas: Canvas) {
        if (old == null) return
        // Whole pixels, or lines show between the squares
        val s = Math.round(context.dp(18f)).toFloat()
        val far = hypot(maxOf(x, width - x), maxOf(y, height - y))
        val wide = context.dp(190f)
        val front = t * (far + wide)
        val columns = (width / s).toInt() + 1
        for (j in 0..(height / s).toInt()) {
            var from = -1
            for (i in 0..columns) {
                val cx = (i + 0.5f) * s; val cy = (j + 0.5f) * s
                val k = if (i == columns) 0f else 1 - ((front - hypot(cx - x, cy - y)) / wide).coerceIn(0f, 1f)
                // Whole squares go together, in one stroke
                if (k == 1f) { if (from < 0) from = i; continue }
                if (from >= 0) { canvas.drawRect(from * s, j * s, i * s, (j + 1) * s, paint); from = -1 }
                if (k <= 0f) continue
                val h = s / 2 * k
                canvas.drawRect(cx - h, cy - h, cx + h, cy + h, paint)
            }
        }
    }
}
