package com.rawos.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

/** The rules: what keeps a flame alive and what puts it out. 1 June 2026 is a Monday. */
@Config(sdk = [34])
@RunWith(RobolectricTestRunner::class)
class TaskTest {
    private fun at(day: Int, hour: Int = 12, month: Int = 6) = LocalDateTime.of(2026, month, day, hour, 0)
    private fun d(day: Int, month: Int = 6): LocalDate = LocalDate.of(2026, month, day)
    private fun task(c: Cadence, created: LocalDateTime = at(1, 9), vararg days: Int) = Task(1, "SALLE", "fait 1 séance", created).apply { cadence = c; days.forEach { swear(at(it, 18)) } }
    private val gym = Cadence(Cadence.Kind.DAYS, 1 or 4 or 16) // Monday, Wednesday, Friday
    private fun week(n: Int) = Cadence(Cadence.Kind.WEEK, n)

    @Test fun `every day, the count goes up and the flame goes down`() {
        val t = task(Cadence.DAILY, at(1, 9), 1, 2, 3)
        t.fire(at(3, 18)).run { assertEquals(3, streak); assertEquals(1f, energy, 0f); assertFalse(canSwear); assertEquals(d(4), next); assertEquals(d(4), deadline) }
        t.fire(at(4, 9)).run { assertEquals(3, streak); assertTrue(alive); assertTrue(canSwear); assertEquals(0.5f, energy, 0.001f) }
        t.fire(at(4, 23)).run { assertTrue(alive); assertTrue(energy < 0.04f && energy > 0f) }
        // One minute past midnight it is over, and it starts again from zero
        t.fire(at(5, 0).plusMinutes(1)).run { assertFalse(alive); assertEquals(0, streak); assertEquals(3, best); assertEquals(0f, energy, 0f); assertEquals(setOf(d(4)), missed); assertTrue(canSwear) }
        t.swear(at(5, 10))
        t.fire(at(5, 10)).run { assertTrue(alive); assertEquals(1, streak); assertEquals(3, best); assertEquals(1f, energy, 0f) }
    }

    @Test fun `the first day never counts against anyone`() {
        val t = task(Cadence.DAILY, at(1, 23))
        t.fire(at(1, 23)).run { assertTrue(alive); assertTrue(canSwear); assertEquals(d(2), deadline); assertEquals(1f, energy, 0f) }
        t.fire(at(2, 12)).run { assertTrue(alive); assertTrue(missed.isEmpty()) }
        t.fire(at(3, 1)).run { assertFalse(alive); assertEquals(setOf(d(2)), missed) }
    }

    @Test fun `chosen days leave the others in peace`() {
        val t = task(gym, at(1, 9), 1, 3, 5)
        t.fire(at(6)).run { assertEquals(3, streak); assertTrue(alive); assertFalse(canSwear); assertEquals(d(8), next); assertEquals(d(8), deadline); assertTrue(missed.isEmpty()) }
        assertTrue(t.fire(at(8)).canSwear)
        t.fire(at(9)).run { assertEquals(0, streak); assertEquals(setOf(d(8)), missed); assertFalse(canSwear); assertEquals(d(10), next) }
    }

    @Test fun `three times a week, on any day, until it cannot be done any more`() {
        val t = task(week(3), at(1, 9), 1, 4)
        t.fire(at(4, 20)).run { assertEquals(2, streak); assertEquals("Sunday will do", d(7), deadline); assertFalse(canSwear); assertEquals(d(5), next) }
        assertTrue(t.fire(at(7, 23)).alive)
        t.fire(at(8)).run { assertFalse(alive); assertEquals(setOf(d(7)), missed) }
        // Next week takes three more: Friday is the last day to begin
        t.swear(at(6, 10))
        t.fire(at(6, 12)).run { assertEquals(3, streak); assertEquals(d(8), next); assertEquals(d(12), deadline) }
        assertFalse("enough for this week", t.fire(at(7)).canSwear)
        assertTrue(t.fire(at(12, 23)).alive)
        t.fire(at(13)).run { assertFalse(alive); assertEquals(setOf(d(12)), missed); assertTrue("can be lit again at once", canSwear) }
        t.swear(at(13)); t.fire(at(14)).run { assertEquals(1, streak); assertTrue(alive); assertEquals(d(14), deadline) }
        t.swear(at(14)); t.fire(at(15)).run { assertEquals(2, streak); assertTrue(alive) }
    }

    @Test fun `once a week, once a month`() {
        val t = task(week(1), at(3, 9)) // Wednesday
        t.fire(at(3, 9)).run { assertEquals(d(7), deadline); assertTrue(canSwear) }
        t.swear(at(6)); t.swear(at(8)); t.swear(at(21))
        t.fire(at(21)).run { assertEquals(3, streak); assertTrue(missed.isEmpty()); assertEquals(d(28), deadline) }
        // Each week left out has its own cross
        t.fire(at(6, month = 7)).run { assertEquals(0, streak); assertEquals(setOf(d(28), d(5, 7)), missed) }
        // Made on a Sunday, the week that is ending does not count
        assertEquals(d(14), task(week(1), at(7)).fire(at(7)).deadline)
        val m = task(Cadence(Cadence.Kind.MONTH, 1), at(10), 20)
        m.fire(at(21)).run { assertEquals(1, streak); assertEquals(d(31, 7), deadline); assertEquals(d(1, 7), next) }
        assertFalse(m.fire(at(1, month = 8)).alive)
        // Never more than a month has days
        val much = task(Cadence(Cadence.Kind.MONTH, 40), at(1, 9)); assertEquals(d(2), much.fire(at(1, 9)).deadline)
    }

    @Test fun `a new cadence leaves the past alone`() {
        val t = task(Cadence.DAILY, at(1, 9), 1, 2, 3)
        t.eras[d(4)] = week(2)
        t.fire(at(6)).run { assertEquals("still going", 3, streak); assertTrue(alive); assertTrue(missed.isEmpty()); assertEquals(d(6), deadline) }
        t.fire(at(7)).run { assertEquals(setOf(d(6)), missed) }
        val u = task(Cadence.DAILY, at(1, 9), 1); u.eras[d(4)] = gym
        assertEquals("missed under the old rules", setOf(d(2), d(3)), u.fire(at(4)).missed)
    }

    @Test fun `it is saved whole, and a clock set back does no harm`() {
        val t = task(gym, at(1, 9), 1, 3); t.eras[d(4)] = week(2); t.pinned = true
        val u = Task.parse(JSONObject(t.json().toString()))!!
        assertEquals(t.json().toString(), u.json().toString()); assertEquals(2, u.eras.size); assertTrue(u.pinned)
        t.fire(LocalDateTime.of(2025, 1, 1, 0, 0)).run { assertTrue(energy <= 1f) }
        assertEquals(Cadence.DAILY, Cadence.parse("?")); assertEquals(Cadence.DAILY, Cadence.parse("D0"))
    }
}
