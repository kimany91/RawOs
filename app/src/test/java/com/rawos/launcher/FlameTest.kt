package com.rawos.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
@RunWith(RobolectricTestRunner::class)
class FlameTest {
    @After fun red() { Skin.chosen = Skin.RED; Skin.dark = true }

    private fun lit(power: Float, t: Float) = Bitmap.createBitmap(300, 460, Bitmap.Config.ARGB_8888).run {
        Flame(31, 46).draw(Canvas(this), 150f, 450f, 9f, t, power, 27f, 17f)
        IntArray(300 * 460).also { getPixels(it, 0, 300, 0, 0, 300, 460) }.count { Color.alpha(it) > 0 }
    }

    @Test fun `the stronger, the bigger, and out is out`() {
        fun mean(p: Float) = (0..9).map { lit(p, it * 0.37f) }.average()
        val sizes = listOf(0f, 0.2f, 0.5f, 1f, 1.5f).map(::mean)
        assertTrue("$sizes", sizes[0] == 0.0 && sizes.zipWithNext().all { (a, b) -> b > a * 1.2 + 10 })
    }

    @Test fun `a sheet of flames to look at`() {
        val rows = listOf(true to Skin.RED, true to 0xFF7AC321.toInt(), true to 0xFF2F8FFF.toInt(), false to 0xFFFF7A00.toInt())
        val powers = listOf(1.5f, 1f, 1f, 1f, 0.7f, 0.45f, 0.25f, 0.1f)
        val b = Bitmap.createBitmap(300 * powers.size, 460 * rows.size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val f = Flame(31, 46)
        rows.forEachIndexed { y, (dark, color) ->
            Skin.dark = dark; Skin.chosen = color
            c.save(); c.clipRect(0, y * 460, b.width, y * 460 + 460); c.drawColor(Skin.bg); c.restore()
            powers.forEachIndexed { x, p -> f.draw(c, x * 300 + 150f, y * 460 + 450f, 9f, x * 0.43f + y * 1.3f, p, 27f, 17f) }
        }
        File("build/shots").apply { mkdirs() }.resolve("flames.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
