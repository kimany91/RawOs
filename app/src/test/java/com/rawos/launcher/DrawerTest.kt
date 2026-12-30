package com.rawos.launcher

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drawers: made by dropping an app on another, opened, renamed, emptied. */
class DrawerTest : OnPhone() {
    private val prefs get() = Prefs(activity)
    private fun boxes() = prefs.boxes.orEmpty().mapNotNull(Box::parse)
    private fun key(name: String) = "app.n${names.indexOf(name)}/.Main#0"
    private fun folders() = tiles().filter { it.app?.folder != null }
    private fun inside() = tiles(drawer).map { it.app!!.label }

    /** Drops one tile exactly on another. */
    private fun merge(a: String, b: View, film: String? = null) {
        val (x0, y0) = center(tile(a)); val (x1, y1) = center(b)
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x0, y0, down); run(700)
        for (i in 1..10) { run(16); touch(MotionEvent.ACTION_MOVE, lerp(x0, x1, i / 10f), lerp(y0, y1, i / 10f), down) }
        run(300)
        film?.let { shot("${it}_over") }
        touch(MotionEvent.ACTION_UP, x1, y1, down)
        film?.let { f -> for (i in 1..4) { run(48); shot("${f}_pop_$i") } }
        settle()
    }

    private fun make(vararg apps: String) {
        merge(apps[1], tile(apps[0]))
        for (a in apps.drop(2)) merge(a, folders().single())
    }

    private fun open() { folders().single().performClick(); settle(); assertTrue(drawer.isOpen) }

    @Test fun `an app dropped on another makes a drawer in its place`() {
        val before = visible()
        merge(before[2], tile(before[0]), "dr")
        val box = boxes().single()
        assertEquals(listOf(key(before[0]), key(before[2])), box.keys)
        assertEquals("same place", box.key, prefs.placed!![0])
        assertEquals("Tiroir", folders().single().app!!.label.lowercase().replaceFirstChar { it.uppercase() })
        assertFalse(key(before[2]) in prefs.placed!!)
        merge(before[1], folders().single()); merge(before[3], folders().single()); merge(before[4], folders().single())
        assertEquals(5, boxes().single().keys.size)
        shot("dr_five")

        // Still there after a restart
        launch()
        assertEquals(5, folders().single().app!!.folder!!.apps.size)
        assertTrue(before.take(5).none { it in visible() })
    }

    @Test fun `it grows out of its tile and goes back into it`() {
        val n = visible()
        make(n[5], n[6], n[7], n[8], n[9], n[10])
        folders().single().performClick()
        for (i in 1..36) {
            run(16); if (i % 3 == 0 && i <= 24) real("dr_open_${i / 3}")
            // What flies out never leaves the panel
            for (t in tiles(drawer)) { val h = t.scaleX * folders().single().size / 2; val c = t.translationX + t.pivotX; assertTrue("$i: ${t.app!!.label}", c - h >= drawer.now.left - 2 && c + h <= drawer.now.right + 2) }
        }
        settle(); real("dr_open")
        assertTrue(drawer.isOpen)
        assertEquals(View.INVISIBLE, folders().single().visibility)
        val v = tiles(drawer)
        assertEquals(6, v.size)
        assertEquals("in the middle", root.width / 2f, drawer.now.centerX(), 2f)
        assertEquals("in the middle", root.height / 2f, drawer.now.centerY(), root.height * 0.03f)
        assertTrue(v.all { it.alpha == 1f && it.scaleX in 0.999f..1.001f && it.drawnLeft() >= 0 && it.drawnRight() <= root.width })

        // Apps open from it, and it is shut afterwards
        @Suppress("DEPRECATION") activity.onBackPressed()
        for (i in 1..4) { run(48); real("dr_close_$i") }
        settle()
        assertFalse(drawer.isOpen); assertEquals(View.GONE, drawer.visibility)
        assertEquals(View.VISIBLE, folders().single().visibility)
        assertEquals(1f, home.scaleX, 0f)

        open()
        tiles(drawer).first { it.app!!.label == n[7] }.performClick(); settle()
        assertEquals(listOf("app.n${names.indexOf(n[7])}"), started)
        launch()

        // Touching around it shuts it too
        open()
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 200f, 30f, t); run(40); touch(MotionEvent.ACTION_UP, 200f, 30f, t); settle()
        assertFalse(drawer.isOpen)
    }

    @Test fun `it is there at once, and in the middle even from the dock`() {
        val n = visible(); merge(n[0], tile("Chrome"))
        folders().single().performClick(); run(320)
        assertTrue(tiles(drawer).all { it.alpha == 1f && it.scaleX in 0.999f..1.001f })
        assertEquals(root.height / 2f, drawer.now.centerY(), root.height * 0.03f)
        @Suppress("DEPRECATION") activity.onBackPressed(); run(230)
        assertEquals(View.GONE, drawer.visibility)
    }

    @Test fun `it takes a name, and keeps it`() {
        val n = visible(); make(n[0], n[1]); open()
        drawer.title.requestFocus(); drawer.title.setText("jeux  du soir et plus"); settle(); shot("dr_name")
        drawer.title.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE); settle()
        assertTrue(drawer.isOpen); assertFalse(drawer.title.isFocused)
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        val name = folders().single().app!!.label
        assertTrue(name, name.startsWith("JEUX") && name.length <= 14)
        launch(); assertEquals(name, folders().single().app!!.label)
        // Without a name it goes back to the usual one
        open(); drawer.title.setText(" "); @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertEquals("", boxes().single().name)
    }

    @Test fun `an app leaves without letting go, and the last one takes the place of the drawer`() {
        val n = visible(); make(n[0], n[1], n[2]); open()
        fun carry(name: String, film: Boolean) {
            val (x, y) = center(tiles(drawer).first { it.app!!.label == name })
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, x, y, down); run(700)
            for (i in 1..20) { run(16); touch(MotionEvent.ACTION_MOVE, lerp(x, 196f, i / 20f), lerp(y, 690f, i / 20f), down); if (film && i % 5 == 0) real("dr_out_$i") }
            val held = tile(name)
            assertTrue("under the finger", held.visibility == View.VISIBLE && held.width > 0 && held.lifted)
            assertEquals(196f, center(held).first, 2f)
            run(400)
            if (film) real("dr_out_held")
            assertFalse(drawer.isOpen)
            touch(MotionEvent.ACTION_UP, 196f, 690f, down); settle()
            assertEquals(View.GONE, drawer.visibility)
            assertEquals("none left swollen", emptyList<String>(), tiles().filter { it.swell != 0f || it.lifted }.map { "${it.app!!.label} ${it.swell}" })
            assertEquals("all their size", emptyList<String>(), tiles().filter { it.visibility == View.VISIBLE && it.scaleX != 1f }.map { "${it.app!!.label} ${it.scaleX}" })
        }
        carry(n[1], true); shot("dr_out")
        assertEquals(listOf(key(n[0]), key(n[2])), boxes().single().keys)
        assertTrue(n[1] in visible())
        assertEquals(1, prefs.placed!!.count { it == key(n[1]) })
        open(); carry(n[2], false)
        assertTrue(boxes().isEmpty()); assertTrue(folders().isEmpty())
        assertEquals(n[0], visible()[0])
        assertTrue(n[2] in visible())
        val all = prefs.placed!!.filter { it != "|" }
        assertEquals("nothing lost or doubled", all.distinct().size, all.size)
        assertEquals(names.size, (all + prefs.dock!!).toSet().size)
    }

    @Test fun `a slow finger does not scare the target off, a still one between two makes room`() {
        val n = visible()
        val (x0, y0) = center(tile(n[1])); val (x1, y1) = center(tile(n[0]))
        val down = SystemClock.uptimeMillis()
        // 25 dp a second: four seconds to get there
        touch(MotionEvent.ACTION_DOWN, x0, y0, down); run(700)
        for (i in 1..120) { run(32); touch(MotionEvent.ACTION_MOVE, lerp(x0, x1, i / 120f), lerp(y0, y1, i / 120f), down) }
        run(500)
        assertEquals(n[0], tiles().first { it.swell == 1f }.app!!.label)
        // Then stops halfway down the next column
        val (x3, y3) = center(tile(n[3]))
        touch(MotionEvent.ACTION_MOVE, x3 - 34, y3, down); run(200)
        assertEquals("waits", x3, center(tile(n[3])).first, 1f)
        run(500)
        assertTrue("makes room", Math.abs(center(tile(n[3])).first - x3) > 40)
        touch(MotionEvent.ACTION_UP, x3 - 34, y3, down); settle()
        assertTrue(boxes().isEmpty())
    }

    @Test fun `light and in colour`() {
        prefs.dark = false; prefs.color = true; launch()
        val n = visible(); make(n[0], n[1], n[2], n[3], n[4]); real("dr_light_home")
        open(); real("dr_light")
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        activity.openSearch(); settle(); real("dr_light_search")
    }

    @Test fun `apps change places inside`() {
        val n = visible(); make(n[0], n[1], n[2]); open()
        val (x0, y0) = center(tiles(drawer).first { it.app!!.label == n[0] }); val (x1, y1) = center(tiles(drawer).first { it.app!!.label == n[2] })
        swipe(x0, y0, x1, y1, hold = true); settle()
        assertTrue(drawer.isOpen)
        assertEquals(listOf(key(n[1]), key(n[2]), key(n[0])), boxes().single().keys)
    }

    @Test fun `the menu empties it, in the dock too`() {
        val n = visible()
        merge(n[0], tile("Chrome"))
        val f = folders().single(); assertTrue(f.docked); shot("dr_dock")
        open(); real("dr_dock_open")
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertNull(drawer.folder)
        val (x, y) = center(folders().single())
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, down); run(700); touch(MotionEvent.ACTION_UP, x, y, down); settle()
        assertTrue(sheet.isOpen); shot("dr_menu")
        ((sheet.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1).performClick(); settle()
        assertTrue(boxes().isEmpty())
        val all = prefs.placed!!.filter { it != "|" } + prefs.dock!!
        assertTrue(key(n[0]) in all && key("Chrome") in all)
        assertTrue(prefs.dock!!.size <= 4)
    }

    @Test fun `a drawer is not dropped in another, and small moves still reorder`() {
        val n = visible(); make(n[0], n[1])
        val (x0, y0) = center(folders().single()); val (x1, y1) = center(tile(n[4]))
        swipe(x0, y0, x1, y1, hold = true); settle()
        assertEquals(2, boxes().single().keys.size)
        assertEquals(names.size, (prefs.placed!!.filter { it != "|" && it !in boxes().map { b -> b.key } } + prefs.dock!! + boxes().single().keys).toSet().size)
    }
}
