package com.rawos.launcher

import java.text.Normalizer
import kotlin.math.abs

/** Pure logic, unit tested on the JVM. */

object Search {
    private val marks = Regex("\\p{Mn}+")

    private fun fold(s: String) = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase().replace('’', '\'')

    fun normalize(s: String) = fold(s).trim()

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

    // ---- Everything else than app names ---------------------------------------------------

    /**
     * Matches free text. Lower is better, -1 means no match: whole start, start of a word,
     * all words in any order, inside a word, digits used as letters (4lex), one typo.
     */
    fun rank(text: String, query: String): Int {
        if (query.isEmpty() || text.isEmpty()) return -1
        if (text.startsWith(query)) return 0
        if (startsWord(text, query)) return 1
        val parts = query.split(' ').filter { it.isNotEmpty() }
        if (parts.size > 1 && parts.all { startsWord(text, it) }) return 2
        if (query.length >= 2 && parts.all { it in text }) return 3
        if (query.length >= 3 && query.any { it.isLetter() } && startsWord(letters(text), letters(query))) return 4
        if (query.length >= 4 && parts.size == 1 && query.all { it.isLetter() } && words(text).any { w ->
                w[0] == query[0] && (-1..1).any { near(w.take(query.length + it), query) }
            }) return 5
        return -1
    }

    private fun words(s: String) = s.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun startsWord(text: String, q: String): Boolean {
        var i = text.indexOf(q)
        while (i >= 0) {
            if (i == 0 || !text[i - 1].isLetterOrDigit()) return true
            i = text.indexOf(q, i + 1)
        }
        return false
    }

    /** Reads 4lex as alex. Keeps the length. */
    private fun letters(s: String) = buildString {
        for (ch in s) append(when (ch) { '4', '@' -> 'a'; '3' -> 'e'; '1', '!' -> 'i'; '0' -> 'o'; '5', '$' -> 's'; '7' -> 't'; else -> ch })
    }

    /** At most one letter added, missing, changed, or two swapped. */
    fun near(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        var j = 0
        while (j < a.length - i && j < b.length - i && a[a.length - 1 - j] == b[b.length - 1 - j]) j++
        val x = a.length - i - j
        val y = b.length - i - j
        return x <= 1 && y <= 1 || x == 2 && y == 2 && a[i] == b[i + 1] && a[i + 1] == b[i]
    }

    /** Parts of [label] to highlight, as ranges of its own characters. */
    fun marks(label: String, query: String): List<IntRange> {
        val text = StringBuilder()
        val at = ArrayList<Int>()
        label.forEachIndexed { i, ch ->
            for (f in fold(ch.toString())) { text.append(f); at += i }
        }
        fun find(q: String): IntRange? {
            for (t in listOf(text.toString() to q, letters(text.toString()) to letters(q))) {
                var i = t.first.indexOf(t.second)
                val any = i
                while (i > 0 && t.first[i - 1].isLetterOrDigit()) i = t.first.indexOf(t.second, i + 1)
                if (i < 0) i = any
                if (i >= 0) return at[i]..at[i + q.length - 1]
            }
            return null
        }
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        find(q)?.let { return listOf(it) }
        return q.split(' ').filter { it.length > 1 }.mapNotNull(::find)
    }

    /** What people call each kind of app; the index is ApplicationInfo.category. */
    private val kinds = listOf(
        "jeux games", "musique music audio radio podcast", "video films movies series tv", "photos images pictures",
        "chat messages messagerie sms social reseaux appels calls", "actualites news journal presse infos", "cartes maps gps navigation itineraire trajet",
        "travail work bureau office documents productivite",
    )

    /** Apps for a query: by name, then with a typo, by kind of app, and by package name. */
    fun <T> apps(items: List<T>, query: String, name: (T) -> String, kind: (T) -> Int, pkg: (T) -> String, boost: (T) -> Float = { 0f }): List<T> {
        val q = normalize(query)
        if (q.isEmpty()) return items
        val found = items.map { a ->
            val s = score(name(a), q)
            a to when {
                s >= 0 -> s
                rank(name(a), q) >= 0 -> 4
                q.length >= 3 && kinds.getOrNull(kind(a))?.split(' ')?.any { it.startsWith(q) } == true -> 5
                q.length >= 3 && pkg(a).split('.').any { it.startsWith(q) && it !in setOf("com", "android", "app", "apps", "mobile") } -> 6
                else -> -1
            }
        }.filter { it.second >= 0 }.sortedBy { it.second - boost(it.first) }
        return found.map { it.first }
    }

    fun <T> filter(items: List<T>, query: String, name: (T) -> String): List<T> {
        val q = normalize(query)
        return items.map { it to score(name(it), q) }.filter { it.second >= 0 }.sortedBy { it.second }.map { it.first }
    }
}

object Layout {
    private const val BREAK = "|"

    /** Splits the saved home screen into pages, keeping only apps that are installed and not docked. [widgets] is the last page that has some. */
    fun pages(saved: List<String>, installed: Set<String>, dock: List<String>, widgets: Int = 0): List<List<String>> {
        val seen = dock.toMutableSet()
        val out = arrayListOf(ArrayList<String>())
        for (k in saved) if (k == BREAK) out += ArrayList<String>() else if (k in installed && seen.add(k)) out.last() += k
        return out.filterIndexed { i, p -> i <= widgets || p.isNotEmpty() }
    }

    /** Opposite of [pages]. [missing] apps are kept at the end: they may only be unavailable for now. */
    fun save(pages: List<List<String>>, missing: List<String>): List<String> =
        pages.flatMapIndexed { i, p -> if (i == 0) p else listOf(BREAK) + p } + missing

    fun missing(saved: List<String>, installed: Set<String>) = saved.filter { it != BREAK && it !in installed }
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
