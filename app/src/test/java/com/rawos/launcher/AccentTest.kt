package com.rawos.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The secondary colour: choosing it, and seeing it everywhere. */
class AccentTest : OnPhone() {
    // Skin outlives each test
    @After fun red() { Skin.chosen = Skin.RED; Skin.dark = true }

    private fun palette(): Palette {
        activity.settings(); settle()
        sheet.findViewsOfType<TextView>().first { it.text.toString() == "Couleur" }.let { (it.parent as View).performClick() }
        settle()
        return sheet.findViewsOfType<Palette>().single()
    }

    private fun pixels(v: View) = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).run { v.draw(Canvas(this)); IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }
    private fun near(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b)) < 12
    private fun reddish(v: View) = pixels(v).count { Color.red(it) > 120 && Color.green(it) < 100 && Color.blue(it) < 100 }

    @Test fun `every shade has a name, and can be seen in both themes`() {
        assertEquals(80, Shades.all.size); assertEquals("no colour twice", 80, Shades.all.toSet().size)
        for (lang in listOf("fr", "en")) {
            val c = activity.createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale(lang)) })
            val names = c.resources.getStringArray(R.array.shades); val families = c.resources.getStringArray(R.array.families)
            assertEquals(lang, 80, names.size); assertEquals(lang, 10, families.size)
            for (f in names.toList().chunked(8)) assertEquals("$lang $f", 8, f.toSet().size)
        }
        assertEquals("Sauge", Shades.name(activity, 0xFF9CAF88.toInt())); assertEquals("Pomme", Shades.name(activity, 0xFF7AC321.toInt()))
        for (dark in listOf(true, false)) {
            Skin.dark = dark
            for (s in Shades.all) {
                Skin.chosen = s
                val n = "%06X dark=$dark".format(s and 0xFFFFFF)
                val behind = if (dark) Skin.tile else Skin.bg
                assertTrue(n, Skin.contrast(Skin.accent, behind) >= 1.34f)
                assertTrue("$n text", Skin.contrast(Skin.mark, behind) >= 4.5f)
                assertTrue("$n tick", Skin.contrast(Skin.on(Skin.accent), Skin.accent) >= 4f)
            }
            for (f in Shades.all.chunked(8)) assertEquals("still different", 8, f.map(Skin::tuned).toSet().size)
        }
        Skin.dark = true
        assertTrue("dark theme leaves nearly all of them alone", Shades.all.count { Skin.tuned(it) == it } >= 74)
        Skin.chosen = Skin.RED
        assertEquals(Skin.RED, Skin.accent); assertEquals(0xFFFF5257.toInt(), Skin.mark)
    }

    @Test fun `sage green goes everywhere, at once, and stays`() {
        assertTrue(reddish(home) > 50)
        val p = palette(); shot("ac_red")
        assertTrue(p.shades[0].chosen)
        p.strip[3].performClick(); for (i in 1..3) { run(64); shot("ac_browse_$i") }
        settle()
        assertEquals("only looking", Skin.RED, Prefs(activity).accent)
        assertTrue(p.shades.none { it.chosen })
        assertTrue(p.shades.all { it.alpha == 1f && it.translationX == 0f && it.scaleX == 1f })
        p.shades[0].performClick(); run(96); shot("ac_pick"); settle(); shot("ac_sage")
        val sage = 0xFF9CAF88.toInt()
        assertEquals(sage, Prefs(activity).accent); assertEquals(sage, Skin.accent)
        assertTrue(sheet.isOpen)
        assertTrue(pixels(home).count { near(it, sage) } > 50)
        assertEquals("no red left", 0, reddish(home))
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertFalse(sheet.isOpen)
        activity.settings(); settle(); shot("ac_settings")
        assertTrue(sheet.findViewsOfType<TextView>().any { it.text.toString() == "SAUGE" })
        sheet.close(); settle()

        activity.openSearch(); settle()
        search.findViewsOfType<EditText>().first().setText("me"); settle(); shot("ac_search")
        assertEquals(0, reddish(search))
        launch()
        assertEquals(sage, Skin.accent); assertEquals(0, reddish(home))
    }

    @Test fun `light and in colour, with its own icons`() {
        Prefs(activity).run { dark = false; color = true; accent = 0xFF2F55E0.toInt() }
        launch(); shot("ac_light")
        val p = palette(); p.strip[2].performClick(); settle(); p.shades[1].performClick(); settle(); shot("ac_light_lemon")
        assertTrue("lemon is deepened", Skin.accent != Shades.all[17])
        val red = Bitmap.createBitmap(9, 9, Bitmap.Config.ARGB_8888).apply { eraseColor(Skin.RED); setPixel(0, 0, Color.WHITE); setPixel(1, 0, Color.BLACK) }
        val b = Icons.repaint(Icon(red, false, 0), 0xFF9CAF88.toInt()).bitmap
        assertTrue(near(b.getPixel(4, 4), 0xFF9CAF88.toInt())); assertEquals(Color.WHITE, b.getPixel(0, 0)); assertEquals(Color.BLACK, b.getPixel(1, 0))
    }

    @Test fun `a low battery still warns in red`() {
        Prefs(activity).accent = 0xFF9CAF88.toInt()
        activity.sendStickyBroadcast(android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED).putExtra(android.os.BatteryManager.EXTRA_LEVEL, 12).putExtra(android.os.BatteryManager.EXTRA_SCALE, 100))
        launch()
        assertTrue(reddish(home.widgets[2]) > 20)
    }
}
