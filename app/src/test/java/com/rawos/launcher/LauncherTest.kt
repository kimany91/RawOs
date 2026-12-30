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

/** Drives the real activity with real touch events. Frames are written to build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-w392dp-h850dp-420dpi")
class LauncherTest {
    private val names = listOf(
        "Téléphone", "Messages", "Chrome", "Appareil photo", "Agenda", "Calculatrice", "Contacts", "Fichiers", "Gmail",
        "Horloge", "Instagram", "Maps", "Météo", "Musique", "Netflix", "Notes", "Photos", "Play Store", "Réglages",
        "Spotify", "TikTok", "Traduction", "Twitch", "WhatsApp", "YouTube", "Banque", "Discord", "Drive", "Forza", "Jeux",
        "Lampe", "Livres", "Radio", "SNCF", "Santé", "Shazam", "Snapchat", "Steam", "Uber", "Vélo", "Wallet", "Zelda",
    )
    private val started = ArrayList<String>()
    private lateinit var gyro: Sensor
    private lateinit var activity: MainActivity
    private lateinit var root: ViewGroup
    private val home get() = root.getChildAt(0) as HomeView
    private val search get() = root.getChildAt(1) as SearchPanel
    private val sheet get() = root.getChildAt(2) as Sheet
    private val boot get() = root.getChildAt(3) as BootView

    @Before fun setUp() {
        // Real 60 Hz frames instead of animations that finish instantly
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val c = RuntimeEnvironment.getApplication()
        val launcher = c.getSystemService(LauncherApps::class.java)
        // Records what the system is asked to start
        val service = Class.forName("android.content.pm.ILauncherApps")
        ReflectionHelpers.setField(launcher, "mService", Proxy.newProxyInstance(service.classLoader, arrayOf(service)) { _, m, args ->
            if (m.name == "startActivityAsUser") started += args.filterIsInstance<ComponentName>().first().packageName
            if (m.returnType == Boolean::class.javaPrimitiveType) false else null
        })
        Prefs(c).dock = (0..3).map { "app.n$it/.Main#0" }
        c.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 76).putExtra(BatteryManager.EXTRA_SCALE, 100))
        names.forEachIndexed { i, n -> shadowOf(launcher).addActivity(Process.myUserHandle(), fakeApp(c, i, n)) }
        gyro = ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE)
        shadowOf(c.getSystemService(SensorManager::class.java)).addSensor(gyro)
        val control = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = control.get()
        activity.onWindowFocusChanged(true)
        root = (activity.findViewById<View>(android.R.id.content) as ViewGroup).getChildAt(0) as ViewGroup
        settle()
    }

    private fun fakeApp(c: Context, i: Int, name: String): LauncherActivityInfo {
        val info = ActivityInfo().apply {
            packageName = "app.n$i"; this.name = "app.n$i.Main"; nonLocalizedLabel = name; icon = 1
            applicationInfo = ApplicationInfo().apply { packageName = "app.n$i"; flags = 0 }
        }
        return FakeInfo(c, info, icon(c, i, name)).build()
    }

    /** LauncherActivityInfo has no public constructor. */
    private class FakeInfo(val c: Context, val info: ActivityInfo, val icon: Drawable) {
        fun build(): LauncherActivityInfo {
            shadowOf(c.packageManager).addOrUpdateActivity(info)
            shadowOf(c.packageManager).addDrawableResolution(info.packageName, info.icon, icon)
            val internal = ReflectionHelpers.callConstructor(
                Class.forName("android.content.pm.LauncherActivityInfoInternal"),
                ClassParameter.from(ActivityInfo::class.java, info),
                ClassParameter.from(Class.forName("android.content.pm.IncrementalStatesInfo"), null),
                ClassParameter.from(android.os.UserHandle::class.java, Process.myUserHandle()),
            )
            return ReflectionHelpers.callConstructor(
                LauncherActivityInfo::class.java,
                ClassParameter.from(Context::class.java, c),
                ClassParameter.from(Class.forName("android.content.pm.LauncherActivityInfoInternal"), internal),
            )
        }
    }

    private fun icon(c: Context, i: Int, name: String): Drawable {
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
    private fun run(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 16)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            left -= step
        }
    }

    /** Lets the icon thread and the animations finish. */
    private fun settle() {
        repeat(10) { run(60) }
        val end = System.nanoTime() + 5_000_000_000L
        while ((tiles().isEmpty() || tiles().any { it.app?.icon == null }) && System.nanoTime() < end) { Thread.sleep(5); run(1) }
        run(64) // one layout pass for the tiles that just arrived
    }

    private fun touch(action: Int, x: Float, y: Float, down: Long) {
        val d = activity.resources.displayMetrics.density
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x * d, y * d, 0).run { root.dispatchTouchEvent(this); recycle() }
    }

    private fun swipe(x0: Float, y0: Float, x1: Float, y1: Float, hold: Boolean = false, ms: Long = 160, mid: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x0, y0, down)
        if (hold) run(700)
        for (i in 1..10) { run(ms / 10); touch(MotionEvent.ACTION_MOVE, lerp(x0, x1, i / 10f), lerp(y0, y1, i / 10f), down) }
        mid()
        touch(MotionEvent.ACTION_UP, x1, y1, down)
    }

    private fun shot(name: String) {
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.BLACK); root.draw(this) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tiles(v: ViewGroup = home) = (0 until v.childCount).map(v::getChildAt).filterIsInstance<TileView>()
    /** Names on the current page, in reading order. */
    private fun visible() = tiles().filter { it.visibility == View.VISIBLE && !it.docked }
        .sortedWith(compareBy({ it.translationY }, { it.translationX })).map { it.app!!.label }
    private fun tile(name: String) = tiles().first { it.app!!.label == name }
    private fun center(v: View) = activity.resources.displayMetrics.density.let { (v.translationX + v.width / 2) / it to (v.translationY + v.width / 2) / it }

    @Test fun `swiping turns the page with a stretch and comes to rest`() {
        shot("home")
        val first = visible()
        swipe(340f, 600f, 120f, 600f) { shot("turn_drag") }
        run(100); shot("turn_mid")
        settle(); shot("page2")
        assertTrue(visible().isNotEmpty())
        assertTrue(visible().none { it in first })
        swipe(60f, 600f, 340f, 600f); settle()
        assertEquals(first, visible())
        swipe(60f, 600f, 340f, 600f) { shot("overscroll") }; settle()
        assertEquals(first, visible())
    }

    @Test fun `swiping up opens search, typing filters, back closes`() {
        swipe(200f, 700f, 200f, 560f, ms = 400) { shot("search_pull") }
        settle()
        assertTrue(search.isOpen); shot("search")
        fun find(v: View): EditText? = v as? EditText ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        find(search)!!.setText("me"); settle(); shot("search_typed")
        find(search)!!.setText("xyz"); settle(); shot("search_none")
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertFalse(search.isOpen)
        assertEquals(View.GONE, search.visibility)
    }

    /** Turns the phone around its long axis at [rate] rad/s. */
    private fun rotate(rate: Float, ms: Int) = repeat(ms / 20) {
        run(20)
        shadowOf(activity.getSystemService(SensorManager::class.java)).sendSensorEventToListeners(
            SensorEventBuilder.newBuilder().setSensor(gyro).setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(0f, rate, 0f)).build(),
        )
    }

    @Test fun `turning the phone changes page both ways, unless disabled`() {
        val first = visible()
        rotate(0f, 200); rotate(4f, 200); rotate(-4f, 200); rotate(0f, 1500)
        val second = visible()
        assertTrue(second.isNotEmpty() && second.none { it in first })
        rotate(-4f, 200); rotate(0f, 1500)
        assertEquals(first, visible())
        activity.settings(); settle()
        val panel = (sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        panel.getChildAt(panel.childCount - 1).performClick()
        sheet.close(); settle()
        rotate(4f, 200); rotate(0f, 1000)
        assertEquals(first, visible())
    }

    @Test fun `small pull does not open search`() {
        swipe(200f, 700f, 200f, 665f, ms = 600); settle()
        assertFalse(search.isOpen)
    }

    @Test fun `opening an app plays the boot screen then starts it`() {
        val t = tile("Agenda")
        t.performClick()
        var ms = 0
        while (started.isEmpty() && ms < 2000) {
            if (ms % 128 == 0) shot("boot_${ms / 128}")
            run(16); ms += 16
        }
        assertTrue("took $ms ms", ms in 600..720)
        settle()
        assertFalse(boot.isRunning)
        assertEquals(listOf("app.n4"), started)
        run(3000)
        assertEquals(View.GONE, boot.visibility)
    }

    @Test fun `dragging reorders and the order survives`() {
        val a = visible()[0]; val c = visible()[2]
        val (x0, y0) = center(tile(a)); val (x1, y1) = center(tile(c))
        swipe(x0, y0, x1, y1, hold = true) { shot("drag") }
        settle()
        assertEquals(a, visible()[2])
        assertEquals(tile(a).app!!.key, Prefs(activity).home!![2])
    }

    @Test fun `long press shows the menu and removing hides the app from home only`() {
        val (x, y) = center(tile("Agenda"))
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, down); run(700); touch(MotionEvent.ACTION_UP, x, y, down)
        settle(); shot("menu")
        assertTrue(sheet.isOpen)
        val panel = (sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        panel.getChildAt(1).performClick(); settle()
        assertTrue(tiles().none { it.app!!.label == "Agenda" })
    }

    @Test fun `long press on nothing opens settings and themes apply`() {
        val y = (home.height / activity.resources.displayMetrics.density) - 5
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 8f, y, down); run(700); touch(MotionEvent.ACTION_UP, 8f, y, down)
        settle(); shot("settings")
        assertTrue(sheet.isOpen)
        val panel = (sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        fun tap(label: String) = (1 until panel.childCount).map(panel::getChildAt).first { ((it as ViewGroup).getChildAt(0) as android.widget.TextView).text == label }.performClick()
        tap("Thème"); settle(); shot("settings_light")
        sheet.close(); settle(); shot("light")
        activity.settings(); settle(); tap("Icônes"); settle()
        sheet.close(); settle(); shot("light_color")
        assertFalse(Prefs(activity).dark)
        assertTrue(Prefs(activity).color)
    }
}
