package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** The colours to choose from. Their names are in `families` and `shades`, in the same order. */
object Shades {
    /** Shades of each family. */
    const val EACH = 8

    val all = longArrayOf(
        0xD71921, 0xFF4A36, 0xE8391C, 0xDE2F5B, 0xB8124A, 0x96283A, 0xB55239, 0xFF8C7A, // red
        0xFF7A00, 0xFF9838, 0xFF7256, 0xFFBC85, 0xE0611A, 0xC77B4A, 0xA8481C, 0xFFAA00, // orange
        0xFFD000, 0xF5EB3B, 0xFFE870, 0xF3E5AB, 0xD9C877, 0xD4AF37, 0xEBA937, 0xB88A12, // yellow
        0x9CAF88, 0x7AC321, 0x93E5BC, 0x1DB36B, 0xC3DD3C, 0x8C8F35, 0x2F7D3B, 0x1F6B4F, // green
        0x2CCFC0, 0x19C8E6, 0x23A6B8, 0x8FE6DC, 0xA3CFBF, 0x17A88B, 0x0F7C86, 0x2A6274, // turquoise
        0x2F8FFF, 0x87C7F7, 0xBFDDF0, 0x2F55E0, 0x1F5FBF, 0x4A78AE, 0x7288A6, 0x2F4A8A, // blue
        0x8A3FFC, 0xB9A5F2, 0xCFA6E0, 0xA98BB8, 0x9B5FCB, 0x5A4BDB, 0x7F3471, 0x64397F, // purple
        0xFF6FAE, 0xFFB0D0, 0xEBB9C4, 0xFF8C94, 0xF0308F, 0xD81FA8, 0xC92A6A, 0xC77F8D, // pink
        0xC68642, 0xD2B48C, 0xA9784F, 0xC4633F, 0x8A5132, 0x7A5B45, 0x9A8B7D, 0xB5651D, // brown
        0x39FF14, 0xE4FF1A, 0x0FF0FC, 0x2A5BFF, 0xB52BFF, 0xFF2BD0, 0xFF1B44, 0xFF5F1F, // neon
    ).map { (it or 0xFF000000).toInt() }

    fun name(c: Context, color: Int): String = c.resources.getStringArray(R.array.shades).getOrElse(all.indexOf(color)) { "" }
}

/** Picks the accent: a strip of families and, above it, the shades of one of them. */
@SuppressLint("ViewConstructor")
class Palette(c: Context, private var chosen: Int, private val onPick: (Int) -> Unit) : LinearLayout(c) {
    private val families = c.resources.getStringArray(R.array.families)
    private val names = c.resources.getStringArray(R.array.shades)
    private var family = (Shades.all.indexOf(chosen) / Shades.EACH).coerceAtLeast(0)
    private val label = TextView(c).apply { typeface = Skin.monoBold; textSize = 12f; setPadding(c.dp(19), c.dp(17), c.dp(19), c.dp(14)) }
    val shades = List(Shades.EACH) { i -> Swatch(c, 48f, true).apply { setOnClickListener { pick(family * Shades.EACH + i, this) } } }
    val strip = List(families.size) { i -> Swatch(c, 24f, false).apply { contentDescription = families[i]; setOnClickListener { browse(i) } } }

    /** The square under the family being looked at. */
    private val rail = object : LinearLayout(c) {
        private val paint = Paint()
        var at = family.toFloat()
            set(v) { field = v; invalidate() }
        init { setWillNotDraw(false) }
        override fun onDraw(canvas: Canvas) {
            val q = context.dp(5f)
            // Stretches on its way, like the one under the pages
            val stretch = Math.abs(at - family).coerceAtMost(1f) * context.dp(14f)
            val x = paddingLeft + (at + 0.5f) * (width - paddingLeft - paddingRight) / strip.size
            paint.color = Skin.accent
            canvas.drawRect(x - q / 2 - stretch / 2, height - q, x + q / 2 + stretch / 2, height.toFloat(), paint)
        }
    }
    private var sliding: ValueAnimator? = null
    private val plate = Plate(c)
    private val area = android.graphics.RectF()

    override fun onDraw(canvas: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        plate.draw(canvas, area, Skin.tile, false)
        plate.outline(canvas, false)
    }

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        addView(label)
        for (row in shades.chunked(4)) addView(LinearLayout(c).apply {
            clipChildren = false
            for (s in row) addView(s, LayoutParams(0, c.dp(82), 1f))
        })
        strip.forEachIndexed { i, s -> s.fill = Shades.all[i * Shades.EACH]; rail.addView(s, LayoutParams(0, c.dp(44), 1f)) }
        rail.setPadding(c.dp(15), 0, c.dp(15), 0)
        addView(rail, LayoutParams(-1, c.dp(50)).apply { bottomMargin = c.dp(14) })
        clipChildren = false
        fill()
    }

    private fun fill() {
        shades.forEachIndexed { i, s ->
            val n = family * Shades.EACH + i
            s.fill = Shades.all[n]; s.name = names[n]; s.contentDescription = "${families[family]} ${names[n]}"
            s.chosen = Shades.all[n] == chosen
        }
        repaint()
    }

    /** The accent or the theme has changed. */
    fun repaint() {
        val n = Shades.all.indexOf(chosen)
        label.text = if (n < 0) "" else "${families[n / Shades.EACH]} / ${names[n]}".uppercase()
        label.setTextColor(Skin.mark)
        rail.invalidate()
        (shades + strip).forEach { it.invalidate() }
    }

    private fun pick(n: Int, from: View) {
        chosen = Shades.all[n]
        from.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        from.scaleX = 0.84f; from.scaleY = 0.84f
        from.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(320).setInterpolator(OvershootInterpolator(3f))
        fill()
        onPick(chosen)
    }

    /** The shades of another family come in from its side, one after the other. */
    private fun browse(to: Int) {
        if (to == family) return
        val side = if (to > family) 1 else -1
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        family = to
        fill()
        sliding?.cancel()
        sliding = animate(rail.at, to.toFloat(), 260, { rail.at = it })
        shades.forEachIndexed { i, s ->
            val order = if (side > 0) i % 4 else 3 - i % 4
            s.animate().cancel()
            s.translationX = side * context.dp(46f); s.alpha = 0f; s.scaleX = 0.8f; s.scaleY = 0.8f
            s.animate().translationX(0f).alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(order * 26L + i / 4 * 34L).setDuration(300).setInterpolator(OvershootInterpolator(1.3f))
        }
    }

    /** One colour in a frame of its own, as an app is. */
    class Swatch(c: Context, side: Float, private val framed: Boolean) : View(c) {
        var fill = 0
        var name = ""
        var chosen = false
        private val side = c.dp(side)
        private val area = RectF()
        private val plate = Plate(c)
        private val paint = Paint()
        private val text = Skin.text(Skin.mono, c.sp(9f), Paint.Align.CENTER)

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.isCheckable = framed; info.isChecked = chosen
        }

        override fun onDraw(canvas: Canvas) {
            val x = width / 2f
            val y = if (framed) context.dp(2f) else (height - side) / 2
            area.set(x - side / 2, y, x + side / 2, y + side)
            // As it will look, which depends on the theme
            val seen = Skin.tuned(fill)
            plate.draw(canvas, area, seen, isPressed)
            plate.outline(canvas, false)
            if (!framed) return
            if (chosen) { paint.color = Skin.on(seen); Glyph.CHECK.draw(canvas, x, plate.face.centerY(), context.dp(20f), paint) }
            text.color = if (chosen) Skin.fg else Skin.dim
            // A long name gets smaller rather than cut
            text.textSize = context.sp(9f)
            val room = width - context.dp(4f)
            text.measureText(name).let { if (it > room) text.textSize *= room / it }
            canvas.drawText(name, x, area.bottom + context.dp(15f), text)
        }
    }
}
