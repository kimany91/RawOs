package com.rawos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import android.util.DisplayMetrics
import java.text.Collator
import java.util.concurrent.Executors

class App(val key: String, val label: String, val component: ComponentName, val user: UserHandle, val system: Boolean, val kind: Int = -1) {
    val search = Search.normalize(label)
    var icon: Icon? = null
    /** Not an app then, but a drawer full of them. */
    var folder: Folder? = null
}

/** [mask] icons are alpha only and tinted when drawn; colour icons cover the frame and [edge] is their border colour. */
class Icon(val bitmap: Bitmap, val mask: Boolean, val edge: Int) {
    val shader by lazy { BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }

    /** Low resolution version with four shades, as on a cartridge boot screen. */
    val sprite: Bitmap by lazy {
        val n = SPRITE
        val big = Bitmap.createBitmap(n * 4, n * 4, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
        // Glyphs have wide margins: crop them so the logo reads from afar
        val cut = if (mask) bitmap.width * 21 / 100 else 0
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
    private var dark = true
    /** Keys whose icons should be loaded before the others, in order. */
    var first: () -> List<String> = { emptyList() }
    var onRemoved: (String, UserHandle) -> Unit = { _, _ -> }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) { changed += p; onRemoved(p, u); load(size, color) }
        override fun onPackageAdded(p: String, u: UserHandle) { changed += p; load(size, color) }
        override fun onPackageChanged(p: String, u: UserHandle) { changed += p; load(size, color) }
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

    /** RawOs's own icons as they are drawn, in red. */
    private val plain = HashMap<App, Icon>()

    /** Those follow the accent. Called on the worker. */
    private fun own(app: App, icon: Icon): Icon { plain[app] = icon; return Icons.repaint(icon, Skin.accent) }

    /** Another accent: only the icons of RawOs have to change. */
    fun recolor() {
        val gen = generation
        worker.execute {
            if (color) for ((app, icon) in plain.toMap()) {
                val new = Icons.repaint(icon, Skin.accent)
                main.post { if (gen == generation) { app.icon = new; onIcon(app) } }
            }
        }
    }

    fun load(size: Int, color: Boolean, dark: Boolean = this.dark) {
        if (size <= 0) return
        this.dark = dark
        this.size = size
        this.color = color
        val gen = ++generation
        worker.execute {
            plain.clear()
            // Right after a start: what was there last time, at once, while the real list is being read
            val setting = Triple(size, color, dark)
            var shown = emptyList<App>()
            if (known.isEmpty() || setting != knownFor) {
                known.clear(); knownFor = setting
                val kept = shelf.read(size, color, dark, users::getUserForSerialNumber)
                for (k in kept) { k.app.icon = k.icon; known[k.app.key] = k }
                shown = kept.map { it.app }
                if (shown.isNotEmpty()) main.post { if (gen == generation) onChange(shown) }
            }
            for (p in changed.toList()) { known.values.removeAll { it.app.component.packageName == p }; changed.remove(p) }

            val infos = users.userProfiles.flatMap { u ->
                runCatching { launcher.getActivityList(null, u) }.getOrDefault(emptyList())
            }
            val collator = Collator.getInstance()
            val apps = infos.map {
                App(
                    it.componentName.flattenToShortString() + "#" + serial(it.user), it.label.toString(),
                    it.componentName, it.user, it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0, it.applicationInfo.category,
                ) to it
            }.sortedWith { a, b -> collator.compare(a.first.label, b.first.label) }
            // An update moves the app to another place
            fun ready(app: App, info: LauncherActivityInfo) = known[app.key]?.takeIf { it.stamp.isNotEmpty() && it.stamp == info.applicationInfo.sourceDir }?.icon
            for ((app, info) in apps) app.icon = ready(app, info)
            // Nothing new: those on screen stay
            val same = shown.size == apps.size && shown.indices.all { shown[it].key == apps[it].first.key && shown[it].label == apps[it].first.label }
            val live = if (same) shown else apps.map { it.first }
            if (!same) main.post { if (gen == generation) onChange(live) }
            // What you see first gets its icon first
            val rank = first().withIndex().associate { it.value to it.index }
            var fresh = !same
            for (n in apps.indices.sortedBy { rank[apps[it].first.key] ?: Int.MAX_VALUE }) {
                if (gen != generation) return@execute
                val app = live[n]; val info = apps[n].second
                val own = app.component.packageName == c.packageName
                if (!own && apps[n].first.icon != null) continue
                val icon = runCatching {
                    if (!color && own) Icons.symbol(c.getDrawable(when (app.component.className) { MementoActivity::class.java.name -> R.drawable.ic_memento_mono; SkyActivity::class.java.name -> R.drawable.ic_sky_mono; else -> R.drawable.ic_mono })!!, Color.WHITE, size, false)
                    else Symbol.of(app.component)?.let { Icons.symbol(c.getDrawable(it.drawable)!!, it.color, size, color, dark) }
                        ?: Icons.render(info.getIcon(DisplayMetrics.DENSITY_XXXHIGH), size, color, dark)
                            .let { if (own) own(app, it) else it }
                }.getOrNull() ?: continue
                known[app.key] = Shelf.Kept(app, info.applicationInfo.sourceDir.orEmpty(), icon)
                if (!own) fresh = true
                main.post { app.icon = icon; if (gen == generation) onIcon(app) }
            }
            val here = live.mapTo(HashSet()) { it.key }
            if (known.keys.retainAll(here)) fresh = true
            if (fresh && gen == generation) shelf.write(live.mapNotNull { a -> known[a.key]?.let { Shelf.Kept(a, it.stamp, it.icon) } }, size, color, dark, ::serial)
        }
    }

    // Only touched on the worker
    private val shelf = Shelf(c)
    private val known = HashMap<String, Shelf.Kept>()
    private var knownFor: Any? = null
    /** Packages that may have another icon now. */
    private val changed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
}
