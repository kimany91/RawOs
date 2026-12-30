package com.rawos.launcher

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The sky, in squares. Everything is worked out from the time alone: nothing to keep, and the same
 * moment always gives the same picture.
 */
class Scene {
    private val paint = Paint().apply { strokeCap = Paint.Cap.SQUARE }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buffer = FloatArray(4096)

    private fun hash(i: Int, k: Int): Float { val s = sin(i * 12.9898f + k * 78.233f) * 43758.547f; return s - floor(s) }

    /** Something that keeps drops off: middle, half width and height. */
    class Cover(val x: Float, val w: Float, val y: Float)

    /**
     * Draws [h] in the box from 0,0 to [w],[tall], the ground being at [floor]. [cell] is the size of a
     * square, [arc] where the sun or the moon is, from 0, rising, to 1, setting.
     */
    fun draw(canvas: Canvas, h: Hour, w: Float, tall: Float, floor: Float, cell: Float, t: Float, arc: Float, phase: Float, cover: Cover? = null, light: Float = 1f, moonX: Float? = null) {
        val dry = !h.sky.wet
        val veil = if (h.sky == Sky.FOG) 0.25f else (1 - max(0f, h.cloud - 35) / 75).coerceIn(0f, 1f)
        if (!h.day) stars(canvas, w, floor, cell, t, light * veil)
        if (dry && h.sky != Sky.OVERCAST) {
            val x = moonX ?: (w * (0.12f + 0.76f * arc))
            val y = floor * (0.62f - 0.44f * sin(PI.toFloat() * arc.coerceIn(0f, 1f)))
            if (h.day) sun(canvas, x, y, cell, t, light * max(0.35f, veil)) else moon(canvas, x, y, cell, phase, light * max(0.35f, veil))
        }
        if (h.cloud >= 15 && h.sky != Sky.FOG) clouds(canvas, w, floor, cell, t, h, light)
        when (h.sky) {
            Sky.FOG -> fog(canvas, w, floor, cell, t, light)
            Sky.SNOW -> snow(canvas, w, floor, cell, t, h, light, cover)
            Sky.SLEET -> { rain(canvas, w, floor, cell, t, h, light * 0.7f, cover, 0.5f); snow(canvas, w, floor, cell, t, h, light, cover) }
            Sky.DRIZZLE, Sky.RAIN, Sky.HEAVY, Sky.STORM -> rain(canvas, w, floor, cell, t, h, light, cover, 1f)
            else -> {}
        }
        if (h.sky == Sky.STORM) bolt(canvas, w, floor, cell, t, light)
        // Wind that blows shows, even when it carries nothing
        if (dry && h.gust > 11) gusts(canvas, w, floor, cell, t, h, light)
    }

    private fun points(canvas: Canvas, n: Int, color: Int, a: Float, size: Float) {
        if (n == 0 || a <= 0.01f) return
        paint.color = color; paint.alpha = (255 * a.coerceIn(0f, 1f)).toInt(); paint.strokeWidth = size
        canvas.drawPoints(buffer, 0, n, paint)
    }

    private fun stars(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, light: Float) {
        for (level in 0..2) {
            var n = 0
            for (i in 0 until 60) {
                if (i % 3 != level) continue
                buffer[n++] = floor(hash(i, 1) * w / cell) * cell; buffer[n++] = floor(hash(i, 2) * floor * 0.8f / cell) * cell
            }
            points(canvas, n, Skin.fg, light * (0.25f + 0.4f * abs(sin(t * 0.6f + level * 2.1f))), cell * (0.45f + 0.18f * level))
        }
    }

    private fun sun(canvas: Canvas, x: Float, y: Float, cell: Float, t: Float, light: Float) {
        var n = 0
        val r = 8
        for (j in -r..r) for (i in -r..r) if (i * i + j * j <= r * r - 3) { buffer[n++] = x + i * cell; buffer[n++] = y + j * cell }
        points(canvas, n, Skin.accent, light, cell * 0.84f)
        for (ring in 0..2) {
            n = 0
            for (k in 0 until 12) {
                val a = k * PI.toFloat() / 6 + t * 0.12f
                val d = r + 3.5f + ring * 2.2f + sin(t * 1.6f + k * 1.3f) * 0.7f
                buffer[n++] = x + cos(a) * d * cell; buffer[n++] = y + sin(a) * d * cell
            }
            points(canvas, n, Skin.accent, light * (0.9f - ring * 0.28f), cell * (0.84f - ring * 0.2f))
        }
    }

    /** As it is tonight: [phase] is 0.5 when it is full. */
    fun moon(canvas: Canvas, x: Float, y: Float, cell: Float, phase: Float, light: Float, r: Int = 8) {
        val edge = cos(2 * PI.toFloat() * phase)
        for (lit in 0..1) {
            var n = 0
            for (j in -r..r) for (i in -r..r) {
                if (i * i + j * j > r * r - 3) continue
                val half = kotlin.math.sqrt((r * r - j * j).toFloat())
                val on = if (phase < 0.5f) i > edge * half else i < -edge * half
                if (on == (lit == 1)) { buffer[n++] = x + i * cell; buffer[n++] = y + j * cell }
            }
            points(canvas, n, if (lit == 1) Skin.fg else Skin.line, light * if (lit == 1) 1f else 0.8f, cell * 0.84f)
        }
    }

    private fun clouds(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, h: Hour, light: Float) {
        val many = 1 + (h.cloud / 100 * 5).toInt() + (w / cell / 90).toInt()
        val heavy = h.sky.wet
        val speed = (0.8f + h.wind * 0.5f) * cell
        for (k in 0 until many) {
            val big = 9 + (hash(k, 3) * 8).toInt()
            val span = w + big * 4 * cell
            val x0 = ((hash(k, 4) * span + t * speed * (0.6f + 0.6f * hash(k, 5))) % span) - big * 2 * cell
            val y0 = floor * (0.05f + 0.26f * hash(k, 6)) + big * 0.6f * cell
            for (shade in 0..1) {
                var n = 0
                for (j in -big / 2..big / 4) for (i in -big..big) {
                    val puff = max(max(1 - hypot(i / (big * 0.55f), (j + big * 0.06f) / (big * 0.52f)), 1 - hypot((i + big * 0.5f) / (big * 0.48f), (j - big * 0.02f) / (big * 0.32f))), 1 - hypot((i - big * 0.52f) / (big * 0.46f), (j - big * 0.02f) / (big * 0.3f)))
                    if (puff <= 0) continue
                    if ((puff > 0.32f) != (shade == 1) || n > buffer.size - 4) continue
                    buffer[n++] = floor((x0 + i * cell) / cell) * cell; buffer[n++] = floor((y0 + j * cell) / cell) * cell
                }
                points(canvas, n, if (heavy) Skin.dim else Skin.fg, light * (if (heavy) 0.42f else 0.3f) * (if (shade == 1) 1f else 0.6f), cell * if (shade == 1) 0.84f else 0.6f)
            }
        }
    }

    private fun rain(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, h: Hour, light: Float, cover: Cover?, share: Float) {
        val many = (min(1f, 0.22f + h.mm / 5f) * w / cell * 1.1f * share).toInt().coerceIn(8, 260)
        val lean = (h.wind * 0.035f).coerceAtMost(0.7f)
        val fall = cell * (120 + 14 * min(8f, h.mm))
        val far = floor * 1.15f
        line.strokeWidth = max(1.5f, cell * 0.36f)
        for (i in 0 until many) {
            val deep = 0.55f + 0.45f * hash(i, 7)
            val along = (hash(i, 8) * far + t * fall * deep) % far
            val round = ((hash(i, 8) * far + t * fall * deep) / far).toInt()
            val x = ((hash(i, 9 + round % 13) * (w + lean * far)) - lean * far) + lean * along
            val y = along - floor * 0.12f
            val long = cell * (2.5f + 3.5f * deep)
            val stop = if (cover != null && abs(x - cover.x) < cover.w) cover.y + (1 - (1 - ((x - cover.x) / cover.w).let { it * it })) * cover.w * 0.42f else floor
            line.color = if (i % 9 == 0) Skin.accent else Skin.fg
            if (y < stop) {
                line.alpha = (255 * light * (0.2f + 0.45f * deep)).toInt()
                canvas.drawLine(x, y, x - lean * long, max(0f, y - long), line)
            } else if (y - stop < cell * 9) {
                // It bursts where it lands
                val k = (y - stop) / (cell * 9)
                line.alpha = (255 * light * 0.6f * (1 - k)).toInt()
                val up = 3.2f * cell * sin(PI.toFloat() * k); val d = cell * (0.8f + 2.6f * k); val q = line.strokeWidth
                canvas.drawRect(x - d, stop - up - q, x - d + q, stop - up, line); canvas.drawRect(x + d, stop - up * 0.8f - q, x + d + q, stop - up * 0.8f, line)
            }
        }
    }

    private fun snow(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, h: Hour, light: Float, cover: Cover?) {
        val many = (min(1f, 0.35f + h.mm / 3f) * w / cell * 0.9f).toInt().coerceIn(10, 220)
        val push = h.wind * 0.9f * cell
        for (size in 0..1) {
            var n = 0
            for (i in 0 until many) {
                if (i % 2 != size) continue
                val y = (hash(i, 7) * floor + t * cell * (7 + 7 * hash(i, 8))) % floor
                val x = (hash(i, 9) * w + t * push * (0.6f + 0.4f * hash(i, 5)) + sin(t * 1.2f + i) * 3 * cell) % w
                if (cover != null && abs(x - cover.x) < cover.w && y > cover.y) continue
                buffer[n++] = x; buffer[n++] = y
            }
            points(canvas, n, Skin.fg, light * (0.5f + 0.4f * size), cell * (0.6f + 0.35f * size))
        }
        // It settles
        var n = 0; var x = 0f
        while (x < w && n < buffer.size - 6) { val up = (Noise.of(x / cell * 0.09f, 3f) * 3.2f).toInt(); for (k in 0..up) { buffer[n++] = x; buffer[n++] = floor - (k + 0.5f) * cell; if (n > buffer.size - 4) break }; x += cell }
        points(canvas, n, Skin.fg, light * 0.85f, cell * 0.84f)
    }

    private fun fog(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, light: Float) {
        line.strokeWidth = cell * 0.7f
        for (row in 0 until 13) {
            val y = floor * (0.12f + row * 0.066f)
            val span = w * 1.5f
            for (k in 0..3) {
                val long = w * (0.2f + 0.4f * hash(row, k))
                val x = (hash(row, k + 5) * span + t * cell * (2 + 3 * hash(row, 11)) * (if (row % 2 == 0) 1 else -1)).mod(span) - w * 0.25f
                line.color = Skin.fg; line.alpha = (255 * light * (0.1f + 0.2f * hash(row, k + 2))).toInt()
                canvas.drawLine(x, y, x + long, y, line)
            }
        }
    }

    private fun gusts(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, h: Hour, light: Float) {
        line.strokeWidth = cell * 0.4f; line.color = Skin.fg
        for (i in 0 until 6) {
            val turn = 1.4f + 1.6f * hash(i, 2)
            val k = ((t * (0.25f + h.wind * 0.02f) + hash(i, 1) * turn) % turn)
            if (k > 1) continue
            val x = -0.3f * w + k * 1.5f * w; val y = floor * (0.3f + 0.6f * hash(i, 4)) + sin(k * 7) * 3 * cell
            line.alpha = (255 * light * 0.4f * sin(PI.toFloat() * k)).toInt()
            canvas.drawLine(x, y, x - w * 0.18f, y, line)
        }
    }

    private fun bolt(canvas: Canvas, w: Float, floor: Float, cell: Float, t: Float, light: Float) {
        val round = (t / 5.2f).toInt(); val k = t - round * 5.2f
        val on = if (k < 0.09f) 1f else if (k < 0.16f) 0f else if (k < 0.5f) 1 - (k - 0.16f) / 0.34f else 0f
        if (on <= 0f) return
        paint.color = Skin.fg; paint.alpha = (34 * on * light).toInt(); paint.strokeWidth = 1f
        canvas.drawRect(0f, 0f, w, floor, paint)
        var x = w * (0.15f + 0.5f * hash(round, 3)); var y = floor * 0.2f; var n = 0
        while (y < floor && n < 400) { buffer[n++] = x; buffer[n++] = y; y += cell; x += (floor(hash(n, round) * 3) - 1) * cell }
        points(canvas, n, Skin.accent, on * light, cell)
    }
}
