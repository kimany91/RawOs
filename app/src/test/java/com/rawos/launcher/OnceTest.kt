package com.rawos.launcher

import android.content.Intent
import android.graphics.Insets
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whatever was just closed, and however: the next gesture works the first time. */
class OnceTest : OnPhone() {
    private val dp get() = activity.resources.displayMetrics.density
    private val gapX get() = (home.margin + home.size + home.gap / 2f) / dp
    private fun homeKey(flags: Int = 0) { control!!.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(flags)) }
    private fun keyboard(px: Int) = root.dispatchApplyWindowInsets(WindowInsets.Builder().setSystemWindowInsets(Insets.of(0, 0, 0, px)).build())
    private fun tap(x: Float, y: Float) { val d = android.os.SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, x, y, d); run(50); touch(MotionEvent.ACTION_UP, x, y, d) }
    private fun middle(t: TileView): Pair<Float, Float> { val p = IntArray(2).also(t::getLocationInWindow); return (p[0] + t.width / 2) / dp to (p[1] + t.size / 2) / dp }

    private fun fold() {
        val box = Box("drawer:1", "jeux", mutableListOf("app.n8/.Main#0", "app.n9/.Main#0", "app.n10/.Main#0"))
        Prefs(activity).boxes = listOf(box.toString())
        Prefs(activity).placed = listOf("app.n12/.Main#0", box.key, "app.n14/.Main#0")
        launch()
    }
    private fun folder() = tiles().first { it.app?.folder != null }

    private val opened: Map<String, () -> Unit> = linkedMapOf(
        "apps" to { activity.openSearch() },
        "typing" to { activity.openSearch(); settle(); search.keyboard(true); keyboard(900); find(search)!!.setText("cal") },
        "typed" to { activity.openSearch(); settle(); search.keyboard(true); keyboard(900); find(search)!!.setText("cal"); settle(); search.keyboard(false); keyboard(0) },
        "folder" to { val (x, y) = middle(folder()); tap(x, y) },
        "menu" to { val (x, y) = middle(tiles().first { it.app?.folder == null && !it.docked }); val d = android.os.SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, x, y, d); run(700); touch(MotionEvent.ACTION_UP, x, y, d) },
        "sheet" to { sheet.show("x", listOf(Sheet.Row("a") {})) },
        "ask" to { ask.show("x") {}; keyboard(900) },
        "widgets" to { shop.open(home.size, home.gap, home.margin, home.rowStep) },
        "settings" to { console.open(null) },
        "torches" to { tasks.open() },
        "slots" to { wheel.edit() },
    )
    private val shut: Map<String, () -> Unit> = linkedMapOf(
        "back" to { @Suppress("DEPRECATION") activity.onBackPressed() },
        "home" to { homeKey() },
        "app" to { control!!.pause().stop(); run(200); homeKey(Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT); control!!.restart().start().resume() },
    )

    private fun find(v: View): android.widget.EditText? = v as? android.widget.EditText ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
    private fun anything() = search.isOpen || drawer.isOpen || bubble.isOpen || sheet.isOpen || ask.isOpen || shop.isOpen || console.isOpen || tasks.isOpen || wheel.isOpen || home.editing != null
    private fun clean() { var n = 0; while (anything() && n++ < 6) { @Suppress("DEPRECATION") activity.onBackPressed(); settle() }; keyboard(0); settle() }

    @Test fun `one gesture is enough after anything`() {
        fold()
        val bad = ArrayList<String>()
        val spot = middle(folder())
        for ((o, open) in opened) for ((c, close) in shut) for (wait in listOf(0L, 130L)) for (then in listOf("swipe", "folder", "low")) {
            clean(); open(); settle()
            if (!anything()) { bad += "$o did not open"; continue }
            close(); keyboard(0); run(wait)
            if (c == "app" && anything()) { close(); run(wait) }
            when (then) {
                "swipe" -> swipe(gapX, 600f, gapX, 380f, ms = 110)
                "low" -> swipe(gapX, root.height / dp - 60, gapX, root.height / dp - 260, ms = 110)
                else -> { val (x, y) = spot; tap(x, y) }
            }
            settle()
            val ok = if (then == "folder") drawer.isOpen && drawer.isShown else search.isOpen && search.isShown
            if (!ok) bad += "$o/$c/$wait/$then: ${(0 until root.childCount).map(root::getChildAt).filter { it.isShown }.map { it.javaClass.simpleName }}"
        }
        assertTrue(bad.joinToString("\n", "${bad.size}\n"), bad.isEmpty())
    }

    @Test fun `around an open drawer or a menu a gesture goes on to the home screen`() {
        fold()
        val (x, y) = middle(folder())
        tap(x, y); settle(); assertTrue(drawer.isOpen)
        swipe(gapX, 760f, gapX, 560f, ms = 120); settle()
        assertTrue(search.isOpen && !drawer.isOpen && folder().isShown); clean()
        // On an icon, with its menu open
        val (ix, iy) = middle(tiles().first { it.app?.folder == null && !it.docked })
        opened.getValue("menu")(); assertTrue(bubble.isOpen)
        started.clear(); tap(ix, iy); settle(); assertTrue(!bubble.isOpen && started.isEmpty() && !search.isOpen)
        opened.getValue("menu")(); swipe(ix + 10, iy + 250, ix + 10, iy + 20, ms = 120); settle()
        assertTrue(search.isOpen && started.isEmpty() && !bubble.isOpen && !wheel.isOpen)
    }
}
