package com.rawos.launcher

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime

/** The page of torches on the left of the home screen. */
class TasksTest : OnPhone() {
    private val today get() = LocalDate.now()
    private fun saved() = Torches(activity)
    private fun again(i: Intent) = org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(activity, "onNewIntent", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Intent::class.java, i))
    private fun view() = tasks.views.first { it.visibility == View.VISIBLE }
    private fun pull() { swipe(60f, 400f, 340f, 405f); settle() }

    /** A promise made [ago] days ago and kept on the days in [kept], counted back from today. */
    private fun plant(title: String, cadence: Cadence = Cadence.DAILY, ago: Long = 20, kept: List<Int> = emptyList(), hour: Int = 0): Task {
        val s = saved()
        val t = Task((s.all.maxOfOrNull { it.id } ?: 0) + 1, title, "fait 1 séance de salle", today.minusDays(ago).atTime(8, 0))
        t.eras[today.minusDays(ago)] = cadence
        kept.forEach { t.swear(today.minusDays(it.toLong()).atTime(hour, 1)) }
        s.all += t; s.save(); tasks.torches.load(); tasks.applySkin()
        return t
    }

    @Test fun `the finger brings it in from the left, and takes it back`() {
        swipe(60f, 400f, 240f, 405f) { run(16); shot("tk_pull"); assertEquals("under the finger", 0.42f, home.translationX / root.width, 0.06f) }
        settle()
        assertTrue(tasks.isOpen); assertEquals(0f, tasks.translationX, 0f); assertEquals(View.INVISIBLE, home.visibility)
        shot("tk_empty")
        swipe(340f, 400f, 60f, 405f); settle()
        assertFalse(tasks.isOpen); assertEquals(View.INVISIBLE, tasks.visibility); assertEquals(0f, home.translationX, 0f); assertEquals(View.VISIBLE, home.visibility)
        // A small pull is not enough
        swipe(60f, 400f, 110f, 402f, ms = 600); settle(); assertFalse(tasks.isOpen)
        // The other pages still turn as before
        val first = visible()
        swipe(340f, 400f, 60f, 405f); settle(); assertTrue(visible() != first)
        swipe(60f, 400f, 340f, 405f); settle(); assertEquals(first, visible()); assertFalse(tasks.isOpen)
        // Flicking the phone opens it too, back and home shut it
        home.turn(-1); settle(); assertTrue(tasks.isOpen)
        @Suppress("DEPRECATION") activity.onBackPressed(); settle(); assertFalse(tasks.isOpen)
        pull(); again(Intent(Intent.ACTION_MAIN)); settle(); assertFalse(tasks.isOpen)
    }

    @Test fun `a torch is made, named and lit`() {
        pull()
        ((tasks.findViewsOfType<NewTorch>()).single()).button.performClick(); settle()
        val f = tasks.form
        assertTrue(f.isOpen); shot("tk_form")
        f.done.performClick(); settle(); assertTrue("needs a name", f.isOpen)
        f.title.setText("salle"); f.oath.setText("Je jure avoir fait 1 séance de salle")
        f.paces[1].performClick(); f.days.forEach { if (it.isSelected) assertEquals(today.dayOfWeek.value - 1, f.days.indexOf(it)) }
        shot("tk_form_days")
        f.paces[2].performClick(); f.more.performClick(); f.more.performClick(); shot("tk_form_week")
        f.done.performClick()
        for (i in 1..4) { run(200); shot("tk_light_$i") }
        settle()
        val t = saved().all.single()
        assertEquals("SALLE", t.title); assertEquals("fait 1 séance de salle", t.oath); assertEquals("W3", t.cadence.toString())
        assertEquals("JE JURE AVOIR FAIT 1 SÉANCE DE SALLE", view().button.text.toString())
        // Changing it keeps what was done
        view().button.performClick(); settle()
        tasks.edit(view().task); settle(); f.paces[0].performClick(); f.done.performClick(); settle()
        saved().all.single().run { assertEquals(Cadence.DAILY, cadence); assertEquals(1, done.size) }
        // Back leaves the form first
        tasks.edit(null); settle(); @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        assertFalse(f.isOpen); assertTrue(tasks.isOpen)
    }

    @Test fun `an oath feeds the flame and the count goes up`() {
        plant("SALLE", kept = listOf(1, 2, 3, 4, 6, 7, 9, 10, 11, 12, 13, 15, 16, 17, 18, 19), hour = 0)
        pull()
        val v = view()
        run(2000); shot("tk_low")
        assertEquals(4, v.fire.streak); assertTrue(v.fire.canSwear); assertTrue(v.fire.energy < 1f)
        assertEquals(setOf(5L, 8L, 14L).map(today::minusDays).toSet(), v.fire.missed)
        v.button.performClick()
        for (i in 1..14) { run(144); if (i in intArrayOf(1, 2, 3, 4, 6, 8, 10, 14)) shot("tk_burn_$i") }
        settle(); run(1500); shot("tk_high")
        assertEquals(5, v.fire.streak); assertEquals(5, saved().all.single().fire(LocalDateTime.now()).streak)
        assertFalse("once a day", v.button.isEnabled)
        assertFalse(home.calls)
        // A mistake can be taken back
        tasks.unswear(v.task); settle(); assertEquals(4, v.fire.streak); assertTrue(v.button.isEnabled); assertTrue(home.calls)
    }

    @Test fun `up and down from torch to torch, the pinned one first`() {
        plant("SALLE", kept = listOf(0, 1, 2)); plant("LIRE", kept = listOf(5)); plant("PIANO", Cadence(Cadence.Kind.WEEK, 1), ago = 0)
        pull(); assertEquals("SALLE", view().task.title); run(500); shot("tk_many")
        swipe(200f, 500f, 200f, 200f) { run(16); shot("tk_scroll") }; settle()
        assertEquals("LIRE", view().task.title); assertFalse(view().fire.alive); assertEquals(0, view().fire.streak); run(800); shot("tk_out")
        swipe(200f, 500f, 200f, 200f); settle(); assertEquals("PIANO", view().task.title)
        view().pin.performClick(); settle()
        assertEquals("stays on screen", "PIANO", view().task.title); shot("tk_pinned")
        swipe(200f, 200f, 200f, 500f); settle(); assertEquals("nothing above", "PIANO", view().task.title)
        repeat(3) { swipe(200f, 500f, 200f, 200f); settle() }; assertTrue(tasks.views.none { it.visibility == View.VISIBLE }); shot("tk_new")
        @Suppress("DEPRECATION") activity.onBackPressed(); settle()
        launch(); pull(); assertEquals("first to be seen", "PIANO", view().task.title)
        // Only one is pinned, and it can be let go
        tasks.pin(tasks.views[1].task); assertEquals(1, saved().all.count { it.pinned }); tasks.pin(tasks.views[0].task); assertEquals(0, saved().all.count { it.pinned })
        // Taken away
        tasks.remove(tasks.torches.all[0]); settle(); assertEquals(2, saved().all.size)
    }

    @Test fun `the fire spares the battery`() {
        plant("SALLE", kept = listOf(1)); pull()
        fun drawn(ms: Long) = tasks.burns.let { a -> run(ms); tasks.burns - a }
        assertEquals("about 30 a second", 30f, drawn(1000).toFloat(), 3f)
        view().button.performClick(); assertTrue("all of them for the blast", drawn(1000) > 55); run(4000)
        tasks.edit(null); run(600); assertEquals("none behind the form", 0, drawn(1000))
        tasks.form.close(); assertTrue("and again", drawn(1000) > 25)
        @Suppress("DEPRECATION") activity.onBackPressed(); settle(); assertEquals("none once gone", 0, drawn(1000))
    }

    @Test fun `light theme and another colour`() {
        Prefs(activity).run { dark = false; accent = 0xFF2F8FFF.toInt() }; launch()
        plant("SALLE", kept = (0..19).filter { it % 6 != 4 }); pull(); run(1500); shot("tk_blue_light")
        Prefs(activity).run { dark = true; accent = 0xFF7AC321.toInt() }; launch(); pull(); run(1500); shot("tk_green")
        @Suppress("DEPRECATION") activity.onBackPressed(); settle(); plant("LIRE", kept = listOf(1)); launch(); assertTrue(home.calls); shot("tk_home")
    }

    @Test fun `a warning before it goes out, once in the evening and once before midnight`() {
        val t = plant("SALLE", kept = listOf(1, 2, 3))
        val shade = shadowOf(activity.getSystemService(NotificationManager::class.java)).also { activity.getSystemService(NotificationManager::class.java).cancelAll() }
        val alarms = shadowOf(activity.getSystemService(AlarmManager::class.java))
        fun at(h: Int, day: Long = 0) = today.plusDays(day).atTime(h, 3)
        fun due() = alarms.peekNextScheduledAlarm()?.let { java.time.Instant.ofEpochMilli(it.triggerAtMs).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime() }
        TaskAlarm.check(activity, at(9)); assertEquals(0, shade.size()); assertEquals(today.atTime(19, 0), due())
        TaskAlarm.check(activity, at(19)); assertEquals(1, shade.size()); assertEquals(today.atTime(22, 0), due())
        val n = shade.allNotifications.single()
        assertEquals("SALLE : ta flamme faiblit", n.extras.getString("android.title")); assertEquals("Plus que 5 h pour garder ta série de 3.", n.extras.getString("android.text"))
        // Not twice, even if thrown away
        activity.getSystemService(NotificationManager::class.java).cancelAll(); TaskAlarm.check(activity, at(20)); assertEquals(0, shade.size())
        TaskAlarm.check(activity, at(22)); assertEquals(1, shade.size())
        // Sworn: the warning goes away, and the next is for tomorrow
        val s = saved(); s.all[0].swear(at(22)); s.save(); TaskAlarm.check(activity, at(22)); assertEquals(0, shade.size()); assertEquals(today.plusDays(1).atTime(19, 0), due())
        // Out for good: nothing more to say
        TaskAlarm.check(activity, at(9, 3)); assertEquals(0, shade.size()); assertNull(due())
        // Touching the warning leads to its torch
        plant("LIRE")
        again(shadowOf(n.contentIntent).savedIntent); settle()
        assertTrue(tasks.isOpen); assertEquals(t.id, view().task.id)
        again(Intent(TaskAlarm.OPEN).putExtra(TaskAlarm.ID, 2)); settle(); assertEquals("LIRE", view().task.title)
    }
}
