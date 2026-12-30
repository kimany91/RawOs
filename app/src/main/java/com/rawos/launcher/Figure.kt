package com.rawos.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Someone made of squares, wearing a [Look]. Drawn as shapes on a very small picture, then each of its
 * pixels as a square: it stays pixel art however it moves.
 */
class Figure {
    private val a = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    private val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    private val pa = IntArray(W * H)
    private val pb = IntArray(W * H)
    private val fill = Paint()
    private val pen = Paint().apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val dots = HashMap<Int, FloatArray>()
    private val count = HashMap<Int, Int>()
    private val square = Paint().apply { strokeCap = Paint.Cap.SQUARE }

    private fun tone(c: Int, k: Float): Int {
        fun f(v: Int) = (if (k < 1) v * k else v + (255 - v) * (k - 1)).toInt().coerceIn(0, 255)
        return Color.rgb(f(Color.red(c)), f(Color.green(c)), f(Color.blue(c)))
    }

    private val skin get() = if (Skin.dark) 0xFFB8B8BA.toInt() else 0xFF8C8C8C.toInt()
    private val pants get() = if (Skin.dark) 0xFF5C5C62.toInt() else 0xFF3E3E42.toInt()
    private val white get() = if (Skin.dark) 0xFFF4F4F2.toInt() else 0xFFFFFFFF.toInt()
    private val wool get() = if (Skin.dark) 0xFF9A9AA0.toInt() else 0xFF77777C.toInt()

    private fun Canvas.area(color: Int, make: Path.() -> Unit) {
        path.rewind(); path.make()
        fill.color = color; drawPath(path, fill)
    }
    private fun Canvas.line(color: Int, wide: Float, vararg p: Float) {
        pen.color = color; pen.strokeWidth = wide
        path.rewind(); path.moveTo(p[0], p[1])
        if (p.size == 6) path.quadTo(p[2], p[3], p[4], p[5]) else path.lineTo(p[2], p[3])
        drawPath(path, pen)
    }

    /** A piece that covers the chest, from the neck to [low]; [wide] is how much it stands out. */
    private fun Path.chest(low: Float, wide: Float, flare: Float = 0f) {
        moveTo(X - 4f, 25f); lineTo(X + 4f, 25f)
        lineTo(X + 8.5f + wide, 27.5f); lineTo(X + 7.5f + wide, 40f); lineTo(X + 7.5f + wide + flare, low)
        lineTo(X - 7.5f - wide - flare, low); lineTo(X - 7.5f - wide, 40f); lineTo(X - 8.5f - wide, 27.5f); close()
    }

    private fun person(c: Canvas, look: Look, t: Float, wind: Float) {
        c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
        val held = Wear.UMBRELLA in look
        val outer = look.outer; val mid = look.mid
        val breath = sin(t * 1.9f) * 0.5f
        val sway = sin(t * (1.4f + wind * 0.12f)) * min(2.2f, 0.3f + wind * 0.16f)
        val accent = Skin.accent
        // Feet and legs
        val boots = Wear.BOOTS in look
        val shorts = Wear.SHORTS in look
        for (s in intArrayOf(-1, 1)) {
            c.line(if (shorts) skin else pants, if (shorts) 4.4f else 6.4f, X + s * 3.9f, 56f, X + s * 4.6f, 90f)
            if (shorts) c.line(pants, 7.4f, X + s * 4f, 56f, X + s * 4.6f, 65f)
            else if (s == 1) c.line(tone(pants, 0.8f), 1f, X + 6.8f, 58f, X + 7.6f, 90f)
            val shoe = if (boots) tone(wool, 0.62f) else white
            if (boots) c.line(shoe, 7f, X + s * 4.6f, 84f, X + s * 4.7f, 92f)
            c.area(shoe) { addRoundRect(RectF(X + s * 4.8f - 4.2f + s * 1f, 91f, X + s * 4.8f + 4.2f + s * 1f, 96f), 2f, 2f, Path.Direction.CW) }
            fill.color = if (boots) tone(shoe, 0.6f) else accent
            c.drawRect(X + s * 4.8f - 4.2f + s, 95f, X + s * 4.8f + 4.2f + s, 96.2f, fill)
        }
        if (!shorts) { fill.color = tone(pants, 0.66f); c.drawRect(X - 0.6f, 62f, X + 0.6f, 90f, fill) }

        // What the top is made of
        val top = outer ?: mid ?: Wear.TEE
        val color = when (top) { Wear.TEE -> white; Wear.PULL -> wool; Wear.KNIT -> tone(wool, 1.25f); else -> accent }
        val sleeve = when (top) { Wear.TEE -> 5f; Wear.PULL -> 5.6f; Wear.KNIT -> 6.8f; Wear.PUFFER -> 8.6f; Wear.COAT -> 6.8f; else -> 6.2f }
        val wide = when (top) { Wear.TEE -> 0f; Wear.PULL -> 0.8f; Wear.KNIT -> 1.8f; Wear.PUFFER -> 4f; Wear.COAT -> 1.8f; else -> 1.4f }
        val low = when (top) { Wear.COAT -> 74f; Wear.RAINCOAT -> 66f; Wear.PUFFER -> 59f; Wear.KNIT -> 59f; else -> 57f }
        val glove = if (Wear.GLOVES in look) tone(wool, 0.6f) else skin
        // Arms: one hangs, the other may hold the umbrella
        fun arm(s: Int) {
            val sx = X + s * (8.6f + wide * 0.8f); val sy = 30.5f + breath * 0.4f
            val up = held && s == 1
            val ex = if (up) X + 13.5f + wide else X + s * (12f + wide * 1.1f); val ey = if (up) 45f else 44f
            val hx = if (up) X + 12.5f else X + s * (11.6f + wide * 0.9f) + sway * 0.15f; val hy = if (up) 33f else 56f
            val shade = if (s == 1) 0.84f else 1f
            c.line(skin, 3.6f, ex, ey, hx, hy)
            c.line(tone(color, shade), sleeve, sx, sy, ex, ey)
            if (top != Wear.TEE) c.line(tone(color, shade), sleeve * 0.94f, ex, ey, lerp(ex, hx, 0.86f), lerp(ey, hy, 0.86f))
            fill.color = glove; c.drawCircle(hx, hy + if (up) 0f else 1.2f, if (Wear.GLOVES in look) 3.1f else 2.5f, fill)
            if (top == Wear.PUFFER) for (k in 1..3) { val f = k / 4f; val x = lerp(sx, ex, f); val y = lerp(sy, ey, f); c.line(tone(color, 0.62f), 1f, x - 4f, y - s * 0.6f, x + 4f, y + s * 0.6f) }
        }
        arm(-1)
        if (!held) arm(1)
        // Neck and head
        c.line(tone(skin, 0.82f), 5f, X, 22f, X, 27f)
        // Chest, and its shade
        c.area(color) { chest(low, wide + breath * 0.25f, if (top == Wear.COAT) 1.6f else if (top == Wear.RAINCOAT) 1.4f else 0f) }
        c.save(); c.clipPath(Path().apply { chest(low, wide, if (top == Wear.COAT) 1.6f else 0.6f) })
        fill.color = tone(color, 0.84f); c.drawRect(X + 4.6f + wide * 0.6f, 24f, X + 16f, low, fill)
        val dark = tone(color, 0.58f)
        when (top) {
            Wear.TEE -> { fill.color = tone(color, 0.8f); c.drawRect(X - 9f, 55.5f, X + 9f, 57f, fill) }
            Wear.PULL -> { fill.color = dark; c.drawRect(X - 11f, 54f, X + 11f, 54.9f, fill) }
            Wear.KNIT -> { fill.color = tone(color, 0.7f); var y = 30f; while (y < 55) { var x = X - 10.5f + (y % 8) / 4 * 2; while (x < X + 11) { c.drawRect(x, y, x + 1, y + 2, fill); x += 4 }; y += 4 }; c.drawRect(X - 11f, 55.4f, X + 11f, 56.3f, fill) }
            Wear.PUFFER -> { fill.color = dark; for (k in 0..4) c.drawRect(X - 14f, 32f + k * 5.6f, X + 14f, 32.9f + k * 5.6f, fill); c.drawRect(X - 0.5f, 25f, X + 0.6f, low, fill) }
            Wear.COAT -> { fill.color = dark; c.drawRect(X - 0.5f, 34f, X + 0.6f, low, fill); for (y in listOf(38f, 45f, 52f)) c.drawRect(X - 3.4f, y, X - 1.9f, y + 1.6f, fill); c.drawRect(X - 7.6f, 56f, X - 3.4f, 57f, fill); c.drawRect(X + 3.6f, 56f, X + 7.8f, 57f, fill) }
            Wear.RAINCOAT -> { fill.color = dark; c.drawRect(X - 0.5f, 26f, X + 0.6f, low, fill); c.drawRect(X - 8f, 50f, X - 3.4f, 51f, fill); c.drawRect(X + 3.4f, 50f, X + 8f, 51f, fill) }
            else -> { fill.color = dark; c.drawRect(X - 0.5f, 28f, X + 0.6f, low, fill); c.drawRect(X - 12f, 54.4f, X + 12f, 55.4f, fill); c.drawRect(X - 7f, 46f, X - 3.4f, 47f, fill); c.drawRect(X + 3.4f, 46f, X + 7f, 47f, fill) }
        }
        c.restore()
        // What shows of the layer below, at the neck
        val inner = if (outer == null) null else if (mid == Wear.KNIT) tone(wool, 1.25f) else if (mid == Wear.PULL) wool else white
        if (inner != null) {
            c.area(inner) { moveTo(X - 3.6f, 25f); lineTo(X + 3.6f, 25f); lineTo(X, if (top == Wear.COAT) 35f else 31f); close() }
            c.line(dark, 1f, X - 4f, 25f, X, if (top == Wear.COAT) 35.5f else 31.5f); c.line(dark, 1f, X + 4f, 25f, X, if (top == Wear.COAT) 35.5f else 31.5f)
        } else if (top == Wear.TEE) c.area(tone(skin, 0.9f)) { addCircle(X, 25f, 3.3f, Path.Direction.CW) }
        else { fill.color = tone(color, 0.7f); c.drawRect(X - 3.6f, 24f, X + 3.6f, if (top == Wear.KNIT) 27f else 25.6f, fill) }
        if (top == Wear.PUFFER) c.area(tone(color, 0.9f)) { addRoundRect(RectF(X - 5.4f, 22.4f, X + 5.4f, 26.6f), 2f, 2f, Path.Direction.CW) }

        val hood = outer == Wear.RAINCOAT && !held
        val hy = 15f + breath * 0.35f
        if (hood) { fill.color = tone(color, 0.84f); c.drawCircle(X, hy, 9f, fill) }
        fill.color = skin; c.drawCircle(X, hy, 6.8f, fill)
        c.save(); c.clipPath(Path().apply { addCircle(X, hy, 6.8f, Path.Direction.CW) }); fill.color = tone(skin, 0.84f); c.drawRect(X + 3f, 5f, X + 9f, 24f, fill); c.restore()
        // Hair, unless something covers it
        if (Wear.HAT !in look && !hood) c.area(tone(pants, if (Skin.dark) 0.62f else 0.7f)) { moveTo(X - 7.2f, hy - 0.5f); quadTo(X - 7.6f, hy - 8.4f, X, hy - 8.2f); quadTo(X + 7.8f, hy - 8.4f, X + 7.2f, hy - 0.5f); lineTo(X + 5.6f, hy - 3.4f); lineTo(X - 3f, hy - 3.6f); close() }
        if (Wear.HAT in look) {
            c.area(white) { moveTo(X - 7.4f, hy - 2f); quadTo(X - 7f, hy - 10.4f, X, hy - 10.2f); quadTo(X + 7f, hy - 10.4f, X + 7.4f, hy - 2f); close() }
            fill.color = tone(white, 0.72f); c.drawRect(X - 7.6f, hy - 4f, X + 7.6f, hy - 1.2f, fill)
            fill.color = accent; c.drawCircle(X, hy - 11f, 2.2f, fill)
        }
        if (Wear.CAP in look) { c.area(accent) { moveTo(X - 7.2f, hy - 2.4f); quadTo(X - 6.8f, hy - 9.4f, X, hy - 9.2f); quadTo(X + 6.8f, hy - 9.4f, X + 7.2f, hy - 2.4f); close() }; fill.color = tone(accent, 0.7f); c.drawRect(X - 8.4f, hy - 3f, X + 6f, hy - 1.4f, fill) }
        // A face, hardly
        val ink = 0xFF101012.toInt()
        if (Wear.SHADES in look) { fill.color = ink; c.drawRect(X - 5.6f, hy - 0.8f, X - 0.8f, hy + 2.2f, fill); c.drawRect(X + 0.8f, hy - 0.8f, X + 5.6f, hy + 2.2f, fill); c.drawRect(X - 1f, hy - 0.6f, X + 1f, hy + 0.4f, fill) }
        else if (t % 4.3f > 0.14f) { fill.color = ink; c.drawRect(X - 3.4f, hy, X - 2f, hy + 2f, fill); c.drawRect(X + 2f, hy, X + 3.4f, hy + 2f, fill) }
        if (Wear.SCARF in look) {
            val s = tone(white, 0.94f)
            c.area(s) { addRoundRect(RectF(X - 6.4f, 21f, X + 6.4f, 26.4f), 2.4f, 2.4f, Path.Direction.CW) }
            c.line(tone(white, 0.8f), 4f, X - 3.6f, 25f, X - 4f + sway * 0.6f, 32f, X - 4.4f + sway * 1.8f, 40f)
            fill.color = tone(white, 0.6f); c.drawRect(X - 6f, 24f, X + 6f, 24.9f, fill)
        }
        if (held) {
            c.line(tone(wool, 0.9f), 1.2f, X + 12.5f, 36f, X + 12.5f + sway * 0.4f, -14f)
            val ux = X + 8.5f + sway * 0.8f; val uy = -1f
            c.area(white) { moveTo(ux - DOME, uy); cubicTo(ux - DOME * 0.8f, uy - 17f, ux + DOME * 0.8f, uy - 17f, ux + DOME, uy); quadTo(ux + DOME * 0.75f, uy - 3.4f, ux + DOME / 2, uy); quadTo(ux + DOME / 4, uy - 3.4f, ux, uy); quadTo(ux - DOME / 4, uy - 3.4f, ux - DOME / 2, uy); quadTo(ux - DOME * 0.75f, uy - 3.4f, ux - DOME, uy); close() }
            c.area(tone(white, 0.74f)) { moveTo(ux, uy - 12.8f); cubicTo(ux + DOME * 0.5f, uy - 12.6f, ux + DOME * 0.8f, uy - 9f, ux + DOME, uy); quadTo(ux + DOME * 0.75f, uy - 3.4f, ux + DOME / 2, uy); quadTo(ux + DOME * 0.44f, uy - 9f, ux, uy - 12.8f); close() }
            fill.color = accent; c.drawRect(ux - 0.8f, uy - 15f, ux + 1f, uy - 12.6f, fill)
            arm(1)
        }
    }

    private val from = Canvas(a)
    private val to = Canvas(b)
    private var last = -1f

    /**
     * Feet at ([x], [floor]), squares of [cell]. [was] changes into [look] as [k] goes from 0 to 1: a line
     * of light runs down and leaves the new clothes behind it.
     */
    fun draw(canvas: Canvas, look: Look, x: Float, floor: Float, cell: Float, t: Float, wind: Float, was: Look? = null, k: Float = 1f, alpha: Float = 1f) {
        // Few images a second: it is a game console after all
        val beat = (t * 12).toInt() / 12f
        if (beat != last || k < 1f) {
            last = beat
            to.save(); to.translate(0f, UP); person(to, look, beat, wind); to.restore()
            b.getPixels(pb, 0, W, 0, 0, W, H)
            if (was != null && k < 1f) { from.save(); from.translate(0f, UP); person(from, was, beat, wind); from.restore(); a.getPixels(pa, 0, W, 0, 0, W, H) }
        }
        val scan = if (was != null && k < 1f) (k * (H + 6)).toInt() - 3 else H + 9
        for (e in count.keys) count[e] = 0
        for (j in 0 until H) for (i in 0 until W) {
            var c = if (j <= scan) pb[j * W + i] else pa[j * W + i]
            if (j == scan || j == scan - 1) c = if (pb[j * W + i] ushr 24 > 127 || pa[j * W + i] ushr 24 > 127) Skin.accent else 0
            if (c ushr 24 < 128) continue
            var p = dots.getOrPut(c) { FloatArray(256) }
            val n = count[c] ?: 0
            if (n + 2 > p.size) { p = p.copyOf(p.size * 2); dots[c] = p }
            p[n] = x + (i - X + 0.5f) * cell; p[n + 1] = floor - (H - j - 0.5f) * cell
            count[c] = n + 2
        }
        square.strokeWidth = max(1f, cell * 0.84f)
        for ((c, n) in count) if (n > 0) { square.color = c; square.alpha = (255 * alpha).toInt(); canvas.drawPoints(dots[c]!!, 0, n, square) }
        if (dots.size > 80) { dots.clear(); count.clear() }
    }

    companion object {
        const val W = 72
        const val H = 124
        /** Middle of the body. */
        const val X = 33f
        /** Room above the head for the umbrella. */
        private const val UP = 27f
        private const val DOME = 25f
        /** Where rain bounces, from the feet, in cells: middle, half its width and height above the ground. */
        const val COVER_X = 8.5f
        const val COVER_W = 25f
        const val COVER_Y = 110f
        const val TALL = 90f
    }
}
