package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * Search, over the blurred home screen. An arrow follows the finger up from the bottom edge
 * and opens into a floating bar; under it come all apps, then everything as soon as you type.
 */
class SearchPanel(c: Context) : LinearLayout(c) {
    var onOpen: (App, View) -> Unit = { _, _ -> }
    var onMenu: (App) -> Unit = {}
    var onWeb: (String) -> Unit = {}
    var onStore: (String) -> Unit = {}
    var onMusic: (String) -> Unit = {}
    /** True when what is behind gets blurred: the veil can be lighter. */
    var blurred = false
        set(v) { field = v; invalidate() }
    /** 0 = hidden, 1 = fully open. */
    var onProgress: (Float) -> Unit = {}
    var isOpen = false; private set
    lateinit var finder: Finder
    val results = Results(c).apply {
        visibility = GONE
        onOpen = { a, v -> this@SearchPanel.onOpen(a, v) }
        onMenu = { this@SearchPanel.onMenu(it) }
        logo = { s -> this@SearchPanel.logo(s) }
    }
    /** The app whose icon stands for a source. */
    var logo: (Section) -> App? = { null }
    private var sections = emptyList<Section>()

    /** While choosing what goes on the home screen: tells whether an app is there. */
    private var picked: ((App) -> Boolean)? = null
    var onPick: (App) -> Unit = {}

    private val title = TextView(c)
    private val count = TextView(c)
    private val input = EditText(c, null, 0, R.style.SearchInput)
    private val box = Box(c)
    private val grid = GridView(c)
    private val empty = TextView(c)
    private val web = button(R.string.web) { onWeb(query()) }
    private val store = button(R.string.store) { onStore(query()) }
    private val music = button(R.string.music) { onMusic(query()) }
    private val outside = LinearLayout(c)
    private val head = LinearLayout(c)
    private val body = FrameLayout(c)
    private val clear = object : View(c) {
        private val paint = Paint()
        override fun onDraw(canvas: Canvas) { paint.color = Skin.fg; Glyph.MISSED.draw(canvas, width / 2f, height / 2f, context.dp(12f), paint) }
    }
    private val adapter = Tiles()
    private var tile = c.dp(70)
    private var all = emptyList<App>()
    private var shown = emptyList<App>()
    private var motion: ValueAnimator? = null

    init {
        orientation = VERTICAL
        visibility = GONE
        isClickable = true
        setWillNotDraw(false)
        val m = c.dp(26)

        clipChildren = false
        title.apply { setText(R.string.cd_home); text = text.toString().uppercase(); typeface = Skin.dots; textSize = 34f; includeFontPadding = false }
        count.apply { typeface = Skin.monoBold; textSize = 11f; gravity = Gravity.CENTER }
        head.addView(title, LayoutParams(0, -2, 1f))
        head.visibility = GONE
        addView(head, LayoutParams(-1, -2).apply { setMargins(m, c.dp(24), m, 0) })

        input.apply {
            typeface = Skin.dots
            textSize = 24f
            setHint(R.string.hint)
            background = null
            contentDescription = c.getString(R.string.search)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(60))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(c.dp(16), 0, c.dp(52), c.dp(2))
            gravity = Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
            setOnEditorActionListener { _, _, _ ->
                val app = shown.firstOrNull()
                val hit = sections.firstOrNull()?.hits?.firstOrNull()
                if (query().isNotEmpty() && picked == null) when {
                    app != null -> onOpen(app, this)
                    hit != null -> { keyboard(false); hit.go() }
                    else -> onWeb(query())
                }
                true
            }
        }
        box.addView(input, FrameLayout.LayoutParams(-1, -1))
        box.addView(count, FrameLayout.LayoutParams(c.dp(56), -1, Gravity.END))
        clear.apply { visibility = GONE; contentDescription = c.getString(R.string.clear); setOnClickListener { input.text.clear() } }
        box.addView(clear, FrameLayout.LayoutParams(c.dp(56), -1, Gravity.END))
        addView(box, LayoutParams(-1, c.dp(58)).apply { setMargins(m, c.dp(18), m, 0) })

        grid.apply {
            adapter = this@SearchPanel.adapter
            verticalSpacing = c.dp(16)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = android.graphics.drawable.ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: AbsListView?, state: Int) {
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) keyboard(false)
                }
                override fun onScroll(v: AbsListView?, a: Int, b: Int, d: Int) {}
            })
        }
        empty.apply { setText(R.string.nothing); typeface = Skin.dots; textSize = 52f; gravity = Gravity.CENTER; visibility = GONE }
        body.addView(grid, FrameLayout.LayoutParams(-1, -1))
        results.setOnScrollChangeListener { _, _, y, _, old -> if (y > old && results.isPressed.not() && dragging) keyboard(false) }
        body.addView(results, FrameLayout.LayoutParams(-1, -1))
        body.addView(empty, FrameLayout.LayoutParams(-1, -1))
        addView(body, LayoutParams(-1, 0, 1f))

        outside.addView(web, LayoutParams(0, c.dp(48), 1f).apply { marginEnd = c.dp(14) })
        outside.addView(store, LayoutParams(0, c.dp(48), 1f))
        outside.addView(music, LayoutParams(0, c.dp(48), 1f).apply { marginStart = c.dp(14) })
        results.footer = outside
        applySkin()
    }

    fun applySkin() {
        title.setTextColor(Skin.fg)
        input.setTextColor(Skin.fg)
        input.setHintTextColor(Skin.dim)
        count.setTextColor(Skin.mark)
        empty.setTextColor(Skin.dim)
        for (b in listOf(web, store, music)) b.setTextColor(Skin.fg)
        adapter.notifyDataSetChanged()
        // Everything is drawn again in the new colours
        results.clear()
        if (query().isNotEmpty()) present()
        invalidate()
    }

    fun setTile(size: Int, columns: Int, gap: Int, margin: Int) {
        tile = size
        val side = margin - gap / 2
        grid.setPadding(side, context.dp(18), side, context.dp(18))
        grid.numColumns = columns
        results.tile = size
        results.columns = columns
        results.setPadding(context.dp(26), context.dp(18), context.dp(26), context.dp(18))
        adapter.notifyDataSetChanged()
    }

    fun setApps(apps: List<App>) { all = apps; refresh() }

    fun iconReady(app: App) {
        for (i in 0 until grid.childCount) (grid.getChildAt(i) as TileView).let { if (it.app === app) it.invalidate() }
        results.iconReady(app)
    }

    private fun query() = input.text.toString().trim()

    /** Shows what is left of the old results if the new ones take too long. */
    private val late = Runnable { present() }

    private fun refresh() {
        val chosen = picked
        val typed = query().isNotEmpty()
        removeCallbacks(late)
        shown = if (chosen != null) Search.filter(all, query()) { it.search }
        else Search.apps(all, query(), { it.search }, { it.kind }, { it.component.packageName }, { finder.boost(it.key) })
        val everything = typed && chosen == null
        swap(grid, !everything)
        swap(results, everything)
        clear.visibility = if (typed) VISIBLE else GONE
        count.visibility = if (typed) GONE else VISIBLE
        count.text = "%03d".format(if (chosen == null) shown.size else all.count(chosen))
        swap(empty, false)
        if (!everything) {
            adapter.notifyDataSetChanged()
            grid.setSelection(0)
            sections = emptyList()
            finder.find("", all) { _, _ -> }
            return
        }
        // Until the answer comes, keep what still matches
        val q = Search.normalize(query())
        val old = sections.filter { it.kind != Section.Kind.CALC }
            .map { s -> Section(s.kind, s.title, s.hits.filter { Search.rank(Search.normalize(it.title + if (s.kind == Section.Kind.SPOTIFY) " " + it.sub else ""), q) in 0..4 }, s.home) }.filter { it.hits.isNotEmpty() }
        sections = old
        postDelayed(late, 90)
        finder.find(query(), all) { found, done ->
            removeCallbacks(late)
            // Files and songs take longer than the rest: until then the old ones stay
            sections = if (done) found else found.map { s ->
                val more = old.firstOrNull { it.kind == s.kind }?.hits.orEmpty().filter { o -> s.hits.none { it.title == o.title && it.sub == o.sub } }
                if (s.kind == Section.Kind.SPOTIFY && more.isNotEmpty()) Section(s.kind, s.title, s.hits + more, s.home) else s
            } + old.filter { o -> o.kind >= Section.Kind.SPOTIFY && found.none { it.kind == o.kind } }
            present()
            swap(empty, done && shown.isEmpty() && found.isEmpty() && finder.missing().isEmpty())
        }
    }

    /** Shows or hides one of the layers under the bar. */
    private fun swap(v: View, on: Boolean) {
        if (on == (v.tag != false && v.visibility == VISIBLE)) return
        v.tag = on
        v.animate().cancel()
        if (!isOpen) { v.alpha = 1f; v.visibility = if (on) VISIBLE else GONE; if (v === results && !on) results.clear(); return }
        if (on && v.visibility != VISIBLE) { v.alpha = 0f; v.visibility = VISIBLE }
        v.animate().alpha(if (on) 1f else 0f).setDuration(140).withEndAction { if (!on) { v.visibility = GONE; if (v === results) results.clear() } }
    }

    private fun present() {
        music.visibility = if (Spotify.PACKAGE in finder.installed) VISIBLE else GONE
        results.show(query(), shown, sections, finder.missing())
    }

    /** Access to a source has changed. */
    fun sourcesChanged() {
        finder.prepare()
        if (isOpen && query().isNotEmpty()) refresh()
    }

    // ---- Motion ---------------------------------------------------------------------------

    /** How far open: everything on screen follows from this one number. */
    private var progress = 0f

    private fun appear() {
        if (visibility == VISIBLE) return
        input.text.clear()
        visibility = VISIBLE
        finder.prepare()
        move(0f)
    }

    fun drag(distance: Float) {
        motion?.cancel()
        appear()
        move(distance / (span() * REACH))
        val armed = distance > span() * ENOUGH
        if (armed != box.armed) { box.armed = armed; if (armed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    fun release(distance: Float, velocity: Float) {
        val fling = context.dp(400f)
        if (velocity < -fling || (velocity < fling && distance > span() * ENOUGH)) open() else close()
    }

    /** Opens the full list to tick the apps of the home screen. */
    fun pick(isPlaced: (App) -> Boolean) {
        picked = isPlaced
        head.visibility = VISIBLE
        refresh()
        open()
    }

    fun open() {
        appear()
        isOpen = true
        motion?.cancel()
        // The same speed whether the finger did most of the way or none
        motion = animate(progress, 1f, 280 + (200 * (1 - progress)).toLong(), ::move) { if (picked == null) { input.requestFocus(); keyboard(true) } }
    }

    fun close(animated: Boolean = true) {
        motion?.cancel()
        isOpen = false
        box.armed = false
        if (visibility != VISIBLE) return
        keyboard(false)
        input.clearFocus()
        fun done() {
            move(0f)
            visibility = GONE
            if (picked != null) { picked = null; head.visibility = GONE; refresh() }
        }
        if (animated) motion = animate(progress, 0f, 120 + (160 * progress).toLong(), ::move, ::done) else done()
    }

    private fun span() = (parent as View).height.toFloat()

    /** First the arrow rises, then it opens into the bar, then the rest comes up under it. */
    private fun move(p: Float) {
        progress = p.coerceIn(0f, 1f)
        fun part(from: Float, to: Float) = ((progress - from) / (to - from)).coerceIn(0f, 1f)
        val place = if (box.top > 0) box.top.toFloat() else context.dp(60f)
        // From just under the screen; it slows down as it gets to its place
        val left = 1 - part(0f, 0.78f)
        box.translationY = (span() - place + context.dp(10f)) * left * left.pow(0.25f)
        box.plate = part(0.42f, 0.66f)
        box.open = part(0.6f, 1f).let { it * it * (3 - 2 * it) }
        val inside = part(0.8f, 1f)
        for (v in listOf(input, count, clear)) v.alpha = inside
        val rest = part(0.66f, 1f)
        for (v in listOf(body, head)) { v.alpha = rest; v.translationY = context.dp(36f) * (1 - rest) }
        invalidate()
        onProgress(progress)
    }

    fun keyboard(show: Boolean) {
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (show) imm.showSoftInput(input, 0) else imm.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onDraw(canvas: Canvas) {
        val most = if (blurred) 0.5f else 0.93f
        canvas.drawColor((Skin.bg and 0xFFFFFF) or ((progress * most * 255).toInt() shl 24))
    }

    // ---- Pull down to close ---------------------------------------------------------------

    private var downX = 0f
    private var downY = 0f
    private var tracker: VelocityTracker? = null
    private val slop = ViewConfiguration.get(c).scaledTouchSlop

    private var dragging = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        dragging = e.actionMasked == MotionEvent.ACTION_MOVE
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - downY
                if (dy > slop && dy > abs(e.x - downX) && (downY < box.bottom || !(if (results.visibility == VISIBLE) results else grid).canScrollVertically(-1))) {
                    downY = e.y
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = tracker ?: VelocityTracker.obtain().also { tracker = it }
        v.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = e.y
            MotionEvent.ACTION_MOVE -> { motion?.cancel(); move(1 - max(0f, e.y - downY) / (span() * REACH)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.computeCurrentVelocity(1000)
                if (v.yVelocity > context.dp(500f) || progress < 0.7f) close()
                else if (progress < 1f) motion = animate(progress, 1f, 180, ::move)
                v.recycle()
                tracker = null
            }
        }
        return true
    }

    // ---- Pieces ---------------------------------------------------------------------------

    private fun button(text: Int, action: () -> Unit) = object : TextView(context) {
        private val area = RectF()
        private val plate = Plate(context)
        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            plate.draw(canvas, area, Skin.tile, isPressed)
            plate.outline(canvas, false)
            super.onDraw(canvas)
        }
        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    }.apply {
        setText(text); typeface = Skin.monoBold; textSize = 12f; gravity = Gravity.CENTER
        setOnClickListener { action() }
    }

    /** The arrow, which turns into the bar. */
    private class Box(c: Context) : FrameLayout(c) {
        /** 0 = the arrow alone, 1 = a square around it. */
        var plate = 0f
            set(v) { field = v; invalidate() }
        /** 0 = a square, 1 = the whole bar. */
        var open = 0f
            set(v) { field = v; invalidate() }
        /** Far enough to open when released. */
        var armed = false
            set(v) { field = v; invalidate() }
        private val area = RectF()
        private val frame = Plate(context)
        private val paint = Paint()

        init { setWillNotDraw(false) }

        /** What is written in the bar never sticks out of it while it opens. */
        override fun dispatchDraw(canvas: Canvas) {
            if (open <= 0f) return
            val half = lerp(height.toFloat(), width.toFloat(), open) / 2
            val save = canvas.save()
            canvas.clipRect(width / 2f - half, 0f, width / 2f + half, height.toFloat())
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)
        }

        override fun onDraw(canvas: Canvas) {
            val half = lerp(height.toFloat(), width.toFloat(), open) / 2
            if (plate > 0f) {
                val soft = if (plate < 1f) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (plate * 255).toInt()) else canvas.save()
                area.set(width / 2f - half, 0f, width / 2f + half, height.toFloat())
                frame.draw(canvas, area, Skin.tile, false)
                frame.outline(canvas, false)
                canvas.restoreToCount(soft)
            }
            val sign = 1 - (open * 2.5f).coerceAtMost(1f)
            if (sign <= 0f) return
            val size = context.dp(20f)
            paint.color = if (armed) Skin.mark else Skin.fg
            paint.alpha = (sign * 255).toInt()
            Glyph.UP.draw(canvas, width / 2f, height / 2f, size, paint)
            // Pixels left behind while it rises
            val q = max(1f, Math.round(size / 9f).toFloat())
            for (i in 0 until 4) {
                paint.alpha = ((1 - plate) * sign * (0.5f - i * 0.12f) * 255).toInt()
                val y = height / 2f + q * (6.5f + i * 3)
                canvas.drawRect(width / 2f - q * 1.5f, y, width / 2f + q * 1.5f, y + q * 1.5f, paint)
            }
        }
    }

    private inner class Tiles : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = old as TileView? ?: TileView(context, tile)
            val a = shown[i]
            v.size = tile
            if (v.app !== a) v.app = a
            val chosen = picked
            v.highlighted = i == 0 && query().isNotEmpty() && chosen == null
            v.marked = chosen?.invoke(a) == true
            v.alpha = if (chosen == null || v.marked) 1f else 0.45f
            v.layoutParams = AbsListView.LayoutParams(-1, tile + TileView.labelHeight(context).toInt())
            v.setOnClickListener {
                if (picked == null) onOpen(a, v) else {
                    onPick(a)
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    this@SearchPanel.count.text = "%03d".format(all.count(picked!!))
                    notifyDataSetChanged()
                }
            }
            v.setOnLongClickListener { onMenu(a); true }
            v.invalidate()
            return v
        }
    }

    private companion object {
        /** Share of the screen the finger travels to open search fully, and at least. */
        const val REACH = 0.55f
        const val ENOUGH = 0.11f
    }
}
