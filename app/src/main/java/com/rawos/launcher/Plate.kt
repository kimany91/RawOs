package com.rawos.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader

/**
 * The look of every frame: a flat plate resting on a base that shows as a thin edge
 * underneath, outlined by one hairline that catches the light at the top. Pressing the
 * plate pushes it down onto its base. Flat colours only, no bevels.
 */
class Plate(private val c: Context) {
    val radius = c.dp(5f)
    /** Height of the visible edge of the base. */
    val depth = c.dp(2.5f)

    /** The plate itself, set by [draw]; content goes inside it. */
    val face = RectF()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = c.dp(1f) }
    private var litHeight = -1f
    private var litDark = false

    /** Base and plate. Draw the content next, then [outline]. */
    fun draw(canvas: Canvas, r: RectF, color: Int, pressed: Boolean) {
        val y = if (pressed) depth else 0f
        face.set(r.left, r.top + y, r.right, r.bottom - depth + y)
        if (!pressed) {
            paint.color = if (Skin.dark) 0xFF343437.toInt() else 0xFFBDBDB9.toInt()
            // Only the lower part: nothing may shine through the plate's smooth corners
            canvas.drawRoundRect(r.left, r.top + r.height() / 2, r.right, r.bottom, radius, radius, paint)
        }
        paint.color = color
        canvas.drawRoundRect(face, radius, radius, paint)
    }

    fun outline(canvas: Canvas, accent: Boolean) {
        if (accent) {
            line.shader = null
            line.color = Skin.accent
        } else {
            if (litHeight != face.height() || litDark != Skin.dark || line.shader == null) {
                litHeight = face.height()
                litDark = Skin.dark
                val (from, to) = if (Skin.dark) 0x70FFFFFF to 0x1FFFFFFF else 0x24000000 to 0x12000000
                line.color = 0xFF000000.toInt()
                line.shader = LinearGradient(0f, 0f, 0f, litHeight, from, to, Shader.TileMode.CLAMP)
            }
        }
        val m = line.strokeWidth / 2
        val save = canvas.save()
        canvas.translate(0f, face.top)
        canvas.drawRoundRect(face.left + m, m, face.right - m, face.height() - m, radius - m, radius - m, line)
        canvas.restoreToCount(save)
    }
}
