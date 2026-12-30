package com.rawos.launcher

import android.os.SystemClock
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hold, pull, let go. */
class RawWheelTest : OnPhone() {
    private val dp get() = activity.resources.displayMetrics.density
    /** Between two columns: nothing is there. */
    private val x get() = (home.margin + home.size + home.gap / 2f) / dp
    private val y = 520f
    private fun key(i: Int) = "app.n$i/.Main#0"

    private fun pull(dx: Float, dy: Float, hold: Long = 300, mid: () -> Unit = {}, up: Int = MotionEvent.ACTION_UP) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, down); run(hold)
        for (i in 1..4) { run(16); touch(MotionEvent.ACTION_MOVE, x + dx * i / 4, y + dy * i / 4, down) }
        mid()
        touch(up, x + dx, y + dy, down)
    }

    @Test fun `each direction opens its own app`() {
        Prefs(activity).slots = (10..17).map(::key); Prefs(activity).guess = false
        val way = listOf(0 to -1, 1 to -1, 1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1)
        for ((i, w) in way.withIndex()) {
            started.clear()
            pull(w.first * 50f, w.second * 50f, mid = { assertTrue(wheel.isOpen); assertEquals(i, wheel.selected); run(200); if (i == 1) real("wheel_1") })
            // At once: nothing to wait for
            assertEquals(listOf("app.n${10 + i}"), started)
            if (i == 1) { run(48); shot("wheel_fly"); run(64); shot("wheel_fly2") }
            run(2700); assertFalse(wheel.isOpen); assertEquals(android.view.View.INVISIBLE, wheel.visibility)
        }
    }

    @Test fun `it opens fast and says what it is`() {
        Prefs(activity).opened = Habits("").apply { used(key(20), 1); used(key(21), 1) }.save(); launch()
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, down); run(180 + 32); assertTrue(wheel.isOpen); shot("wheel_open_1"); assertTrue("around the finger", wheel.place().bottom in ((y - 60) * dp).toInt()..((y + 20) * dp).toInt()); run(48); shot("wheel_open_2"); run(300); real("wheel_idle")
        touch(MotionEvent.ACTION_MOVE, x + 4, y + 60, down); run(300); shot("wheel_down"); assertEquals(4, wheel.selected)
        // Back to the middle: nothing happens
        touch(MotionEvent.ACTION_MOVE, x, y, down); run(100); assertEquals(-1, wheel.selected)
        touch(MotionEvent.ACTION_UP, x, y, down); settle()
        assertTrue(started.isEmpty()); assertFalse(bubble.isOpen); assertFalse(wheel.isOpen)
        // Let go without going anywhere: the menu
        pull(0f, 0f); settle(); assertTrue(bubble.isOpen); shot("wheel_menu")
        named(bubble, "RawWheel").performClick(); settle(); assertTrue(wheel.editing); real("wheel_edit")
    }

    @Test fun `three follow what is used, unless told not to`() {
        for (n in listOf(20, 20, 20, 20, 20, 21, 22)) { activity.open(tiles().first().app!!.let { a -> App(key(n), "x", a.component, a.user, false) }, tiles().first()); run(3000) }
        pull(0f, 0f, mid = {
            assertEquals(setOf(key(20), key(21), key(22)), listOf(3, 4, 5).map { wheel.slots[it].app!!.key }.toSet())
            assertEquals("most used is the easiest to reach", key(20), wheel.slots[4].app!!.key)
            assertEquals(3, wheel.slots.count { it.auto }); assertEquals(8, wheel.slots.mapNotNull { it.app?.key }.distinct().size)
        }, up = MotionEvent.ACTION_CANCEL)
        settle(); assertFalse(bubble.isOpen)
        Prefs(activity).guess = false
        pull(0f, 0f, mid = { assertEquals(0, wheel.slots.count { it.auto }) }, up = MotionEvent.ACTION_CANCEL)
    }

    @Test fun `slots are chosen from the list`() {
        Prefs(activity).slots = List(8) { "" }; Prefs(activity).guess = false
        // Letting go on an empty one asks what to put there
        pull(50f, 0f); settle(); assertTrue(search.isOpen); shot("wheel_pick")
        fun find(v: android.view.View): TileView? = if (v is TileView && v.isShown) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        val t = find(search)!!; val chosen = t.app!!.key
        t.performClick(); settle()
        assertFalse(search.isOpen); assertTrue(wheel.editing); assertEquals(chosen, Prefs(activity).slots!![2]); assertEquals(chosen, wheel.slots[2].app!!.key)
        // Held: empty again
        val p = wheel.run { slots; android.graphics.PointF((width / 2f + width * 0.25f) / dp, height / 2f / dp) }
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, p.x, p.y, down); run(600); touch(MotionEvent.ACTION_UP, p.x, p.y, down); settle()
        assertEquals("", Prefs(activity).slots!![2]); assertTrue(wheel.isOpen)
        @Suppress("DEPRECATION") activity.onBackPressed(); settle(); assertFalse(wheel.isOpen)
        // The search is itself again
        activity.openSearch(); settle(); started.clear(); find(search)!!.performClick(); settle(); assertEquals(1, started.size)
    }

    @Test fun `a thumb that is not quite still opens it all the same`() {
        Prefs(activity).slots = (10..17).map(::key); Prefs(activity).guess = false
        val first = visible().first()
        for ((dx, dy) in listOf(12f to 0f, -14f to 3f, 0f to 14f, 2f to -13f, 0f to 20f)) {
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, x, y, down)
            for (i in 1..5) { run(16); touch(MotionEvent.ACTION_MOVE, x + dx * i / 5, y + dy * i / 5, down) }
            run(130); assertTrue("$dx $dy", wheel.isOpen)
            touch(MotionEvent.ACTION_MOVE, x, y, down); run(50); touch(MotionEvent.ACTION_UP, x, y, down); settle(); bubble.close(); settle()
        }
        // Already on its way when it opens
        started.clear()
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, down); run(100); touch(MotionEvent.ACTION_MOVE, x + 20, y, down); run(120); assertEquals(2, wheel.selected)
        touch(MotionEvent.ACTION_UP, x + 20, y, down); assertEquals(listOf("app.n12"), started); run(3000)
        assertEquals(first, visible().first())
        // A real swipe still turns the page
        swipe(x, y, x - 120, y, ms = 150); settle(); assertFalse(wheel.isOpen); assertNotEquals(first, visible().first())
    }

    @Test fun `held, a name is an empty spot`() {
        Prefs(activity).slots = (10..17).map(::key); Prefs(activity).guess = false
        val t = tiles().first { it.isShown && !it.docked && it.app!!.key !in (10..17).map(::key) }
        val p = IntArray(2).also(t::getLocationInWindow); val nx = (p[0] + t.width / 2) / dp; val ny = (p[1] + t.size) / dp + 12
        var down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, nx, ny, down); run(320); assertTrue(wheel.isOpen); run(400); assertFalse(bubble.isOpen)
        for (i in 1..4) { touch(MotionEvent.ACTION_MOVE, nx, ny + 12f * i, down); run(16) }
        assertEquals(4, wheel.selected); touch(MotionEvent.ACTION_UP, nx, ny + 48, down); assertEquals(listOf("app.n14"), started); run(3000)
        // Without moving at all: the menu
        down = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, nx, ny, down); run(600); touch(MotionEvent.ACTION_UP, nx, ny, down); settle()
        assertFalse(wheel.isOpen); assertTrue(bubble.isOpen); bubble.close(); settle()
        // Only touched, it opens its app; and the icon itself keeps its own menu
        started.clear(); down = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, nx, ny, down); run(90); touch(MotionEvent.ACTION_UP, nx, ny, down); run(3000); assertEquals(1, started.size)
        down = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, nx, ny - 40, down); run(700); assertFalse(wheel.isOpen); assertTrue(bubble.isOpen); touch(MotionEvent.ACTION_UP, nx, ny - 40, down); settle()
    }

    @Test fun `however it was closed, it opens again`() {
        Prefs(activity).slots = (10..17).map(::key); Prefs(activity).guess = false
        val t = tiles().first { it.isShown && !it.docked }
        val p = IntArray(2).also(t::getLocationInWindow); val name = (p[0] + t.width / 2) / dp to (p[1] + t.size) / dp + 12
        val wrong = ArrayList<String>()
        var away = false
        fun hold(at: Pair<Float, Float>, end: String): Boolean {
            val down = SystemClock.uptimeMillis(); val (a, b) = at
            touch(MotionEvent.ACTION_DOWN, a, b, down); run(400); val open = wheel.isOpen
            when (end) {
                "still" -> touch(MotionEvent.ACTION_UP, a, b, down)
                "back" -> { for (d in listOf(20, 50, 20, 0)) { run(30); touch(MotionEvent.ACTION_MOVE, a + d, b, down) }; touch(MotionEvent.ACTION_UP, a, b, down) }
                "taken" -> touch(MotionEvent.ACTION_CANCEL, a, b, down)
                "app" -> { for (d in listOf(20, 50)) { run(30); touch(MotionEvent.ACTION_MOVE, a + d, b, down) }; touch(MotionEvent.ACTION_UP, a + 50, b, down); if (away) { control!!.pause().stop(); run(1500); control!!.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN)).restart().start().resume() } else { control!!.pause(); run(300); control!!.resume() } }
            }
            return open
        }
        for (at in listOf(x to y, name)) for (end in listOf("still", "back", "taken", "app", "away")) for (wait in listOf(16L, 60L, 150L, 500L, 3000L)) {
            away = end == "away"; hold(at, if (away) "app" else end); run(wait)
            if (!hold(at, "back")) wrong += "$end +$wait at ${if (at == name) "name" else "empty"} bubble=${bubble.isOpen} editing=${home.editing}"
            settle(); bubble.close(); settle(); run(3000)
        }
        assertEquals("", wrong.joinToString("\n"))
        // With the menu there, a mere touch only closes it, on a name as on an icon
        for (d in listOf(0f, -40f)) {
            hold(x to y, "still"); settle(); assertTrue(bubble.isOpen); started.clear()
            val down = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, name.first, name.second + d, down); run(60); touch(MotionEvent.ACTION_UP, name.first, name.second + d, down); settle()
            assertFalse(bubble.isOpen); assertFalse(wheel.isOpen); assertTrue(started.isEmpty())
        }
        // And the next one opens it as usual
        val down = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, name.first, name.second, down); run(60); touch(MotionEvent.ACTION_UP, name.first, name.second, down); run(300); assertEquals(1, started.size)
    }

    @Test fun `off, the menu comes as before and swipes are not disturbed`() {
        Prefs(activity).wheel = false; launch()
        pull(0f, 0f, hold = 600, mid = { assertFalse(wheel.isOpen); assertTrue(bubble.isOpen) }); settle()
        Prefs(activity).wheel = true; launch()
        val first = visible().first()
        swipe(300f, 600f, 60f, 600f, ms = 120); settle()
        assertFalse(wheel.isOpen); assertNotEquals(first, visible().first())
    }

    @Test fun `the best mix what is used much and what was used last`() {
        val h = Habits("")
        repeat(9) { h.used("much", 100) }; h.used("once", 100); h.used("old", 10); h.used("last", 100)
        assertEquals(listOf("much", "last"), h.best(100, 2, emptyList()))
        assertEquals(listOf("last", "once"), h.best(100, 2, listOf("much", "old")))
        assertEquals(h.best(100, 9, emptyList()), Habits(h.save()).best(100, 9, emptyList()))
    }
}
