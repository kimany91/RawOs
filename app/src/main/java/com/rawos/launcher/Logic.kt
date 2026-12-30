package com.rawos.launcher

import java.text.Normalizer
import kotlin.math.abs

/** Pure logic, unit tested on the JVM. */

object Search {
    private val marks = Regex("\\p{Mn}+")

    fun normalize(s: String) = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase().trim()

    /** Lower is better, -1 means no match. [name] and [query] must be normalized. */
    fun score(name: String, query: String): Int {
        if (query.isEmpty()) return 0
        if (name.startsWith(query)) return 0
        val words = name.split(' ', '-', '.', '_').filter { it.isNotEmpty() }
        if (words.any { it.startsWith(query) }) return 1
        if (words.joinToString("") { it.take(1) }.startsWith(query)) return 2
        if (name.contains(query)) return 3
        var i = 0
        for (ch in name) if (i < query.length && ch == query[i]) i++
        return if (query.length > 1 && i == query.length) 4 else -1
    }

    fun <T> filter(items: List<T>, query: String, name: (T) -> String): List<T> {
        val q = normalize(query)
        return items.map { it to score(name(it), q) }.filter { it.second >= 0 }.sortedBy { it.second }.map { it.first }
    }
}

object Layout {
    /**
     * Merges the saved layout with what is installed. Saved order wins, apps nobody has
     * placed yet go at the end, apps the user removed stay out.
     */
    fun merge(installed: List<String>, home: List<String>, dock: List<String>, removed: List<String>): Pair<List<String>, List<String>> {
        val here = installed.toSet()
        val d = dock.filter { it in here }.distinct()
        val h = home.filter { it in here && it !in d }.distinct()
        val placed = (d + h + removed).toSet()
        return h + installed.filter { it !in placed } to d
    }
}

/**
 * Turns a deliberate wrist rotation around the phone's long axis into a page change.
 * Feed it gyroscope Y (rad/s); it answers +1 (next), -1 (previous) or 0.
 */
class FlickDetector {
    private var angle = 0f
    private var last = 0L
    private var locked = false
    private var quietSince = 0L
    private var firedAt = 0L
    private var firedDir = 0

    fun reset() { angle = 0f; last = 0L; locked = false; firedDir = 0 }

    fun feed(rate: Float, nanos: Long): Int {
        val dt = if (last == 0L) 0f else (nanos - last) / 1e9f
        last = nanos
        if (dt <= 0f || dt > 0.2f) { angle = 0f; quietSince = nanos; return 0 }

        // After a page change, wait until the wrist is still again.
        if (locked) {
            if (abs(rate) > QUIET) quietSince = nanos
            else if (nanos - quietSince > 200_000_000L) { locked = false; angle = 0f }
            return 0
        }

        // Slow movement (walking, looking around) never accumulates.
        if (abs(rate) < SLOW || rate * angle < 0) angle = 0f
        if (abs(rate) >= SLOW) angle += rate * dt
        if (abs(angle) < TRIGGER) return 0

        val dir = if (angle > 0) 1 else -1
        angle = 0f
        locked = true
        quietSince = nanos
        // Turning the phone back to face you is not a request to go back.
        if (dir == -firedDir && nanos - firedAt < 1_200_000_000L) return 0
        firedDir = dir
        firedAt = nanos
        return dir
    }

    private companion object {
        const val QUIET = 0.6f
        const val SLOW = 2f
        const val TRIGGER = 0.45f // about 26 degrees
    }
}
