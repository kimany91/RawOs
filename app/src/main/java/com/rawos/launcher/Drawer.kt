package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** What a tile holds when it is a drawer rather than an app. */
class Folder(val apps: List<App>)

/** A drawer as it is saved: its key, its name, the keys of its apps. */
class Box(val key: String, var name: String, val keys: MutableList<String>) {
    override fun toString() = (listOf(key, name) + keys).joinToString("\t")

    companion object {
        const val PREFIX = "drawer:"
        /** What fits on the screen without scrolling. */
        const val MOST = 20

        fun parse(line: String) = line.split('\t').takeIf { it.size > 2 && it[0].startsWith(PREFIX) }?.let { Box(it[0], it[1], it.drop(2).toMutableList()) }
        fun fresh(all: List<Box>) = PREFIX + ((all.mapNotNull { it.key.removePrefix(PREFIX).toIntOrNull() }.maxOrNull() ?: 0) + 1)
        fun clean(name: String) = name.replace(Regex("\\s+"), " ").trim().take(14)
    }
}

/**
 * An open drawer. The frame of its tile grows into the panel while the small icons fly out to
 * their places in the middle of the screen, and everything goes back the same way.
 * An app carried out of the panel is handed over to the home screen without letting go.
 */
class Drawer(c: Context) : FrameLayout(c) {
    var onOpen: (App, View) -> Unit = { _, _ -> }
    var onMenu: (App, TileView) -> Unit = { _, _ -> }
    /** The finger moved after a long press. */
    var onCarry: () -> Unit = {}
    /** The app left the drawer and is under the finger, at this place. */
    var onTake: (App, App, Float, Float) -> Unit = { _, _, _, _ -> }
    var onHaul: (Float, Float) -> Unit = { _, _ -> }
    var onLand: () -> Unit = {}
    var onName: (App, String) -> Unit = { _, _ -> }
    var onOrder: (App, List<App>) -> Unit = { _, _ -> }
    var onProgress: (Float) -> Unit = {}
    /** The key of the drawer whose tile has turned into the panel, if any. */
    var onHide: (String?) -> Unit = {}

    var isOpen = false; private set
    var folder: App? = null; private set
    private var apps = ArrayList<App>()
    private val tiles = HashMap<App, TileView>()
    val title = EditText(c, null, 0, R.style.SearchInput)
    private val count = TextView(c)

    private val from = RectF()
    private val panel = RectF()
    /** The panel as it is drawn right now. */
    val now = RectF()
    private val plate = Plate(c)
    private var top = 0
    private var bottom = 0
    private var size = 0
    private var gap = 0
    private var margin = 0
    private var columns = 4
    // Columns, gap and margin of the home screen
    private var grid = Triple(4, 0, 0)
    private var rowStep = 0f
    private val header = c.dp(64f)

    /** Milliseconds since it started to open, or left before it is shut. */
    private var t = 0f
    private var motion: ValueAnimator? = null

    // Drag
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var held: TileView? = null
    private var dragging = false
    private var hauling = false
    private var past = false
    /** A gesture that began outside of the panel and is not meant for it. */
    var onPast: (MotionEvent) -> Unit = {}
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var grabX = 0f
    private var grabY = 0f

    init {
        visibility = GONE
        setWillNotDraw(false)
        clipChildren = false
        // Takes the focus back from the name
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        title.apply {
            typeface = Skin.dots; textSize = 24f; background = null; isSingleLine = true
            setPadding(0, 0, 0, 0)
            gravity = Gravity.CENTER_VERTICAL
            filters = arrayOf(InputFilter.LengthFilter(14), InputFilter.AllCaps())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setHint(R.string.drawer)
            contentDescription = c.getString(R.string.drawer_name)
            setOnEditorActionListener { _, _, _ -> named(); true }
            setOnFocusChangeListener { _, on -> isCursorVisible = on; lift(on) }
        }
        count.apply { typeface = Skin.monoBold; textSize = 11f; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        addView(title); addView(count)
    }

    fun setInsets(t: Int, b: Int) { top = t; bottom = b }

    fun open(folder: App, from: TileView, columns: Int, gap: Int, margin: Int) {
        if (isOpen || size(folder) == 0) return
        this.folder = folder
        grid = Triple(columns, gap, margin)
        size = from.size
        val at = IntArray(2).also(from::getLocationInWindow)
        val me = IntArray(2).also((parent as View)::getLocationInWindow)
        val x = at[0] - me[0] + (from.width - size) / 2f; val y = (at[1] - me[1]).toFloat()
        this.from.set(x, y, x + size, y + size)
        apps = ArrayList(folder.folder!!.apps)
        spread()
        tiles.values.forEach(::removeView); tiles.clear()
        for (a in apps) tiles[a] = tile(a)
        title.setText(folder.label); title.setTextColor(Skin.fg); title.setHintTextColor(Skin.dim)
        title.isCursorVisible = false
        count.setTextColor(Skin.mark)
        Skin.paint(title)
        shape()
        isOpen = true
        visibility = VISIBLE
        onHide(folder.key)
        from.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        run(0f, TOTAL)
    }

    private fun tile(a: App) = TileView(context, size).also { v ->
        v.app = a
        v.setOnClickListener { v.app?.let { onOpen(it, v) } }
        v.setOnLongClickListener { lift(v); true }
        addView(v, LayoutParams(size + gap, size + TileView.labelHeight(context).toInt()))
    }

    /** The apps may have changed while the drawer is open. Null when it does not exist any more. */
    fun refresh(f: App?) {
        if (!isOpen) return
        val next = f?.folder?.apps ?: return close()
        folder = f
        if (next == apps) return
        val old = tiles.entries.associate { it.key.key to it.value }
        val was = tiles.values.associateWith { it.gx to it.gy }
        tiles.clear()
        apps = ArrayList(next)
        spread()
        for (a in next) tiles[a] = old[a.key]?.also { it.app = a } ?: tile(a)
        old.values.filter { it !in tiles.values }.forEach(::removeView)
        shape()
        for ((v, p) in was) if (v.parent === this) { val x = v.gx; val y = v.gy; v.gx = p.first; v.gy = p.second; glide(v, x, y) }
        place()
    }

    fun iconReady(app: App) { tiles[app]?.invalidate() }

    private fun size(a: App) = a.folder?.apps?.size ?: 0

    /** Three columns with room around them, or those of the home screen for a full drawer. */
    private fun spread() {
        if (apps.size > 9 || grid.first < 4) { columns = grid.first; gap = grid.second; margin = grid.third }
        else {
            columns = 3
            val w = (parent as View).width
            val step = min(w * 0.8f / 3, size * 1.75f).toInt()
            gap = step - size
            margin = (w - 3 * step) / 2 + gap / 2
        }
        for (v in tiles.values) { v.layoutParams = v.layoutParams.also { it.width = size + gap } }
    }

    /** The panel stands in the middle of the screen, wherever its tile is. */
    private fun shape() {
        val p = parent as View
        val rows = (apps.size + columns - 1) / columns
        val cell = size + TileView.labelHeight(context)
        val room = p.height - top - bottom - context.dp(32f) - header - context.dp(18f)
        rowStep = min(cell + context.dp(14f), room / max(1, rows))
        val h = header + rows * rowStep + context.dp(6f)
        val side = margin - min(context.dp(if (columns == 3) 26f else 16f), margin - context.dp(8f))
        val y = max(top + context.dp(16f), (top + p.height - bottom - h) / 2)
        panel.set(side, y, p.width - side, y + h)
        count.text = "%02d".format(Locale.ROOT, apps.size)
        val pad = context.dp(16f)
        title.layoutParams = LayoutParams((panel.width() - 2 * pad - context.dp(40f)).toInt(), header.toInt())
        count.layoutParams = LayoutParams(context.dp(40), header.toInt())
        for ((i, a) in apps.withIndex()) tiles[a]?.let { v -> v.gx = slotX(i); v.gy = slotY(i) }
    }

    private fun slotX(i: Int) = margin + i % columns * (size + gap) - gap / 2f
    private fun slotY(i: Int) = panel.top + header + i / columns * rowStep

    // ---- Motion ---------------------------------------------------------------------------

    private fun run(a: Float, b: Float, end: () -> Unit = {}) {
        motion?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) { t = b; place(); end(); return }
        t = a
        place()
        // Shuts faster than it opens
        motion = animate(a, b, (abs(b - a) * if (b > a) 1f else 0.62f).toLong(), { t = it; place() }, end).apply { interpolator = LinearInterpolator() }
    }

    /** Leaves fast, goes a bit too far and comes back. */
    private fun hop(u: Float) = (u - 1).let { 1 + it * it * (2.3f * it + 1.3f) }

    private fun place() {
        val f = Skin.ease.getInterpolation(min(1f, t / GROW))
        now.set(lerp(from.left, panel.left, f), lerp(from.top, panel.top, f), lerp(from.right, panel.right, f), lerp(from.bottom, panel.bottom, f))
        val shift = raise
        now.offset(0f, shift)
        val words = ((t - 90) / 120).coerceIn(0f, 1f)
        title.translationX = now.left + context.dp(16f); title.translationY = now.top + context.dp(10f) * (1 - words)
        count.translationX = now.right - context.dp(56f); count.translationY = title.translationY
        title.alpha = words; count.alpha = words
        for ((i, a) in apps.withIndex()) {
            val v = tiles[a] ?: continue
            if (v === held && dragging) continue
            val u = ((t - 10 * min(i, 9)) / FLY).coerceIn(0f, 1f)
            val k = hop(u)
            // From the small icon it is on the tile; those that do not show there come out of the last one
            val small = TileView.slot(min(i, 3), apps.size, 1f)
            val s = min(lerp(TileView.SMALL, 1f, k), TileView.SMALL + f)
            v.pivotX = v.gapHalf() + size / 2f; v.pivotY = size / 2f
            v.scaleX = s; v.scaleY = s
            // Placed as a share of the frame, whatever its size right now, so it never leaves it
            v.translationX = now.left + now.width() * lerp(small.first, (v.gx + v.pivotX - panel.left) / panel.width(), k) - v.pivotX
            v.translationY = now.top + now.height() * lerp(small.second, (v.gy + v.pivotY - panel.top) / panel.height(), k) - v.pivotY
            v.shell = ((u - 0.08f) / 0.4f).coerceIn(0f, 1f)
            v.alpha = if (i < 4) min(1f, u * 5) else min(1f, u * 2)
            v.names = ((u - 0.55f) / 0.45f).coerceIn(0f, 1f)
        }
        invalidate()
        onProgress(f)
    }

    private fun TileView.gapHalf() = gap / 2f

    override fun onDraw(canvas: Canvas) {
        val f = Skin.ease.getInterpolation(min(1f, t / GROW))
        canvas.drawColor((Skin.bg and 0xFFFFFF) or ((f * 110).toInt() shl 24))
        plate.draw(canvas, now, Skin.tile, false)
        plate.outline(canvas, false)
    }

    fun close(animated: Boolean = true) {
        if (!isOpen) return
        named()
        isOpen = false
        raiseTo(0f)
        if (animated) run(min(t, TOTAL), 0f, ::gone) else gone()
    }

    private fun gone() {
        motion?.cancel(); t = 0f
        visibility = GONE
        onProgress(0f)
        onHide(null)
        folder = null
        held?.lifted = false; held = null; dragging = false; hauling = false
        tiles.values.forEach(::removeView); tiles.clear()
    }

    // ---- Name -----------------------------------------------------------------------------

    private var raise = 0f
    private var raising: ValueAnimator? = null

    private fun raiseTo(y: Float) {
        raising?.cancel()
        if (raise == y) return
        raising = animate(raise, y, 260, { raise = it; place() })
    }

    /** Makes room for the keyboard. */
    private fun lift(on: Boolean) = raiseTo(if (on) min(0f, top + context.dp(16f) - panel.top) else 0f)

    private fun named() {
        val f = folder ?: return
        if (title.isFocused) {
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
            requestFocus()
        }
        val s = Box.clean(title.text.toString()).uppercase()
        if (s != f.label.uppercase()) onName(f, s)
    }

    // ---- Touch ----------------------------------------------------------------------------

    private fun lift(v: TileView) {
        if (t < TOTAL) return
        held = v
        v.lifted = true
        grabX = lastX - v.translationX; grabY = lastY - v.translationY
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        v.bringToFront()
        v.app?.let { onMenu(it, v) }
    }

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        if (!hauling) gone()
        return false
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        lastX = e.x; lastY = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; held = null; dragging = false; hauling = false }
            MotionEvent.ACTION_MOVE -> if (held != null && max(abs(e.x - downX), abs(e.y - downY)) > slop) { dragging = true; onCarry(); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> held?.let { v ->
                v.lifted = false; held = null
                return true
            }
        }
        return false
    }

    @Suppress("ClickableViewAccessibility") // Going back does the same as touching outside
    override fun onTouchEvent(e: MotionEvent): Boolean {
        lastX = e.x; lastY = e.y
        if (e.actionMasked == MotionEvent.ACTION_DOWN) past = false
        else if (past) { onPast(e); return true }
        else if (isOpen && !dragging && !hauling && !title.isFocused && !now.contains(downX, downY) && max(abs(e.x - downX), abs(e.y - downY)) > slop * 2) {
            // More than a touch outside: the drawer shuts and the gesture goes to the home screen
            past = true
            close()
            MotionEvent.obtain(e.downTime, e.downTime, MotionEvent.ACTION_DOWN, downX, downY, 0).run { onPast(this); recycle() }
            onPast(e)
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> when {
                hauling -> onHaul(e.x, e.y)
                dragging -> drag(e.x, e.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> when {
                hauling -> { hauling = false; if (motion?.isRunning != true) visibility = GONE; onLand() }
                dragging -> drop()
                title.isFocused && !panel.contains(downX, downY - raise) -> named()
                !now.contains(downX, downY) && max(abs(e.x - downX), abs(e.y - downY)) < slop * 2 -> close()
            }
        }
        return true
    }

    private fun drag(x: Float, y: Float) {
        val v = held ?: return
        val a = v.app ?: return
        val out = context.dp(18f)
        if (x < now.left - out || x > now.right + out || y < now.top - out || y > now.bottom + out) { hand(a, x, y); return }
        v.translationX = x - grabX; v.translationY = y - grabY
        val col = floor((v.translationX + v.width / 2f - margin + gap / 2f) / (size + gap)).toInt().coerceIn(0, columns - 1)
        val row = floor((v.translationY + size / 2f - panel.top - header) / rowStep).toInt().coerceAtLeast(0)
        val i = (row * columns + col).coerceIn(0, apps.size - 1)
        if (apps.indexOf(a) == i) return
        apps.remove(a); apps.add(i, a)
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        for ((n, b) in apps.withIndex()) glide(tiles[b] ?: continue, slotX(n), slotY(n))
    }

    private fun glide(v: TileView, x: Float, y: Float) {
        (v.tag as? ValueAnimator)?.cancel()
        val fx = v.gx; val fy = v.gy
        if (v === held || (fx == x && fy == y)) { v.gx = x; v.gy = y; return }
        v.tag = animate(0f, 1f, 190, { v.gx = lerp(fx, x, it); v.gy = lerp(fy, y, it); place() })
    }

    private fun drop() {
        val v = held ?: return
        dragging = false; held = null
        v.lifted = false
        val i = apps.indexOf(v.app)
        v.gx = v.translationX; v.gy = v.translationY
        glide(v, slotX(i), slotY(i))
        folder?.let { onOrder(it, apps.toList()) }
    }

    /** Out of the panel: it shuts behind the app, which goes on under the finger. */
    private fun hand(a: App, x: Float, y: Float) {
        val f = folder ?: return
        apps.remove(a)
        tiles.remove(a)?.let(::removeView)
        held = null; dragging = false
        named()
        isOpen = false
        raiseTo(0f)
        // The home screen is about to be laid out again: only the panel fades
        val a0 = alpha
        motion?.cancel()
        motion = animate(1f, 0f, 200, { alpha = a0 * it; onProgress(it) }) {
            alpha = 1f; t = 0f
            visibility = if (hauling) INVISIBLE else GONE
            folder = null
            tiles.values.forEach(::removeView); tiles.clear()
        }
        hauling = true
        onHide(null)
        onTake(f, a, x, y)
    }

    private companion object {
        const val TOTAL = 290f
        const val GROW = 200f
        const val FLY = 200f
    }
}
