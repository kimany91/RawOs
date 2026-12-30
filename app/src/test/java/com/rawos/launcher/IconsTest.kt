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
        }
        assertEquals(emptyList<String>(), problems)
    }
}
