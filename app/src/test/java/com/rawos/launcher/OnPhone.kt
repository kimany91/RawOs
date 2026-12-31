package com.rawos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSensor
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.lang.reflect.Proxy
import java.time.Duration
import org.junit.Assert.fail

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-w392dp-h850dp-420dpi")
/** Drives the real activity with real touch events, on a simulated phone full of apps. Frames are written to build/shots. */
@RunWith(RobolectricTestRunner::class)
abstract class OnPhone {
    protected val names = listOf(
        "Téléphone", "Messages", "Chrome", "Appareil photo", "Agenda", "Calculatrice", "Contacts", "Fichiers", "Gmail",
        "Horloge", "Instagram", "Maps", "Météo", "Musique", "Netflix", "Notes", "Photos", "Play Store", "Réglages",
        "Spotify", "TikTok", "Traduction", "Twitch", "WhatsApp", "YouTube", "Banque", "Discord", "Drive", "Forza", "Jeux",
        "Lampe", "Livres", "Radio", "SNCF", "Santé", "Shazam", "Snapchat", "Steam", "Uber", "Vélo", "Wallet", "Zelda",
    )
    protected val started = ArrayList<String>()
    protected lateinit var gyro: Sensor
    protected lateinit var activity: MainActivity
    protected lateinit var root: ViewGroup
    protected val home get() = root.getChildAt(0) as HomeView
    protected val search get() = root.getChildAt(1) as SearchPanel
    protected val drawer get() = root.getChildAt(2) as Drawer
    protected val tasks get() = root.getChildAt(3) as Tasks
    protected val console get() = root.getChildAt(4) as Console
    protected val bubble get() = root.getChildAt(5) as Bubble
    protected val sheet get() = root.getChildAt(6) as Sheet
    protected val boot get() = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BootView>().single()
    protected val shop get() = (0 until root.childCount).map(root::getChildAt).filterIsInstance<Shop>().single()
    protected val wheel get() = (0 until root.childCount).map(root::getChildAt).filterIsInstance<RawWheel>().single()
    protected val ask get() = (0 until root.childCount).map(root::getChildAt).filterIsInstance<Ask>().single()

    /** Types [s] where the app asks for a text, then confirms. */
    protected fun say(s: String) {
        fun find(v: View): android.widget.EditText? = v as? android.widget.EditText ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        find(ask)!!.run { setText(s); onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE) }
        settle()
    }

    @Before fun setUp() {
        val c = RuntimeEnvironment.getApplication()
        val launcher = c.getSystemService(LauncherApps::class.java)
        // Records what the system is asked to start
        val service = Class.forName("android.content.pm.ILauncherApps")
        ReflectionHelpers.setField(launcher, "mService", Proxy.newProxyInstance(service.classLoader, arrayOf(service)) { _, m, args ->
            if (m.name == "startActivityAsUser") started += args.filterIsInstance<ComponentName>().first().packageName
            if (m.returnType == Boolean::class.javaPrimitiveType) false else null
        })
        Prefs(c).placed = names.indices.map { "app.n$it/.Main#0" }.sortedBy { k -> Search.normalize(names[k.substring(5, k.indexOf('/')).toInt()]) }
        Prefs(c).dock = (0..3).map { "app.n$it/.Main#0" }
        c.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 76).putExtra(BatteryManager.EXTRA_SCALE, 100))
        names.forEachIndexed { i, n -> shadowOf(launcher).addActivity(Process.myUserHandle(), fakeApp(c, i, n, extra[n] ?: "app.n$i")) }
        gyro = ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE)
        shadowOf(c.getSystemService(SensorManager::class.java)).addSensor(gyro)
        // Tests never go online
        Spotify.web = Web { url, _, _ -> throw java.io.IOException("offline: $url") }
        Weather.reset(); Weather.source = Source { null }
        launch()
    }

    protected var control: org.robolectric.android.controller.ActivityController<MainActivity>? = null

    protected fun launch() {
        close()
        // Real 60 Hz frames instead of animations that finish instantly
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        control = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = control!!.get()
        activity.onWindowFocusChanged(true)
        root = (activity.findViewById<View>(android.R.id.content) as ViewGroup).getChildAt(0) as ViewGroup
        settle()
    }

    /** An activity left open can give the next test a window without any size. */
    @org.junit.After fun close() {
        control?.pause()?.stop()?.destroy()
        control = null
    }

    /** Real package names, for tests that need them. */
    protected open val extra = emptyMap<String, String>()

    protected fun fakeApp(c: Context, i: Int, name: String, pkg: String): LauncherActivityInfo {
        val info = ActivityInfo().apply {
            packageName = pkg; this.name = "$pkg.Main"; nonLocalizedLabel = name; icon = 1
            applicationInfo = ApplicationInfo().apply { packageName = pkg; flags = 0; sourceDir = "/data/app/$pkg/base.apk" }
        }
        return FakeInfo(c, info, icon(c, i, name)).build()
    }

    /** LauncherActivityInfo has no public constructor. */
    private class FakeInfo(val c: Context, val info: ActivityInfo, val icon: Drawable) {
        fun build(): LauncherActivityInfo {
            shadowOf(c.packageManager).addOrUpdateActivity(info)
            shadowOf(c.packageManager).addDrawableResolution(info.packageName, info.icon, icon)
            // Its parameters change with each version of Android
            val internal = Class.forName("android.content.pm.LauncherActivityInfoInternal").declaredConstructors.first { it.parameterTypes.firstOrNull() == ActivityInfo::class.java }.run {
                isAccessible = true
                newInstance(*parameterTypes.map { t -> when (t) { ActivityInfo::class.java -> info; android.os.UserHandle::class.java -> Process.myUserHandle(); Boolean::class.javaPrimitiveType -> false; else -> null } }.toTypedArray())
            }
            return ReflectionHelpers.callConstructor(
                LauncherActivityInfo::class.java,
                ClassParameter.from(Context::class.java, c),
                ClassParameter.from(Class.forName("android.content.pm.LauncherActivityInfoInternal"), internal),
            )
        }
    }

    protected fun icon(c: Context, i: Int, name: String): Drawable {
        val n = 324
        val bg = if (i % 4 == 0) Color.WHITE else Color.HSVToColor(floatArrayOf(i * 47f % 360, 0.8f, 0.75f))
        val ink = if (i % 4 == 0) Color.HSVToColor(floatArrayOf(i * 47f % 360, 0.9f, 0.6f)) else Color.WHITE
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; strokeWidth = 16f; textAlign = Paint.Align.CENTER; textSize = 96f; isFakeBoldText = true }
        val m = n / 2f
        when (i % 6) {
            0 -> { cv.drawCircle(m, m, 58f, p); p.color = bg; cv.drawCircle(m, m, 28f, p) }
            1 -> { cv.drawRoundRect(m - 58, m - 42, m + 58, m + 34, 22f, 22f, p); cv.drawRect(m - 30, m + 20, m - 6, m + 56, p) }
            2 -> cv.drawPath(android.graphics.Path().apply { moveTo(m - 36, m - 54); lineTo(m + 58, m); lineTo(m - 36, m + 54); close() }, p)
            3 -> { p.style = Paint.Style.STROKE; cv.drawRoundRect(m - 52, m - 52, m + 52, m + 52, 26f, 26f, p); cv.drawCircle(m, m, 24f, p) }
            4 -> for (k in 0..2) cv.drawRect(m - 50 + k * 38, m + 50 - (k + 1) * 32, m - 26 + k * 38, m + 50, p)
            else -> cv.drawText(name.take(1), m, m + 34, p)
        }
        // One legacy icon out of seven, as on a real phone
        return if (i % 7 == 6) BitmapDrawable(c.resources, b.also { cv.drawColor(bg, android.graphics.PorterDuff.Mode.DST_OVER) })
        else if (i % 6 == 3) AdaptiveIconDrawable(ColorDrawable(bg), BitmapDrawable(c.resources, b), BitmapDrawable(c.resources, b))
        else AdaptiveIconDrawable(ColorDrawable(bg), BitmapDrawable(c.resources, b))
    }

    /** Frame by frame: one big jump can skip over delayed callbacks such as a long press. */
    protected fun run(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 16)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            left -= step
        }
    }

    /** Lets the icon thread and the animations finish. */
    protected fun settle() {
        repeat(10) { run(60) }
        val end = System.nanoTime() + 30_000_000_000L
        while ((tiles().isEmpty() || tiles().any { it.app?.folder == null && it.app?.icon == null }) && System.nanoTime() < end) { Thread.sleep(5); run(1) }
        if (tiles().isEmpty()) fail("apps did not load, home is ${home.width} wide\n" + Thread.getAllStackTraces().filterKeys { it.name.startsWith("pool") }.map { (t, s) -> "$t ${s.take(25).joinToString("\n  ")}" }.joinToString("\n"))
        run(64) // one layout pass for the tiles that just arrived
    }

    protected fun touch(action: Int, x: Float, y: Float, down: Long) {
        val d = activity.resources.displayMetrics.density
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x * d, y * d, 0).run { if (activity.window.decorView === root.rootView) activity.dispatchTouchEvent(this) else root.dispatchTouchEvent(this); recycle() }
    }

    protected fun swipe(x0: Float, y0: Float, x1: Float, y1: Float, hold: Boolean = false, ms: Long = 160, mid: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x0, y0, down)
        if (hold) run(700)
        for (i in 1..10) { run(ms / 10); touch(MotionEvent.ACTION_MOVE, lerp(x0, x1, i / 10f), lerp(y0, y1, i / 10f), down) }
        mid()
        touch(MotionEvent.ACTION_UP, x1, y1, down)
    }

    protected fun shot(name: String) {
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.BLACK); root.draw(this) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** What the graphics chip shows, blur included. Slower than [shot]. */
    protected fun real(name: String): Bitmap {
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(activity.window, b, {}, android.os.Handler(Looper.getMainLooper()))
        run(16)
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    protected fun tiles(v: ViewGroup = home) = (0 until v.childCount).map(v::getChildAt).filterIsInstance<TileView>()
    /** Names on the current page, in reading order. */
    protected fun visible() = tiles().filter { it.visibility == View.VISIBLE && !it.docked }
        .sortedWith(compareBy({ it.translationY }, { it.translationX })).map { it.app!!.label }
    protected fun tile(name: String) = tiles().first { it.app!!.label == name }
    protected fun center(v: View) = activity.resources.displayMetrics.density.let { (v.translationX + v.width / 2) / it to (v.translationY + v.width / 2) / it }

    /** Left and right edges of what each tile really draws, in pixels. */
    protected fun edges() = (0 until home.childCount).map { home.getChildAt(it) as FrameView }
        .filter { it.visibility == View.VISIBLE && !it.docked }.map { it.drawnLeft() to it.drawnRight() }

    protected inline fun <reified T : View> View.findViewsOfType(): List<T> {
        val out = ArrayList<View>()
        walk(this, out)
        return out.filterIsInstance<T>()
    }

    /** Something in [where] whose name starts with [name]. */
    protected fun named(where: View, name: String) = where.findViewsOfType<View>().first { it.contentDescription?.startsWith(name) == true }

    /** Opens the settings if needed, goes to a tab and touches a line. */
    protected fun set(tab: Int, name: String) {
        if (!console.isOpen) { activity.settings(); settle() }
        console.go(tab); settle()
        named(console, name).performClick(); settle()
    }

    protected fun walk(v: View, out: MutableList<View>) {
        if (v.visibility != View.VISIBLE) return
        out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), out)
    }
}
