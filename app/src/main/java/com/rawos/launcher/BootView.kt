package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Handheld console boot: blank screen, the logo pops out of the centre, grows a little,
 * a red square lights up, the app starts. About a quarter of a second in total.
 */
class BootView(c: Context) : View(c) {
    private var app: App? = null
    private var name = ""
    private var t = 0f
    private var run: ValueAnimator? = null
    private val sprite = Paint().apply { isFilterBitmap = false } // on by default since Android 10
    private val text = TextPaint(Skin.text(Skin.dots, c.sp(22f), Paint.Align.CENTER))
    private val dot = Paint()
    private val dst = RectF()

    val isRunning get() = run?.isRunning == true

    init { visibility = GONE; isClickable = true }

    fun play(app: App, onLand: () -> Unit, onDone: () -> Unit) {
        run?.cancel()
        this.app = app
        sprite.colorFilter = if (app.icon?.mask == true) PorterDuffColorFilter(Skin.fg, PorterDuff.Mode.SRC_IN) else null
        name = TextUtils.ellipsize(app.label.uppercase(), text, resources.displayMetrics.widthPixels * 0.8f, TextUtils.TruncateAt.END).toString()
        dot.color = Skin.accent
        t = 0f
        visibility = VISIBLE
        bringToFront()
        var landed = false
        run = animate(0f, 1f, TOTAL, {
            t = it
            if (!landed && t >= LAND) {
                landed = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onLand()
            }
            invalidate()
        }, onDone).apply { interpolator = LinearInterpolator() }
    }

    fun hide() {
        run?.cancel()
        run = null
        visibility = GONE
        app = null
    }

    override fun onDraw(canvas: Canvas) {
        val a = app ?: return
        canvas.drawColor(Skin.bg)
        val side = Icon.SPRITE * context.dp(3.6f)
        val below = context.dp(38f)
        val x = (width - side) / 2f
        val y = (height - side - below) / 2f

        val k = (t / LAND).coerceAtMost(1f)
        val grow = lerp(0.5f, 1f, 1 - (1 - k) * (1 - k) * (1 - k))
        val save = canvas.save()
        canvas.scale(grow, grow, width / 2f, height / 2f)
        a.icon?.let {
            dst.set(x, y, x + side, y + side)
            canvas.drawBitmap(it.sprite, null, dst, sprite)
        }
        text.color = Skin.fg
        val base = y + side + below
        canvas.drawText(name, width / 2f, base, text)
        if (t >= LAND) {
            val q = context.dp(5f)
            val end = width / 2f + text.measureText(name) / 2
            canvas.drawRect(end + q, base - q, end + 2 * q, base, dot)
        }
        canvas.restoreToCount(save)
    }

    private companion object {
        const val TOTAL = 250L
        const val LAND = 0.72f
    }
}
