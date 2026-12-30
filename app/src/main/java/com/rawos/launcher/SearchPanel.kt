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

/** Full screen search that follows the finger up from the bottom edge: all apps, then everything as soon as you type. */
class SearchPanel(c: Context) : LinearLayout(c) {
    var onOpen: (App, View) -> Unit = { _, _ -> }
    var onMenu: (App) -> Unit = {}
    var onWeb: (String) -> Unit = {}
    var onStore: (String) -> Unit = {}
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
    private val outside = LinearLayout(c)
    private val adapter = Tiles()
    private var tile = c.dp(70)
    private var all = emptyList<App>()
    private var shown = emptyList<App>()
    private var motion: ValueAnimator? = null
    private val line = Paint()

    init {
        orientation = VERTICAL
        visibility = GONE
        isClickable = true
        setWillNotDraw(false)
        val m = c.dp(26)

        val head = LinearLayout(c).apply { gravity = Gravity.BOTTOM }
        title.apply { setText(R.string.search); typeface = Skin.dots; textSize = 34f; includeFontPadding = false }
        count.apply { typeface = Skin.monoBold; textSize = 11f; setTextColor(Skin.RED); setPadding(0, 0, 0, c.dp(6)) }
        head.addView(title, LayoutParams(0, -2, 1f))
        head.addView(count)
        addView(head, LayoutParams(-1, -2).apply { setMargins(m, c.dp(24), m, c.dp(12)) })

        input.apply {
            typeface = Skin.dots
            textSize = 26f
            background = null
            contentDescription = c.getString(R.string.search)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(60))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(c.dp(14), 0, c.dp(14), 0)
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
        addView(box, LayoutParams(-1, c.dp(60)).apply { setMargins(m, 0, m, 0) })

        val body = FrameLayout(c)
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
        results.footer = outside
        applySkin()
    }

    fun applySkin() {
        setBackgroundColor(Skin.bg)
        title.setTextColor(Skin.fg)
        input.setTextColor(Skin.fg)
        empty.setTextColor(Skin.dim)
        for (b in listOf(web, store)) b.setTextColor(Skin.fg)
        adapter.notifyDataSetChanged()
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

    private fun refresh() {
        val chosen = picked
        val typed = query().isNotEmpty()
        shown = if (chosen != null) Search.filter(all, query()) { it.search }
        else Search.apps(all, query(), { it.search }, { it.kind }, { it.component.packageName })
        val everything = typed && chosen == null
        grid.visibility = if (everything) GONE else VISIBLE
        results.visibility = if (everything) VISIBLE else GONE
        count.text = "%03d".format(if (chosen == null) shown.size else all.count(chosen))
        empty.visibility = GONE
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        if (!everything) { sections = emptyList(); if (::finder.isInitialized) finder.find("", all) { _, _ -> }; return }
        // Until the answer comes, keep what still matches
        val q = Search.normalize(query())
        val old = sections.filter { it.kind != Section.Kind.CALC }
            .map { s -> Section(s.kind, s.title, s.hits.filter { Search.rank(Search.normalize(it.title), q) in 0..4 }, s.home) }.filter { it.hits.isNotEmpty() }
        sections = old
        present()
        finder.find(query(), all) { found, done ->
            // Files take longer than the rest
            sections = if (done) found else found + old.filter { it.kind >= Section.Kind.FILES }
            present()
            empty.visibility = if (done && shown.isEmpty() && found.isEmpty() && finder.missing().isEmpty()) VISIBLE else GONE
        }
    }

    private fun present() {
        count.text = "%03d".format(shown.size + sections.sumOf { it.hits.size })
        results.show(query(), shown, sections, finder.missing())
    }

    /** Access to a source has changed. */
    fun sourcesChanged() {
        finder.prepare()
        if (isOpen && query().isNotEmpty()) refresh()
    }

    // ---- Motion ---------------------------------------------------------------------------

    fun drag(distance: Float) {
        motion?.cancel()
        if (visibility != VISIBLE) { input.text.clear(); visibility = VISIBLE; finder.prepare() }
        // Moves a little faster than the finger: half a screen is enough
        shift(max(0f, span() - distance * 1.6f))
    }

    fun release(distance: Float, velocity: Float) {
        val fling = context.dp(400f)
        if (velocity < -fling || (velocity < fling && distance > span() * 0.11f)) open() else close()
    }

    /** Opens the full list to tick the apps of the home screen. */
    fun pick(isPlaced: (App) -> Boolean) {
        picked = isPlaced
        title.setText(R.string.cd_home)
        title.text = title.text.toString().uppercase()
        refresh()
        open()
    }

    fun open() {
        if (visibility != VISIBLE) { input.text.clear(); visibility = VISIBLE; shift(span()); finder.prepare() }
        isOpen = true
        motion?.cancel()
        motion = animate(translationY, 0f, 260, ::shift) { if (picked == null) { input.requestFocus(); keyboard(true) } }
    }

    fun close(animated: Boolean = true) {
        motion?.cancel()
        isOpen = false
        if (visibility != VISIBLE) return
        keyboard(false)
        input.clearFocus()
        fun done() {
            shift(span())
            visibility = GONE
            if (picked != null) { picked = null; title.setText(R.string.search); refresh() }
        }
        if (animated) motion = animate(translationY, span(), 220, ::shift, ::done) else done()
    }

    private fun span() = (parent as View).height.toFloat()

    private fun shift(y: Float) {
        translationY = y
        onProgress(1 - y / max(1f, span()))
    }

    fun keyboard(show: Boolean) {
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (show) imm.showSoftInput(input, 0) else imm.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onDraw(canvas: Canvas) {
        // A row of squares marks the edge you are pulling
        line.color = Skin.dim
        val q = context.dp(5f)
        for (i in -2..2) {
            if (i == 0) line.color = Skin.RED else line.color = Skin.dim
            val x = width / 2f + i * q * 2.2f - q / 2
            canvas.drawRect(x, paddingTop + context.dp(6f), x + q, paddingTop + context.dp(6f) + q, line)
        }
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
                if (dy > slop && dy > abs(e.x - downX) && (downY < grid.top + box.bottom || !(if (results.visibility == VISIBLE) results else grid).canScrollVertically(-1))) {
                    downY = e.rawY
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = tracker ?: VelocityTracker.obtain().also { tracker = it }
        // The panel moves with the finger, so measure in screen coordinates
        MotionEvent.obtain(e).run { setLocation(e.rawX, e.rawY); v.addMovement(this); recycle() }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = e.rawY
            MotionEvent.ACTION_MOVE -> { motion?.cancel(); shift(max(0f, e.rawY - downY)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.computeCurrentVelocity(1000)
                if (v.yVelocity > context.dp(500f) || translationY > height * 0.25f) close()
                else if (translationY > 0f) motion = animate(translationY, 0f, 180, ::shift)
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

    private class Box(c: Context) : FrameLayout(c) {
        private val area = RectF()
        private val plate = Plate(context)
        init { setWillNotDraw(false) }
        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            plate.draw(canvas, area, Skin.tile, false)
            plate.outline(canvas, false)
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
}
