package com.rawos.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class GridTest {
    @Test fun `widgets keep their place and their words`() {
        val a = listOf(Spot(4, Kind.NOTE, 1, 0, 2, 3, 2, JSONObject().put("text", "a|b;c\nd")))
        val b = Spot.parse(Spot.save(a)).single()
        assertEquals(listOf(4, 1, 0, 2, 3, 2), listOf(b.id, b.page, b.col, b.row, b.w, b.h)); assertEquals("a|b;c\nd", b.data.getString("text"))
        assertTrue(Spot.parse("nonsense").isEmpty())
        // One that is no longer known does not take the others away
        assertEquals(1, Spot.parse(Spot.save(a).dropLast(1) + ""","x",{"id":1,"kind":"GONE","at":[0,0,0,1,1]}]""").size)
    }

    @Test fun `apps flow around widgets`() {
        assertTrue(Grid.free(Spot.first, 4, 2).isEmpty())
        assertEquals((8 until 28).toList(), Grid.free(Spot.first, 4, 7))
    }

    @Test fun `widgets never cover one another nor leave the screen`() {
        val r = java.util.Random(7)
        repeat(300) {
            val all = List(9) { i -> Kind.entries[r.nextInt(Kind.entries.size)].let { Spot(i, it, r.nextInt(3), r.nextInt(6), r.nextInt(9), 1 + r.nextInt(5), 1 + r.nextInt(8)) } }
            val t = Grid.tidy(all, 4, 7)
            assertEquals(all.map { it.id }, t.map { it.id })
            for (a in t) { assertTrue(a.col >= 0 && a.row >= 0 && a.col + a.w <= 4 && a.row + a.h <= 7 && a.w >= a.kind.leastW); for (b in t) if (a !== b) assertTrue(!a.hits(b)) }
            // The first one is where it was asked to be
            if (all[0].col + all[0].w <= 4 && all[0].row + all[0].h <= 7 && all[0].w >= all[0].kind.leastW) assertEquals(listOf(all[0].page, all[0].col, all[0].row), listOf(t[0].page, t[0].col, t[0].row))
        }
    }

    @Test fun `time in front of the screen adds up`() {
        val h = 3_600_000L
        val d = ScreenWidget.count(listOf(Triple("a", h, 1L), Triple("a", h + 1_800_000, 2L), Triple("b", h + 1_800_000, 1L), Triple("b", 3 * h, 16L), Triple("me", 4 * h, 1L), Triple("a", 5 * h, 1L)), 0, 5 * h + 600_000, "me", ZoneId.of("UTC"))
        assertEquals(listOf("b" to 5_400_000L, "a" to 2_400_000L), d.apps); assertEquals(7_800_000L, d.total)
        assertEquals(1_800_000L + 1_800_000L, d.hours[1]); assertEquals(h, d.hours[2]); assertEquals(600_000L, d.hours[5])
    }
}
