package com.rawos.launcher

import android.graphics.RectF
import android.view.View
import android.widget.EditText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings: how they open, their tabs, and that each line does what it says. */
class ConsoleTest : OnPhone() {
    @After fun red() { Skin.chosen = Skin.RED; Skin.dark = true }

    override val extra = mapOf("Wallet" to "com.rawos.launcher")
    private val prefs get() = Prefs(activity)
    private fun line(name: String) = named(console, name) as Line

    @Test fun `touching RawOs opens them out of its icon`() {
        prefs.placed = prefs.placed!!.map { if (it.startsWith("app.n${names.indexOf("Wallet")}/")) "com.rawos.launcher/.Main#0" else it }.let { l -> l.filter { "rawos" in it } + l.filterNot { "rawos" in it } }
        launch()
        tile("Wallet").performClick()
        for (i in 1..5) { run(64); shot("cs_open_$i") }
        assertTrue(console.isOpen)
        settle(); shot("cs_style")
        assertEquals("nothing drawn behind for nothing", View.INVISIBLE, home.visibility)
        assertFalse(boot.isRunning)
        console.close(); run(130); shot("cs_close"); settle()
        assertEquals(View.VISIBLE, home.visibility); assertEquals(View.GONE, console.visibility)
    }

    @Test fun `tabs follow the finger and the bar`() {
        activity.settings(); settle()
        swipe(330f, 600f, 60f, 605f, ms = 200) { shot("cs_drag"); assertEquals(1, console.index) }
        run(64); shot("cs_drag_2"); settle(); shot("cs_home")
        assertEquals(1, console.index)
        named(console, "OUTILS").performClick()
        for (i in 1..4) { run(64); shot("cs_go_$i") }
        settle(); shot("cs_tools"); assertEquals(3, console.index)
        // Nothing after the last one
        swipe(330f, 600f, 60f, 605f); settle(); assertEquals(3, console.index)
        swipe(60f, 600f, 330f, 605f); settle(); assertEquals(2, console.index); shot("cs_links")
        // On a slow phone a quick flick comes as very few points
        for ((from, to, tab) in listOf(Triple(60f, 330f, 1), Triple(330f, 60f, 2))) {
            val down = android.os.SystemClock.uptimeMillis()
            touch(android.view.MotionEvent.ACTION_DOWN, from, 600f, down); run(48); touch(android.view.MotionEvent.ACTION_MOVE, to, 600f, down); touch(android.view.MotionEvent.ACTION_UP, to, 600f, down)
            settle(); assertEquals(tab, console.index)
        }
        // Or just as where it began and where it ended
        for ((from, to, tab) in listOf(Triple(60f, 330f, 1), Triple(330f, 60f, 2))) for (y in listOf(250f, 700f)) {
            console.go(if (tab == 1) 2 else 1); settle()
            val down = android.os.SystemClock.uptimeMillis()
            touch(android.view.MotionEvent.ACTION_DOWN, from, y, down); run(200); touch(android.view.MotionEvent.ACTION_UP, to, y, down)
            settle(); assertEquals("$tab at $y", tab, console.index); assertFalse("not a touch", sheet.isOpen)
        }
        // Only one tab can be reached at a time
        assertTrue(console.findViewsOfType<Line>().none { it.contentDescription.startsWith("TASK") })
        @Suppress("DEPRECATION") activity.onBackPressed(); settle(); assertFalse(console.isOpen)
        activity.settings(); settle(); assertEquals("from the start again", 0, console.index)
    }

    @Test fun `every line fits, in both themes and languages`() {
        activity.settings(); settle()
        for (tab in 0..3) {
            console.go(tab); settle()
            for (l in console.findViewsOfType<Piece>()) assertTrue("${l.contentDescription}", l.width > 0 && l.height > 0)
        }
        set(0, "Thème"); assertFalse(prefs.dark); shot("cs_light")
        set(0, "Fond"); assertTrue(prefs.wallpaper); assertEquals("hidden", View.INVISIBLE, home.visibility); real("cs_wall"); shot("cs_wall_flat")
        for (tab in 1..3) { console.go(tab); settle(); shot("cs_light_$tab") }
    }

    @Test fun `switches switch`() {
        for ((name, get) in listOf<Pair<String, () -> Boolean>>("Animation" to { prefs.boot }, "Son" to { prefs.sound }, "Tourner" to { prefs.tilt })) {
            val was = get()
            set(1, name); assertEquals(name, !was, get()); assertEquals(name, !was, line(name).isOn)
            set(1, name); assertEquals(name, was, get()); assertEquals(name, was, line(name).isOn)
        }
        assertTrue(prefs.remind)
        set(3, "Rappels"); assertFalse(prefs.remind); assertFalse(line("Rappels").isOn)
    }

    @Test fun `lines lead where they say`() {
        set(1, "Apps de"); assertTrue(search.isOpen); assertFalse(console.isOpen); search.close(); settle()
        set(2, "Instagram"); assertTrue(sheet.isOpen); assertTrue(console.isOpen); shot("cs_insta"); sheet.close(); settle()
        set(2, "Spotify"); assertTrue(sheet.isOpen); sheet.close(); settle()
        set(3, "TASK"); assertTrue(tasks.isOpen); assertFalse(console.isOpen)
    }

    @Test fun `turning the phone turns the tabs`() {
        activity.settings(); settle()
        val s = org.robolectric.Shadows.shadowOf(activity.getSystemService(android.hardware.SensorManager::class.java))
        fun turn(v: Float, ms: Long) { s.sendSensorEventToListeners(org.robolectric.shadows.SensorEventBuilder.newBuilder().setSensor(gyro).setTimestamp(android.os.SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(0f, v, 0f)).build()); run(ms) }
        turn(0f, 200); turn(4f, 200); turn(-4f, 200); turn(0f, 1000)
        assertEquals(1, console.index)
    }

    // ---- The menu of an app ---------------------------------------------------------------

    private fun keyboard(px: Int) = root.dispatchApplyWindowInsets(android.view.WindowInsets.Builder().setSystemWindowInsets(android.graphics.Insets.of(0, 60, 0, px)).build())
    private fun panel() = bubble.getChildAt(0)
    private fun first(v: View, name: String): TileView = v.findViewsOfType<TileView>().first { it.app?.label == name }
    private fun on(v: View) = IntArray(2).also(v::getLocationInWindow).let { RectF(it[0].toFloat(), it[1].toFloat(), it[0] + v.width * v.scaleX, it[1] + v.height * v.scaleY) }

    @Test fun `in search the menu hangs from the icon, above the keyboard`() {
        activity.openSearch(); settle(); keyboard(990); settle()
        search.findViewsOfType<EditText>().first().setText("inst"); settle()
        val t = first(search, "Instagram")
        t.performLongClick(); run(64); shot("bb_1"); run(64); shot("bb_2"); settle(); shot("bb_search")
        assertTrue(bubble.isOpen); assertFalse(sheet.isOpen)
        val p = on(panel()); val i = on(t)
        assertTrue("$p over the keyboard", p.bottom <= root.height - 990)
        assertTrue("$p hangs from $i", p.top >= i.bottom - 60 && p.top < i.bottom + 60 && p.left < i.right)
        assertTrue("still searching", search.isOpen)
        // Touching elsewhere only shuts the menu
        touch(android.view.MotionEvent.ACTION_DOWN, 380f, 500f, android.os.SystemClock.uptimeMillis()); settle()
        assertFalse(bubble.isOpen); assertTrue(search.isOpen)
        t.performLongClick(); settle()
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertFalse(bubble.isOpen); assertTrue(search.isOpen)
    }

    @Test fun `the menu is always whole on the screen, and goes when the app is carried`() {
        for (t in tiles().filter { it.visibility == View.VISIBLE }) {
            activity.menu(t.app!!, t); settle()
            val p = on(panel())
            assertTrue("${t.app!!.label} $p", p.left >= 0 && p.top >= 0 && p.right <= root.width && p.bottom <= root.height)
            if (t.docked) shot("bb_dock")
            bubble.close(false)
        }
        val (x, y) = center(tile("Agenda"))
        swipe(x, y, x + 90, y + 90, hold = true) { run(300); assertFalse("carrying", bubble.isOpen) }
        settle(); assertFalse(bubble.isOpen)
    }

    @Test fun `what an app offers comes first in its menu`() {
        val hit = ArrayList<String>()
        val icon = tiles().first().app!!.let { android.graphics.drawable.ColorDrawable(0xFF3366FF.toInt()) }
        val t = tile("Discord".takeIf { "Discord" in visible() } ?: visible()[0])
        bubble.show(RectF(on(t)), 0f, "Musique", listOf("Titres aimés", "Reprendre", "Ma dernière playlist").map { Bubble.Item(it, icon) { hit += it } }, listOf(Bubble.Item("Ajouter à l’accueil", glyph = Glyph.HOME) { hit += "add" }, Bubble.Item("Désinstaller", glyph = Glyph.TRASH) {})) { hit += "info" }
        settle(); shot("bb_links")
        named(bubble, "Reprendre").performClick(); assertEquals(listOf("Reprendre"), hit); assertFalse(bubble.isOpen)
    }
}
