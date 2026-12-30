package com.rawos.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-w392dp-h850dp-420dpi")
@RunWith(RobolectricTestRunner::class)
class SkyTest {
    private val c get() = RuntimeEnvironment.getApplication()

    @Before fun before() {
        // The simulated clock starts again with each test, but Android remembers the last time it gave
        val kept = org.robolectric.util.ReflectionHelpers.getStaticField<ThreadLocal<Any>>(android.view.animation.AnimationUtils::class.java, "sAnimationState").get()!!
        org.robolectric.util.ReflectionHelpers.setField(kept, "lastReportedTimeMillis", 0L)
        ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)); Weather.reset(); Weather.source = Paris.source; Weather.clock = { Paris.NOW }; c.getSharedPreferences("weather", 0).edit().putString("chosen", Place("Paris", 48.85, 2.35).json().toString()).commit() }
    @After fun after() { Weather.source = Source.real; Weather.clock = System::currentTimeMillis; Weather.reset() }

    private fun shot(v: View, name: String, back: Int = Color.BLACK) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        Canvas(b).run { drawColor(back); v.draw(this) }
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun ready(): Weather {
        val w = Weather.of(c)
        w.refresh(true)
        val end = System.currentTimeMillis() + 20_000
        while (w.report == null && System.currentTimeMillis() < end) Thread.sleep(20)
        while (w.busy) Thread.sleep(10)
        assertNotNull(w.report)
        return w
    }

    private fun run(ms: Long) { repeat((ms / 16).toInt()) { shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) } }

    @Test fun `the whole page`() {
        val w = ready()
        val r = w.report!!
        assertTrue(r.days.size >= 9); assertNotNull(r.air); assertNotNull(r.score); assertNotNull(r.measure); assertEquals(4, r.radar.size)
        for (dark in listOf(true, false)) {
            Prefs(c).dark = dark
            val a = Robolectric.buildActivity(SkyActivity::class.java).setup()
            val sky = (a.get().findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup).getChildAt(0) as SkyView
            run(1500)
            val t = if (dark) "dark" else "light"
            shot(sky, "sky_1_$t", Skin.bg)
            // Everything has come in, and the number has reached the right one
            assertTrue("the page moves", sky.settled)
            assertTrue(sky.headline(), sky.headline().isNotEmpty())
            for (i in 2..5) { sky.scrollFor(700f * c.resources.displayMetrics.density); run(1200); shot(sky, "sky_${i}_$t", Skin.bg) }
            if (dark) {
                sky.scrollFor(-9000f); sky.goTo(16); run(1500); shot(sky, "sky_later"); assertEquals(16, sky.shownHour)
                assertTrue(sky.back()); run(1500); assertEquals(0, sky.shownHour); assertFalse(sky.back())
            }
            if (dark) {
                // Even when the phone is too busy to say more than where the finger was put and lifted
                val d = c.resources.displayMetrics.density
                fun flick(x0: Float, y0: Float, x1: Float, y1: Float) { for ((x, y, k) in listOf(Triple(x0, y0, 0), Triple(x1, y1, 1))) { android.view.MotionEvent.obtain(0, k * 200L, k, x * d, y * d, 0).let { sky.dispatchTouchEvent(it); it.recycle() } } }
                run(300); val y0 = sky.scrolled
                flick(200f, 700f, 200f, 300f); assertTrue("${sky.scrolled - y0}", sky.scrolled - y0 > 380 * d); run(1500)
                sky.scrollFor(-9000f); run(100)
                flick(350f, 600f, 100f, 600f); run(1500); assertTrue("${sky.shownHour}", sky.shownHour >= 3)
            }
            a.pause().stop().destroy()
        }
    }

    @Test fun `every sky and every outfit`() {
        Skin.load(c); Skin.dark = true; Skin.chosen = Skin.RED
        fun hour(t: Float, sky: Sky, wind: Float, mm: Float, day: Boolean, uv: Float = 0f, cloud: Float = 90f) = Hour(Paris.NOW, t, t - wind * 0.6f, 80f, t, mm, if (sky.wet) 90 else 0, if (sky == Sky.SNOW) 1f else 0f, cloud, wind, wind * 1.6f, 200f, 1010f, 10f, uv, uv * 80, 1f, 5, sky, day)
        val all = listOf(
            hour(31f, Sky.CLEAR, 2f, 0f, true, 8f, 5f), hour(21f, Sky.FAIR, 2f, 0f, true, 4f, 40f), hour(16f, Sky.CLOUDY, 4f, 0f, true, 1f, 70f), hour(11f, Sky.FOG, 1f, 0f, true),
            hour(8f, Sky.RAIN, 3.6f, 1.4f, false), hour(11f, Sky.HEAVY, 12f, 5f, true), hour(5f, Sky.CLEAR, 2f, 0f, false, 0f, 5f), hour(-6f, Sky.SNOW, 4f, 1f, true), hour(17f, Sky.STORM, 4f, 4f, true, 0f, 100f), hour(0f, Sky.OVERCAST, 5f, 0f, true),
        )
        val v = object : View(c) {
            override fun onDraw(canvas: Canvas) {
                all.forEachIndexed { i, h ->
                    canvas.save(); canvas.translate((i % 5) * 440f, (i / 5) * 560f); canvas.clipRect(0f, 0f, 430f, 550f)
                    Skin.dark = i < 5 || i % 2 == 0; canvas.drawColor(Skin.bg)
                    val l = Dress.look(listOf(h)); val cell = 4f; val x = 215f
                    Scene().draw(canvas, h, 430f, 550f, 530f, cell, 7.3f + 0.05f, 0.3f, 0.75f, if (Wear.UMBRELLA in l) Scene.Cover(x + Figure.COVER_X * cell, Figure.COVER_W * cell, 530f - Figure.COVER_Y * cell) else null)
                    Figure().draw(canvas, l, x, 530f, cell, 7.3f, h.wind, null, 1f)
                    canvas.restore()
                }
            }
        }
        v.layout(0, 0, 2200, 1120); shot(v, "sky_outfits", Color.DKGRAY)
        Skin.dark = true
    }

    @Test fun `what was read is there without a network`() {
        ready(); Weather.reset(); Weather.source = Source { null }
        val w = Weather.of(c); w.refresh(true)
        val end = System.currentTimeMillis() + 10_000; while ((w.busy || w.report == null) && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue(w.failed); assertEquals("Paris", w.report!!.place.name)
    }

    @Test fun `only a rough position is sent`() {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        Weather.source = Source { u -> asked += u; Paris.source.get(u) }
        ready()
        for (u in asked) for (m in Regex("(-?\\d+\\.\\d+)").findAll(u.replace("v2.0", ""))) assertTrue(u, m.value.substringAfter('.').length <= 3)
    }
}
