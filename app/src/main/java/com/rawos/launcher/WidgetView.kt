package com.rawos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** What widgets may ask of the launcher. */
interface Desk {
    val prefs: Prefs
    val torches: Torches
    val weather: Weather
    fun start(vararg intents: Intent)
    fun memento(from: View)
    fun openTasks()
    /** Asks Android for these, or opens the page where they can be given. */
    fun allow(vararg permissions: String)
    /** The settings of this widget. */
    fun setup(w: WidgetView)
    /** What it was told has changed. */
    fun saved()
    /** Leave to read notifications, and through them the music. */
    fun listen()
    fun answer(l: Letter)
}

/**
 * A widget: a plate as big as its cells, whose content arranges itself for the size it has. While it
 * is being stretched that size is any, so everything is worked out again at each drawing.
 */
abstract class WidgetView(c: Context, val spot: Spot, val desk: Desk) : FrameView(c) {
    /** Size of the plate, in pixels. */
    var gw = 0f; private set
    var gh = 0f; private set

    /** Shown in the shop: with something to see, whatever the phone knows. */
    var sample = false

    private val zones = ArrayList<Pair<RectF, () -> Unit>>()
    protected var touchX = 0f
    protected var touchY = 0f
    private val shape = Path()
    protected val pad = c.dp(12f)
    protected val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true; isLongClickable = true
        contentDescription = c.getString(spot.kind.label)
        setOnClickListener {
            val x = touchX; val y = touchY
            touchX = -1f
            zones.lastOrNull { it.first.contains(x, y) }?.second?.invoke() ?: tap()
        }
    }

    override fun frameWidth() = width
    override fun frameHeight() = height
    /** Size in cells, once it has settled. */
    open fun cells(w: Int, h: Int) {}

    fun shape(w: Float, h: Float) {
        gw = max(1f, w); gh = max(1f, h)
        measure(MeasureSpec.makeMeasureSpec(gw.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(gh.toInt(), MeasureSpec.EXACTLY))
        layout(0, 0, measuredWidth, measuredHeight)
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))

    /** Every second while the home screen is there. */
    open fun tick() = invalidate()
    /** It came back on screen. */
    open fun wake() {}
    /** Touched, but not on a [zone]. */
    protected open fun tap() = desk.setup(this)

    @SuppressLint("ClickableViewAccessibility") // The click follows, this only remembers where
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { touchX = e.x; touchY = e.y }
        return super.onTouchEvent(e)
    }

    protected abstract fun content(canvas: Canvas, w: Float, h: Float)

    final override fun drawContent(canvas: Canvas) {
        zones.clear()
        shape.rewind()
        shape.addRoundRect(frame.left, plate.depth / 2, frame.right, frame.bottom - plate.depth / 2, plate.radius, plate.radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(shape)
        content(canvas, frame.width(), frame.height())
        canvas.restoreToCount(save)
    }

    // ---- Tools ----------------------------------------------------------------------------

    protected fun dp(v: Float) = context.dp(v)
    protected fun sp(v: Float) = context.sp(v)
    protected fun str(id: Int, vararg a: Any): String = if (a.isEmpty()) context.getString(id) else context.getString(id, *a)

    /** Part of the widget with an action of its own. */
    protected fun zone(l: Float, t: Float, r: Float, b: Float, action: () -> Unit) { zones += RectF(l, t, r, b) to action }

    protected fun wide(s: String, size: Float, face: Typeface = Skin.mono): Float { pen.typeface = face; pen.textSize = size; return pen.measureText(s) }

    /** Writes [s] on the line [y]: a little smaller, then cut, when there is no [room]. Says how wide it was. */
    protected fun say(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = Skin.fg, face: Typeface = Skin.mono, align: Paint.Align = Paint.Align.LEFT, room: Float = Float.MAX_VALUE): Float {
        if (s.isEmpty() || room <= 0f) return 0f
        pen.typeface = face; pen.textSize = size; pen.color = color; pen.textAlign = align
        var t = s
        var w = pen.measureText(s)
        if (w > room) {
            pen.textSize = max(size * 0.8f, size * room / w)
            if (pen.measureText(s) > room) t = TextUtils.ellipsize(s, pen, room, TextUtils.TruncateAt.END).toString()
            w = pen.measureText(t)
        }
        canvas.drawText(t, x, y, pen)
        return w
    }

    /** The same, centred on [y] and as high as [size]: for big numbers. */
    protected fun number(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = Skin.fg, align: Paint.Align = Paint.Align.LEFT, room: Float = Float.MAX_VALUE): Float {
        pen.typeface = Skin.dots; pen.textSize = size
        pen.measureText(s).let { if (it > room) pen.textSize = size * room / it }
        pen.color = color; pen.textAlign = align
        canvas.drawText(s, x, y - (pen.ascent() + pen.descent()) / 2, pen)
        return pen.measureText(s)
    }

    protected fun glyph(canvas: Canvas, g: Glyph, x: Float, y: Float, size: Float, color: Int = Skin.fg) { ink.shader = null; ink.color = color; g.draw(canvas, x, y, size, ink) }

    /** A row of [n] squares of which [lit] are on, the last of them in colour. */
    protected fun cells(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, n: Int, lit: Float, on: Int = Skin.fg, last: Int = Skin.accent, off: Int = Skin.line) {
        val gap = min(dp(2.5f), w / n * 0.35f)
        val side = (w - (n - 1) * gap) / n
        ink.shader = null
        for (i in 0 until n) {
            ink.color = if (i >= lit) off else if (i + 1 >= lit) last else on
            canvas.drawRect(x + i * (side + gap), y, x + i * (side + gap) + side, y + h, ink)
        }
    }

    /** What to say when there is nothing to show, and what touching it does. */
    protected fun invite(canvas: Canvas, w: Float, h: Float, g: Glyph, what: String, why: String, action: () -> Unit) {
        val tall = h > dp(90f) && w > dp(90f)
        if (w < dp(90f)) glyph(canvas, g, w / 2, h / 2, dp(22f), Skin.dim)
        else if (!tall) {
            glyph(canvas, g, pad + dp(9f), h / 2, dp(18f), Skin.mark)
            say(canvas, what, pad + dp(30f), h / 2 - dp(1f), sp(12f), room = w - 2 * pad - dp(30f))
            say(canvas, why, pad + dp(30f), h / 2 + dp(13f), sp(9f), Skin.dim, room = w - 2 * pad - dp(30f))
        } else {
            glyph(canvas, g, pad + dp(9f), pad + dp(11f), dp(18f), Skin.mark)
            say(canvas, what, pad, h - pad - dp(16f), sp(13f), room = w - 2 * pad)
            say(canvas, why, pad, h - pad - dp(1f), sp(9.5f), Skin.dim, room = w - 2 * pad)
        }
        zone(0f, 0f, w, h, action)
    }

    /** Draws again in [ms], for as long as someone can see it. */
    protected fun beat(ms: Long) { if (awake && isShown && ValueAnimator.areAnimatorsEnabled()) postInvalidateDelayed(ms) }
    protected fun seconds() = SystemClock.uptimeMillis() % 3_600_000 / 1000f

    /** Reads something slow, then draws. */
    protected fun <T> fetch(read: () -> T, then: (T) -> Unit) = worker.execute {
        val v = runCatching(read).onFailure { android.util.Log.w("RawOs", "widget ${spot.kind}", it) }.getOrNull() ?: return@execute
        main.post { then(v); invalidate() }
    }

    companion object {
        /** False behind the search, the settings, the torches: nothing moves there. */
        var awake = true
        internal val worker = Executors.newSingleThreadExecutor()
        internal val main = Handler(Looper.getMainLooper())

        fun make(c: Context, s: Spot, d: Desk): WidgetView = when (s.kind) {
            Kind.CLOCK -> ClockWidget(c, s, d)
            Kind.DATE -> DateWidget(c, s, d)
            Kind.BATTERY -> BatteryWidget(c, s, d)
            Kind.WEATHER -> WeatherWidget(c, s, d)
            Kind.PHOTO -> PhotoWidget(c, s, d)
            Kind.MUSIC -> MusicWidget(c, s, d)
            Kind.MESSAGES -> MessagesWidget(c, s, d)
            Kind.AGENDA -> AgendaWidget(c, s, d)
            Kind.SCREEN -> ScreenWidget(c, s, d)
            Kind.TASKS -> TasksWidget(c, s, d)
            Kind.NOTE -> NoteWidget(c, s, d)
            Kind.TIMER -> TimerWidget(c, s, d)
            Kind.COUNT -> CountWidget(c, s, d)
            Kind.PERSON -> PersonWidget(c, s, d)
            Kind.SWITCHES -> SwitchesWidget(c, s, d)
            Kind.YEAR -> YearWidget(c, s, d)
        }
    }
}
