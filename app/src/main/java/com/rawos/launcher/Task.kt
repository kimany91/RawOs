package com.rawos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.TreeMap
import kotlin.math.min

/** How often a flame has to be fed: on some days of the week, or so many times a week or a month. */
class Cadence(val kind: Kind, val n: Int) {
    enum class Kind { DAYS, WEEK, MONTH }

    /** Monday is the first bit of [n]. */
    fun on(day: LocalDate) = n shr (day.dayOfWeek.value - 1) and 1 == 1

    /** First and last day of the week or month around [day]. */
    fun period(day: LocalDate): ClosedRange<LocalDate> =
        if (kind == Kind.MONTH) day.withDayOfMonth(1)..day.with(TemporalAdjusters.lastDayOfMonth())
        else day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { it..it.plusDays(6) }

    override fun toString() = "${kind.name[0]}$n"
    override fun equals(other: Any?) = other is Cadence && other.toString() == toString()
    override fun hashCode() = toString().hashCode()

    companion object {
        val DAILY = Cadence(Kind.DAYS, 127)
        fun parse(s: String) = Kind.entries.firstOrNull { it.name[0] == s.firstOrNull() }
            ?.let { k -> s.drop(1).toIntOrNull()?.takeIf { it > 0 }?.let { Cadence(k, it) } } ?: DAILY
    }
}

/** Where a torch stands at some moment. */
class Fire(
    /** Oaths in a row, without a miss. */
    val streak: Int,
    val best: Int,
    /** False once an oath was missed, until the next one. */
    val alive: Boolean,
    /** From 1, just fed, to 0, out. */
    val energy: Float,
    /** Last day for the next oath. The flame dies when it ends. */
    val deadline: LocalDate,
    val canSwear: Boolean,
    /** When it cannot be fed today: the first day it can. */
    val next: LocalDate,
    val missed: Set<LocalDate>,
)

/** A promise and its torch. */
class Task(val id: Int, var title: String, var oath: String, val created: LocalDateTime) {
    /** The cadence may change along the way: what is past keeps the rules it was lived with. */
    val eras = TreeMap<LocalDate, Cadence>()
    val done = TreeMap<LocalDate, LocalDateTime>()
    var pinned = false

    var cadence: Cadence
        get() = eras.lastEntry()!!.value
        set(c) { if (eras.isEmpty()) eras[created.toLocalDate()] = c else if (c != cadence) eras[LocalDate.now()] = c }

    fun swear(at: LocalDateTime) { done[at.toLocalDate()] = at }

    /** Lives every day since the beginning again. The day of creation is never held against anyone. */
    fun fire(now: LocalDateTime): Fire {
        val today = now.toLocalDate()
        var streak = 0
        var best = 0
        var alive = true
        val missed = HashSet<LocalDate>()
        // For so many times a week or a month: oaths since [window] opened, and how many it takes
        var count = 0
        var needed = 0
        var strayed = false
        var day = min(eras.firstKey(), today)
        while (day <= today) {
            val era = eras.floorEntry(day) ?: eras.firstEntry()!!
            val rule = era.value
            val new = era.key == day
            val sworn = day in done
            if (rule.kind == Cadence.Kind.DAYS) {
                if (sworn) { alive = true; streak++ }
                else if (day < today && rule.on(day) && !new) { alive = false; streak = 0; missed += day }
            } else {
                val end = rule.period(day).endInclusive
                val left = ChronoUnit.DAYS.between(day, end).toInt() // after this day
                if (new || day == rule.period(day).start) { count = 0; strayed = false; needed = min(rule.n, if (new) left else left + 1) }
                if (sworn) {
                    if (!alive) { alive = true; count = 0; needed = min(rule.n, left + 1) }
                    streak++; count++; strayed = true
                } else if (day < today) {
                    if (alive && count + left < needed) { alive = false; streak = 0; missed += day; strayed = true }
                    else if (!alive && left == 0 && !strayed) missed += day
                }
            }
            best = maxOf(best, streak)
            day = day.plusDays(1)
        }

        val rule = cadence
        val tomorrow = today.plusDays(1)
        val sworn = today in done
        val deadline: LocalDate
        val can: Boolean
        val next: LocalDate
        if (rule.kind == Cadence.Kind.DAYS) {
            fun due(from: LocalDate) = (0L..7L).map(from::plusDays).first(rule::on)
            can = !sworn && rule.on(today)
            deadline = due(if (sworn || eras.lastKey() == today) tomorrow else today)
            next = due(tomorrow)
        } else {
            val now0 = rule.period(today)
            val later = rule.period(now0.endInclusive.plusDays(1))
            can = !sworn && done.subMap(now0.start, true, now0.endInclusive, true).size < rule.n
            val rest = needed - count
            deadline = if (rest > 0) now0.endInclusive.minusDays(rest - 1L)
            else later.endInclusive.minusDays(min(rule.n - 1L, ChronoUnit.DAYS.between(later.start, later.endInclusive)))
            next = if (done.subMap(now0.start, true, now0.endInclusive, true).size < rule.n && tomorrow <= now0.endInclusive) tomorrow else later.start
        }
        val zone = ZoneId.systemDefault()
        fun LocalDateTime.ms() = atZone(zone).toInstant().toEpochMilli()
        val fed = (done.lastEntry()?.value ?: created).ms()
        val end = deadline.plusDays(1).atStartOfDay().ms()
        val energy = if (!alive) 0f else ((end - now.ms()).toFloat() / (end - fed).coerceAtLeast(1)).coerceIn(0.01f, 1f)
        return Fire(streak, best, alive, energy, deadline, can, next, missed)
    }

    private fun min(a: LocalDate, b: LocalDate) = if (a < b) a else b

    fun json(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("oath", oath).put("created", created.toString()).put("pinned", pinned)
        .put("eras", JSONObject().also { o -> eras.forEach { (d, c) -> o.put(d.toString(), c.toString()) } })
        .put("done", JSONArray(done.values.map { it.toString() }))

    companion object {
        fun parse(o: JSONObject): Task? = runCatching {
            Task(o.getInt("id"), o.getString("title"), o.getString("oath"), LocalDateTime.parse(o.getString("created"))).apply {
                o.getJSONObject("eras").let { e -> e.keys().forEach { eras[LocalDate.parse(it)] = Cadence.parse(e.getString(it)) } }
                if (eras.isEmpty()) eras[created.toLocalDate()] = Cadence.DAILY
                o.getJSONArray("done").let { d -> for (i in 0 until d.length()) swear(LocalDateTime.parse(d.getString(i))) }
                pinned = o.optBoolean("pinned")
            }
        }.getOrNull()
    }
}

/** The torches as they are saved. */
class Torches(c: Context) {
    private val sp = c.getSharedPreferences("torches", Context.MODE_PRIVATE)
    /** The pinned one first, then from the oldest. */
    val all = ArrayList<Task>()

    init { load() }

    fun load() {
        all.clear()
        val a = runCatching { JSONArray(sp.getString("all", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until a.length()) a.optJSONObject(i)?.let(Task::parse)?.let(all::add)
        sort()
    }

    private fun sort() = all.sortWith(compareBy({ !it.pinned }, { it.id }))

    fun save() {
        sort()
        sp.edit().putString("all", JSONArray(all.map { it.json() }).toString()).apply()
    }

    /** The last warning sent about each, so as not to send it twice. Kept apart: alarms never rewrite the torches. */
    fun warned(id: Int): String = sp.getString("warned$id", "")!!
    fun warned(id: Int, at: String) = sp.edit().putString("warned$id", at).apply()

    fun add(title: String, oath: String, cadence: Cadence): Task =
        Task((all.maxOfOrNull { it.id } ?: 0) + 1, title, oath, LocalDateTime.now()).also { it.cadence = cadence; all += it; save() }

    /** Only one can be the first to be seen. */
    fun pin(t: Task, on: Boolean) { all.forEach { it.pinned = on && it === t }; save() }
}
