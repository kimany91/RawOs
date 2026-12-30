package com.rawos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import java.text.Collator
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

class App(val key: String, val label: String, val component: ComponentName, val user: UserHandle, val system: Boolean) {
    val search = Search.normalize(label)
    var icon: Icon? = null
}

/** [mask] icons are alpha only and tinted when drawn; colour icons fill the frame with [edge]. */
class Icon(val bitmap: Bitmap, val mask: Boolean, val edge: Int) {
    /** Low resolution version with four shades, as on a cartridge boot screen. */
    val sprite: Bitmap by lazy {
        val n = SPRITE
        val big = Bitmap.createBitmap(n * 4, n * 4, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
        // Glyphs have wide margins: crop them so the logo reads from afar
        val cut = if (mask) bitmap.width / 8 else 0
        val area = Rect(cut, cut, bitmap.width - cut, bitmap.height - cut)
        Canvas(big).drawBitmap(bitmap, area, Rect(0, 0, n * 4, n * 4), paint)
        val src = IntArray(n * 4 * n * 4)
        big.getPixels(src, 0, n * 4, 0, 0, n * 4, n * 4)
        val out = IntArray(n * n) { i ->
            var a = 0; var r = 0; var g = 0; var b = 0
            for (y in 0 until 4) for (x in 0 until 4) {
                val p = src[(i / n * 4 + y) * n * 4 + i % n * 4 + x]
                a += Color.alpha(p); r += Color.red(p); g += Color.green(p); b += Color.blue(p)
            }
            if (mask) Color.argb(Math.round(a / 16f / 85f) * 85, 255, 255, 255)
            else Color.argb(if (a > 16 * 100) 255 else 0, r / 16 / 36 * 36, g / 16 / 36 * 36, b / 16 / 36 * 36)
        }
        Bitmap.createBitmap(out, n, n, Bitmap.Config.ARGB_8888)
    }

    companion object { const val SPRITE = 28 }
}

/** Loads installed apps, then their icons, off the main thread. */
class Apps(private val c: Context, private val onChange: (List<App>) -> Unit, private val onIcon: (App) -> Unit) {
    private val launcher = c.getSystemService(LauncherApps::class.java)
    private val users = c.getSystemService(UserManager::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    private var size = 0
    private var color = false
    var onRemoved: (String, UserHandle) -> Unit = { _, _ -> }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) { onRemoved(p, u); load(size, color) }
        override fun onPackageAdded(p: String, u: UserHandle) = load(size, color)
        override fun onPackageChanged(p: String, u: UserHandle) = load(size, color)
        override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = load(size, color)
        override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = load(size, color)
    }

    fun start() = launcher.registerCallback(callback, main)

    fun stop() {
        launcher.unregisterCallback(callback)
        generation++
        worker.shutdown()
    }

    fun serial(u: UserHandle) = users.getSerialNumberForUser(u)

    fun load(size: Int, color: Boolean) {
        if (size <= 0) return
        this.size = size
        this.color = color
        val gen = ++generation
        worker.execute {
            val infos = users.userProfiles.flatMap { u ->
                runCatching { launcher.getActivityList(null, u) }.getOrDefault(emptyList())
            }
            val collator = Collator.getInstance()
            val apps = infos.map {
                App(
                    it.componentName.flattenToShortString() + "#" + serial(it.user), it.label.toString(),
                    it.componentName, it.user, it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                ) to it
            }.sortedWith { a, b -> collator.compare(a.first.label, b.first.label) }
            main.post { if (gen == generation) onChange(apps.map { it.first }) }
            for ((app, info) in apps) {
                if (gen != generation) return@execute
                val icon = runCatching { Icons.render(info.getIcon(0), size, color) }.getOrNull() ?: continue
                main.post { app.icon = icon; if (gen == generation) onIcon(app) }
            }
        }
    }
}

object Icons {
    fun render(d: Drawable, size: Int, color: Boolean): Icon {
        val adaptive = d as? AdaptiveIconDrawable
        if (!color && adaptive != null && Build.VERSION.SDK_INT >= 33) {
            adaptive.monochrome?.let { glyph ->
                val b = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
                glyph.mutate().setTint(Color.WHITE)
                bleed(glyph, size).draw(Canvas(b))
                return Icon(b, true, 0)
            }
        }
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(b)
        if (adaptive != null) {
            // Draw the raw layers: no round mask, the frame itself is the shape.
            adaptive.background?.let { bleed(it, size).draw(canvas) }
            adaptive.foreground?.let { bleed(it, size).draw(canvas) }
        } else {
            val m = (size * 0.17f).toInt()
            d.setBounds(m, m, size - m, size - m)
            d.draw(canvas)
        }
        val px = IntArray(size * size)
        b.getPixels(px, 0, size, 0, 0, size, size)
        val edge = edgeColor(px, size)
        if (color) return Icon(b, false, edge)
        if (edge != 0) return Icon(toMask(px, size, edge), true, 0)
        val plate = plateColor(px, size)
        if (plate != 0) {
            // The plate disappears, so let its glyph use the whole frame
            b.eraseColor(0)
            d.setBounds(0, 0, size, size)
            d.draw(canvas)
            b.getPixels(px, 0, size, 0, 0, size, size)
        }
        return Icon(toMask(px, size, plate), true, 0)
    }

    /** Adaptive layers are 108dp for 72dp visible, so they overflow by a quarter on each side. */
    private fun bleed(d: Drawable, size: Int) = d.apply { setBounds(-size / 4, -size / 4, size + size / 4, size + size / 4) }

    /** Median colour of the outline, or 0 when the icon does not fill the frame. */
    private fun edgeColor(px: IntArray, n: Int): Int {
        val e = ArrayList<Int>(n * 4)
        for (i in 0 until n) { e += px[i]; e += px[(n - 1) * n + i]; e += px[i * n]; e += px[i * n + n - 1] }
        if (e.count { Color.alpha(it) > 200 } < e.size * 3 / 4) return 0
        return median(e)
    }

    /**
     * Old icons often are a solid square or disc with a glyph on it. Returns the colour of
     * that plate, or 0 when the icon is a free shape.
     */
    private fun plateColor(px: IntArray, n: Int): Int {
        fun solid(x: Int, y: Int) = x in 0 until n && y in 0 until n && Color.alpha(px[y * n + x]) > 200
        var x0 = n; var x1 = -1; var y0 = n; var y1 = -1
        var area = 0
        val rim = ArrayList<Int>()
        val d = max(1, n / 40)
        for (y in 0 until n) for (x in 0 until n) if (solid(x, y)) {
            area++
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
            if (!solid(x - d, y) || !solid(x + d, y) || !solid(x, y - d) || !solid(x, y + d)) rim += px[y * n + x]
        }
        if (rim.isEmpty() || area < 0.72f * (x1 - x0 + 1) * (y1 - y0 + 1)) return 0
        val plate = median(rim)
        // Without a glyph on it, the plate is the icon
        val glyph = px.count { Color.alpha(it) > 200 && distance(it, plate) > 0.15f }
        return if (glyph > area / 100) plate else 0
    }

    private fun median(c: List<Int>): Int {
        fun mid(f: (Int) -> Int) = c.map(f).sorted()[c.size / 2]
        return Color.rgb(mid(Color::red), mid(Color::green), mid(Color::blue))
    }

    private fun distance(a: Int, b: Int) = max(
        abs(Color.red(a) - Color.red(b)), max(abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b))),
    ) / 255f

    /**
     * Turns any icon into a glyph: the further a pixel is from the background colour,
     * the brighter it gets, so coloured and white icons end up looking alike.
     */
    private fun toMask(px: IntArray, n: Int, edge: Int): Bitmap {
        val v = FloatArray(px.size)
        for (i in px.indices) {
            val p = px[i]
            v[i] = if (edge != 0) {
                Color.alpha(p) / 255f * distance(p or 0xFF000000.toInt(), edge)
            } else {
                Color.alpha(p) / 255f * (0.3f + 0.7f * Color.luminance(p or 0xFF000000.toInt()))
            }
        }
        val top = v.sortedArray()[(v.size * 0.97f).toInt()].coerceAtLeast(0.08f)
        val out = IntArray(px.size) {
            val t = (v[it] / top).coerceIn(0f, 1f)
            val s = if (edge != 0) ((t - 0.12f) / 0.88f).coerceIn(0f, 1f) else t
            Color.argb((s * 255).toInt(), 255, 255, 255)
        }
        return Bitmap.createBitmap(out, n, n, Bitmap.Config.ARGB_8888).run { extractAlpha().also { recycle() } }
    }
}
