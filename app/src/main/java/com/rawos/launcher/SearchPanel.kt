package com.rawos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Choreographer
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
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.sin

/**
 * Search, over the blurred home screen. An arrow follows the finger up from the bottom edge
 * and opens into a floating bar that stays there, under the thumb, with all apps behind it.
 * Touch it and it widens and rides up on the keyboard; press enter and it comes back down
 * to leave the screen to the results.
 */
class SearchPanel(c: Context) : FrameLayout(c) {
    // Hidden it keeps its place and its apps, ready to come: see INVISIBLE below
    var onOpen: (App, View) -> Unit = { _, _ -> }
    var onMenu: (App, TileView) -> Unit = { _, _ -> }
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
        onMenu = { a, v -> this@SearchPanel.onMenu(a, v) }
        logo = { s -> this@SearchPanel.logo(s) }
    }
    /** The app whose icon stands for a source. */
    var logo: (Section) -> App? = { null }
    private var sections = emptyList<Section>()

    /** While choosing what goes on the home screen: tells whether an app is there. */
    private var picked: ((App) -> Boolean)? = null
    private var taken: ((App) -> Unit)? = null
    var onPick: (App) -> Unit = {}

    private val title = TextView(c)
    private val count = TextView(c)
    private val input = EditText(c, null, 0, R.style.SearchInput)
    private val box = Bar(c)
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
    /** Softens what scrolls behind the bar. */
    private val fade = object : View(c) {
        private val paint = Paint()
        private var tone = 0
        override fun onDraw(canvas: Canvas) {
            if (tone != Skin.bg || paint.shader == null) {
                tone = Skin.bg
                paint.shader = LinearGradient(0f, 0f, 0f, 1f, tone and 0xFFFFFF, tone, Shader.TileMode.CLAMP)
            }
            val save = canvas.save()
            canvas.scale(1f, height.toFloat())
            // Goes on below, for when the bar is on its way up or down
            canvas.drawRect(0f, 0f, width.toFloat(), 4f, paint)
            canvas.restoreToCount(save)
        }
    }
    private var side = 0
    private val adapter = Tiles()
    private var tile = c.dp(70)
    private var all = emptyList<App>()
    private var shown = emptyList<App>()
    private var motion: ValueAnimator? = null

    init {
        visibility = INVISIBLE
        isClickable = true
        setWillNotDraw(false)
        val m = c.dp(26)

        clipChildren = false
        title.apply { setText(R.string.cd_home); text = text.toString().uppercase(); typeface = Skin.dots; textSize = 34f; includeFontPadding = false }
        count.apply { typeface = Skin.monoBold; textSize = 11f; gravity = Gravity.CENTER }
        head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        head.visibility = GONE

        input.apply {
            typeface = Skin.dots
            textSize = 24f
            setHint(R.string.hint)
            background = null
            contentDescription = c.getString(R.string.search)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(60))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(c.dp(16), 0, c.dp(52), c.dp(2))
            gravity = Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
            setOnEditorActionListener { _, _, _ ->
                if (query().isNotEmpty() && picked == null && shown.isEmpty() && sections.isEmpty()) onWeb(query())
                else { box.sweep(); keyboard(false) }
                true
            }
            // Also brings the keyboard back when the field never lost the focus
            setOnClickListener { keyboard(true) }
            setOnTouchListener { _, e ->
                // The short bar is not as wide as the field
                val x = e.x + translationX
                if (!lifted && (x < box.edge() || x > box.width - box.edge())) return@setOnTouchListener true
                if (!lifted && e.actionMasked == MotionEvent.ACTION_UP) keyboard(true)
                false
            }
        }
        box.addView(input, FrameLayout.LayoutParams(-1, -1))
        box.addView(count, FrameLayout.LayoutParams(c.dp(56), -1, Gravity.END))
        clear.apply { visibility = GONE; contentDescription = c.getString(R.string.clear); setOnClickListener { input.text.clear() } }
        box.addView(clear, FrameLayout.LayoutParams(c.dp(56), -1, Gravity.END))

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
        addView(body, LayoutParams(-1, -1))
        addView(fade, LayoutParams(-1, c.dp(BAR + 2 * FLOAT + 56), Gravity.BOTTOM))
        addView(head, LayoutParams(-1, -2).apply { setMargins(m, c.dp(24), m, 0) })
        addView(box, LayoutParams(-1, c.dp(BAR), Gravity.BOTTOM).apply { setMargins(m, 0, m, c.dp(FLOAT)) })

        outside.addView(web, LinearLayout.LayoutParams(0, c.dp(48), 1f).apply { marginEnd = c.dp(14) })
        outside.addView(store, LinearLayout.LayoutParams(0, c.dp(48), 1f))
        outside.addView(music, LinearLayout.LayoutParams(0, c.dp(48), 1f).apply { marginStart = c.dp(14) })
        results.footer = outside
        applySkin()
    }

    fun applySkin() {
        title.setTextColor(Skin.fg)
        input.setTextColor(Skin.fg)
        input.setHintTextColor(Skin.dim)
        Skin.paint(input)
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
        side = margin - gap / 2
        grid.numColumns = columns
        results.tile = size
        results.columns = columns
        makeRoom()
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
        follow()
        count.visibility = if (typed) GONE else VISIBLE
        count.text = "%03d".format(if (chosen == null) shown.size else all.count(chosen))
        swap(empty, false)
        if (!everything) {
            adapter.show(shown)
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

    private val prepare = Runnable { finder.prepare() }

    /** Goes once through everything while nobody looks, so that the first time is not the slowest. */
    fun warm() {
        if (visibility == VISIBLE || width == 0 || shown.isEmpty()) return
        val paper = android.graphics.Picture()
        for (p in listOf(0.2f, 0.6f, 1f)) { move(p, false); draw(paper.beginRecording(width, height)); paper.endRecording() }
        move(0f, false)
    }

    private fun appear() {
        if (visibility == VISIBLE) return
        visibility = VISIBLE
        settle()
        // The finger first: reading the contacts and the files can wait until the apps are there
        removeCallbacks(prepare); postDelayed(prepare, 500)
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
    fun pick(isPlaced: (App) -> Boolean) = sort(R.string.cd_home) { picked = isPlaced }

    /** Opens the full list to take a single app from it. */
    fun choose(what: Int, done: (App) -> Unit) = sort(what) { picked = { true }; taken = done }

    private fun sort(what: Int, with: () -> Unit) {
        taken = null
        with()
        title.text = context.getString(what).uppercase()
        head.visibility = VISIBLE
        makeRoom()
        refresh()
        open()
    }

    fun open() {
        appear()
        isOpen = true
        motion?.cancel()
        follow()
        // The same speed whether the finger did most of the way or none
        motion = animate(progress, 1f, 130 + (140 * (1 - progress)).toLong(), ::move)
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
            visibility = INVISIBLE
            removeCallbacks(prepare)
            // Everything is put back now, not when it opens again
            val was = picked != null
            if (was) { picked = null; taken = null; head.visibility = GONE; makeRoom() }
            if (query().isNotEmpty() || input.length() > 0) input.text.clear() else if (was) refresh()
            else if (grid.firstVisiblePosition > 0 || (grid.getChildAt(0)?.top ?: 0) < grid.paddingTop) grid.setSelection(0)
            settle()
        }
        if (animated) motion = animate(progress, 0f, 120 + (160 * progress).toLong(), ::move, ::done) else done()
    }

    private fun span() = (parent as View).height.toFloat()

    /** First the arrow rises, then it opens into the bar while the apps come up behind it, row by row. */
    private fun move(p: Float) = move(p, true)

    private fun move(p: Float, tell: Boolean) {
        progress = p.coerceIn(0f, 1f)
        fun part(from: Float, to: Float) = ((progress - from) / (to - from)).coerceIn(0f, 1f)
        box.plate = part(0.22f, 0.42f)
        box.open = smooth(part(0.4f, 0.95f))
        fade.alpha = part(0.4f, 0.9f)
        body.alpha = part(0.08f, 0.45f)
        head.alpha = part(0.5f, 1f)
        val rise = context.dp(150f)
        for (i in 0 until grid.childCount) {
            val row = i / max(1, grid.numColumns)
            val k = part(0.02f + row * 0.03f, 0.6f + row * 0.03f)
            grid.getChildAt(i).translationY = rise * (1 - k) * (1 - k) * (1 + row * 0.12f)
        }
        results.translationY = rise * (1 - part(0.3f, 1f))
        placeBar()
        invalidate()
        if (tell) onProgress(progress)
    }

    // ---- The bar and the keyboard ---------------------------------------------------------

    /** Space taken by the keyboard: where it will stop, and where it is right now. */
    private var raised = 0f
    private var rising = 0f
    /** The system tells every step of the keyboard, so there is no need to guess. */
    private var guided = false
    private var guess: ValueAnimator? = null
    private var navigation = 0
    /** The keyboard was asked for and may not be there yet. */
    private var wanted = false
    private val lifted get() = raised > 0 || wanted

    // Two springs: how high the bar is, and how wide
    private val lift = Spring(20f, 0.6f)
    private val breadth = Spring(17f, 0.62f)
    private var last = 0L
    private var ticking = false
    private val tick = Choreographer.FrameCallback { now -> tick(now) }

    fun setInsets(top: Int, bottom: Int, keyboard: Int) {
        if (top != paddingTop || bottom != navigation) { navigation = bottom; setPadding(0, top, 0, 0) }
        (box.layoutParams as LayoutParams).run { val b = bottom + context.dp(FLOAT); if (bottomMargin != b) { bottomMargin = b; box.requestLayout() } }
        fade.layoutParams.run { val h = bottom + context.dp(BAR + 2 * FLOAT + 56); if (height != h) { height = h; fade.requestLayout() } }
        val to = keyboard.toFloat()
        if (to != raised) {
            raised = to
            wanted = false
            if (!guided) { guess?.cancel(); guess = animate(rising, to, 260, { rising = it; placeBar() }) }
            follow()
        }
        makeRoom()
    }

    /** Before and after the steps of [keyboardAt]. */
    fun keyboardMoves(on: Boolean) { guided = on; if (on) guess?.cancel() else { rising = raised; follow() } }
    fun keyboardAt(h: Int) { rising = h.toFloat(); placeBar(); follow() }

    /** The lists end above the bar, wherever it stands. */
    private fun makeRoom() {
        val below = context.dp(BAR + 2 * FLOAT) + navigation + raised.toInt()
        val above = context.dp(if (picked != null) 76 else 14)
        if (grid.paddingBottom != below || grid.paddingLeft != side || grid.paddingTop != above) grid.setPadding(side, above, side, below)
        val m = context.dp(26)
        if (results.paddingBottom != below || results.paddingLeft != m) results.setPadding(m, above, m, below)
        if (empty.paddingBottom != below) empty.setPadding(0, 0, 0, below)
    }

    /** Sends both springs where they belong now. */
    private fun follow() {
        lift.to = raised
        breadth.to = if (lifted || picked != null || query().isNotEmpty()) 1f else 0f
        input.isCursorVisible = lifted
        if (ticking || visibility != VISIBLE) return
        if (!ValueAnimator.areAnimatorsEnabled()) { settle(); return }
        ticking = true; last = 0
        Choreographer.getInstance().postFrameCallback(tick)
    }

    private fun tick(now: Long) {
        ticking = false
        val dt = if (last == 0L) 1 / 60f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        lift.advance(dt); breadth.advance(dt)
        placeBar()
        if (lift.still(0.5f) && breadth.still(0.002f)) { lift.rest(); breadth.rest(); placeBar() }
        else { ticking = true; Choreographer.getInstance().postFrameCallback(tick) }
    }

    /** No motion: everything where it ends. */
    private fun settle() {
        Choreographer.getInstance().removeFrameCallback(tick)
        ticking = false
        lift.to = raised; breadth.to = if (lifted || picked != null || query().isNotEmpty()) 1f else 0f
        lift.rest(); breadth.rest()
        rising = raised
        placeBar()
    }

    private fun placeBar() {
        // Rides on the keyboard, hops when it stops; on the way down it lands on its own
        val up = if (raised > 0) max(rising, lift.at) else max(lift.at, -context.dp(9f))
        fun part(from: Float, to: Float) = ((progress - from) / (to - from)).coerceIn(0f, 1f)
        val left = 1 - part(0f, 0.5f)
        // While the finger pulls, the bar goes a bit further than its place, like on a string
        val string = context.dp(34f) * sin(PI * progress).toFloat()
        val under = context.dp(BAR + FLOAT + 12f) + navigation
        box.translationY = under * left * left - string - up
        fade.translationY = -up.coerceAtLeast(0f)
        val w = breadth.at
        box.wide = w
        // What is inside keeps to the edges of the bar
        val edge = box.edge()
        val k = w.coerceIn(0f, 1f)
        box.sign = 1 - k
        input.translationX = edge + context.dp(30f) * (1 - k)
        for (v in listOf(count, clear)) v.translationX = -edge
        val inside = part(0.72f, 1f)
        for (v in listOf(input, clear)) v.alpha = inside
        count.alpha = inside * smooth(k)
        box.ready = inside
        box.invalidate()
    }

    fun keyboard(show: Boolean) {
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (show) {
            if (raised == 0f && !wanted) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            removeCallbacks(prepare); if (visibility == VISIBLE) finder.prepare()
            input.requestFocus()
            imm.showSoftInput(input, 0)
        } else imm.hideSoftInputFromWindow(windowToken, 0)
        wanted = show && raised == 0f
        follow()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Choreographer.getInstance().removeFrameCallback(tick)
        ticking = false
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

    /** On its way out it is not there any more for the finger. */
    override fun dispatchTouchEvent(e: MotionEvent) = if (!isOpen && e.actionMasked == MotionEvent.ACTION_DOWN) false else super.dispatchTouchEvent(e)

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        dragging = e.actionMasked == MotionEvent.ACTION_MOVE
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - downY
                if (dy > slop && dy > abs(e.x - downX) && (downY > box.top + box.translationY || !(if (results.visibility == VISIBLE) results else grid).canScrollVertically(-1))) {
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
    private class Bar(c: Context) : FrameLayout(c) {
        /** 0 = the arrow alone, 1 = a square around it. */
        var plate = 0f
        /** 0 = a square, 1 = the bar. */
        var open = 0f
        /** 0 = the short bar at rest, 1 = as wide as the screen allows. */
        var wide = 0f
        /** Strength of the looking glass. */
        var sign = 1f
        var ready = 0f
        /** Far enough to open when released. */
        var armed = false
            set(v) { field = v; invalidate() }
        private var swept = 1f
        private val area = RectF()
        private val frame = Plate(context)
        private val paint = Paint()

        init { setWillNotDraw(false); clipChildren = false }

        private fun half() = lerp(height.toFloat(), lerp(width * 0.64f, width.toFloat(), wide), open) / 2
        /** Space between the view and the bar drawn in it. */
        fun edge() = width / 2f - half()

        /** A red square runs along the bar: the search has been sent. */
        fun sweep() { animate(0f, 1f, 520, { swept = it; invalidate() }) }

        /** What is written in the bar never sticks out of it while it opens. */
        override fun dispatchDraw(canvas: Canvas) {
            if (open <= 0f) return
            val save = canvas.save()
            canvas.clipRect(width / 2f - half(), 0f, width / 2f + half(), height.toFloat())
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)
        }

        override fun onDraw(canvas: Canvas) {
            val half = half()
            if (plate > 0f) {
                val soft = if (plate < 1f) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (plate * 255).toInt()) else canvas.save()
                area.set(width / 2f - half, 0f, width / 2f + half, height.toFloat())
                frame.draw(canvas, area, Skin.tile, false)
                if (swept < 1f) {
                    val long = half * 1.1f * sin(PI * swept).toFloat()
                    val x = lerp(area.left, area.right, swept)
                    paint.color = Skin.accent
                    canvas.drawRect(max(area.left + frame.radius, x - long), frame.face.bottom - context.dp(3f), min(area.right - frame.radius, x), frame.face.bottom, paint)
                }
                frame.outline(canvas, false)
                canvas.restoreToCount(soft)
            }
            val size = context.dp(20f)
            if (ready > 0f && sign > 0f) {
                paint.color = Skin.dim
                paint.alpha = (255 * ready * sign).toInt()
                Glyph.SEARCH.draw(canvas, width / 2f - half + context.dp(28f), frame.face.centerY(), size, paint)
            }
            val arrow = 1 - (open * 2.5f).coerceAtMost(1f)
            if (arrow <= 0f) return
            paint.color = if (armed) Skin.mark else Skin.fg
            paint.alpha = (arrow * 255).toInt()
            Glyph.UP.draw(canvas, width / 2f, height / 2f, size, paint)
            // Pixels left behind while it rises
            val q = max(1f, Math.round(size / 9f).toFloat())
            for (i in 0 until 4) {
                paint.alpha = ((1 - plate) * arrow * (0.5f - i * 0.12f) * 255).toInt()
                val y = height / 2f + q * (6.5f + i * 3)
                canvas.drawRect(width / 2f - q * 1.5f, y, width / 2f + q * 1.5f, y + q * 1.5f, paint)
            }
        }
    }

    private inner class Tiles : BaseAdapter() {
        /** Its own list: the grid may read it at any time, even hidden, and must be told of every change. */
        private var apps = emptyList<App>()
        fun show(list: List<App>) { apps = list; notifyDataSetChanged() }
        override fun getCount() = apps.size
        override fun getItem(i: Int) = apps[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, spare: View?, parent: ViewGroup): View {
            val v = spare as TileView? ?: TileView(context, tile)
            val a = apps[i]
            v.size = tile
            if (v.app !== a) v.app = a
            val chosen = picked
            if (progress == 1f) v.translationY = 0f
            v.marked = taken == null && chosen?.invoke(a) == true
            v.alpha = if (chosen == null || taken != null || v.marked) 1f else 0.45f
            // The same ones each time: the grid writes in them that the first tile was only measured so far,
            // and without that it would never join the screen, nor show its icon when it comes
            val high = tile + TileView.labelHeight(context).toInt()
            val old = v.layoutParams
            if (old == null) v.layoutParams = AbsListView.LayoutParams(-1, high) else if (old.height != high) { old.height = high; v.requestLayout() }
            v.setOnClickListener {
                val one = taken
                if (one != null) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); close(); one(a) } else if (picked == null) onOpen(a, v) else {
                    onPick(a)
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    this@SearchPanel.count.text = "%03d".format(all.count(picked!!))
                    notifyDataSetChanged()
                }
            }
            v.setOnLongClickListener { onMenu(a, v); true }
            v.invalidate()
            return v
        }
    }

    private companion object {
        /** Share of the screen the finger travels to open search fully, and at least. */
        const val REACH = 0.36f
        const val ENOUGH = 0.11f
        /** Height of the bar, and space around it. */
        const val BAR = 58
        const val FLOAT = 14
    }
}
