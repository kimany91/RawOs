package com.rawos.launcher

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** What a widget can be: its size at first and the least it can live with, in cells. */
enum class Kind(val label: Int, val glyph: Glyph, val w: Int, val h: Int, val leastW: Int = 1, val leastH: Int = 1) {
    CLOCK(R.string.w_clock, Glyph.CLOCK, 2, 2),
    DATE(R.string.w_date, Glyph.CALENDAR, 2, 1),
    BATTERY(R.string.battery_name, Glyph.BOLT, 2, 1),
    WEATHER(R.string.w_weather, Glyph.SUN, 4, 2),
    PHOTO(R.string.w_photo, Glyph.IMAGE, 2, 2),
    MUSIC(R.string.w_music, Glyph.MUSIC, 4, 2, 2),
    MESSAGES(R.string.w_messages, Glyph.MESSAGE, 4, 2, 2),
    AGENDA(R.string.w_agenda, Glyph.CALENDAR, 4, 2, 2),
    SCREEN(R.string.w_screen, Glyph.CLOCK, 2, 2),
    TASKS(R.string.w_tasks, Glyph.FLAME, 2, 2),
    NOTE(R.string.w_note, Glyph.FILE, 2, 2),
    TIMER(R.string.w_timer, Glyph.GLASS, 2, 2),
    COUNT(R.string.w_count, Glyph.CHECK, 2, 1),
    PERSON(R.string.w_person, Glyph.PERSON, 1, 1),
    SWITCHES(R.string.w_switches, Glyph.LAMP, 4, 1),
    YEAR(R.string.w_year, Glyph.GRID, 4, 2),
}

/** A widget on the home screen: where it is and how big, in cells, and what it was told. */
class Spot(val id: Int, val kind: Kind, var page: Int, var col: Int, var row: Int, var w: Int = kind.w, var h: Int = kind.h, val data: JSONObject = JSONObject()) {
    fun hits(o: Spot) = page == o.page && col < o.col + o.w && o.col < col + w && row < o.row + o.h && o.row < row + h
    fun copy() = Spot(id, kind, page, col, row, w, h, data)
    fun take(o: Spot) { page = o.page; col = o.col; row = o.row; w = o.w; h = o.h }

    fun json(): JSONObject = JSONObject().put("id", id).put("kind", kind.name).put("at", JSONArray(listOf(page, col, row, w, h))).put("data", data)

    companion object {
        /** The home screen before anything is changed. */
        val first get() = listOf(Spot(1, Kind.CLOCK, 0, 0, 0), Spot(2, Kind.DATE, 0, 2, 0), Spot(3, Kind.BATTERY, 0, 2, 1))

        fun parse(s: String): List<Spot> = runCatching {
            val all = JSONArray(s)
            (0 until all.length()).mapNotNull { i ->
                runCatching {
                    val o = all.getJSONObject(i); val a = o.getJSONArray("at")
                    Spot(o.getInt("id"), Kind.valueOf(o.getString("kind")), a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3), a.getInt(4), o.optJSONObject("data") ?: JSONObject())
                }.getOrNull()
            }
        }.getOrDefault(emptyList())

        fun save(all: List<Spot>) = JSONArray(all.map { it.json() }).toString()
    }
}

/** Widgets hold their cells, apps flow through those that are left. */
object Grid {
    /** Cells without a widget, in reading order. */
    fun free(on: List<Spot>, columns: Int, rows: Int): List<Int> =
        (0 until columns * rows).filter { n -> on.none { n % columns in it.col until it.col + it.w && n / columns in it.row until it.row + it.h } }

    /** The free place on [page] nearest to [s], or null. */
    fun near(s: Spot, page: Int, others: List<Spot>, columns: Int, rows: Int): Spot? {
        var best: Spot? = null
        var least = Int.MAX_VALUE
        for (r in 0..rows - s.h) for (c in 0..columns - s.w) {
            val far = (r - s.row) * (r - s.row) + (c - s.col) * (c - s.col)
            if (far >= least) continue
            val t = s.copy().apply { this.page = page; col = c; row = r }
            if (others.none(t::hits)) { best = t; least = far }
        }
        return best
    }

    /** Where everything really goes: inside the grid and without overlap. The first ones have priority. */
    fun tidy(all: List<Spot>, columns: Int, rows: Int): List<Spot> {
        val out = ArrayList<Spot>()
        for (a in all) {
            val s = a.copy()
            s.w = s.w.coerceIn(min(s.kind.leastW, columns), columns); s.h = s.h.coerceIn(1, max(1, rows))
            s.col = s.col.coerceIn(0, columns - s.w); s.row = s.row.coerceIn(0, max(0, rows - s.h)); s.page = max(0, s.page)
            var page = s.page
            var t = near(s, page, out, columns, rows)
            while (t == null) { page++; t = near(s, page, out, columns, rows) }
            out += t
        }
        return out
    }
}
