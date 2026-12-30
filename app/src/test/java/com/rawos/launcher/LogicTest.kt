package com.rawos.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class LogicTest {
    private fun find(q: String, vararg names: String) = Search.filter(names.toList(), q) { Search.normalize(it) }

    @Test fun `accents and case do not matter`() =
        assertEquals(listOf("Téléphone"), find("tele", "Téléphone", "Messages"))

    @Test fun `best match comes first`() =
        assertEquals(listOf("Maps", "Google Maps", "Bitmaps"), find("map", "Bitmaps", "Google Maps", "Maps"))

    @Test fun `initials and scattered letters match`() {
        assertEquals(listOf("Google Play Store"), find("gps", "Google Play Store", "Horloge"))
        assertEquals(listOf("WhatsApp"), find("wtsp", "WhatsApp", "Horloge"))
        assertEquals(emptyList<String>(), find("zzz", "WhatsApp"))
    }

    @Test fun `empty query keeps everything in order`() =
        assertEquals(listOf("B", "A"), find("  ", "B", "A"))

    @Test fun `new apps go last and removed apps stay out`() {
        val (home, dock) = Layout.merge(listOf("a", "b", "c", "d", "e"), listOf("c", "gone", "a"), listOf("b"), listOf("d"))
        assertEquals(listOf("c", "a", "e"), home)
        assertEquals(listOf("b"), dock)
    }

    /** Plays (rate, milliseconds) segments at 50 Hz and returns every page change. */
    private fun play(vararg moves: Pair<Float, Int>): List<Int> {
        val f = FlickDetector()
        var t = 1L
        val out = ArrayList<Int>()
        for ((rate, ms) in moves) repeat(ms / 20) { t += 20_000_000L; f.feed(rate, t).let { if (it != 0) out += it } }
        return out
    }

    @Test fun `a wrist turn changes one page and coming back does nothing`() {
        assertEquals(listOf(1), play(0f to 200, 4f to 200, -4f to 200, 0f to 500))
        assertEquals(listOf(-1), play(0f to 200, -4f to 200, 0f to 400, 4f to 200, 0f to 500))
    }

    @Test fun `slow turns are ignored`() = assertEquals(emptyList<Int>(), play(1f to 3000, -1.5f to 3000))

    @Test fun `two separate turns change two pages`() =
        assertEquals(listOf(1, 1), play(0f to 200, 4f to 200, -1f to 700, 0f to 400, 4f to 200, 0f to 400))
}
