package com.rawos.launcher

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Coming back from an app the phone is busy, and the finger does not wait. */
class BusyTest : OnPhone() {
    private val dp get() = activity.resources.displayMetrics.density
    private val tall get() = root.height / dp
    private val gapX get() = (home.margin + home.size + home.gap / 2f) / dp
    private fun homeKey() { control!!.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) }

    /** What Android tells of a swipe it had no time for: [mid] moments between its two ends. */
    private fun lump(x0: Float, y0: Float, x1: Float, y1: Float, mid: Int = 0, end: Int = MotionEvent.ACTION_UP, ms: Long = 200) {
        val d = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x0, y0, d); run(ms)
        for (i in 1..mid) touch(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / mid, y0 + (y1 - y0) * i / mid, d)
        touch(end, x1, y1, d)
    }

    @Test fun `a swipe heard all at once opens the apps, or turns the page`() {
        val icon = tiles().first { it.isShown && !it.docked }; val p = IntArray(2).also(icon::getLocationInWindow)
        val ix = (p[0] + icon.width / 2) / dp; val iy = (p[1] + icon.size / 2) / dp
        for (mid in 0..2) for ((x, y) in listOf(gapX to 560f, ix to iy + 300, ix to tall - 60)) {
            started.clear()
            lump(x, y, x, y - 240, mid, ms = 120); settle()
            assertTrue("$x $y $mid", search.isOpen); assertTrue("not a touch", started.isEmpty()); assertFalse(wheel.isOpen)
            search.close(); settle()
        }
        val first = visible().first()
        for (mid in 0..2) {
            lump(gapX + 200, 500f, gapX, 505f, mid, ms = 120); settle(); assertNotEquals("$mid", first, visible().first())
            lump(gapX, 500f, gapX + 200, 505f, mid, ms = 120); settle(); assertEquals("$mid", first, visible().first())
        }
        // Still a touch, and still nothing for a small slip
        lump(ix, iy, ix, iy - 3, ms = 60); run(2500); assertEquals(1, started.size)
        lump(gapX, 560f, gapX, 540f, 2, ms = 60); settle(); assertFalse(search.isOpen)
    }

    /** A phone without buttons: the system listens to the last 32 dp. */
    private fun gestures() {
        val i = android.graphics.Insets.of(0, 0, 0, (32 * dp).toInt())
        root.dispatchApplyWindowInsets(android.view.WindowInsets.Builder().setInsets(android.view.WindowInsets.Type.mandatorySystemGestures(), i).build())
    }

    @Test fun `from the very bottom the system takes the finger, the apps open all the same`() {
        gestures()
        for ((mid, up) in listOf(2 to 200f, 1 to 30f, 1 to 12f, 0 to 12f)) {
            lump(200f, tall - 4, 200f, tall - 4 - up, mid, MotionEvent.ACTION_CANCEL, 60); run(80)
            // It then says that the home button was pressed
            homeKey(); settle()
            assertTrue("$mid $up", search.isOpen); assertFalse(wheel.isOpen)
            // From there the same gesture goes back home, even at once
            lump(200f, tall - 4, 200f, tall - 60, 1, MotionEvent.ACTION_CANCEL, 60); homeKey(); settle()
            assertFalse("$mid $up", search.isOpen)
        }
        // Not for a finger taken elsewhere, or sideways to change app
        lump(200f, 500f, 200f, 480f, 1, MotionEvent.ACTION_CANCEL, 60); settle(); assertFalse(search.isOpen)
        lump(200f, tall - 4, 320f, tall - 24, 1, MotionEvent.ACTION_CANCEL, 60); settle(); assertFalse(search.isOpen)
        homeKey(); settle(); assertFalse(search.isOpen)
    }

    @Test fun `right after an app, whatever is still closing`() {
        for (wait in listOf(0L, 40L, 120L, 260L, 600L)) {
            activity.openSearch(); settle(); assertTrue(search.isOpen)
            control!!.pause(); run(100); control!!.resume(); homeKey(); run(wait)
            swipe(gapX, 600f, gapX, 300f, ms = 120); settle()
            assertTrue("$wait", search.isOpen); search.close(); settle()
            control!!.pause().stop(); run(500); homeKey(); control!!.restart().start().resume(); run(wait)
            swipe(gapX, 600f, gapX, 300f, ms = 120); settle()
            assertTrue("stopped $wait", search.isOpen); search.close(); settle()
        }
    }

    @Test fun `going home with a gesture always closes what is there, and nothing that came after`() {
        gestures()
        fun low(end: Int) { gestures(); lump(200f, tall - 4, 200f, tall - 300, 1, end, 120) }
        val late = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) for (told in listOf(false, true)) {
            for ((name, open) in listOf<Pair<String, () -> Unit>>("apps" to { activity.openSearch() }, "settings" to { console.open(null) }, "torches" to { tasks.open() }, "sheet" to { sheet.show("x", listOf(Sheet.Row("a") {})) }, "widgets" to { shop.open(home.size, home.gap, home.margin, home.rowStep) }, "ask" to { ask.show("x") {} })) {
                open(); settle()
                low(end); run(60)
                assertFalse("$name $end", search.isOpen || console.isOpen || tasks.isOpen || sheet.isOpen || shop.isOpen || ask.isOpen)
                // At once the apps again, and only then does the system say that it went home
                swipe(gapX, 600f, gapX, 380f, ms = 110); run(60)
                if (told) control!!.newIntent(late)
                settle(); assertTrue("$name $end $told", search.isOpen)
                low(end); settle(); assertFalse(search.isOpen); run(1600)
            }
        }
        // Pressed for good, it closes them, and the word that comes late from an app does not
        activity.openSearch(); settle(); homeKey(); settle(); assertFalse(search.isOpen)
        control!!.pause().stop(); run(300); control!!.restart().start().resume()
        swipe(gapX, 600f, gapX, 380f, ms = 110); control!!.newIntent(Intent(late).addFlags(Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT)); settle()
        assertTrue(search.isOpen)
    }
}
