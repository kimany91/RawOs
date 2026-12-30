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

class IconsTest : OnPhone() {
    /** Share of a mono icon that is lit, from 0 to 1. */
    private fun ink(d: Drawable): Float {
        val n = 200
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(Icons.render(d, n, false).bitmap, 0f, 0f, Paint().apply { color = Color.WHITE })
        val px = IntArray(n * n).also { b.getPixels(it, 0, n, 0, 0, n, n) }
        return px.count { Color.alpha(it) > 128 } / (n * n).toFloat()
    }

    private fun layer(draw: Canvas.(Paint) -> Unit): Drawable {
        val b = Bitmap.createBitmap(324, 324, Bitmap.Config.ARGB_8888)
        Canvas(b).draw(Paint(Paint.ANTI_ALIAS_FLAG))
        return BitmapDrawable(activity.resources, b)
    }

    @Test fun `unusual icons become a glyph, not a block`() {
        val ring = layer { it.color = Color.WHITE; it.style = Paint.Style.STROKE; it.strokeWidth = 14f; drawCircle(162f, 162f, 50f, it) }
        val plain = ink(AdaptiveIconDrawable(ColorDrawable(Color.RED), ring))
        assertTrue("ring $plain", plain in 0.03f..0.15f)

        val twoTone = layer { it.color = 0xFFD02020.toInt(); drawRect(0f, 0f, 162f, 324f, it); it.color = 0xFFF05050.toInt(); drawRect(162f, 0f, 324f, 324f, it) }
        assertEquals("two-tone background", plain, ink(AdaptiveIconDrawable(twoTone, ring)), 0.03f)

        val gradient = layer { it.shader = android.graphics.LinearGradient(0f, 0f, 324f, 324f, Color.BLUE, Color.MAGENTA, android.graphics.Shader.TileMode.CLAMP); drawPaint(it) }
        assertEquals("gradient background", plain, ink(AdaptiveIconDrawable(gradient, ring)), 0.03f)

        assertEquals("opaque monochrome layer", plain, ink(AdaptiveIconDrawable(ColorDrawable(Color.RED), ring, ColorDrawable(Color.BLACK))), 0.03f)

        val name = layer { it.color = Color.WHITE; drawPaint(it); it.color = Color.BLACK; it.textSize = 34f; it.textAlign = Paint.Align.CENTER; drawText("BERSHKA", 162f, 174f, it) }
        val word = ink(name)
        assertTrue("small text on a white plate $word", word in 0.005f..0.12f)
    }

    /** Every kind of background times every kind of packaging times small and large logos. */
    @Test fun `any icon ends up covering its frame with a logo of the common size`() {
        fun shader(k: Int) = when (k) {
            1 -> android.graphics.LinearGradient(0f, 0f, 324f, 324f, 0xFF1030C0.toInt(), 0xFF7020E0.toInt(), android.graphics.Shader.TileMode.CLAMP)
            2 -> android.graphics.RadialGradient(162f, 120f, 300f, 0xFF3060FF.toInt(), 0xFF102060.toInt(), android.graphics.Shader.TileMode.CLAMP)
            else -> null
        }
        val problems = ArrayList<String>()
        for (ground in 0..2) for (pack in listOf("adaptive", "one layer", "square", "rounded", "disc", "square on green", "bare")) for (r in listOf(26f, 44f, 60f)) {
            fun Canvas.back(p: Paint, edge: Float, round: Float) {
                p.style = Paint.Style.FILL; p.color = Color.BLUE; p.shader = shader(ground)
                drawRoundRect(edge, edge, 324 - edge, 324 - edge, round, round, p)
                p.shader = null
            }
            fun Canvas.logo(p: Paint) { p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = r / 4; drawCircle(162f, 162f, r, p) }
            val d = when (pack) {
                "adaptive" -> AdaptiveIconDrawable(layer { back(it, 0f, 0f) }, layer { logo(it) })
                "one layer" -> AdaptiveIconDrawable(ColorDrawable(Color.RED), layer { back(it, 0f, 0f); logo(it) })
                "square" -> layer { back(it, 30f, 0f); logo(it) }
                "rounded" -> layer { back(it, 30f, 50f); logo(it) }
                "disc" -> layer { back(it, 30f, 162f); logo(it) }
                "square on green" -> AdaptiveIconDrawable(ColorDrawable(Color.GREEN), layer { back(it, 80f, 0f); logo(it) })
                else -> layer { logo(it) }
            }
            val b = Icons.render(d, 200, true).bitmap
            if ((0 until 200).any { Color.alpha(b.getPixel(it, 0)) < 255 || Color.alpha(b.getPixel(0, it)) < 255 }) problems += "$ground/$pack/$r does not cover"
            var a = 200; var z = 0
            for (y in 0 until 200) for (x in 0 until 200) if (Color.red(b.getPixel(x, y)) > 200 && Color.green(b.getPixel(x, y)) > 200) { a = minOf(a, x, y); z = maxOf(z, x, y) }
            val size = (z - a + 1) / 200f
            if (size !in 0.48f..0.64f) problems += "$ground/$pack/$r logo is $size"

            // Same icon with the dark theme: the coloured background is gone, its colour went to the logo
            val night = Icons.render(d, 200, true, true).bitmap
            val rim = (0 until 200).flatMap { listOf(night.getPixel(it, 0), night.getPixel(0, it), night.getPixel(it, 199), night.getPixel(199, it)) }.toSet()
            if (rim.any { Math.abs(Color.red(it) - 0x16) > 3 || Math.abs(Color.green(it) - 0x16) > 3 || Math.abs(Color.blue(it) - 0x17) > 3 }) problems += "$ground/$pack/$r is not dark: ${rim.map(Integer::toHexString).take(4)}"
            a = 200; z = 0
            for (y in 0 until 200) for (x in 0 until 200) if (Color.luminance(night.getPixel(x, y)) > 0.05f) { a = minOf(a, x, y); z = maxOf(z, x, y) }
            val dark = (z - a + 1) / 200f
            if (Math.abs(dark - size) > 0.04f) problems += "$ground/$pack/$r logo is $dark in the dark, $size otherwise"
        }
        assertEquals(emptyList<String>(), problems)
    }

    private val NIGHT = 0xFF161617.toInt()

    @Test fun `with the dark theme logos stay readable and pictures stay whole`() {
        fun center(back: Int, logo: Int) = Icons.render(AdaptiveIconDrawable(ColorDrawable(back), layer { it.color = logo; drawCircle(162f, 162f, 50f, it) }), 200, true, true).bitmap.run {
            assertEquals("plate for ${Integer.toHexString(back)}", NIGHT, getPixel(3, 3)); getPixel(100, 100)
        }
        assertTrue("black turns light", Color.luminance(center(Color.WHITE, Color.BLACK)) > 0.5f)
        assertTrue("white on black stays", Color.luminance(center(Color.BLACK, Color.WHITE)) > 0.9f)
        center(Color.WHITE, 0xFFEA4335.toInt()).let { assertTrue(Integer.toHexString(it), Color.red(it) > 200 && Color.green(it) < 110) }
        center(0xFF1DB954.toInt(), Color.WHITE).let { assertTrue("white on green is green " + Integer.toHexString(it), Color.green(it) > 150 && Color.red(it) < 100) }
        center(Color.WHITE, 0xFF000080.toInt()).let { assertTrue("navy is lighter, still blue " + Integer.toHexString(it), Color.blue(it) > 200 && Color.blue(it) - Color.red(it) > 80) }

        val r = java.util.Random(4)
        val photo = layer { for (y in 0 until 9) for (x in 0 until 9) { it.color = Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)); drawRect(x * 36f, y * 36f, x * 36f + 36, y * 36f + 36, it) } }
        assertTrue(Icons.render(photo, 200, true, true).bitmap.sameAs(Icons.render(photo, 200, true).bitmap))
    }

    /** Bounds of what is not [back], as a share of the frame. */
    private fun extent(b: Bitmap, back: Int): Float {
        var a = 200; var z = 0
        for (y in 0 until 200) for (x in 0 until 200) if (Math.abs(Color.green(b.getPixel(x, y)) - Color.green(back)) > 60) { a = minOf(a, x, y); z = maxOf(z, x, y) }
        return (z - a + 1) / 200f
    }

    @Test fun `logos that look like a picture keep their room`() {
        val planet = layer { it.color = Color.WHITE; drawCircle(162f, 162f, 62f, it); it.color = 0xFFDDDDDD.toInt(); save(); rotate(-40f, 162f, 162f); drawOval(70f, 142f, 254f, 182f, it); restore() }
        val a = Icons.render(AdaptiveIconDrawable(ColorDrawable(0xFF3030D0.toInt()), planet), 200, true).bitmap
        assertTrue("planet ${extent(a, 0xFF3030D0.toInt())}", extent(a, 0xFF3030D0.toInt()) in 0.4f..0.66f)

        fun Canvas.pin(p: Paint) { p.color = 0xFF208040.toInt(); drawCircle(162f, 142f, 45f, p); drawPath(android.graphics.Path().apply { moveTo(120f, 158f); lineTo(204f, 158f); lineTo(162f, 226f); close() }, p) }
        val four = layer { it.color = Color.WHITE; for (x in listOf(98f, 168f)) for (y in listOf(98f, 168f)) drawRect(x, y, x + 58, y + 58, it) }
        val c = Icons.render(AdaptiveIconDrawable(ColorDrawable(Color.BLACK), four), 200, true).bitmap
        assertTrue("four squares ${extent(c, Color.BLACK)}", extent(c, Color.BLACK) in 0.4f..0.66f)

        // The logo comes with a white plate of its own, just big enough, on a white background
        val tight = layer { it.color = Color.WHITE; drawRect(97f, 97f, 227f, 227f, it); pin(it) }
        val b = Icons.render(AdaptiveIconDrawable(ColorDrawable(Color.WHITE), tight), 200, true).bitmap
        assertTrue("pin ${extent(b, Color.WHITE)}", extent(b, Color.WHITE) in 0.4f..0.66f)
    }

    @Test fun `basic apps of any maker get Google's signs, brands keep their logo`() {
        fun of(s: String) = Symbol.of(ComponentName.unflattenFromString(s)!!)
        val basic = mapOf(
            "com.samsung.android.dialer/.DialtactsActivity" to Symbol.PHONE, "com.android.contacts/com.android.dialer.DialtactsActivity" to Symbol.PHONE,
            "com.samsung.android.app.contacts/com.samsung.android.contacts.contactslist.PeopleActivity" to Symbol.CONTACTS, "com.samsung.android.messaging/.ui.ConversationComposer" to Symbol.MESSAGES,
            "com.sec.android.app.camera/.Camera" to Symbol.CAMERA, "com.sec.android.gallery3d/.app.GalleryOpaqueActivity" to Symbol.GALLERY, "com.samsung.android.calendar/.MainActivity" to Symbol.CALENDAR,
            "com.sec.android.app.clockpackage/.ClockPackage" to Symbol.CLOCK, "com.sec.android.app.popupcalculator/.Calculator" to Symbol.CALCULATOR, "com.sec.android.app.myfiles/.external.ui.MainActivity" to Symbol.FILES,
            "com.sec.android.app.sbrowser/.SBrowserMainActivity" to Symbol.BROWSER, "com.android.settings/.Settings" to Symbol.SETTINGS, "com.sec.android.daemonapp/.home.WeatherActivity" to Symbol.WEATHER,
            "com.samsung.android.app.notes/.memolist.MemoListActivity" to Symbol.NOTES, "com.sec.android.app.voicenote/.main.VNMainActivity" to Symbol.VOICE, "com.miui.gallery/.activity.HomePageActivity" to Symbol.GALLERY,
            "com.oneplus.deskclock/.DeskClock" to Symbol.CLOCK, "com.sec.android.app.samsungapps/.SamsungAppsMainActivity" to Symbol.STORE, "com.google.android.calendar/com.android.calendar.AllInOneActivity" to Symbol.CALENDAR, "com.google.android.dialer/.extensions.GoogleDialtactsActivity" to Symbol.PHONE, "com.google.android.apps.messaging/.ui.ConversationListActivity" to Symbol.MESSAGES,
            "com.samsung.android.email.provider/com.samsung.android.email.ui.activity.MessageListXL" to Symbol.MAIL,
        )
        assertEquals(basic, basic.mapValues { of(it.key) })
        for (s in listOf("com.google.android.gm/.ConversationListActivityGmail", "com.instagram.android/.activity.MainTabActivity", "com.android.vending/.AssetBrowserActivity", "com.android.chrome/com.google.android.apps.chrome.Main", "com.spotify.music/.MainActivity", "org.telegram.messenger/.DefaultIcon"))
            assertEquals(s, null, of(s))

        // All of them, to look at
        val n = 150
        val sheet = Bitmap.createBitmap(8 * (n + 12), 10 * (n + 12), Bitmap.Config.ARGB_8888)
        val cv = Canvas(sheet).apply { drawColor(0xFF161617.toInt()) }
        Symbol.entries.forEachIndexed { i, s ->
            for (color in listOf(true, false)) {
                val icon = Icons.symbol(activity.getDrawable(s.drawable)!!, s.color, n, color)
                cv.drawBitmap(icon.bitmap, i % 8 * (n + 12f), (i / 8 + if (color) 0 else 5) * (n + 12f), Paint().apply { this.color = Color.WHITE })
                assertEquals(n, icon.bitmap.width)
            }
        }
        File("build/shots").apply { mkdirs() }.resolve("symbols.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
