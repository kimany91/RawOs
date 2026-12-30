package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.BatteryManager
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import android.view.animation.LinearInterpolator
import java.util.Locale
import kotlin.math.min

/**
 * A square frame drawn as a raised [Plate].
 */
abstract class FrameView(c: Context) : View(c) {
    /** Position inside the whole strip of pages, independent of scrolling. */
    var gx = 0f
    var gy = 0f
    var span = 1
    var col = 0
    var page = 0
    var docked = false

    protected val frame = RectF()
    /** Grows a little on its own, to call for something. */
    var swell = 0f
        set(v) { field = v; invalidate() }
    private var swelling: ValueAnimator? = null
    /** One movement at a time, or the first to start could be the last to end. */
    fun swellTo(v: Float) { swelling?.cancel(); swelling = animate(swell, v, 180, { swell = it }) }
    fun swellBy(ms: Long, end: () -> Unit, step: (Float) -> Unit) { swelling?.cancel(); swelling = animate(0f, 1f, ms, step, end).apply { interpolator = LinearInterpolator() } }

    /** Strength of the frame around the content. */
    var shell = 1f
        set(v) { field = v; invalidate() }
    protected val plate = Plate(c)
    var lifted = false
        set(v) { field = v; invalidate() }

    init { isHapticFeedbackEnabled = true }

    /** Steps back as its page leaves: [away] is 0 in place and 1 a whole page further. */
    fun pose(away: Float) {
        pivotX = width / 2f
        pivotY = frameHeight() / 2f
        scaleX = 1 - 0.16f * away
        scaleY = scaleX
        alpha = 1 - 0.55f * away
    }

    fun drawnLeft() = translationX + (width - frameWidth()) / 2
    fun drawnRight() = translationX + (width + frameWidth()) / 2

    protected abstract fun frameWidth(): Int
    protected abstract fun frameHeight(): Int
    protected open fun fillColor() = Skin.tile
    protected abstract fun drawContent(canvas: Canvas)
    protected open fun accent() = lifted
    protected open fun drawLabel(canvas: Canvas, center: Float) {}

    override fun onDraw(canvas: Canvas) {
        val w = frameWidth()
        val h = frameHeight()
        if (w <= 0 || h <= 0) return
        val x = ((width - w) / 2).toFloat()
        frame.set(x, 0f, x + w, h.toFloat())
        if (swell != 0f) canvas.scale(1 + 0.12f * swell, 1 + 0.12f * swell, frame.centerX(), frame.centerY())
        val whole = shell >= 1f
        val soft = if (whole) 0 else canvas.saveLayerAlpha(frame.left - 4, -4f, frame.right + 4, h + 4f, (shell * 255).toInt())
        plate.draw(canvas, frame, fillColor(), isPressed)
        if (!whole) { plate.outline(canvas, accent()); canvas.restoreToCount(soft) }
        val save = canvas.save()
        // Center the content on the plate, not on plate and base together
        canvas.translate(0f, plate.face.top - plate.depth / 2)
        drawContent(canvas)
        canvas.restoreToCount(save)
        if (whole) plate.outline(canvas, accent())
        drawLabel(canvas, frame.centerX())
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}

/** One app: a square frame with soft corners and its name underneath. The view is as wide as the grid cell. */
class TileView(c: Context, var size: Int) : FrameView(c) {
    var app: App? = null
        set(v) { field = v; contentDescription = v?.label; ellipsized = null; invalidate() }
    var highlighted = false
        set(v) { field = v; invalidate() }

    /** Chosen for the home screen, while picking. */
    var marked = false
        set(v) { field = v; invalidate() }

    /** Letters of the name to highlight. */
    var marks = emptyList<IntRange>()

    /** Strength of the label. */
    var names = 1f
        set(v) { field = v; invalidate() }

    /** In a new drawer: 0 while the icons are still big, 1 once they are in their places. */
    var gather = 1f
        set(v) { field = v; invalidate() }
    private val small = RectF()
    private val rest by lazy { Skin.text(Skin.dots, 10f, Paint.Align.CENTER) }

    override fun accent() = lifted || marked || swell > 0.5f || (highlighted && app?.icon?.mask == false)

    private var ellipsized: String? = null
    private val icon = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val move = Matrix()
    private val text = TextPaint(Skin.text(Skin.mono, c.sp(9.5f), Paint.Align.CENTER))

    init { isClickable = true; isLongClickable = true }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { ellipsized = null }
    override fun frameWidth() = size
    override fun frameHeight() = size
    override fun fillColor() = app?.icon?.takeIf { !it.mask && it.edge != 0 }?.edge ?: if (highlighted) Skin.fg else Skin.tile

    override fun drawContent(canvas: Canvas) {
        app?.folder?.let { drawer(canvas, it.apps); return }
        val i = app?.icon ?: return
        // Colour icons cover the whole plate, so they need its corners too
        val m = if (i.mask) 0f else plate.depth / 2
        small.set(frame.left, m, frame.right, size - m)
        paint(canvas, i, if (i.mask) frame else small, plate.radius)
    }

    private fun paint(canvas: Canvas, i: Icon, at: RectF, radius: Float) {
        if (i.mask) {
            icon.shader = null
            icon.color = if (highlighted) Skin.bg else Skin.fg
            canvas.drawBitmap(i.bitmap, null, at, icon)
        } else {
            val k = at.width() / i.bitmap.width
            move.setScale(k, k)
            move.postTranslate(at.left, at.centerY() - at.width() / 2)
            i.shader.setLocalMatrix(move)
            icon.color = Skin.fg
            icon.shader = i.shader
            canvas.drawRoundRect(at, radius, radius, icon)
        }
    }

    /** Four small icons, or three and how many more there are. */
    private fun drawer(canvas: Canvas, apps: List<App>) {
        val s = size.toFloat()
        for (n in 0 until min(4, apps.size)) {
            val (cx, cy) = slot(n, apps.size, s)
            val x = frame.left + lerp(s / 2, cx, gather); val y = lerp(s / 2, cy, gather)
            if (n == 3 && apps.size > 4) {
                rest.textSize = s * 0.24f
                rest.color = Skin.mark
                canvas.drawText("+${apps.size - 3}", x, y - (rest.ascent() + rest.descent()) / 2, rest)
                continue
            }
            // The first was there, the last has just been dropped on it
            val big = if (apps.size == 2 && n == 0) 1f else if (n == apps.size - 1) 0.62f else SMALL
            val h = s * lerp(big, SMALL, gather) / 2
            small.set(x - h, y - h, x + h, y + h)
            apps[n].icon?.let { paint(canvas, it, small, plate.radius * 0.6f) }
        }
    }

    override fun drawLabel(canvas: Canvas, center: Float) {
        val a = app ?: return
        if (docked || lifted) return
        val label = ellipsized
            ?: TextUtils.ellipsize(a.label, text, width - context.dp(8f), TextUtils.TruncateAt.END).toString().also { ellipsized = it }
        if (names <= 0f) return
        text.color = if (highlighted || Skin.wallpaper) Skin.fg else Skin.dim
        text.alpha = (255 * names).toInt()
        // Any picture can be behind the name
        if (Skin.wallpaper) text.setShadowLayer(context.dp(3f), 0f, context.dp(0.5f), Skin.bg) else text.clearShadowLayer()
        val y = size + context.dp(17f)
        canvas.drawText(label, center, y, text)
        if (marks.isEmpty()) return
        val x = center - text.measureText(label) / 2
        text.color = Skin.mark
        text.textAlign = Paint.Align.LEFT
        for (r in marks) if (r.last < label.length) canvas.drawText(label, r.first, r.last + 1, x + text.measureText(label, 0, r.first), y, text)
        text.textAlign = Paint.Align.CENTER
    }

    companion object {
        /** Size of an icon in a drawer, as a share of the frame. */
        const val SMALL = 0.42f
        /** Centre of the small icon [n] out of [count], from the corner of a frame of that [size]. */
        fun slot(n: Int, count: Int, size: Float) =
            size * (0.5f + if (n % 2 == 0) -0.205f else 0.205f) to size * (0.5f + if (count < 3) 0f else if (n / 2 == 0) -0.205f else 0.205f)

        fun labelHeight(c: Context) = c.dp(9f) + c.sp(12f)
    }
}

abstract class WidgetView(c: Context) : FrameView(c) {
    init { isClickable = true }
    override fun frameWidth() = width
    override fun frameHeight() = height
    open fun tick() = invalidate()
}

/** Hours over minutes; the sixty squares of the outline count the seconds. */
class ClockWidget(c: Context) : WidgetView(c) {
    private val digits = Skin.text(Skin.dots, 10f, Paint.Align.CENTER)
    private val dot = Paint()

    init { contentDescription = c.getString(R.string.cd_clock) }

    override fun drawContent(canvas: Canvas) {
        val now = Calendar.getInstance()
        val h = if (DateFormat.is24HourFormat(context)) now[Calendar.HOUR_OF_DAY] else now[Calendar.HOUR].let { if (it == 0) 12 else it }
        digits.textSize = height * 0.40f
        digits.color = Skin.fg
        val m = digits.fontMetrics
        val shift = -(m.ascent + m.descent) / 2
        canvas.drawText("%02d".format(Locale.ROOT, h), frame.centerX(), height * 0.345f + shift, digits)
        canvas.drawText("%02d".format(Locale.ROOT, now[Calendar.MINUTE]), frame.centerX(), height * 0.655f + shift, digits)

        val s = now[Calendar.SECOND]
        val q = context.dp(3f)
        val pad = context.dp(10f)
        val w = frame.width() - 2 * pad - q
        val t = height - 2 * pad - q
        for (i in 0 until 60) {
            val k = i % 15 / 15f
            val (x, y) = when (i / 15) {
                0 -> k * w to 0f
                1 -> w to k * t
                2 -> w - k * w to t
                else -> 0f to t - k * t
            }
            dot.color = if (i == s) Skin.accent else if (i < s) Skin.fg else Skin.line
            canvas.drawRect(frame.left + pad + x, pad + y, frame.left + pad + x + q, pad + y + q, dot)
        }
    }
}

class DateWidget(c: Context) : WidgetView(c) {
    private val big = Skin.text(Skin.dots, 10f)
    private val small = Skin.text(Skin.monoBold, c.sp(11f), Paint.Align.RIGHT)

    init { contentDescription = c.getString(R.string.cd_date) }

    override fun drawContent(canvas: Canvas) {
        val now = Date()
        fun f(p: String) = SimpleDateFormat(p, Locale.getDefault()).format(now).uppercase().trimEnd('.')
        big.textSize = height * 0.72f
        big.color = Skin.fg
        val pad = context.dp(12f)
        val m = big.fontMetrics
        canvas.drawText(f("dd"), frame.left + pad, height / 2f - (m.ascent + m.descent) / 2, big)
        small.color = Skin.accent
        canvas.drawText(f("EEE"), frame.right - pad, height / 2f - context.dp(4f), small)
        small.color = Skin.dim
        canvas.drawText(f("MMM"), frame.right - pad, height / 2f + context.dp(13f), small)
    }
}

class BatteryWidget(c: Context) : WidgetView(c) {
    private val big = Skin.text(Skin.dots, c.sp(24f), Paint.Align.RIGHT)
    private val small = Skin.text(Skin.monoBold, c.sp(9f))
    private val cell = Paint()

    override fun drawContent(canvas: Canvas) {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = (i?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / (i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val charging = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        contentDescription = context.getString(R.string.cd_battery, level)

        val pad = context.dp(12f)
        small.color = Skin.dim
        canvas.drawText(context.getString(if (charging) R.string.charging else R.string.battery), frame.left + pad, height * 0.40f, small)
        big.color = Skin.fg
        canvas.drawText("$level", frame.right - pad + context.dp(1f), height * 0.45f, big)

        val gap = context.dp(3f)
        val w = (frame.width() - 2 * pad - 9 * gap) / 10
        val lit = (level + 9) / 10
        for (n in 0 until 10) {
            cell.color = if (n >= lit) Skin.line else if (level <= 20 && !charging) Skin.RED else if (charging && n == lit - 1) Skin.accent else Skin.fg
            val x = frame.left + pad + n * (w + gap)
            canvas.drawRect(x, height - pad - w, x + w, height - pad, cell)
        }
    }
}
