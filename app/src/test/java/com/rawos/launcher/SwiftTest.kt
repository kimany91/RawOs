package com.rawos.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import android.widget.GridView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Nothing stands between the finger and the apps. */
class SwiftTest : OnPhone() {
    private val shelf get() = File(activity.cacheDir, "shelf")
    private fun kept() { val end = System.nanoTime() + 20_000_000_000L; while (!shelf.exists() && System.nanoTime() < end) Thread.sleep(20); assertTrue(shelf.exists()) }
    private fun grid(v: View = search): GridView? = v as? GridView ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { grid(g.getChildAt(it)) } }
    private val mist get() = activity.window.attributes.run { if (flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0) blurBehindRadius else 0 }

    @Test fun `the icons are kept as they are, and only for the same settings`() {
        kept()
        val s = Shelf(activity); val me = android.os.Process.myUserHandle()
        val apps = tiles().map { it.app!! }.distinctBy { it.key }
        for ((color, dark) in listOf(true to true, false to true)) {
            val all = apps.map { a -> Shelf.Kept(a, "x", if (color) Icon(Bitmap.createScaledBitmap(Bitmap.createBitmap(IntArray(16) { -0x1000000 or it * 99999 }, 4, 4, Bitmap.Config.ARGB_8888), 90, 90, true), false, 77) else Icons.symbol(activity.getDrawable(R.drawable.ic_mono)!!, -1, 90, false)) }
            s.write(all, 90, color, dark) { 0 }
            val back = s.read(90, color, dark) { me }
            assertEquals(all.map { it.app.key to it.app.label }, back.map { it.app.key to it.app.label })
            for ((a, b) in all.zip(back)) { assertTrue(a.icon.bitmap.sameAs(b.icon.bitmap)); assertEquals(a.icon.mask, b.icon.mask); assertEquals(a.icon.edge, b.icon.edge); assertEquals(a.app.component, b.app.component) }
            assertTrue(s.read(91, color, dark) { me }.isEmpty()); assertTrue(s.read(90, !color, dark) { me }.isEmpty()); assertTrue(s.read(90, color, !dark) { me }.isEmpty())
        }
        shelf.writeBytes(shelf.readBytes().copyOf(900)); assertTrue(s.read(90, false, true) { me }.isEmpty())
        shelf.writeText("no"); assertTrue(s.read(90, false, true) { me }.isEmpty())
        // Whatever is in there, the apps come
        launch(); assertTrue(tiles().all { it.app!!.icon != null })
    }

    @Test fun `started again, the apps are there with their icons at once and are not made twice`() {
        kept(); val names = tiles().map { it.app!!.label }
        val time = shelf.lastModified(); val size = shelf.length()
        launch()
        assertEquals(names, tiles().map { it.app!!.label })
        val apps = tiles().map { it.app!! }; run(500)
        tiles().map { it.app!! }.zip(apps).forEach { (a, b) -> assertSame(a, b) }
        assertEquals(time, shelf.lastModified()); assertEquals(size, shelf.length())
    }

    @Test fun `the apps are ready before the finger, and seen well before it lets go`() {
        val g = grid()!!
        assertTrue(g.childCount > 8); val first = g.getChildAt(0)
        // One that is not would keep an empty frame when its icon comes
        fun joined() { for (i in 0 until g.childCount) assertTrue("$i", g.getChildAt(i).isAttachedToWindow) }
        joined()
        val body = g.parent as View
        swipe(200f, 700f, 200f, 560f, ms = 100) { assertTrue("${body.alpha}", body.alpha > 0.5f) }
        run(280)
        assertTrue(search.isOpen); assertEquals(1f, body.alpha, 0f); assertEquals(0f, g.getChildAt(0).translationY, 0.5f)
        assertSame("not built again", first, g.getChildAt(0))
        settle()
        // Scrolled, then closed: next time it is back at the top
        g.setSelection(g.count - 1); settle(); assertTrue(g.firstVisiblePosition > 0)
        search.close(); settle(); assertEquals(0, g.firstVisiblePosition)
        activity.openSearch(); run(280); assertEquals(0, g.firstVisiblePosition); assertEquals(names.size, g.count); joined()
    }

    @Test fun `the window is left alone while something moves`() {
        Prefs(activity).wallpaper = true; launch()
        val w = activity.window.attributes.blurBehindRadius
        swipe(200f, 700f, 200f, 480f, ms = 100) { assertEquals(w, mist) }
        for (i in 1..8) { run(16); assertEquals(0, mist) }
        settle(); assertTrue(search.isOpen)
        search.close(); settle(); assertEquals(0, mist)
    }

    @Test fun `back from an app, the finger goes before everything else`() {
        control!!.pause().stop(); run(400); control!!.restart().start().resume()
        val d = android.os.SystemClock.uptimeMillis()
        touch(android.view.MotionEvent.ACTION_DOWN, 200f, 700f, d); run(600)
        touch(android.view.MotionEvent.ACTION_CANCEL, 200f, 700f, d); wheel.hide(); settle()
        // The clocks go on again after that
        run(1500); assertTrue(WidgetView.awake)
        activity.openSearch(); run(100); assertFalse(WidgetView.awake)
        search.close(); settle(); run(1200); assertTrue(WidgetView.awake)
    }
}
