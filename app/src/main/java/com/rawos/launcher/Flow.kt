package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import kotlin.math.max
import kotlin.math.min

/**
 * A list, or a grid, whose content changes smoothly: what stays slides to its new place,
 * what is new rises in, what is gone fades. Views are kept as long as their key is there.
 */
open class Flow(c: Context) : ViewGroup(c) {
    /** [wide] items take a whole row. [bind] runs on every change. */
    class Item(val key: String, val wide: Boolean = true, val make: () -> View, val bind: (View) -> Unit = {})

    var columns = 1
    var gap = 0
    var rowGap = 0
    /** Also animates what is there from the start. */
    var opens = false

    private class Place(val x: Float, val y: Float)
    private var views = LinkedHashMap<String, View>()
    private val wide = HashSet<View>()
    /** Where things were on screen before the change that waits for a layout. */
    private var before: HashMap<View, Place>? = null
    /** Height on screen, which follows the real one. */
    protected var shown = 0f; private set
    private var growth: ValueAnimator? = null

    fun set(items: List<Item>) {
        val was = before ?: HashMap<View, Place>().also { before = it }
        for (v in views.values) if (v.isLaidOut && v !in was) was[v] = Place(v.left + v.translationX, v.top + v.translationY)

        val next = LinkedHashMap<String, View>()
        for (i in items) {
            var key = i.key
            while (key in next) key += "'"
            next[key] = views[key] ?: i.make()
        }
        for ((k, v) in views) if (next[k] !== v) leave(v)
        views = next
        wide.clear()
        next.values.forEachIndexed { n, v ->
            if (getChildAt(n) !== v) { (v.parent as? ViewGroup)?.removeView(v); addView(v, n) }
            if (items[n].wide) wide += v
            items[n].bind(v)
        }
        requestLayout()
    }

    /** Forgets everything at once. */
    fun clear() {
        for (v in views.values) v.animate().cancel()
        views.clear()
        overlay.clear()
        removeAllViews()
        before = null
    }

    private fun leave(v: View) {
        val seen = v.isLaidOut && isShown
        v.animate().cancel()
        removeView(v)
        if (!seen) return
        overlay.add(v)
        v.animate().alpha(0f).setStartDelay(0).setDuration(110).withEndAction { overlay.remove(v) }
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val all = width - paddingLeft - paddingRight
        val cell = (all - gap * (columns - 1)) / columns
        var y = paddingTop + paddingBottom
        rows { row ->
            var tall = 0
            for (v in row) {
                val lp = v.layoutParams
                v.measure(
                    MeasureSpec.makeMeasureSpec(if (v in wide) all else cell, MeasureSpec.EXACTLY),
                    if (lp.height >= 0) MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                )
                tall = max(tall, v.measuredHeight)
            }
            y += tall + rowGap
        }
        setMeasuredDimension(width, if (childCount > 0) y - rowGap else y)
    }

    private inline fun rows(f: (List<View>) -> Unit) {
        val row = ArrayList<View>(columns)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (row.isNotEmpty() && (v in wide || row[0] in wide || row.size == columns)) { f(row); row.clear() }
            row += v
        }
        if (row.isNotEmpty()) f(row)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var y = paddingTop
        rows { row ->
            var x = paddingLeft
            for (v in row) { v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight); x += v.measuredWidth + gap }
            y += row.maxOf { it.measuredHeight } + rowGap
        }
        val first = !isLaidOut
        val was = before
        before = null
        if (was != null && (!first || opens)) {
            var n = 0
            for (i in 0 until childCount) {
                val v = getChildAt(i)
                val p = was[v]
                if (p == null) { v.alpha = 0f; v.translationX = 0f; v.translationY = context.dp(14f) } else { v.translationX = p.x - v.left; v.translationY = p.y - v.top }
                if (v.alpha == 1f && v.translationX == 0f && v.translationY == 0f) { v.animate().cancel(); continue }
                v.animate().alpha(1f).translationX(0f).translationY(0f).setInterpolator(Skin.ease).setDuration(MS)
                    .setStartDelay(if (p == null) min(n++, 7) * 22L else 0L).withEndAction(null)
            }
        }
        val tall = (b - t).toFloat()
        growth?.cancel()
        if (first || was == null || shown == tall) shown = tall
        else growth = animate(shown, tall, MS, { shown = it; invalidate() })
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (shown >= height) { super.dispatchDraw(canvas); return }
        val save = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), shown)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
    }

    override fun generateDefaultLayoutParams() = LayoutParams(-1, -2)

    private companion object { const val MS = 240L }
}
