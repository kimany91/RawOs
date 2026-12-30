package com.rawos.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Makes any icon fit the frame, without knowing where it comes from:
 *  1. draw it without mask;
 *  2. peel it: while it is a square picture inside something else, keep only the picture;
 *  3. find the logo from its sharp outline: backgrounds, plain or gradient, have none;
 *  4. zoom so that every logo is centred at the common size, extending the background.
 * Pictures that run up to the edges have no logo to resize and simply cover the frame.
 * With the dark theme, the background then gives way to the dark plate: see [night].
 */
object Icons {
    fun render(d: Drawable, size: Int, color: Boolean, dark: Boolean = false): Icon {
        // Work larger than the frame: logos are resized afterwards
        val n = size * 3 / 2
        if (!color && d is AdaptiveIconDrawable && Build.VERSION.SDK_INT >= 33) d.monochrome?.let { glyph ->
            glyph.mutate().setTint(Color.WHITE)
            val px = pixels(blank(n).also { bleed(glyph, n).draw(Canvas(it)) })
            // Some apps ship a plain opaque square here: ignore it
            if (!isBlock(px, n)) return Icon(mask(px, n, size), true, 0)
            glyph.setTintList(null)
        }

        var art = flatten(d, n)
        for (i in 0 until 3) art = peel(art) ?: break
        val px = pixels(art)

        val covers = outline(px, n).count { Color.alpha(it) > 200 } > n * 4 * 9 / 10
        if (!color) return Icon(mask(shades(px, n, covers, if (covers) Ground.of(px, n) else null), n, size), true, 0)

        val back = if (covers) median(outline(px, n)) else paper(px)
        val ink = if (covers) logo(px, n) else px
        val box = ink?.let { bounds(it, n, 80) }
        if (box != null) {
            val out = blank(n)
            out.eraseColor(back)
            val to = target(ink, n, box)
            val k = to.width() / box.width()
            val move = Matrix().apply { setScale(k, k); postTranslate(to.left - box.left * k, to.top - box.top * k) }
            if (covers) {
                // The outermost pixels are often blended with something else
                val m = n / 40
                val paint = smooth()
                move.preTranslate(m.toFloat(), m.toFloat())
                paint.shader = BitmapShader(Bitmap.createBitmap(art, m, m, n - 2 * m, n - 2 * m), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(move) }
                Canvas(out).drawPaint(paint)
            } else Canvas(out).drawBitmap(art, move, smooth())
            art = out
        }
        val night = if (dark) night(if (box == null && !covers) return Icon(blank(size).apply { eraseColor(NIGHT) }, false, NIGHT) else pixels(art), n) else null
        if (night != null) return Icon(Bitmap.createScaledBitmap(Bitmap.createBitmap(night, n, n, Bitmap.Config.ARGB_8888), size, size, true), false, NIGHT)
        return Icon(Bitmap.createScaledBitmap(art, size, size, true), false, back)
    }

    /** Gives what is red in [icon] another colour, soft edges included. For our own icons only. */
    fun repaint(icon: Icon, accent: Int): Icon {
        if (icon.mask || accent == Skin.RED) return icon
        val w = icon.bitmap.width; val h = icon.bitmap.height
        val px = IntArray(w * h)
        icon.bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val span = Color.red(Skin.RED) - Color.green(Skin.RED)
        for (i in px.indices) {
            val p = px[i]
            val share = ((Color.red(p) - Color.green(p)).toFloat() / span).coerceIn(0f, 1f)
            if (share < 0.02f) continue
            fun move(now: Int, red: Int, to: Int) = (now + (to - red) * share).toInt().coerceIn(0, 255)
            px[i] = Color.argb(Color.alpha(p), move(Color.red(p), Color.red(Skin.RED), Color.red(accent)), move(Color.green(p), Color.green(Skin.RED), Color.green(accent)), move(Color.blue(p), Color.blue(Skin.RED), Color.blue(accent)))
        }
        return Icon(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), false, icon.edge)
    }

    /** A flat sign in one colour, on white like Google's own icons, or on the dark plate. */
    fun symbol(d: Drawable, tint: Int, size: Int, color: Boolean, dark: Boolean = false): Icon {
        val n = size * 3 / 2
        d.setBounds(0, 0, n, n)
        val glyph = mask(pixels(blank(n).also { d.draw(Canvas(it)) }), n, size)
        if (!color) return Icon(glyph, true, 0)
        val out = blank(size)
        val back = if (dark) NIGHT else Color.WHITE
        out.eraseColor(back)
        Canvas(out).drawBitmap(glyph, 0f, 0f, smooth().apply { this.color = if (dark) bright(tint, true) else tint })
        return Icon(out, false, back)
    }

    // ---- Drawing and peeling --------------------------------------------------------------

    private fun flatten(d: Drawable, n: Int): Bitmap {
        val out = blank(n)
        if (d is AdaptiveIconDrawable) {
            // A foreground that is a whole picture does not need the background around it
            val front = blank(n)
            d.foreground?.let { bleed(it, n).draw(Canvas(front)) }
            d.background?.let { bleed(it, n).draw(Canvas(out)) }
            val px = pixels(front)
            val box = plate(px, n)
            // A plate that melts into the background is no picture, only room around the logo
            if (box != null && box.width() > n * 0.55f && distance(rim(px, n), median(outline(pixels(out), n))) > 0.05f) return front
            Canvas(out).drawBitmap(front, 0f, 0f, null)
        } else {
            d.setBounds(0, 0, n, n)
            d.draw(Canvas(out))
        }
        return out
    }

    /** Adaptive layers are 108dp wide and 72dp of that fits in the frame. */
    private fun bleed(d: Drawable, size: Int) = d.apply { setBounds(-size / 4, -size / 4, size + size / 4, size + size / 4) }

    /** The picture inside [src], enlarged to the whole frame, or null if there is none. */
    private fun peel(src: Bitmap): Bitmap? {
        val n = src.width
        val px = pixels(src)
        val covers = outline(px, n).all { Color.alpha(it) > 200 }
        val box = (if (covers) window(px, n) else plate(px, n)) ?: return null

        val out = blank(n)
        // A hair inside, to lose the soft edge of the picture
        val m = max(1, box.width() / 60)
        box.inset(m, m)
        Canvas(out).drawBitmap(src, box, RectF(0f, 0f, n.toFloat(), n.toFloat()), smooth())
        // Round corners: extend what is next to them, towards the centre
        val p = pixels(out)
        val c = (n - 1) / 2f
        val filled = IntArray(p.size) {
            val x = it % n - c; val y = it / n - c
            var k = 1f
            while (k > 0f && Color.alpha(p[Math.round(c + y * k) * n + Math.round(c + x * k)]) < 250) k -= 0.01f
            // A little further in, past the soft edge
            if (k < 1f) k = max(0f, k - 0.03f)
            p[Math.round(c + y * k) * n + Math.round(c + x * k)] or 0xFF000000.toInt()
        }
        out.setPixels(filled, 0, n, 0, 0, n, n)
        return out
    }

    /** A square picture inside an opaque one: four straight sides where the colour steps. */
    private fun window(px: IntArray, n: Int): Rect? {
        val d = max(1, n / 60)
        // Looking at two distances ignores thin lines, such as a grid in the background
        fun step(x: Int, y: Int, dx: Int, dy: Int): Float {
            fun at(k: Int) = px[(y + dy * k).coerceIn(0, n - 1) * n + (x + dx * k).coerceIn(0, n - 1)]
            return min(distance(at(-d), at(d)), distance(at(-2 * d), at(2 * d)))
        }
        fun side(range: IntRange, vertical: Boolean) = range.maxByOrNull { p ->
            var sum = 0f
            for (q in n / 5 until n * 4 / 5 step 2) sum += if (vertical) step(p, q, 1, 0) else step(q, p, 0, 1)
            sum
        }!!
        val low = d..n / 4
        val high = n * 3 / 4 until n - d
        val box = Rect(side(low, true), side(low, false), side(high, true), side(high, false))
        if (min(box.width(), box.height()) < 0.94f * max(box.width(), box.height()) || box.width() < n * 0.58f) return null
        fun straight(range: IntRange, at: (Int) -> Float) = range.count { at(it) > 0.05f } > range.count() * 0.92f
        val xs = box.left + 2 * d..box.right - 2 * d
        val ys = box.top + 2 * d..box.bottom - 2 * d
        val found = straight(ys) { step(box.left, it, 1, 0) } && straight(ys) { step(box.right, it, 1, 0) } &&
            straight(xs) { step(it, box.top, 0, 1) } && straight(xs) { step(it, box.bottom, 0, 1) }
        return if (found) box else null
    }

    /**
     * The logo of an opaque icon, as alpha. Null when there is none, or when it runs up to
     * the edges: that is a picture.
     */
    private fun logo(px: IntArray, n: Int): IntArray? {
        val d = max(1, n / 100)
        val sharp = IntArray(px.size)
        for (y in d until n - d) for (x in d until n - d) {
            val i = y * n + x
            if (distance(px[i - d], px[i + d]) > 0.08f || distance(px[i - d * n], px[i + d * n]) > 0.08f) sharp[i] = Color.BLACK
        }
        val box = bounds(sharp, n, 80) ?: return null
        val edge = n / 40
        if (box.left <= edge || box.top <= edge || box.right >= n - edge || box.bottom >= n - edge) return null
        val ink = IntArray(px.size)
        // [sharp] is d pixels wider than the logo on each side
        for (y in box.top + d - 1 until box.bottom - d + 1) {
            val a = px[y * n + box.left - d]
            val b = px[y * n + box.right + d - 1]
            for (x in box.left + d - 1 until box.right - d + 1) {
                val i = y * n + x
                val solid = min(distance(px[i], a), distance(px[i], b)) > 0.12f
                // The outline counts even when it is faint, so that the box stays the same
                if (solid || sharp[i] != 0) ink[i] = Color.BLACK
            }
        }
        return ink
    }

    /** Bounds of the opaque part if it is a square or a disc with a drawing on it. */
    private fun plate(px: IntArray, n: Int): Rect? {
        val box = bounds(px, n, 200) ?: return null
        if (!isSquare(box) || filled(px, n, box) < 0.72f || !isEven(px, n, box)) return null
        val color = rim(px, n)
        // Without a drawing on it, the plate itself is the logo
        val drawn = px.count { Color.alpha(it) > 200 && distance(it, color) > 0.15f }
        return if (drawn > box.width() * box.height() / 400) box else null
    }

    /**
     * Squares and discs are in one piece and look the same in a mirror; a logo that happens
     * to be as wide as it is tall is rarely both.
     */
    private fun isEven(px: IntArray, n: Int, box: Rect): Boolean {
        fun solid(x: Int, y: Int) = Color.alpha(px[y * n + x]) > 200
        val s = min(box.width(), box.height())
        var odd = 0
        for (j in 0 until s) for (i in 0 until s) {
            val here = solid(box.left + i, box.top + j)
            if (here != solid(box.right - 1 - i, box.top + j) || here != solid(box.left + i, box.bottom - 1 - j) || here != solid(box.left + j, box.top + i)) odd++
        }
        var gaps = 0
        for (y in box.top until box.bottom) {
            val row = (box.left until box.right).filter { solid(it, y) }
            if (row.isNotEmpty()) gaps += row.last() - row.first() + 1 - row.size
        }
        return odd < s * s * 0.05f && gaps < s * s * 0.02f
    }

    /** Median colour along the rim of the opaque part. */
    private fun rim(px: IntArray, n: Int): Int {
        fun solid(x: Int, y: Int) = x in 0 until n && y in 0 until n && Color.alpha(px[y * n + x]) > 200
        val rim = ArrayList<Int>()
        val d = max(1, n / 40)
        for (y in 0 until n) for (x in 0 until n) {
            if (solid(x, y) && (!solid(x - d, y) || !solid(x + d, y) || !solid(x, y - d) || !solid(x, y + d))) rim += px[y * n + x]
        }
        return if (rim.isEmpty()) 0 else median(rim)
    }

    /** Background for a logo that comes without one: white, or dark when the logo is light. */
    private fun paper(px: IntArray): Int {
        var light = 0f
        var count = 0
        for (p in px) if (Color.alpha(p) > 128) { light += Color.luminance(p); count++ }
        return if (count > 0 && light / count > 0.6f) NIGHT else Color.WHITE
    }

    // ---- Dark theme -----------------------------------------------------------------------

    /** The dark plate, same as [Skin.tile]. */
    private const val NIGHT = 0xFF161617.toInt()

    /**
     * Lifts the logo off its background and lays it on the dark plate. A white logo on a
     * colour takes that colour, so that the app is still known by it; dark logos get
     * light. Null when it is a picture.
     */
    private fun night(px: IntArray, n: Int): IntArray? {
        val ground = Ground.of(px, n) ?: return null
        val mid = ground.color(n / 2, n / 2)
        val plain = chroma(mid) < 0.12f
        return IntArray(px.size) { i ->
            val p = px[i]
            val x = i % n; val y = i / n
            val g = ground.color(x, y)
            val v = ground.distance(p, x, y)
            // Darker than the background without a colour of its own: faint, it is a shadow
            val shade = Color.luminance(p) < Color.luminance(g) && chroma(p) < max(0.15f, chroma(g) + 0.05f) && (plain || near(p, g))
            val a = if (shade) fade(v, 0.22f, 0.5f) else fade(v, 0.1f, 0.34f)
            if (a == 0f) return@IntArray NIGHT
            // What the logo is made of, without the background that shows through its soft edge
            fun un(c: Int, b: Int) = ((c - (1 - a) * b) / a).toInt().coerceIn(0, 255)
            val ink = Color.rgb(un(Color.red(p), Color.red(g)), un(Color.green(p), Color.green(g)), un(Color.blue(p), Color.blue(g)))
            val own = bright(ink, plain)
            // From white to a colour of its own, little by little: glossy logos have both
            val out = if (plain) own else mix(bright(g, false), own, fade(chroma(ink), 0.12f, 0.5f))
            mix(NIGHT, out, a)
        }
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        lerp(Color.red(a).toFloat(), Color.red(b).toFloat(), t).toInt(), lerp(Color.green(a).toFloat(), Color.green(b).toFloat(), t).toInt(),
        lerp(Color.blue(a).toFloat(), Color.blue(b).toFloat(), t).toInt(),
    )

    private fun chroma(c: Int) = (max(Color.red(c), max(Color.green(c), Color.blue(c))) - min(Color.red(c), min(Color.green(c), Color.blue(c)))) / 255f

    /** Same proportions of red, green and blue: one is the other in the shade. */
    private fun near(p: Int, g: Int): Boolean {
        val k = max(Color.red(p), max(Color.green(p), Color.blue(p))) / max(Color.red(g), max(Color.green(g), Color.blue(g))).coerceAtLeast(1).toFloat()
        return distance(p, Color.rgb((Color.red(g) * k).toInt().coerceAtMost(255), (Color.green(g) * k).toInt().coerceAtMost(255), (Color.blue(g) * k).toInt().coerceAtMost(255))) < 0.2f
    }

    /** Light enough to be read on the dark plate. Greys and blacks are turned over if [flip]. */
    private fun bright(c: Int, flip: Boolean): Int {
        val r = Color.red(c) / 255f; val g = Color.green(c) / 255f; val b = Color.blue(c) / 255f
        val high = max(r, max(g, b)); val low = min(r, min(g, b))
        val l = (high + low) / 2
        val grey = 1 - fade(high - low, 0.08f, 0.25f)
        // Seen as equally light, blue needs more than yellow
        val least = lerp(0.42f, 0.58f, fade(b - max(r, g), 0f, 0.4f))
        val to = lerp(max(l, least), if (flip) max(l, 0.92f - l * 0.35f) else max(l, least), grey)
        if (to <= l) return c
        // Lighter with the same hue and as vivid, except what is nearly grey
        val span = high - low
        val vivid = span / (1 - abs(2 * l - 1)).coerceAtLeast(0.01f)
        val wide = lerp(vivid * (1 - abs(2 * to - 1)), min(span, 1 - abs(2 * to - 1)), grey)
        fun up(v: Float) = ((to + (if (span > 0) (v - low) / span - 0.5f else 0f) * wide) * 255).toInt().coerceIn(0, 255)
        return Color.rgb(up(r), up(g), up(b))
    }

    // ---- Background model -----------------------------------------------------------------

    /**
     * A smooth surface through the background colours: 1, x, y, x2, xy, y2 for each channel.
     * Fitted on the border first, then on everything that agrees with it.
     */
    private class Ground(private val n: Int, private val c: Array<DoubleArray>) {
        fun value(channel: Int, x: Int, y: Int): Float {
            val u = x / n.toDouble(); val v = y / n.toDouble()
            val k = c[channel]
            return (k[0] + u * k[1] + v * k[2] + u * u * k[3] + u * v * k[4] + v * v * k[5]).toFloat()
        }

        fun color(x: Int, y: Int): Int {
            fun c(i: Int) = value(i, x, y).toInt().coerceIn(0, 255)
            return Color.rgb(c(0), c(1), c(2))
        }

        fun distance(p: Int, x: Int, y: Int) = max(
            abs(Color.red(p) - value(0, x, y)), max(abs(Color.green(p) - value(1, x, y)), abs(Color.blue(p) - value(2, x, y))),
        ) / 255f

        companion object {
            /** Null when the border is a picture rather than a background. */
            fun of(px: IntArray, n: Int): Ground? {
                val band = max(2, n / 16)
                val step = max(1, n / 80)
                val all = ArrayList<Int>()
                val border = ArrayList<Int>()
                for (y in 0 until n step step) for (x in 0 until n step step) {
                    val i = y * n + x
                    all += i
                    if (x < band || y < band || x >= n - band || y >= n - band) border += i
                }
                var g = fit(px, n, border, 3) ?: return null
                fun agree(of: List<Int>, limit: Float) = of.filter { g.distance(px[it], it % n, it / n) < limit }
                for (limit in floatArrayOf(0.2f, 0.12f)) g = fit(px, n, agree(border, limit), 3) ?: return null
                repeat(2) { g = fit(px, n, agree(all, 0.07f), 6) ?: return null }
                return if (agree(border, 0.06f).size > border.size * 0.9f) g else null
            }

            /** Least squares with the first [terms] terms. */
            private fun fit(px: IntArray, n: Int, at: List<Int>, terms: Int): Ground? {
                if (at.size < 40) return null
                val a = Array(terms) { DoubleArray(terms + 3) }
                val t = DoubleArray(6)
                for (i in at) {
                    val u = (i % n) / n.toDouble(); val v = (i / n) / n.toDouble()
                    t[0] = 1.0; t[1] = u; t[2] = v; t[3] = u * u; t[4] = u * v; t[5] = v * v
                    val p = px[i]
                    for (r in 0 until terms) {
                        for (k in 0 until terms) a[r][k] += t[r] * t[k]
                        a[r][terms] += t[r] * Color.red(p)
                        a[r][terms + 1] += t[r] * Color.green(p)
                        a[r][terms + 2] += t[r] * Color.blue(p)
                    }
                }
                for (r in 0 until terms) {
                    val best = (r until terms).maxByOrNull { abs(a[it][r]) }!!
                    if (abs(a[best][r]) < 1e-6) return null
                    a[r] = a[best].also { a[best] = a[r] }
                    for (q in 0 until terms) if (q != r) {
                        val f = a[q][r] / a[r][r]
                        for (k in r until terms + 3) a[q][k] -= f * a[r][k]
                    }
                }
                return Ground(n, Array(3) { ch -> DoubleArray(6) { if (it < terms) a[it][terms + ch] / a[it][it] else 0.0 } })
            }
        }
    }

    // ---- Mono -----------------------------------------------------------------------------

    /** How bright each pixel is in mono: the further from the background, the brighter. */
    private fun shades(px: IntArray, n: Int, covers: Boolean, ground: Ground?): IntArray {
        // Without a smooth background it is a picture: what stands out from its usual brightness
        val usual = if (covers && ground == null) IntArray(px.size) { (Color.luminance(px[it]) * 255).toInt() }.apply { sort() }[px.size / 2] / 255f else 0f
        val v = FloatArray(px.size) {
            val p = px[it]
            when {
                ground != null -> ground.distance(p, it % n, it / n)
                covers -> if (usual > 0.6f) usual - Color.luminance(p) else Color.luminance(p) - usual
                else -> Color.alpha(p) / 255f * (0.3f + 0.7f * Color.luminance(p or 0xFF000000.toInt()))
            }
        }
        // 97th percentile through a histogram: sorting every pixel of every app is slow
        val count = IntArray(256)
        for (x in v) count[(x * 255).toInt().coerceIn(0, 255)]++
        var level = 255
        var above = count[255]
        while (level > 0 && above < v.size * 0.03f) above += count[--level]
        val top = (level / 255f).coerceAtLeast(0.08f)
        return IntArray(px.size) { Color.argb((fade(v[it] / top, if (covers) 0.2f else 0f, 1f) * 255).toInt(), 255, 255, 255) }
    }

    /** Crops the logo of [shade] and draws it at the common size, as an alpha mask. */
    private fun mask(shade: IntArray, n: Int, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
        val box = bounds(shade, n, 56) ?: return out
        // In two steps: a single big reduction leaves jagged edges
        val large = blank(n)
        Canvas(large).drawBitmap(Bitmap.createBitmap(shade, n, n, Bitmap.Config.ARGB_8888), box, target(shade, n, box), smooth())
        Canvas(out).drawBitmap(large, null, Rect(0, 0, size, size), smooth())
        return out
    }

    /** True for a filled square without any drawing in it. */
    private fun isBlock(px: IntArray, n: Int) = bounds(px, n, 200)?.let { filled(px, n, it) > 0.96f } ?: false

    // ---- Measures -------------------------------------------------------------------------

    /** Where a logo goes: centred, airy shapes at 62% of the frame and solid blocks at 46%. */
    private fun target(ink: IntArray, n: Int, box: Rect): RectF {
        var sum = 0L
        for (y in box.top until box.bottom) for (x in box.left until box.right) sum += Color.alpha(ink[y * n + x])
        val w = box.width().toFloat()
        val h = box.height().toFloat()
        val fill = sum / 255f / (w * h) * min(w, h) / max(w, h)
        val k = n * lerp(0.62f, 0.46f, fill) / max(w, h)
        return RectF(0f, 0f, w * k, h * k).apply { offset((n - width()) / 2, (n - height()) / 2) }
    }

    /** Box around everything more opaque than [alpha], ignoring stray pixels. */
    private fun bounds(px: IntArray, n: Int, alpha: Int): Rect? {
        val rows = IntArray(n)
        val cols = IntArray(n)
        for (y in 0 until n) for (x in 0 until n) if (Color.alpha(px[y * n + x]) > alpha) { rows[y]++; cols[x]++ }
        val least = max(1, n / 130)
        fun span(c: IntArray) = c.indexOfFirst { it >= least } to c.indexOfLast { it >= least } + 1
        val (l, r) = span(cols)
        val (t, b) = span(rows)
        return if (l < 0 || t < 0) null else Rect(l, t, r, b)
    }

    private fun filled(px: IntArray, n: Int, box: Rect): Float {
        var c = 0
        for (y in box.top until box.bottom) for (x in box.left until box.right) if (Color.alpha(px[y * n + x]) > 200) c++
        return c / (box.width() * box.height()).toFloat()
    }

    private fun isSquare(r: Rect) = min(r.width(), r.height()) > 0.9f * max(r.width(), r.height())
    private fun fade(v: Float, from: Float, to: Float) = ((v - from) / (to - from)).coerceIn(0f, 1f)
    private fun blank(n: Int) = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    private fun smooth() = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun outline(px: IntArray, n: Int): List<Int> {
        val e = ArrayList<Int>(n * 4)
        for (i in 0 until n) { e += px[i]; e += px[(n - 1) * n + i]; e += px[i * n]; e += px[i * n + n - 1] }
        return e
    }

    private fun median(c: List<Int>): Int {
        fun mid(f: (Int) -> Int) = c.map(f).sorted()[c.size / 2]
        return Color.rgb(mid(Color::red), mid(Color::green), mid(Color::blue))
    }

    private fun distance(a: Int, b: Int) = max(
        abs(Color.red(a) - Color.red(b)), max(abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b))),
    ) / 255f
}
