package com.rawos.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import org.json.JSONArray
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The weather of here, and what to wear for it. Opens the whole app. */
class WeatherWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private val scene = Scene()
    private val figure = Figure()
    private var known: Report? = null
    private var worn: Look? = null
    private var wornAt = 0L
    private var veil: Shader? = null
    private var veilW = 0f
    private var veilOf = 0

    override fun tick() { if (!sample) desk.weather.refresh(); super.tick() }
    override fun tap() = desk.start(Intent(context, SkyActivity::class.java).apply { sourceBounds = bounds() })
    private fun bounds() = IntArray(2).also(::getLocationInWindow).let { android.graphics.Rect(it[0], it[1], it[0] + width, it[1] + height) }

    private fun sign(h: Hour) = when (h.sky) {
        Sky.CLEAR -> if (h.day) Glyph.SUN else Glyph.MOON
        Sky.FAIR -> if (h.day) Glyph.FAIR else Glyph.MOON
        Sky.CLOUDY, Sky.OVERCAST -> Glyph.CLOUD
        Sky.FOG -> Glyph.FOG
        Sky.SNOW, Sky.SLEET -> Glyph.SNOW
        Sky.STORM -> Glyph.STORM
        else -> Glyph.RAIN
    }

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val ms = Weather.clock()
        val r = desk.weather.report
        val now = if (sample || r == null) null else r.now(ms)
        if (now == null && !sample) {
            if (!desk.weather.ready) invite(canvas, w, h, Glyph.RAIN, str(R.string.w_weather), str(R.string.w_weather_hint), ::tap)
            else invite(canvas, w, h, Glyph.CLOUD, str(R.string.sky_wait), str(if (desk.weather.failed) R.string.sky_none else R.string.sky_wait_note).substringBefore('\n'), ::tap)
            return
        }
        val hour = now ?: Hour(ms, 8f, 6f, 90f, 7f, 1.4f, 95, 0f, 100f, 3.6f, 7f, 210f, 1003f, 5f, 0f, 0f, 1f, 5, Sky.RAIN, true)
        if (worn == null || known !== r || ms - wornAt > 600_000) {
            known = r; wornAt = ms
            worn = Dress.look(if (r == null || sample) listOf(hour) else listOf(hour) + r.hours.filter { it.time > ms }.take(3), if (sample) 0f else desk.weather.shy)
        }
        val look = worn!!
        val temp = "${Math.round(hour.t)}°"
        contentDescription = "$temp ${str(hour.sky.label)}, ${look.items.joinToString(", ") { str(it.label) }}"
        if (w < dp(90f)) {
            glyph(canvas, sign(hour), w / 2, h * 0.32f, dp(20f), Skin.mark)
            number(canvas, temp, w / 2 + dp(2f), h * 0.7f, h * 0.42f, align = Paint.Align.CENTER)
            return
        }
        val next = if (r == null || sample) emptyList() else r.hours.filter { it.time > ms }
        if (h < dp(90f)) {
            val nw = number(canvas, temp, pad - dp(1f), h / 2, h * 0.68f)
            val wide = w > dp(230f)
            if (!wide) { glyph(canvas, sign(hour), w - pad - dp(10f), h / 2 - dp(9f), dp(20f), Skin.mark); say(canvas, str(R.string.sky_feels_short, Math.round(hour.feels)), w - pad, h / 2 + dp(17f), sp(9f), Skin.dim, align = Paint.Align.RIGHT, room = w - 2 * pad - nw); return }
            say(canvas, str(hour.sky.label), pad + nw + dp(6f), h / 2 - dp(2f), sp(11f), room = w * 0.32f)
            say(canvas, str(R.string.sky_feels_short, Math.round(hour.feels)), pad + nw + dp(6f), h / 2 + dp(13f), sp(9f), Skin.dim, room = w * 0.3f)
            hoursRow(canvas, next, w * 0.62f, w - dp(6f), h / 2 - dp(24f), 3)
            return
        }
        // Rows under the scene, as many as there is room for
        val row = h > dp(215f)
        val days = if (row && r != null && !sample) (((h - dp(290f)) / dp(26f)).toInt()).coerceIn(0, r.days.size - 1) else 0
        val under = (if (row) dp(74f) else 0f) + days * dp(26f) + if (days > 0) dp(6f) else 0f
        val tall = h - under
        val cell = max(1f, Math.round(min(tall * 0.8f / Figure.COVER_Y, dp(1.9f))).toFloat())
        val floor = tall - max(dp(8f), cell * 4)
        val side = w > dp(120f)
        val x = if (w > dp(230f)) w * 0.8f else w * 0.76f
        val cover = if (Wear.UMBRELLA in look) Scene.Cover(x + Figure.COVER_X * cell, Figure.COVER_W * cell, floor - Figure.COVER_Y * cell) else null
        canvas.save(); canvas.clipRect(0f, 0f, w, tall)
        val arc = r?.let { rep -> val s = Instant.ofEpochMilli(ms).atZone(rep.zone).toLocalDate().atStartOfDay(rep.zone).toInstant().toEpochMilli(); Stars.sunTimes(s, s + 86_400_000, rep.place.lat, rep.place.lon).let { (a, b) -> if (a == null || b == null) 0.5f else if (hour.day) (ms - a).toFloat() / (b - a) else 0.35f } } ?: 0.35f
        scene.draw(canvas, hour, w, tall, floor, cell, seconds(), arc.coerceIn(0f, 1f) * 0.62f + 0.02f, Stars.phase(ms).toFloat(), cover, 0.9f)
        ink.shader = null; ink.color = Skin.line; canvas.drawRect(0f, floor, w, floor + cell, ink)
        // Drops stay off the words
        if (veil == null || veilW != w || veilOf != Skin.tile) { veilW = w; veilOf = Skin.tile; veil = LinearGradient(w * 0.3f, 0f, w * 0.62f, 0f, (Skin.tile and 0xFFFFFF) or (0xD0 shl 24), Skin.tile and 0xFFFFFF, Shader.TileMode.CLAMP) }
        ink.color = 0xFF000000.toInt(); ink.shader = veil; canvas.drawRect(0f, 0f, w * 0.62f, floor, ink); ink.shader = null
        if (side) figure.draw(canvas, look, x, floor + cell * 0.5f, cell, seconds(), hour.wind)
        canvas.restore()
        val big = min(tall * 0.42f, dp(84f))
        number(canvas, temp, pad - dp(2f), pad + big * 0.42f, big, room = w * 0.58f)
        val room = if (w > dp(230f)) w * 0.58f else w * 0.55f
        val low = floor - dp(12f)
        if (tall > dp(130f)) {
            if (w > dp(230f)) {
                say(canvas, str(hour.sky.label), pad, low - dp(30f), sp(13f), room = room)
                say(canvas, str(R.string.sky_feels, Math.round(hour.feels)) + (r?.day(ms)?.takeIf { !sample }?.let { "  ↑${Math.round(it.high)}° ↓${Math.round(it.low)}°" } ?: ""), pad, low - dp(14f), sp(9.5f), Skin.dim, room = room)
                val o = look.outer; val m = look.mid
                say(canvas, listOfNotNull(m, o).ifEmpty { listOf(Wear.TEE) }.joinToString(" + ") { str(it.label) }.uppercase(), pad, low + dp(1f), sp(9f), Skin.mark, Skin.monoBold, room = room)
            } else say(canvas, str(hour.sky.label), pad, low, sp(10.5f), room = room)
        }
        if (row) hoursRow(canvas, next, dp(6f), w - dp(6f), tall + dp(8f), (w / dp(56f)).toInt())
        if (days > 0) r!!.days.filter { it.date > Instant.ofEpochMilli(ms).atZone(r.zone).toLocalDate() }.take(days).let { all ->
            val lo = all.minOf { it.low }; val hi = max(lo + 1, all.maxOf { it.high })
            all.forEachIndexed { i, day ->
                val y = tall + dp(74f) + i * dp(26f) + dp(12f)
                say(canvas, day.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()).trimEnd('.').uppercase(), pad, y + dp(4f), sp(9.5f), Skin.fg, Skin.monoBold)
                say(canvas, "${day.chance}%", pad + dp(74f), y + dp(4f), sp(9f), if (day.chance >= 50) Skin.mark else Skin.dim, align = Paint.Align.RIGHT)
                say(canvas, "${Math.round(day.low)}°", pad + dp(112f), y + dp(4f), sp(10f), Skin.dim, align = Paint.Align.RIGHT)
                say(canvas, "${Math.round(day.high)}°", w - pad, y + dp(4f), sp(10f), align = Paint.Align.RIGHT)
                val x0 = pad + dp(120f); val x1 = w - pad - dp(34f)
                if (x1 > x0) { ink.color = Skin.line; canvas.drawRect(x0, y - dp(2f), x1, y + dp(2f), ink); ink.color = Skin.fg; canvas.drawRect(lerp(x0, x1, (day.low - lo) / (hi - lo)), y - dp(2f), lerp(x0, x1, (day.high - lo) / (hi - lo)), y + dp(2f), ink) }
            }
        }
        beat(66)
    }

    private fun hoursRow(canvas: Canvas, next: List<Hour>, l: Float, r: Float, y: Float, n: Int) {
        val cw = (r - l) / n
        for (i in 0 until n) {
            val x = l + (i + 0.5f) * cw
            val h = next.getOrNull(i)
            val label = h?.let { Instant.ofEpochMilli(it.time).atZone(desk.weather.report!!.zone).hour } ?: (18 + i) % 24
            say(canvas, "%02d H".format(Locale.ROOT, label), x, y + dp(8f), sp(8f), Skin.dim, Skin.monoBold, Paint.Align.CENTER)
            glyph(canvas, h?.let(::sign) ?: if (i < 2) Glyph.RAIN else Glyph.CLOUD, x, y + dp(25f), dp(16f), if (h?.sky?.wet == true) Skin.fg else Skin.dim)
            say(canvas, h?.let { "${Math.round(it.t)}°" } ?: "8°", x, y + dp(48f), sp(10.5f), align = Paint.Align.CENTER)
        }
    }
}

/** One photo, several, or a whole folder: one after the other, always filling the frame it has. */
class PhotoWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private var all: List<Uri>? = null
    private var asked = false
    private var index = 0
    private var picture: Bitmap? = null
    private var old: Bitmap? = null
    private var turned = 0f
    private var since = 0L
    private var loading = false
    private val move = Matrix()
    val every get() = spot.data.optInt("every", 30)

    fun again() { all = null; asked = false; index = spot.data.optInt("index"); picture = null; load() }
    override fun wake() { if (spot.data.has("folder")) { all = null; asked = false } }

    private fun uris(): List<Uri> {
        val one = spot.data.optJSONArray("photos")?.let { a -> (0 until a.length()).map { Uri.parse(a.getString(it)) } }.orEmpty()
        val tree = spot.data.optString("folder").takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: return one
        val out = ArrayList<Pair<Long, Uri>>()
        val id = DocumentsContract.getTreeDocumentId(tree)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)?.use {
            while (it.moveToNext()) if (it.getString(1).orEmpty().startsWith("image/")) out += it.getLong(2) to DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
        }
        return out.sortedByDescending { it.first }.map { it.second }
    }

    private fun decode(u: Uri, side: Int): Bitmap = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, u)) { d, info, _ ->
        // As big as the frame may get, never more
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = side.toFloat() / min(info.size.width, info.size.height)
        if (k < 1) d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
    } else Music.small(context.contentResolver.openInputStream(u)!!.use { it.readBytes() }, side)!!

    private fun load() {
        if (loading || sample) return
        loading = true; asked = true
        val side = max(gw, gh).toInt().coerceIn(200, resources.displayMetrics.widthPixels)
        worker.execute {
            val list = all ?: runCatching(::uris).getOrDefault(emptyList())
            var b: Bitmap? = null
            // Photos that were deleted since are skipped
            for (n in list.indices) { val i = (index + n) % list.size; b = runCatching { decode(list[i], side) }.getOrNull(); if (b != null) { index = i; break } }
            main.post {
                loading = false; all = list
                if (b != null) { old = picture; picture = b; since = System.currentTimeMillis(); if (old != null && isShown && android.animation.ValueAnimator.areAnimatorsEnabled()) animate(0f, 1f, 700, { turned = it; invalidate() }) { old = null } else { turned = 1f; old = null } }
                invalidate()
            }
        }
    }

    private fun next() { if ((all?.size ?: 0) < 2) return; index = (index + 1) % all!!.size; spot.data.put("index", index); load() }

    override fun tick() {
        if (!asked && has()) load()
        else if ((all?.size ?: 0) > 1 && every > 0 && picture != null && System.currentTimeMillis() - since > every * 60_000L) next()
    }
    private fun has() = spot.data.has("photos") || spot.data.has("folder")
    override fun cells(w: Int, h: Int) { val b = picture ?: return; if (min(b.width, b.height) < max(gw, gh) * 0.7f && asked) load() }

    private fun shader(b: Bitmap, w: Float, h: Float): Shader {
        val k = max(w / b.width, h / b.height)
        move.setScale(k, k)
        // Faces are rather in the upper part
        move.postTranslate((w - b.width * k) / 2, (h - b.height * k) * 0.38f)
        return BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(move) }
    }

    private val hills = Paint()
    override fun content(canvas: Canvas, w: Float, h: Float) {
        if (sample) {
            // A landscape, for want of a photo
            val s = dp(4f)
            var y = 0f; while (y < h) { var x = 0f; while (x < w) {
                val a = h * (0.62f - 0.2f * Noise.of(x / w * 3f, 1f)); val b = h * (0.82f - 0.16f * Noise.of(x / w * 4f, 8f))
                val sun = (x - w * 0.7f) * (x - w * 0.7f) + (y - h * 0.3f) * (y - h * 0.3f) < h * h * 0.016f
                hills.color = if (y > b) Skin.fg else if (y > a) Skin.dim else if (sun) Skin.accent else Skin.line
                canvas.drawRect(x, y, x + s * 0.86f, y + s * 0.86f, hills); x += s }; y += s }
            return
        }
        val b = picture
        if (b == null) {
            if (!has() || asked && !loading && all?.isEmpty() == true) invite(canvas, w, h, Glyph.IMAGE, str(R.string.w_photo), str(R.string.w_photo_hint)) { desk.setup(this) }
            else if (!asked) load()
            return
        }
        ink.color = 0xFF000000.toInt()
        val o = old
        ink.shader = shader(if (o != null) o else b, w, h)
        canvas.drawRect(0f, 0f, w, h, ink)
        if (o != null && turned < 1f) {
            // The next one comes in by squares, from a corner to the other
            ink.shader = shader(b, w, h)
            val n = 12; val q = kotlin.math.ceil(max(w, h) / n)
            for (j in 0..n) for (i in 0..n) {
                val k = ((turned * 2.2f - (i + j) / (2f * n)) / 0.7f).coerceIn(0f, 1f)
                if (k > 0) { val m = q * (1 - Skin.ease.getInterpolation(k)) / 2; canvas.drawRect(i * q + m, j * q + m, (i + 1) * q - m, (j + 1) * q - m, ink) }
            }
        }
        ink.shader = null
        val n = all?.size ?: 0
        if (n in 2..12 && w > dp(100f)) for (i in 0 until n) { ink.color = if (i == index) Skin.accent else 0xB3FFFFFF.toInt(); val x = w / 2 + (i - (n - 1) / 2f) * dp(7f); canvas.drawRect(x - dp(1.7f), h - dp(10f), x + dp(1.7f), h - dp(6.6f), ink) }
    }

    /** The next one, or the photo itself when it is alone. */
    override fun tap() {
        if (!has()) { desk.setup(this); return }
        if ((all?.size ?: 0) > 1) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); next() }
        else all?.firstOrNull()?.let { desk.start(Intent(Intent.ACTION_VIEW).setDataAndType(it, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
    }
}

/** The song that plays, with everything there is to know about it, and all the buttons. */
class MusicWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private val spotify by lazy { Spotify(context) }
    private var about: Spotify.About? = null
    private var asked = ""
    private val move = Matrix()
    private var fade: Shader? = null
    private var fadeH = 0f

    override fun tap() { val p = Music.controller?.packageName ?: Spotify.PACKAGE; Music.controller?.sessionActivity?.let { a -> runCatching { a.send() }.onSuccess { return } }; context.packageManager.getLaunchIntentForPackage(p)?.let { desk.start(it) } }

    override fun wake() { Music.soon(0) }
    override fun tick() {
        super.tick()
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        if (sample || !spotify.hears || !Music.due(audio.isMusicActive)) return
        val was = Music.track
        // The list of what follows only shows on the big ones, and changes with the song
        val big = spot.h > 2
        fetch({ runCatching { spotify.now(was) to if (big) spotify.queue() else null }.getOrElse { null to null } }) { (n, q) -> Music.heard(n, q, audio.isMusicActive) }
    }

    /** What only Spotify itself knows, once its account is linked. */
    private fun more(t: Music.Track) {
        val id = Regex("spotify:track:([A-Za-z0-9]+)").find(t.id)?.groupValues?.get(1) ?: return
        if (id == asked) return
        asked = id; about = null
        if (spotify.connected) fetch({ spotify.about(id) }) { if (asked == id) about = it }
    }

    private fun cover(canvas: Canvas, b: Bitmap?, x: Float, y: Float, w: Float, h: Float, round: Float) {
        if (b == null) { ink.shader = null; ink.color = Skin.line; canvas.drawRoundRect(x, y, x + w, y + h, round, round, ink); glyph(canvas, Glyph.MUSIC, x + w / 2, y + h / 2, min(w, h) * 0.36f, Skin.dim); return }
        val k = max(w / b.width, h / b.height)
        move.setScale(k, k); move.postTranslate(x + (w - b.width * k) / 2, y + (h - b.height * k) / 2)
        ink.color = 0xFF000000.toInt()
        ink.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(move) }
        canvas.drawRoundRect(x, y, x + w, y + h, round, round, ink)
        ink.shader = null
    }

    private fun time(ms: Long) = "%d:%02d".format(Locale.ROOT, ms / 60_000, ms / 1000 % 60)

    /** Bars that dance while it plays. */
    private fun dance(canvas: Canvas, x: Float, y: Float, color: Int, on: Boolean) {
        ink.color = color
        for (i in 0 until 4) { val n = if (on) 1 + (abs(sin(seconds() * (3.1f + i * 0.9f) + i * 1.7f)) * 3.99f).toInt() else 1; for (k in 0 until n) canvas.drawRect(x + i * dp(4f), y - (k + 1) * dp(3.4f), x + i * dp(4f) + dp(3f), y - k * dp(3.4f) - dp(0.8f), ink) }
    }

    private fun button(canvas: Canvas, g: Glyph, x: Float, y: Float, size: Float, color: Int, strong: Boolean = false, reach: Float = dp(22f), act: () -> Unit) {
        if (strong) { ink.color = Skin.accent; val q = size * 1.05f; canvas.drawRoundRect(x - q, y - q, x + q, y + q, dp(4f), dp(4f), ink); glyph(canvas, g, x, y, size, Skin.on(Skin.accent)) } else glyph(canvas, g, x, y, size, color)
        if (!sample) zone(x - reach, y - dp(24f), x + reach, y + dp(24f)) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); act(); invalidate(); if (Music.controller == null) for (ms in longArrayOf(750, 1750)) postDelayed({ if (awake) tick() }, ms) }
    }

    private fun bar(canvas: Canvas, x: Float, y: Float, w: Float, at: Long, long: Long) {
        cells(canvas, x, y, w, dp(4f), (w / dp(7f)).toInt().coerceAtLeast(10), if (long > 0) (w / dp(7f)).toInt().coerceAtLeast(10) * at.toFloat() / long else 0f)
        if (!sample && long > 0 && Music.controller != null) zone(x, y - dp(12f), x + w, y + dp(16f)) { Music.seek((long * ((touchDown - x) / w).coerceIn(0f, 1f)).toLong()) }
    }
    private var touchDown = 0f
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean { if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) touchDown = e.x; return super.onTouchEvent(e) }

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val t = if (sample) Music.Track("Rue de la pluie", "Les Carrés", "Dot Matrix", 214_000, 3, 11, 2026, "", null, "", "") else Music.track?.let { if (Music.other) Music.Track(str(R.string.mu_other), str(R.string.mu_other_by), "", 0, 0, 0, 0, "", null, "", "") else it }
        val other = !sample && Music.other
        if (t == null) {
            if (!Ears.allowed(context) && !spotify.hears) invite(canvas, w, h, Glyph.MUSIC, str(R.string.w_music), str(if (Ears.here(context)) R.string.w_listen else if (spotify.connected) R.string.mu_again else R.string.mu_link)) { desk.listen() }
            else invite(canvas, w, h, Glyph.MUSIC, str(R.string.mu_none), str(R.string.mu_none_note), ::tap)
            return
        }
        more(t)
        val on = if (sample) true else Music.playing
        val at = if (sample) 84_000L else Music.position()
        val play = if (on) Glyph.PAUSE else Glyph.PLAY
        contentDescription = "${t.title}, ${t.artist}"
        val a = about.takeIf { !other }
        val year = a?.year?.takeIf { it.isNotEmpty() } ?: t.year.takeIf { it > 0 }?.toString().orEmpty()
        val number = a?.let { if (it.number > 0) "${it.number}/${it.count}" else null } ?: if (t.number > 0) "${t.number}" + (if (t.count > 0) "/${t.count}" else "") else ""
        if (h < dp(90f)) {
            val side = h - dp(16f)
            cover(canvas, t.art, dp(8f), dp(8f), side, side, dp(3f))
            val x = side + dp(18f); val wide = w > dp(230f)
            val end = if (wide) w - dp(112f) else w - dp(42f)
            say(canvas, t.title, x, h / 2 - dp(6f), sp(12f), room = end - x)
            say(canvas, t.artist, x, h / 2 + dp(8f), sp(9.5f), Skin.dim, room = end - x)
            if (!other) bar(canvas, x, h - dp(17f), end - x, at, t.length)
            if (wide) { button(canvas, Glyph.BACK, w - dp(94f), h / 2, dp(13f), Skin.fg, reach = dp(18f)) { Music.back(context) }; button(canvas, Glyph.NEXT, w - dp(24f), h / 2, dp(13f), Skin.fg, reach = dp(18f)) { Music.next(context) } }
            button(canvas, play, if (wide) w - dp(59f) else w - dp(22f), h / 2, dp(13f), Skin.fg, wide) { Music.toggle(context) }
        } else if (w < dp(230f)) {
            // The cover fills it, and darkens where there is something to read
            cover(canvas, t.art, 0f, 0f, w, h, 0f)
            if (fade == null || fadeH != h) { fadeH = h; fade = LinearGradient(0f, h * 0.25f, 0f, h * 0.8f, 0, 0xE6000000.toInt(), Shader.TileMode.CLAMP) }
            ink.color = 0xFF000000.toInt(); ink.shader = fade; canvas.drawRect(0f, h * 0.25f, w, h, ink); ink.shader = null
            val white = 0xFFFFFFFF.toInt(); val pale = 0xFFC4C4C6.toInt()
            dance(canvas, pad, pad + dp(14f), white, on)
            say(canvas, t.title, pad, h - dp(62f), sp(12.5f), white, room = w - 2 * pad)
            say(canvas, t.artist, pad, h - dp(48f), sp(9.5f), pale, room = w - 2 * pad)
            if (!other) bar(canvas, pad, h - dp(40f), w - 2 * pad, at, t.length)
            button(canvas, Glyph.BACK, w * 0.24f, h - dp(18f), dp(13f), white) { Music.back(context) }; button(canvas, play, w / 2, h - dp(18f), dp(14f), white) { Music.toggle(context) }; button(canvas, Glyph.NEXT, w * 0.76f, h - dp(18f), dp(13f), white) { Music.next(context) }
        } else {
            val extra = h - dp(172f)
            val side = min(min(h - dp(82f), w * 0.36f), dp(150f)).let { if (extra <= dp(40f)) it else if (Music.queue.isEmpty()) min(h - dp(86f), w * 0.5f) else min(dp(112f), it) }
            cover(canvas, t.art, dp(10f), dp(10f), side, side, dp(4f))
            val x = side + dp(22f); val room = w - x - pad
            // The title, then all that is known
            say(canvas, t.title, x, dp(27f), sp(15f), room = room - dp(20f))
            dance(canvas, w - pad - dp(15f), dp(26f), Skin.mark, on)
            say(canvas, t.artist, x, dp(44f), sp(11f), Skin.mark, room = room)
            val lines = listOf(
                listOf(t.album, year).filter { it.isNotEmpty() }.joinToString(" · "),
                listOf(if (number.isEmpty()) "" else str(R.string.mu_track, number), a?.genre ?: t.genre).filter { it.isNotEmpty() }.joinToString(" · "),
                if (other) str(R.string.mu_other_note) else if (sample) str(R.string.mu_phone) else Music.output(context).let { (k, n) -> n.ifEmpty { str(k) } },
            ).filter { it.isNotEmpty() }
            var y = dp(61f)
            for (l in lines) { if (y > dp(12f) + side) break; say(canvas, l, x, y, sp(9.5f), Skin.dim, room = room); y += dp(14f) }
            val by = dp(10f) + side + dp(14f)
            // Neither how long it is nor where it stands is known: better nothing than the time of another song
            if (!other) bar(canvas, dp(12f), by, w - dp(24f), at, t.length)
            if (!other) say(canvas, time(at), dp(12f), by + dp(17f), sp(8.5f), Skin.dim)
            say(canvas, if (t.length > 0) "−" + time(t.length - at) else "", w - dp(12f), by + dp(17f), sp(8.5f), Skin.dim, align = Paint.Align.RIGHT)
            val cy = by + dp(30f)
            button(canvas, Glyph.BACK, w / 2 - dp(52f), cy, dp(15f), Skin.fg) { Music.back(context) }
            button(canvas, play, w / 2, cy, dp(14f), Skin.fg, true) { Music.toggle(context) }
            button(canvas, Glyph.NEXT, w / 2 + dp(52f), cy, dp(15f), Skin.fg) { Music.next(context) }
            if (!sample) Music.extras.forEachIndexed { i, e -> own(canvas, e, if (i == 0) w / 2 - dp(104f) else w / 2 + dp(104f), cy) }
            // What follows, on the biggest ones
            val top = cy + dp(30f)
            val rows = ((h - top - dp(20f)) / dp(30f)).toInt()
            val q = if (sample) emptyList() else Music.queue
            if (rows > 0 && q.isNotEmpty()) {
                say(canvas, str(R.string.mu_next).uppercase(), dp(12f), top + dp(8f), sp(9f), Skin.dim, Skin.monoBold)
                q.take(rows).forEachIndexed { i, s ->
                    val yy = top + dp(18f) + i * dp(30f)
                    ink.shader = null; ink.color = Skin.line; canvas.drawRect(dp(12f), yy, w - dp(12f), yy + dp(1f), ink)
                    val tw = say(canvas, s.title, dp(12f), yy + dp(19f), sp(11f), room = w * 0.55f)
                    say(canvas, s.by, w - dp(12f), yy + dp(19f), sp(9.5f), Skin.dim, align = Paint.Align.RIGHT, room = w - dp(36f) - tw)
                    s.item?.let { m -> zone(0f, yy, w, yy + dp(30f)) { Music.jump(m) } }
                }
            } else if (rows > 0 && a != null && a.artistGenres.isNotEmpty()) say(canvas, a.artistGenres, dp(12f), top + dp(8f), sp(10f), Skin.dim, room = w - dp(24f))
        }
        if (on) beat(120)
    }

    /** A button of the app itself, with its own drawing. */
    private fun own(canvas: Canvas, e: android.media.session.PlaybackState.CustomAction, x: Float, y: Float) {
        val pkg = Music.controller?.packageName ?: return
        val d = icons.getOrPut(pkg + e.icon) { runCatching { context.packageManager.getResourcesForApplication(pkg).getDrawable(e.icon, null)?.mutate() }.getOrNull() ?: return }
        val s = dp(10f).toInt()
        d.setBounds((x - s).toInt(), (y - s).toInt(), (x + s).toInt(), (y + s).toInt()); d.setTint(Skin.fg); d.draw(canvas)
        zone(x - dp(22f), y - dp(24f), x + dp(22f), y + dp(24f)) { Music.does(e) }
    }
    private val icons = HashMap<String, android.graphics.drawable.Drawable>()
}

/** Who wrote, on any app, with the answer one touch away. */
class MessagesWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    override fun tap() {}

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val now = System.currentTimeMillis()
        val all = if (sample) listOf(Letter("", "", "Instagram", str(R.string.w_demo_person), str(R.string.w_demo_message), now - 240_000, null, null, null), Letter("", "", "WhatsApp", str(R.string.w_demo_group), str(R.string.w_demo_message2), now - 1_800_000, null, null, null)) else Ears.all
        if (all.isEmpty()) {
            if (!sample && !Ears.allowed(context)) invite(canvas, w, h, Glyph.MESSAGE, str(R.string.w_messages), str(R.string.w_listen)) { desk.listen() }
            else { say(canvas, str(R.string.w_no_message), pad, h / 2 + dp(1f), sp(13f), room = w - 2 * pad); say(canvas, str(R.string.w_no_message_note), pad, h / 2 + dp(16f), sp(9.5f), Skin.dim, room = w - 2 * pad) }
            return
        }
        val row = dp(54f)
        val n = max(1, ((h - dp(8f)) / row).toInt())
        val top = if (all.size >= n) (h - n * row) / 2 else dp(8f)
        for ((i, l) in all.take(n).withIndex()) {
            val y = top + i * row
            ink.shader = null
            if (i > 0) { ink.color = Skin.line; canvas.drawRect(pad, y, w - pad, y + dp(1f), ink) }
            val right = if (l.reply != null || sample) w - dp(46f) else w - pad
            val mins = (now - l.time) / 60_000
            val time = if (mins < 1) str(R.string.w_just_now) else if (mins < 60) "$mins min" else DateFormat.getTimeFormat(context).format(Date(l.time))
            val head = if (w > dp(230f)) "${l.app} · $time" else l.app
            val hw = wide(head, sp(8.5f))
            say(canvas, l.who, pad, y + dp(22f), sp(12f), Skin.fg, Skin.monoBold, room = right - pad - min(hw, (right - pad) * 0.5f) - dp(8f))
            say(canvas, head, right, y + dp(21f), sp(8.5f), Skin.mark, align = Paint.Align.RIGHT, room = (right - pad) * 0.5f)
            say(canvas, l.text.replace('\n', ' '), pad, y + dp(39f), sp(10.5f), Skin.dim, room = right - pad)
            if (l.reply != null || sample) {
                ink.color = Skin.line; canvas.drawRoundRect(w - dp(39f), y + dp(12f), w - dp(9f), y + dp(42f), dp(4f), dp(4f), ink)
                glyph(canvas, Glyph.REPLY, w - dp(24f), y + dp(27f), dp(14f), Skin.fg)
            }
            if (sample) continue
            zone(0f, y, w, y + row) { l.open?.let { o -> runCatching { if (Build.VERSION.SDK_INT >= 34) o.send(android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()) else o.send() }; Ears.away(l) } }
            if (l.reply != null) zone(w - dp(46f), y, w, y + row) { desk.answer(l) }
        }
    }
}

/** Every widget there is, as it will look: touching one puts it on the home screen. */
class Shop(c: Context, private val desk: Desk, private val pick: (Kind) -> Unit) : android.widget.FrameLayout(c) {
    private val column = android.widget.LinearLayout(c).apply { orientation = android.widget.LinearLayout.VERTICAL }
    private val scroll = android.widget.ScrollView(c).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; addView(column) }
    var isOpen = false; private set

    init { visibility = GONE; isClickable = true; addView(scroll, LayoutParams(-1, -1)) }

    fun setInsets(t: Int, b: Int) = scroll.setPadding(0, t + context.dp(16), 0, b + context.dp(16))

    /** [size] and [gap] are those of the cells at home. */
    fun open(size: Int, gap: Int, margin: Int, row: Float) {
        if (isOpen) return
        isOpen = true
        column.removeAllViews()
        fun label(s: String, big: Boolean) = android.widget.TextView(context).apply { text = s; typeface = if (big) Skin.dots else Skin.mono; textSize = if (big) 34f else 10.5f; setTextColor(if (big) Skin.fg else Skin.dim); setPadding(margin, 0, margin, context.dp(if (big) 2 else 18)) }
        column.addView(label(context.getString(R.string.widgets).uppercase(), true)); column.addView(label(context.getString(R.string.widgets_note), false))
        // Two small ones share a line
        val line = ArrayList<Kind>()
        fun flush() {
            if (line.isEmpty()) return
            val l = android.widget.LinearLayout(context).apply { setPadding(margin, 0, margin, context.dp(18)) }
            for ((i, k) in line.withIndex()) l.addView(cell(k, size, gap, row), android.widget.LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = gap })
            column.addView(l); line.clear()
        }
        for (k in Kind.entries.filter { it != Kind.MESSAGES || Ears.here(context) }.sortedBy { if (it.w > 2) 1 else 2 }.sortedBy { ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } }) {
            if (line.sumOf { it.w } + k.w > 4) flush()
            line += k
        }
        flush()
        scroll.scrollTo(0, 0)
        setBackgroundColor(Skin.bg)
        visibility = VISIBLE
        motion?.cancel()
        motion = animate(0f, 1f, 300, { alpha = min(1f, it * 1.6f); scroll.translationY = (1 - it) * context.dp(64f) })
    }

    private fun cell(k: Kind, size: Int, gap: Int, row: Float): android.view.View {
        val w = k.w * size + (k.w - 1) * gap; val h = ((k.h - 1) * row + size).toInt()
        val v = WidgetView.make(context, Spot(-1, k, 0, 0, 0), desk).apply { sample = true; shape(w.toFloat(), h.toFloat()); setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); close(); pick(k) } }
        return android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(v, android.widget.LinearLayout.LayoutParams(w, h))
            addView(android.widget.TextView(context).apply { setText(k.label); typeface = Skin.mono; textSize = 11f; setTextColor(Skin.fg); setPadding(0, context.dp(7), 0, 0) })
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        motion?.cancel()
        motion = animate(1f, 0f, 170, { alpha = it }, ::gone)
    }

    private var motion: android.animation.ValueAnimator? = null
    private fun gone() { motion?.cancel(); visibility = GONE; column.removeAllViews() }

    /** On its way out it is not there any more for the finger: what is behind takes over at once. */
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        if (isOpen || e.actionMasked != android.view.MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e)
        gone()
        return false
    }

    private companion object { val ORDER = listOf(Kind.WEATHER, Kind.MUSIC, Kind.PHOTO, Kind.TASKS, Kind.MESSAGES, Kind.AGENDA, Kind.SCREEN, Kind.NOTE, Kind.SWITCHES, Kind.TIMER, Kind.CLOCK, Kind.DATE, Kind.BATTERY, Kind.COUNT, Kind.PERSON, Kind.YEAR) }
}
