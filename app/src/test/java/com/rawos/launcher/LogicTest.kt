package com.rawos.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun `home keeps its pages and only what was placed`() {
        val installed = setOf("a", "b", "c", "d", "new")
        val saved = listOf("a", "gone", "|", "c", "a", "|", "gone2", "|", "b")
        assertEquals(listOf(listOf("a"), listOf("c")), Layout.pages(saved, installed, dock = listOf("b")))
        assertEquals(listOf(emptyList<String>()), Layout.pages(emptyList(), installed, emptyList()))
    }

    @Test fun `saving keeps apps that are missing for now`() {
        val saved = Layout.save(listOf(listOf("a"), listOf("c", "b")), Layout.missing(listOf("a", "|", "gone"), setOf("a", "b", "c")))
        assertEquals(listOf("a", "|", "c", "b", "gone"), saved)
        assertEquals(listOf(listOf("a"), listOf("c", "b", "gone")), Layout.pages(saved, setOf("a", "b", "c", "gone"), emptyList()))
    }

    @Test fun `free text is found despite accents, digits, order and typos`() {
        fun r(text: String, q: String) = Search.rank(Search.normalize(text), Search.normalize(q))
        assertEquals(0, r("Fond d'écran", "fond d'ecran"))
        assertEquals(1, r("Mode Économie", "eco"))
        assertEquals(2, r("Alex Martin", "martin al"))
        assertEquals(3, r("Snapchat", "chat"))
        assertEquals(4, r("Alex", "4lex"))
        assertEquals(4, r("4lexf - beat", "alex"))
        assertEquals(5, r("Bluetooth", "bleutooth"))
        assertEquals(5, r("Bluetooth", "blutoo"))
        assertEquals(-1, r("Bluetooth", "wifi"))
        assertEquals(-1, r("Alex", "zoe"))
        assertEquals(-1, r("", "a"))
    }

    @Test fun `highlight falls on the letters as written`() {
        fun m(s: String, q: String) = Search.marks(s, q).map { s.substring(it) }
        assertEquals(listOf("écran"), m("Fond d’écran", "ecran"))
        assertEquals(listOf("Fond d’écran"), m("Fond d’écran", "fond d'ecran"))
        assertEquals(listOf("chat"), m("Snapchat", "CHAT"))
        assertEquals(listOf("4lex"), m("un 4lexf", "alex"))
        assertEquals(listOf("Martin", "Al"), m("Alex Martin", "martin al"))
        assertEquals(emptyList<String>(), m("Alex", "zoe"))
        assertEquals(emptyList<String>(), m("Alex", ""))
    }

    @Test fun `apps are also found by kind and package`() {
        val apps = listOf(Triple("telegram", 4, "org.telegram"), Triple("chatgpt", 7, "com.openai.chatgpt"), Triple("x", 4, "com.twitter.android"), Triple("notes", 7, "com.a"))
        fun f(q: String) = Search.apps(apps, q, { it.first }, { it.second }, { it.third }).map { it.first }
        assertEquals(listOf("chatgpt", "telegram", "x"), f("chat"))
        assertEquals(listOf("x"), f("twitter"))
        assertEquals(emptyList<String>(), f("android"))
        assertEquals(4, f("").size)
    }

    @Test fun `calculations`() {
        for ((q, v) in mapOf("12*3" to "36", "12 x 3" to "36", "2+3×4" to "14", "(2+3)*4" to "20", "10/4" to "2.5", "0,1+0,2" to "0.3", "20% de 50" to "10", "2^10" to "1024", "5-8" to "-3", "1000000*1000000" to "1000000000000"))
            assertEquals(q, v, Calc.eval(q))
        for (q in listOf("chat", "12", "06 73 46 27 62", "26/12/2025", "2025-12-26", "+33612345678", "1/0", "3+", "(2+3", "...", "50%%%x", "-5")) assertEquals(q, null, Calc.eval(q))
    }

    @Test fun `dates`() {
        val today = java.time.LocalDate.of(2026, 3, 10)
        fun d(q: String) = Days.range(q, today)?.let { "${it.first} ${it.second}" }
        assertEquals("2026-03-09 2026-03-09", d("Hier"))
        assertEquals("2025-12-26 2025-12-26", d("26 décembre"))
        assertEquals("2026-02-01 2026-02-28", d("fevrier"))
        assertEquals("2024-02-01 2024-02-29", d("February 2024"))
        assertEquals("2024-01-01 2024-12-31", d("2024"))
        assertEquals("2026-03-09 2026-03-15", d("cette semaine"))
        for (q in listOf("chat", "26", "31 février", "decembre alex", "")) assertEquals(q, null, d(q))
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

    @Test fun `what is opened often comes first, for a while`() {
        val h = Habits("")
        assertEquals(0f, h.boost("a", 100))
        h.used("a", 100); val once = h.boost("a", 100)
        repeat(5) { h.used("a", 100) }
        assertTrue(once > 0f && h.boost("a", 100) > once && h.boost("a", 100) <= 1.6f)
        assertTrue(h.boost("a", 200) < once / 4)
        assertEquals(h.boost("a", 110), Habits(h.save()).boost("a", 110))
        assertEquals(0f, Habits("cassé\n\t\t").boost("cassé", 1))
    }
}
