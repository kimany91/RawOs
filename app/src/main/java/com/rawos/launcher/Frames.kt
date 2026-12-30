package com.rawos.launcher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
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
import java.util.Locale

/**
 * A square frame that can be pulled wider on either side while its content stays centred
 * and undistorted. This is what gives the page turn its elastic look.
 */
abstract class FrameView(c: Context) : View(c) {
    /** Position inside the whole strip of pages, independent of scrolling. */
    var gx = 0f
    var gy = 0f
    var span = 1
    var col = 0
    var docked = false

    protected val frame = RectF()
    private val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = c.dp(1f) }
    private val fill = Paint()
    private var left = 0f
    private var right = 0f
    var lifted = false
        set(v) { field = v; invalidate() }

    init { isHapticFeedbackEnabled = true }

    fun stretch(l: Float, r: Float) {
        if (l == left && r == right) return
        left = l; right = r
        invalidate()
    }

    protected abstract fun frameWidth(): Float
    protected abstract fun frameHeight(): Float
    protected open fun fillColor() = Skin.tile
    protected abstract fun drawContent(canvas: Canvas)

    override fun onDraw(canvas: Canvas) {
        val x = (width - frameWidth()) / 2f
        frame.set(x - left, 0f, x + frameWidth() + right, frameHeight())
        fill.color = fillColor()
        canvas.drawRect(frame, fill)
        drawContent(canvas)
        stroke.color = if (isPressed || lifted) Skin.RED else Skin.line
        val h = stroke.strokeWidth / 2
        canvas.drawRect(frame.left + h, frame.top + h, frame.right - h, frame.bottom - h, stroke)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}

/** One app: a perfectly square frame with its name underneath. */
class TileView(c: Context, var size: Int) : FrameView(c) {
    var app: App? = null
        set(v) { field = v; contentDescription = v?.label; ellipsized = null; invalidate() }
    var highlighted = false
        set(v) { field = v; invalidate() }

    private var ellipsized: String? = null
    private val icon = Paint(Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Skin.text(Skin.mono, c.sp(9.5f), Paint.Align.CENTER))
    private val dst = RectF()

    init { isClickable = true; isLongClickable = true }

    override fun frameWidth() = size.toFloat()
    override fun frameHeight() = size.toFloat()
    override fun fillColor() = app?.icon?.takeIf { !it.mask && it.edge != 0 }?.edge ?: if (highlighted) Skin.fg else Skin.tile

    override fun drawContent(canvas: Canvas) {
        val a = app ?: return
        val i = a.icon
        if (i != null) {
            val x = frame.centerX() - size / 2f
            dst.set(x, 0f, x + size, size.toFloat())
            icon.color = if (highlighted) Skin.bg else Skin.fg
            canvas.drawBitmap(i.bitmap, null, dst, icon)
        }
        if (docked || lifted) return
        val label = ellipsized ?: TextUtils.ellipsize(a.label, text, width.toFloat(), TextUtils.TruncateAt.END).toString().also { ellipsized = it }
        text.color = if (highlighted) Skin.fg else Skin.dim
        canvas.drawText(label, frame.centerX(), size + context.dp(15f), text)
    }

    companion object {
        fun labelHeight(c: Context) = c.dp(8f) + c.sp(12f)
    }
}

abstract class WidgetView(c: Context) : FrameView(c) {
    init { isClickable = true }
    override fun frameWidth() = width.toFloat()
    override fun frameHeight() = height.toFloat()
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
        digits.textSize = height * 0.44f
        digits.color = Skin.fg
        val m = digits.fontMetrics
        val shift = -(m.ascent + m.descent) / 2
        canvas.drawText("%02d".format(Locale.ROOT, h), frame.centerX(), height * 0.33f + shift, digits)
        canvas.drawText("%02d".format(Locale.ROOT, now[Calendar.MINUTE]), frame.centerX(), height * 0.67f + shift, digits)

        val s = now[Calendar.SECOND]
        val q = context.dp(3f)
        val pad = context.dp(8f)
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
            dot.color = if (i == s) Skin.RED else if (i < s) Skin.fg else Skin.line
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
        small.color = Skin.RED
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
            cell.color = if (n >= lit) Skin.line else if (level <= 20 || (charging && n == lit - 1)) Skin.RED else Skin.fg
            val x = frame.left + pad + n * (w + gap)
            canvas.drawRect(x, height - pad - w, x + w, height - pad, cell)
        }
    }
}
