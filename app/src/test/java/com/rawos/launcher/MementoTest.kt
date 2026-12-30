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
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.time.LocalDate
import java.time.ZoneId

class MementoTest : OnPhone() {
    private var opened: ActivityController<MementoActivity>? = null
    private lateinit var memento: Memento
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    /** From the clock of the home screen, as a finger does. */
    private fun open(): Memento {
        home.widgets.first { it is ClockWidget }.performClick()
        val i = shadowOf(activity).nextStartedActivity
        assertEquals(MementoActivity::class.java.name, i.component!!.className)
        val b = i.sourceBounds!!
        assertEquals(home.widgets.first { it is ClockWidget }.width, b.width()); assertEquals(home.widgets.first { it is ClockWidget }.translationY.toInt(), b.top)
        opened = Robolectric.buildActivity(MementoActivity::class.java, i).setup()
        opened!!.get().onWindowFocusChanged(true)
        memento = (opened!!.get().findViewById<View>(android.R.id.content) as ViewGroup).getChildAt(0) as Memento
        root = memento
        return memento
    }

    @org.junit.After fun leave() { opened?.pause()?.stop()?.destroy(); opened = null }

    @Test fun `the clock asks for the date of birth, then shows the life`() {
        assertNull(prefs.birth)
        val m = open()
        for (k in 1..3) { run(110); shot("mm_open_$k") }
        run(2500); shot("mm_birth")
        assertEquals(View.VISIBLE, m.picker.visibility)
        assertEquals("year ${m.year.value}", 100, m.year.value)

        // Spin the year back with the finger
        val d = resources()
        val at = android.graphics.Rect(0, 0, m.year.width, m.year.height).also { m.offsetDescendantRectToMyCoords(m.year, it) }
        swipe(at.exactCenterX() / d, at.exactCenterY() / d, at.exactCenterX() / d, at.exactCenterY() / d + 90, ms = 250) { shot("mm_spin") }
        run(1800)
        assertTrue("${m.year.value}", m.year.value < 100)
        m.year.spin(103); m.month.spin(1); m.day.spin(30); run(1800)
        assertEquals("no 31 February", 27, m.day.value)
        m.start.performClick()
        assertEquals(LocalDate.of(2003, 2, 28), prefs.birth)
        for (k in 1..9) { run(if (k < 6) 190 else 450); shot("mm_burst_$k") }
        run(2500); shot("mm_life")
        assertTrue(m.grid.atRest)
        assertTrue(m.front.number, Regex("\\d+[.,]\\d{8}").matches(m.front.number))
        assertEquals(View.INVISIBLE, m.picker.visibility)
    }

    @Test fun `in the light, from its own icon`() {
        prefs.birth = LocalDate.of(1999, 6, 12); prefs.dark = false
        prefs.accent = 0xFF7A5B45.toInt()
        prefs.placed = prefs.placed!! // Same apps, new colours
        launch()
        val m = open(); run(200); shot("mm_light_grow"); run(3400); shot("mm_light")
        assertTrue(m.grid.atRest)
        m.grid.scale = 1f; run(400); shot("mm_light_year")
        m.edit(); run(1800); shot("mm_light_edit")
        assertEquals("the accent comes along", 0xFF7A5B45.toInt(), Skin.accent)
        Skin.chosen = Skin.RED; Skin.dark = true
    }

    private fun resources() = activity.resources.displayMetrics.density

    @Test fun `weeks open into days and days into minutes`() {
        prefs.birth = LocalDate.of(2003, 2, 28)
        val m = open(); run(200); shot("mm_grow"); run(3400)
        assertTrue(m.grid.atRest)
        for (k in 1..3) { m.grid.scale = k * 0.25f; run(32); shot("mm_zoom_a$k") }
        m.grid.scale = 0f
        swipe(330f, 500f, 130f, 500f); run(1200)
        assertEquals(1f, m.grid.scale); shot("mm_year")
        assertEquals(LocalDate.now().run { "$dayOfYear/${lengthOfYear()}" }, m.front.number)
        for (k in 1..3) { m.grid.scale = 1 + k * 0.25f; run(32); shot("mm_zoom_b$k") }
        m.grid.scale = 1f
        swipe(330f, 500f, 130f, 500f); run(1200)
        assertEquals(2f, m.grid.scale); shot("mm_day")
        assertTrue(m.front.number, Regex("\\d\\d:\\d\\d:\\d\\d").matches(m.front.number))
        // Nothing after the day; back to life one step at a time
        swipe(330f, 500f, 130f, 500f); run(1200); assertEquals(2f, m.grid.scale)
        swipe(130f, 500f, 330f, 500f); run(1200); assertEquals(1f, m.grid.scale)
        // A finger that catches it in full slide leaves it on a scale
        swipe(130f, 500f, 330f, 500f, ms = 60); run(100)
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 200f, 500f, t); run(60); touch(MotionEvent.ACTION_UP, 200f, 500f, t); run(1200)
        assertTrue(m.grid.atRest)
    }

    @Test fun `holding a square says which week it is`() {
        prefs.birth = LocalDate.of(2003, 2, 28)
        val m = open(); run(3600)
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 200f, 420f, t); run(600); shot("mm_lens")
        assertTrue("${m.grid.aimed}", m.grid.aimed > 0 && m.grid.lens == 1f)
        val before = m.grid.aimed
        touch(MotionEvent.ACTION_MOVE, 240f, 500f, t); run(50)
        assertTrue(m.grid.aimed > before + 52)
        touch(MotionEvent.ACTION_UP, 240f, 500f, t); run(500)
        assertEquals(0f, m.grid.lens); assertEquals(0f, m.grid.scale)
    }

    @Test fun `it goes back into the clock`() {
        prefs.birth = LocalDate.of(2003, 2, 28)
        val m = open(); run(3600)
        // Changing the date brings the same date back, and leaving that keeps it
        m.edit(); run(300); shot("mm_edit"); run(1500)
        assertEquals(View.VISIBLE, m.picker.visibility); assertEquals(103, m.year.value); assertEquals(27, m.day.value)
        opened!!.get().onBackPressed(); run(3600)
        assertFalse(opened!!.get().isFinishing); assertTrue(m.grid.atRest)
        opened!!.get().onBackPressed()
        for (k in 1..3) { run(130); shot("mm_close_$k") }
        run(500)
        assertTrue(opened!!.get().isFinishing)
    }

    @Test fun `a life is counted right`() {
        val zone = ZoneId.of("Europe/Paris")
        val l = Life(LocalDate.of(2000, 2, 29), 80, LocalDate.of(2026, 12, 30))
        assertEquals(0, l.week(LocalDate.of(2000, 2, 29))); assertEquals(0, l.week(LocalDate.of(1999, 1, 1)))
        assertEquals(1, l.week(LocalDate.of(2000, 3, 7))); assertEquals(52, l.week(LocalDate.of(2001, 2, 28)))
        assertEquals("the last week takes the spare days", 51, l.week(LocalDate.of(2001, 2, 27)))
        for (w in 0 until l.years * 52) assertEquals(w, l.week(l.start(w)))
        assertEquals(l.years * 52 - 1, l.week(LocalDate.of(2300, 1, 1)))
        assertEquals(0.0, l.share(LocalDate.of(1990, 1, 1).atStartOfDay(zone)), 0.0)
        assertEquals(0.5, l.share(LocalDate.of(2040, 2, 29).atStartOfDay(zone)), 0.0001)
        assertEquals("older than expected", 96, Life(LocalDate.of(1931, 1, 1), 80, LocalDate.of(2026, 12, 30)).years)
        assertEquals(1, Life(LocalDate.of(2026, 12, 30), 1, LocalDate.of(2026, 12, 30)).years)
    }
}
