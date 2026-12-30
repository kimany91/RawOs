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

class LauncherTest : OnPhone() {
    @Test fun `the page follows the finger, columns fall into place one after the other`() {
        shot("home")
        val first = visible()
        val still = edges()
        val x0 = tile("Agenda").let { it.translationX to it.width }
        swipe(320f, 600f, 150f, 600f, ms = 300) {
            shot("turn_drag")
            assertTrue("both pages are on screen", visible().size > first.size)
        }
        // Nobody touches a neighbour, and every column has its own pace
        val spread = HashSet<Int>()
        for (i in 1..40) {
            run(16); if (i % 3 == 1 && i < 25) shot("fly_${i / 3}")
            val row = tiles().filter { it.visibility == View.VISIBLE && !it.docked }.groupBy { it.translationY }.values.map { r -> r.sortedBy { it.translationX } }
            row.forEach { r -> r.zipWithNext { a, b -> assertTrue("${a.app!!.label} and ${b.app!!.label} overlap", b.drawnLeft() > a.drawnRight()); spread += Math.round(b.translationX - a.translationX) } }
        }
        assertTrue("spacing breathes: $spread", spread.max() - spread.min() > 15)
        settle(); shot("page2")
        assertTrue(visible().isNotEmpty() && visible().none { it in first })
        assertTrue(tiles().filter { it.visibility == View.VISIBLE }.all { it.alpha == 1f && it.scaleX == 1f })
        swipe(60f, 600f, 340f, 600f); settle()
        assertEquals(first, visible())
        assertEquals(still, edges())
        assertEquals(x0.first, tile("Agenda").translationX, 0f)
    }

    @Test fun `a page is caught in full flight without a jump`() {
        val first = visible()
        swipe(320f, 600f, 200f, 600f, ms = 100); run(80)
        val t = tiles().first { it.app!!.label == first[1] }
        val before = t.translationX
        swipe(300f, 600f, 280f, 600f, ms = 60) { assertEquals(before, t.translationX, home.width * 0.3f) }
        settle()
        assertTrue(visible().none { it in first })
    }

    @Test fun `short or impossible pulls come back`() {
        val first = visible()
        val still = edges()
        swipe(300f, 600f, 265f, 600f, ms = 900); settle()
        assertEquals(first, visible()); assertEquals(still, edges())
        swipe(60f, 600f, 340f, 600f) {
            shot("overscroll")
            assertTrue(edges().all { it.second <= home.width })
        }
        settle()
        assertEquals(first, visible()); assertEquals(still, edges())
    }

    @Test fun `quick swipes in a row each turn a page`() {
        val first = visible()
        swipe(320f, 600f, 200f, 600f, ms = 100); run(120)
        swipe(200f, 600f, 320f, 600f, ms = 100); run(120)
        swipe(320f, 600f, 200f, 600f, ms = 100); settle()
        assertTrue("$first then ${visible()}", visible().isNotEmpty() && visible().none { it in first })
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

    @Test fun `first home screen is short and the user picks the rest`() {
        Prefs(activity).placed = null
        launch()
        val fresh = tiles().filter { !it.docked }
        assertTrue("${fresh.size}", fresh.size < 10)
    }

    @Test fun `picking apps adds and removes them from home only`() {
        activity.settings(); settle()
        val panel = (sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        (1 until panel.childCount).map(panel::getChildAt).first { ((it as ViewGroup).getChildAt(0) as android.widget.TextView).text == "Apps de l’accueil" }.performClick()
        settle()
        assertTrue(search.isOpen)
        fun inList(v: View): TileView? = (v as? TileView)?.takeIf { it.app?.label == "Banque" } ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { inList(g.getChildAt(it)) } }
        assertTrue(inList(search)!!.marked)
        inList(search)!!.performClick(); settle(); shot("pick")
        assertFalse(inList(search)!!.marked)
        assertTrue(tiles().none { it.app!!.label == "Banque" })
        inList(search)!!.performClick(); settle()
        assertTrue(tiles().any { it.app!!.label == "Banque" })
        assertTrue(started.isEmpty())
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertFalse(search.isOpen)
    }

    @Test fun `carrying an app past the last page makes a new one`() {
        val app = "Agenda"
        val (x, y) = center(tile(app))
        val before = Prefs(activity).placed!!.count { it == "|" }
        swipe(320f, 600f, 200f, 600f); settle()
        val moved = visible().first()
        val (x1, y1) = center(tile(moved))
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x1, y1, down); run(700)
        for (i in 1..10) { run(16); touch(MotionEvent.ACTION_MOVE, lerp(x1, 386f, i / 10f), y1, down) }
        run(1100)
        touch(MotionEvent.ACTION_MOVE, x, y, down); run(32)
        touch(MotionEvent.ACTION_UP, x, y, down); settle()
        assertEquals(listOf(moved), visible())
        assertTrue(Prefs(activity).placed!!.count { it == "|" } > before)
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
            if (ms % 48 == 0) shot("boot_${ms / 48}")
            run(16); ms += 16
        }
        assertTrue("took $ms ms", ms in 220..320)
        settle()
        assertFalse(boot.isRunning)
        assertEquals(listOf("app.n4"), started)
        run(3000)
        assertEquals(View.GONE, boot.visibility)
    }

    @Test fun `dragging reorders and the order survives`() {
        val a = visible()[0]; val c = visible()[2]
        val (x0, y0) = center(tile(a)); val (x1, y1) = center(tile(c))
        // Between two tiles: right on one, it would go in a drawer with it
        swipe(x0, y0, x1 + 32, y1, hold = true) { shot("drag") }
        settle()
        assertEquals(a, visible()[2])
        assertEquals(tile(a).app!!.key, Prefs(activity).placed!![2])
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
        touch(MotionEvent.ACTION_DOWN, 3f, y, down); run(700); touch(MotionEvent.ACTION_UP, 3f, y, down)
        settle(); shot("settings")
        assertTrue(sheet.isOpen)
        val panel = (sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        fun tap(label: String) = (1 until panel.childCount).map(panel::getChildAt).first { ((it as ViewGroup).getChildAt(0) as android.widget.TextView).text == label }.performClick()
        tap("Thème"); settle(); shot("settings_light")
        sheet.close(); settle(); shot("light")
        activity.settings(); settle(); tap("Icônes"); settle()
        sheet.close(); settle(); shot("light_color")
        // The icons follow the theme at once
        fun plates() = tiles().map { Color.luminance(it.app!!.icon!!.bitmap.getPixel(2, 2)) }
        assertTrue("${plates()}", plates().any { it > 0.9f })
        activity.settings(); settle(); tap("Thème"); settle()
        sheet.close(); settle(); shot("dark_color")
        assertTrue("${plates()}", plates().none { it > 0.9f })
        activity.settings(); settle(); tap("Thème"); settle(); sheet.close(); settle()
        assertTrue("${plates()}", plates().any { it > 0.9f })
        assertFalse(Prefs(activity).dark)
        assertTrue(Prefs(activity).color)
    }

    @Test fun `the arrow rises, opens into the bar and blurs what is behind`() {
        fun sharp(b: Bitmap): Long { var n = 0L; for (y in 300 until 2000 step 7) for (x in 4 until 1000 step 3) n += Math.abs(Color.green(b.getPixel(x, y)) - Color.green(b.getPixel(x + 1, y))); return n }
        val before = real("blur_0")
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 200f, 760f, down)
        for (i in 1..20) {
            run(16); touch(MotionEvent.ACTION_MOVE, 200f, 760f - i * 14f, down)
            if (i % 5 == 0) real("pull_$i")
        }
        touch(MotionEvent.ACTION_UP, 200f, 480f, down)
        for (i in 1..6) { run(48); real("rise_$i") }
        settle()
        assertTrue(search.isOpen)
        // Without what is on top, only the blur is left to judge
        for (i in 0 until search.childCount) search.getChildAt(i).visibility = View.INVISIBLE
        run(32)
        val after = real("blur_1")
        assertTrue("${sharp(before)} then ${sharp(after)}", sharp(after) * 10 < sharp(before))
    }

    /**
     * Android may lay the grid out at any time, even hidden: when a finger comes after a real
     * keyboard, for one. It crashes if the list became shorter without a word.
     */
    @Test fun `the apps behind the results never change without the grid knowing`() {
        activity.openSearch(); settle()
        val grid = search.findViewsOfType<android.widget.GridView>().single()
        val field = search.findViewsOfType<EditText>().first()
        for (q in listOf("me", "xyz", "")) {
            field.setText(q); settle()
            assertEquals("'$q'", grid.count, grid.adapter.count)
        }
        assertEquals(names.size, grid.count)
    }

    @Suppress("DEPRECATION")
    private fun keyboard(px: Int) = root.dispatchApplyWindowInsets(android.view.WindowInsets.Builder().setSystemWindowInsets(android.graphics.Insets.of(0, 0, 0, px)).build())

    @Test fun `the bar waits under the thumb, rides on the keyboard and comes back down on enter`() {
        activity.openSearch(); settle()
        val field = search.findViewsOfType<EditText>().first()
        val box = field.parent as View
        fun top() = box.top + box.translationY
        val low = top()
        shot("bar_rest")
        assertTrue("near the bottom: $low", low > home.height * 0.85f)
        assertFalse(field.isCursorVisible)
        val k = (home.height * 0.36f).toInt()

        // The thumb touches it, the keyboard comes: the bar goes up with it and hops a little
        val d = activity.resources.displayMetrics.density
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 196f, (low + box.height / 2) / d, t); run(50); touch(MotionEvent.ACTION_UP, 196f, (low + box.height / 2) / d, t)
        assertTrue(field.isFocused)
        keyboard(k)
        var best = low
        for (i in 1..40) { run(16); best = minOf(best, top()); if (i in listOf(3, 6, 10, 16)) shot("bar_up_$i") }
        settle(); shot("bar_up")
        assertEquals(low - k, top(), 1f)
        assertTrue("hops: ${low - k - best}", low - k - best in 4f..80f)
        assertTrue(field.isCursorVisible)
        field.setText("me"); settle(); shot("bar_typed")

        // Enter: back down, the results have the whole screen, the words stay
        field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        keyboard(0)
        for (i in 1..12) { run(16); if (i in listOf(4, 8, 12)) shot("bar_down_$i") }
        settle(); shot("bar_results")
        assertTrue(search.isOpen); assertTrue(started.isEmpty())
        assertEquals(low, top(), 1f); assertEquals("me", field.text.toString())

        // And again
        keyboard(k); settle(); assertEquals(low - k, top(), 1f)
        keyboard(0); settle()
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertFalse(search.isOpen)
    }

    @Config(sdk = [34, 35, 36])
    @Test fun `the wallpaper shows at once, in the same window`() {
        fun window() = activity.window.attributes.run {
            assertTrue("shows the wallpaper", flags and android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER != 0)
            assertTrue("see-through surface", android.graphics.PixelFormat.formatHasAlpha(format))
        }
        // What the system reads before the app even starts
        val theme = activity.packageManager.getActivityInfo(activity.componentName, 0).themeResource
        activity.resources.newTheme().run { applyStyle(theme, true); obtainStyledAttributes(intArrayOf(android.R.attr.windowShowWallpaper)) }.run { assertTrue(getBoolean(0, false)); recycle() }
        fun back() = Color.alpha((root.background as ColorDrawable).color)
        window(); assertEquals("raw hides it", 255, back())
        val same = activity
        activity.settings(); settle()
        val panel = (sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        fun tap() = (1 until panel.childCount).map(panel::getChildAt).first { ((it as ViewGroup).getChildAt(0) as android.widget.TextView).text == "Fond" }.performClick()
        tap(); settle()
        window(); assertTrue("${back()}", back() < 80)
        assertTrue(activity === same && !same.isFinishing && sheet.isOpen)
        tap(); settle(); assertEquals(255, back())
    }
}
