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
 * The cartridge boot: blank screen, the logo slides down in hard steps, stops, blinks, plays.
 * One moving thing, no easing, no fades.
 */
class BootView(c: Context) : View(c) {
    private var app: App? = null
    private var name = ""
    private var t = 0f
    private var run: ValueAnimator? = null
    private val sprite = Paint().apply { isFilterBitmap = false } // on by default since Android 10
    private val text = TextPaint(Skin.text(Skin.dots, c.sp(26f), Paint.Align.CENTER))
    private val dot = Paint().apply { color = Skin.RED }
    private val dst = RectF()

    val isRunning get() = run?.isRunning == true

    init { visibility = GONE; isClickable = true }

    fun play(app: App, onLand: () -> Unit, onDone: () -> Unit) {
        run?.cancel()
        this.app = app
        sprite.colorFilter = if (app.icon?.mask == true) PorterDuffColorFilter(Skin.fg, PorterDuff.Mode.SRC_IN) else null
        name = TextUtils.ellipsize(app.label.uppercase(), text, resources.displayMetrics.widthPixels * 0.8f, TextUtils.TruncateAt.END).toString()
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
        val px = context.dp(5f)
        val side = Icon.SPRITE * px
        val block = side + context.dp(52f)
        val rest = (height - block) / 2
        // Move by whole double pixels, like a tile scroll register
        val step = px * 2
        val left = (rest + block) * (1 - (t / LAND).coerceAtMost(1f))
        val y = rest - Math.round(left / step) * step
        val x = (width - side) / 2f

        a.icon?.let {
            dst.set(x, y, x + side, y + side)
            canvas.drawBitmap(it.sprite, null, dst, sprite)
        }
        text.color = Skin.fg
        canvas.drawText(name, width / 2f, y + side + context.dp(44f), text)

        // The little mark that lights up once the logo has landed
        if (t >= LAND) {
            val w = text.measureText(name)
            val q = context.dp(5f)
            canvas.drawRect(width / 2f + w / 2 + q, y + side + context.dp(44f) - q, width / 2f + w / 2 + 2 * q, y + side + context.dp(44f), dot)
        }
    }

    private companion object {
        const val TOTAL = 640L
        const val LAND = 0.68f
    }
}
