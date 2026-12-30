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

/** Search results: one card per source, apps first. */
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

    private val column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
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
        column.removeAllViews()
        if (apps.isNotEmpty()) column.addView(apps(apps))
        for (s in sections) column.addView(card(s))
        if (missing.isNotEmpty()) column.addView(sources(missing))
        footer?.let { column.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        for (i in 0 until column.childCount) (column.getChildAt(i).layoutParams as LinearLayout.LayoutParams).bottomMargin = context.dp(12)
    }

    fun iconReady(app: App) { each(column) { if (it is TileView && it.app === app || it is FaceView && it.isLogo) it.invalidate() } }

    private fun each(g: ViewGroup, f: (View) -> Unit) {
        for (i in 0 until g.childCount) g.getChildAt(i).let { f(it); if (it is ViewGroup) each(it, f) }
    }

    fun stop() = pictures.stop()

    // ---- Cards ----------------------------------------------------------------------------

    private fun apps(apps: List<App>): View {
        val card = Card(context)
        card.setPadding(context.dp(6), context.dp(16), context.dp(6), context.dp(8))
        for (row in apps.take(columns * 2).chunked(columns)) {
            val line = LinearLayout(context)
            for (i in 0 until columns) {
                val a = row.getOrNull(i)
                val v = if (a == null) View(context) else TileView(context, tile).apply {
                    app = a
                    marks = Search.marks(a.label, query)
                    highlighted = a === apps.first()
                    setOnClickListener { onOpen(a, this) }
                    setOnLongClickListener { onMenu(a); true }
                }
                line.addView(v, LinearLayout.LayoutParams(0, tile + TileView.labelHeight(context).toInt() + context.dp(8), 1f))
            }
            card.addView(line)
        }
        return card
    }

    private fun card(s: Section): View {
        val card = Card(context)
        val key = s.kind.name + s.title
        val open = key in expanded
        val few = if (s.kind == Section.Kind.GALLERY) 3 else 4
        val shown = if (open) s.hits else s.hits.take(few)

        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(48) }
        logo(s)?.let { a ->
            head.addView(FaceView(context, Face.Logo { a.icon }, pictures), LinearLayout.LayoutParams(context.dp(26), context.dp(26)).apply { marginEnd = context.dp(12) })
        }
        head.addView(TextView(context).apply {
            text = if (s.home.isEmpty()) s.title.uppercase() else "${s.title.uppercase()} ›"
            typeface = Skin.dots; textSize = 20f; setTextColor(Skin.fg); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (s.home.isNotEmpty()) head.setOnClickListener { onHome(s) }
        if (s.hits.size > few) head.addView(TextView(context).apply {
            text = if (open) "–" else "+${s.hits.size - few}"
            contentDescription = context.getString(R.string.expand)
            typeface = Skin.monoBold; textSize = 12f; setTextColor(Skin.mark); gravity = Gravity.CENTER
            minWidth = context.dp(48); minHeight = context.dp(48)
            setOnClickListener { if (open) expanded -= key else expanded += key; again() }
        })
        card.addView(head)

        if (s.kind == Section.Kind.GALLERY) pictures(card, shown) else for (h in shown) card.addView(Row(context, h, query, pictures))
        return card
    }

    private fun pictures(card: LinearLayout, hits: List<Hit>) {
        for (row in hits.chunked(3)) {
            val line = LinearLayout(context)
            for (i in 0 until 3) {
                val h = row.getOrNull(i)
                val v = if (h == null) View(context) else FaceView(context, h.face!!, pictures).apply {
                    contentDescription = h.title
                    setOnClickListener { h.go() }
                }
                line.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = context.dp(10) })
            }
            card.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(10) })
        }
    }

    private fun sources(missing: List<Finder.Source>): View {
        val card = Card(context)
        card.addView(TextView(context).apply {
            setText(R.string.s_sources); text = text.toString().uppercase(); typeface = Skin.dots; textSize = 20f; setTextColor(Skin.fg)
            includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL; minHeight = context.dp(48)
        })
        val plus = Face.Sign(Glyph.PLUS)
        val rows = missing.map { s -> Hit(context.getString(s.label), context.getString(R.string.allow), 0, plus) { onAllow(s) } }.toMutableList()
        if (missing.size > 1) rows.add(0, Hit(context.getString(R.string.src_all), context.getString(R.string.src_hint), 0, plus) { onAllow(null) })
        for (h in rows) card.addView(Row(context, h, "", pictures))
        return card
    }

    // ---- Pieces ---------------------------------------------------------------------------

    private class Card(c: Context) : LinearLayout(c) {
        private val area = RectF()
        private val plate = Plate(c)
        init {
            orientation = VERTICAL
            setWillNotDraw(false)
            setPadding(c.dp(16), c.dp(6), c.dp(16), c.dp(10))
            layoutParams = LayoutParams(-1, -2)
        }
        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            plate.draw(canvas, area, Skin.tile, false)
            plate.outline(canvas, false)
        }
    }

    private class Row(c: Context, h: Hit, query: String, pictures: Pictures) : LinearLayout(c) {
        private val line = Paint()

        init {
            setWillNotDraw(false)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(64)
            setPadding(0, c.dp(9), 0, c.dp(9))
            h.face?.let { addView(FaceView(c, it, pictures), LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(14) }) }
            val texts = LinearLayout(c).apply { orientation = VERTICAL }
            texts.addView(TextView(c).apply {
                text = marked(h.title, query)
                // Without a picture the text is the result
                if (h.face == null) { typeface = Skin.dots; textSize = 34f } else { typeface = Skin.mono; textSize = 13f }
                setTextColor(Skin.fg); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
            })
            if (h.sub.isNotEmpty()) texts.addView(TextView(c).apply {
                text = h.sub; typeface = Skin.mono; textSize = 10.5f; setTextColor(Skin.dim); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, c.dp(3), 0, 0)
            })
            addView(texts, LayoutParams(0, -2, 1f))
            for (t in h.tools) addView(FaceView(c, Face.Sign(t.glyph), pictures).apply {
                contentDescription = c.getString(t.label)
                setOnClickListener { t.go() }
            }, LayoutParams(c.dp(44), c.dp(44)).apply { marginStart = c.dp(10) })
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
    private class FaceView(c: Context, private val face: Face, private val pictures: Pictures) : View(c) {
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

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            (face as? Face.Picture)?.let { f -> pictures.load(f, w) { picture = it; invalidate() } }
        }

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            val icon = (face as? Face.Logo)?.icon?.invoke()
            val image = picture ?: icon?.bitmap?.takeIf { !icon.mask }
            plate.draw(canvas, area, if (isClickable) Skin.line else Skin.bg, isPressed)
            val f = plate.face
            paint.color = Skin.fg
            if (image != null) {
                // Fill the square, cropping what is too long
                val k = maxOf(f.width() / image.width, f.height() / image.height)
                move.setScale(k, k)
                move.postTranslate(f.centerX() - image.width * k / 2, f.centerY() - image.height * k / 2)
                paint.shader = android.graphics.BitmapShader(image, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(move) }
                canvas.drawRoundRect(f, plate.radius, plate.radius, paint)
                paint.shader = null
                if ((face as? Face.Picture)?.glyph == Glyph.PLAY) Glyph.PLAY.draw(canvas, f.centerX(), f.centerY(), context.dp(22f), paint)
            } else if (icon != null) canvas.drawBitmap(icon.bitmap, null, f, paint)
            else when (face) {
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
            val r = c.contentResolver
            if (!f.thumbnail) return r.openInputStream(f.uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
            if (Build.VERSION.SDK_INT >= 29) return r.loadThumbnail(f.uri, Size(size, size), null)
            val id = android.content.ContentUris.parseId(f.uri)
            return if (f.glyph == Glyph.PLAY) MediaStore.Video.Thumbnails.getThumbnail(r, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            else MediaStore.Images.Thumbnails.getThumbnail(r, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        }
    }
}
