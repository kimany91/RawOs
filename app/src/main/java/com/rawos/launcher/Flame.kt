package com.rawos.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Smooth noise from 0 to 1, the same for the same place every time. */
object Noise {
    private val table = FloatArray(256).also { t -> var s = 7; for (i in t.indices) { s = s * 1103515245 + 12345; t[i] = (s ushr 16 and 0x7FFF) / 32767f } }
    private fun at(x: Int, y: Int) = table[(x * 57 + y * 131 + (x * y and 15)) and 255]

    fun of(x: Float, y: Float): Float {
        val x0 = floor(x); val y0 = floor(y)
        val i = x0.toInt(); val j = y0.toInt()
        var u = x - x0; var v = y - y0
        u = u * u * (3 - 2 * u); v = v * v * (3 - 2 * v)
        return lerp(lerp(at(i, j), at(i + 1, j), u), lerp(at(i, j + 1), at(i + 1, j + 1), u), v)
    }
}

/** The four colours of fire, from the edge to the heart, made from the accent. */
object Heat {
    private val colors = IntArray(4)
    private var of = 0
    private var dark = false

    operator fun get(level: Int): Int {
        if (of != Skin.accent || dark != Skin.dark || colors[1] == 0) {
            of = Skin.accent; dark = Skin.dark
            colors[0] = mix(of, Skin.bg, 0.52f)
            colors[1] = of
            colors[2] = mix(of, Color.WHITE, 0.32f)
            colors[3] = mix(of, Color.WHITE, 0.88f)
        }
        return colors[level]
    }

    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun c(x: Int, y: Int) = (x + (y - x) * k).toInt()
        return Color.rgb(c(Color.red(a), Color.red(b)), c(Color.green(a), Color.green(b)), c(Color.blue(a), Color.blue(b)))
    }
}

/**
 * Fire made of squares: each one is as big as it is hot at its place. Nothing is remembered
 * from one frame to the next, so a flame of any strength can be drawn at any moment.
 */
class Flame(private val columns: Int, private val rows: Int) {
    private val batches = Array(LEVELS * SIZES) { FloatArray(columns * rows * 2) }
    private val filled = IntArray(batches.size)
    private val paint = Paint().apply { strokeCap = Paint.Cap.SQUARE }

    /**
     * [power] is 0 when out, 1 at its best, more while it flares up. [tall] and [wide] are its size
     * at 1, in cells of [cell]. [lean] pushes its tip sideways, in cells.
     */
    fun draw(canvas: Canvas, x: Float, base: Float, cell: Float, t: Float, power: Float, tall: Float, wide: Float, lean: Float = 0f, alpha: Float = 1f) {
        if (power <= 0.01f || alpha <= 0f) return
        filled.fill(0)
        val h = tall * (0.2f + 0.8f * power) * min(1f, power * 6)
        val half = wide / 2 * (0.4f + 0.6f * min(power, 1.35f))
        val mid = (columns - 1) / 2f
        // Rougher when the flame is small would only make it flicker away: keep it whole
        val rough = min(1f, half / 5f)
        for (j in 0 until min(rows, (h * 1.25f).toInt() + 1)) {
            val v = (j + 0.5f) / h
            val shape = if (v < 0.22f) 0.6f + 0.4f * sin(PI.toFloat() / 2 * v / 0.22f) else 1 - ((v - 0.22f) / 0.86f).coerceAtMost(1f).pow(1.2f)
            val sway = (Noise.of(v * 1.6f - t * 1.5f, 7.3f) - 0.5f) * half * 1.5f * v + lean * v * v
            for (i in 0 until columns) {
                val u = i - mid - sway
                val n = Noise.of(i * 0.3f, j * 0.2f + 100 - t * 4.2f) * 0.62f + Noise.of(i * 0.62f + 40, j * 0.4f + 300 - t * 7f) * 0.38f
                val heat = (shape - abs(u) / half) * 1.2f + (n - 0.5f) * (0.5f + 1.25f * v) * rough - max(0f, v - 0.7f) * 0.7f
                if (heat <= 0.03f) continue
                val size = min(SIZES - 1, (min(1f, heat * 2.4f) * SIZES).toInt())
                val hot = heat * (1.25f - 0.62f * v) * (0.72f + 0.28f * min(1.3f, power))
                val level = if (hot > 0.86f) 3 else if (hot > 0.56f) 2 else if (hot > 0.2f) 1 else 0
                val b = level * SIZES + size
                val at = filled[b]
                batches[b][at] = x + (i - mid) * cell; batches[b][at + 1] = base - (j + 0.5f) * cell
                filled[b] = at + 2
            }
        }
        for (b in batches.indices) {
            if (filled[b] == 0) continue
            paint.color = Heat[b / SIZES]
            paint.alpha = (255 * alpha).toInt()
            paint.strokeWidth = cell * (0.28f + 0.6f * (b % SIZES) / (SIZES - 1))
            canvas.drawPoints(batches[b], 0, filled[b], paint)
        }
    }

    private companion object { const val LEVELS = 4; const val SIZES = 6 }
}

/** A number or a word made of dots, each lighting up or going out on its own. */
class Board(private val columns: Int) {
    private val lit = FloatArray(LINES * columns)
    private val want = BooleanArray(lit.size)
    private val ink = Paint()
    var text = ""
        set(s) {
            if (s == field) return
            field = s
            want.fill(false)
            s.forEachIndexed { i, ch ->
                for (d in Dots.of(ch)) {
                    val x = i * Dots.ADVANCE + d % Dots.ADVANCE; val y = d / Dots.ADVANCE - (Dots.ABOVE - 7)
                    if (y in 0 until LINES && x < columns) want[y * columns + x] = true
                }
            }
        }
    /** Width in dots. */
    val wide get() = max(0, text.length * Dots.ADVANCE - 1)

    /** Moves by [dt] seconds. False once nothing changes any more. */
    fun step(dt: Float): Boolean {
        var moved = false
        for (i in lit.indices) {
            val to = if (want[i]) 1f else 0f
            if (lit[i] == to) continue
            lit[i] = if (to > lit[i]) min(1f, lit[i] + dt / 0.18f) else max(0f, lit[i] - dt / 0.18f)
            moved = true
        }
        return moved
    }

    fun settle() { for (i in lit.indices) lit[i] = if (want[i]) 1f else 0f }

    fun draw(canvas: Canvas, x: Float, y: Float, dot: Float, color: Int) {
        ink.color = color
        for (i in lit.indices) {
            if (lit[i] == 0f) continue
            val h = dot * 0.45f * smooth(lit[i])
            val cx = x + (i % columns + 0.5f) * dot; val cy = y + (i / columns + 0.5f) * dot
            canvas.drawRect(cx - h, cy - h, cx + h, cy + h, ink)
        }
    }

    companion object { const val LINES = 7 }
}
