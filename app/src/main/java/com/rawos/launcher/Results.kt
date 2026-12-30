package com.rawos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** Search results: one card per source, apps first. Cards are kept from one letter to the next. */
class Results(c: Context) : ScrollView(c) {
    var tile = c.dp(70)
    var columns = 4
    var onOpen: (App, View) -> Unit = { _, _ -> }
    var onMenu: (App) -> Unit = {}
    /** Opens the app a card belongs to. */
    var onHome: (Section) -> Unit = {}
    /** Asks for access to a source, or to all of them. */
    var onAllow: (Finder.Source?) -> Unit = {}
    /** The app whose icon stands for a card. */
    var logo: (Section) -> App? = { null }

    /** Comes after the last card. */
    var footer: View? = null

    private val column = Flow(c).apply { rowGap = c.dp(12); opens = true }
    private val pictures = Pictures(c)
    private var query = ""
    private val expanded = HashSet<String>()
    private var again: () -> Unit = {}

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
        addView(column, LayoutParams(-1, -2))
    }

    fun show(query: String, apps: List<App>, sections: List<Section>, missing: List<Finder.Source>) {
        if (query != this.query) { expanded.clear(); scrollTo(0, 0) }
        this.query = query
        again = { show(query, apps, sections, missing) }
        val cards = ArrayList<Flow.Item>()
        if (apps.isNotEmpty()) cards += Flow.Item("apps", make = { Card(context).apply { setPadding(context.dp(6), context.dp(16), context.dp(6), context.dp(8)) } }) { apps(it as Card, apps) }
        for (s in sections) cards += Flow.Item(s.kind.name + s.title, make = { Card(context) }) { card(it as Card, s) }
        if (missing.isNotEmpty()) cards += Flow.Item("sources", make = { Card(context) }) { sources(it as Card, missing) }
        footer?.let { f -> cards += Flow.Item("footer", make = { f }) }
        column.set(cards)
    }

    /** The next results start from nothing. */
    fun clear() { column.clear(); query = "" }

    fun iconReady(app: App) { each(column) { if (it is TileView && it.app === app || it is FaceView && it.isLogo) it.invalidate() } }

    private fun each(g: ViewGroup, f: (View) -> Unit) {
        for (i in 0 until g.childCount) g.getChildAt(i).let { f(it); if (it is ViewGroup) each(it, f) }
    }

    fun stop() = pictures.stop()

    // ---- Cards ----------------------------------------------------------------------------

    private fun apps(card: Card, apps: List<App>) {
        card.columns = columns
        card.set(apps.take(columns * 2).map { a ->
            Flow.Item(a.key, wide = false, make = {
                TileView(context, tile).apply {
                    app = a
                    layoutParams = ViewGroup.LayoutParams(-1, tile + TileView.labelHeight(context).toInt() + context.dp(8))
                    setOnLongClickListener { onMenu(a); true }
                }
            }) { v ->
                (v as TileView).marks = Search.marks(a.label, query)
                v.highlighted = a === apps.first()
                v.setOnClickListener { onOpen(a, v) }
                v.invalidate()
            }
        })
    }

    private fun card(card: Card, s: Section) {
        val key = s.kind.name + s.title
        val open = key in expanded
        val gallery = s.kind == Section.Kind.GALLERY
        val few = if (gallery) 3 else 4
        val shown = if (open) s.hits else s.hits.take(few)
        if (gallery) { card.columns = 3; card.gap = context.dp(10); card.rowGap = context.dp(10) }

        val head = Flow.Item("head", make = { Head(context, logo(s), pictures) }) { v ->
            (v as Head).title.text = if (s.home.isEmpty()) s.title.uppercase() else "${s.title.uppercase()} ›"
            if (s.home.isNotEmpty()) v.setOnClickListener { onHome(s) }
            v.more.visibility = if (s.hits.size > few) VISIBLE else GONE
            v.more.text = if (open) "–" else "+${s.hits.size - few}"
            v.more.setOnClickListener { if (open) expanded -= key else expanded += key; again() }
        }
        card.set(listOf(head) + if (gallery) shown.map { h ->
            Flow.Item((h.face as Face.Picture).uri.toString(), wide = false, make = { FaceView(context, h.face, pictures) }) { v ->
                v.contentDescription = h.title
                v.setOnClickListener { h.go() }
            }
        } else rows(shown, query))
    }

    private fun rows(hits: List<Hit>, query: String) = hits.map { h ->
        // A sum or a number changes with each letter: the same row shows the next one
        Flow.Item(if (h.face == null) "sum" else h.title + "\n" + h.sub, make = { Row(context, h, pictures) }) { (it as Row).show(h, query) }
    }

    private fun sources(card: Card, missing: List<Finder.Source>) {
        val plus = Face.Sign(Glyph.PLUS)
        val rows = missing.map { s -> Hit(context.getString(s.label), context.getString(if (s.linked) R.string.connect else R.string.allow), 0, plus) { onAllow(s) } }.toMutableList()
        if (missing.count { !it.linked } > 1) rows.add(0, Hit(context.getString(R.string.src_all), context.getString(R.string.src_hint), 0, plus) { onAllow(null) })
        val head = Flow.Item("head", make = { Head(context, null, pictures).apply { title.setText(R.string.s_sources); title.text = title.text.toString().uppercase() } })
        card.set(listOf(head) + rows(rows, ""))
    }

    // ---- Pieces ---------------------------------------------------------------------------

    /** Name and icon of a source, and how much more it has. */
    private class Head(c: Context, logo: App?, pictures: Pictures) : LinearLayout(c) {
        val title = TextView(c).apply {
            typeface = Skin.dots; textSize = 20f; setTextColor(Skin.fg); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        }
        val more = TextView(c).apply {
            contentDescription = c.getString(R.string.expand)
            typeface = Skin.monoBold; textSize = 12f; setTextColor(Skin.mark); gravity = Gravity.CENTER
            minWidth = c.dp(48); minHeight = c.dp(48); visibility = GONE
        }
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(48)
            if (logo != null) addView(FaceView(c, Face.Logo { logo.icon }, pictures), LayoutParams(c.dp(26), c.dp(26)).apply { marginEnd = c.dp(12) })
            addView(title, LayoutParams(0, -2, 1f))
            addView(more)
        }
    }

    private class Card(c: Context) : Flow(c) {
        private val area = RectF()
        private val plate = Plate(c)
        init {
            setWillNotDraw(false)
            setPadding(c.dp(16), c.dp(6), c.dp(16), c.dp(10))
        }
        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), shown)
            plate.draw(canvas, area, Skin.tile, false)
            plate.outline(canvas, false)
        }
    }

    private class Row(c: Context, h: Hit, private val pictures: Pictures) : LinearLayout(c) {
        private val line = Paint()
        private val face = h.face?.let { FaceView(c, it, pictures) }
        private val title = TextView(c).apply {
            // Without a picture the text is the result
            if (h.face == null) { typeface = Skin.dots; textSize = 34f } else { typeface = Skin.mono; textSize = 13f }
            setTextColor(Skin.fg); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
        }
        private val sub = TextView(c).apply {
            typeface = Skin.mono; textSize = 10.5f; setTextColor(Skin.dim); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, c.dp(3), 0, 0)
        }
        private var tools = emptyList<Glyph>()

        init {
            setWillNotDraw(false)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(64)
            setPadding(0, c.dp(9), 0, c.dp(9))
            face?.let { addView(it, LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(14) }) }
            addView(LinearLayout(c).apply { orientation = VERTICAL; addView(title); addView(sub) }, LayoutParams(0, -2, 1f))
        }

        fun show(h: Hit, query: String) {
            h.face?.let { face?.face = it }
            title.text = marked(h.title, query)
            sub.text = h.sub
            sub.visibility = if (h.sub.isEmpty()) GONE else VISIBLE
            val fixed = if (face == null) 1 else 2
            if (tools != h.tools.map { it.glyph }) {
                tools = h.tools.map { it.glyph }
                while (childCount > fixed) removeViewAt(fixed)
                for (g in tools) addView(FaceView(context, Face.Sign(g), pictures), LayoutParams(context.dp(44), context.dp(44)).apply { marginStart = context.dp(10) })
            }
            h.tools.forEachIndexed { i, t ->
                val v = getChildAt(fixed + i)
                v.contentDescription = context.getString(t.label)
                v.setOnClickListener { t.go() }
            }
            setOnClickListener { h.go() }
        }

        private fun marked(s: String, query: String): CharSequence = SpannableString(s).apply {
            for (r in Search.marks(s, query)) setSpan(ForegroundColorSpan(Skin.mark), r.first, r.last + 1, 0)
        }

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            line.color = if (isPressed) Skin.RED else Skin.line
            canvas.drawRect(0f, 0f, width.toFloat(), context.dp(1f), line)
        }
    }

    /** The square of a result, or a button when it can be tapped. */
    private class FaceView(c: Context, face: Face, private val pictures: Pictures) : View(c) {
        var face = face
            set(v) {
                val same = field.let { it is Face.Letter && v is Face.Letter && it.name == v.name || it is Face.Sign && v is Face.Sign && it.glyph == v.glyph || it is Face.Picture && v is Face.Picture && it.uri == v.uri }
                field = v
                if (!same) { picture = null; load(); invalidate() }
            }
        private val area = RectF()
        private val plate = Plate(c)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val letter = Skin.text(Skin.dots, c.dp(26f), Paint.Align.CENTER)
        private var picture: Bitmap? = null
        private val move = Matrix()
        val isLogo get() = face is Face.Logo

        override fun onMeasure(w: Int, h: Int) {
            val size = MeasureSpec.getSize(w)
            setMeasuredDimension(size, if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else size)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = load()

        private fun load() {
            val f = face as? Face.Picture ?: return
            var now = true
            pictures.load(f, width) { p ->
                if (face !== f && (face as? Face.Picture)?.uri != f.uri) return@load
                picture = p
                if (now) { seen = 1f; invalidate() } else animate(0f, 1f, 160, { seen = it; invalidate() })
            }
            now = false
        }

        /** Pictures that take time to load fade in. */
        private var seen = 1f

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            val icon = (face as? Face.Logo)?.icon?.invoke()
            val image = picture ?: icon?.bitmap?.takeIf { !icon.mask }
            plate.draw(canvas, area, if (isClickable) Skin.line else Skin.bg, isPressed)
            val f = plate.face
            paint.color = Skin.fg
            if (image != null) {
                paint.alpha = (seen * 255).toInt()
                // Fill the square, cropping what is too long
                val k = maxOf(f.width() / image.width, f.height() / image.height)
                move.setScale(k, k)
                move.postTranslate(f.centerX() - image.width * k / 2, f.centerY() - image.height * k / 2)
                paint.shader = android.graphics.BitmapShader(image, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(move) }
                canvas.drawRoundRect(f, plate.radius, plate.radius, paint)
                paint.shader = null
                paint.alpha = 255
                if ((face as? Face.Picture)?.glyph == Glyph.PLAY) Glyph.PLAY.draw(canvas, f.centerX(), f.centerY(), context.dp(22f), paint)
            } else if (icon != null) canvas.drawBitmap(icon.bitmap, null, f, paint)
            else when (val face = face) {
                is Face.Letter -> {
                    letter.color = Skin.fg
                    val s = face.name.trim().take(1).uppercase()
                    canvas.drawText(s, f.centerX(), f.centerY() - (letter.ascent() + letter.descent()) / 2, letter)
                }
                is Face.Sign -> sign(canvas, face.glyph)
                is Face.Picture -> sign(canvas, face.glyph)
                is Face.Logo -> {}
            }
            plate.outline(canvas, false)
        }

        private fun sign(canvas: Canvas, g: Glyph) {
            if (g == Glyph.MISSED) paint.color = Skin.mark
            g.draw(canvas, plate.face.centerX(), plate.face.centerY(), context.dp(18f), paint)
        }
    }

    /** Small versions of pictures, loaded in the background. */
    private class Pictures(private val c: Context) {
        private val worker = Executors.newFixedThreadPool(2)
        private val main = Handler(Looper.getMainLooper())
        private val cache = object : LruCache<Uri, Bitmap>(16 shl 20) { override fun sizeOf(k: Uri, v: Bitmap) = v.byteCount }

        fun load(f: Face.Picture, size: Int, done: (Bitmap) -> Unit) {
            cache.get(f.uri)?.let { done(it); return }
            if (worker.isShutdown || size <= 0) return
            worker.execute {
                val b = try { read(f, size) } catch (e: Exception) { null } ?: return@execute
                main.post { cache.put(f.uri, b); done(b) }
            }
        }

        fun stop() = worker.shutdown()

        @Suppress("DEPRECATION")
        private fun read(f: Face.Picture, size: Int): Bitmap? {
            if (f.uri.scheme == "https") {
                val web = java.net.URL(f.uri.toString()).openConnection().apply { connectTimeout = 6000; readTimeout = 8000 }
                return web.getInputStream().use { android.graphics.BitmapFactory.decodeStream(it) }
            }
            val r = c.contentResolver
            if (!f.thumbnail) return r.openInputStream(f.uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
            if (Build.VERSION.SDK_INT >= 29) return r.loadThumbnail(f.uri, Size(size, size), null)
            val id = android.content.ContentUris.parseId(f.uri)
            return if (f.glyph == Glyph.PLAY) MediaStore.Video.Thumbnails.getThumbnail(r, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            else MediaStore.Images.Thumbnails.getThumbnail(r, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        }
    }
}
