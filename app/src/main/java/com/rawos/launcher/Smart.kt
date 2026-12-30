package com.rawos.launcher

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.pow

/** Small arithmetic typed in search, such as 12*3 or 20% de 50. */
object Calc {
    private class Bad : Exception()

    /** Null unless [s] is a complete calculation. */
    fun eval(s: String): String? {
        val t = s.lowercase().replace(Regex("%\\s*(de|of)\\s"), "%*").replace(" ", "")
            .replace('×', '*').replace('÷', '/').replace(',', '.').replace('−', '-').replace(Regex("(?<=\\d)x(?=[\\d(])"), "*")
        if (t.length < 3 || t.any { it !in "0123456789.+-*/^%()" } || t.none { it.isDigit() }) return null
        // A phone number or a date is not a calculation
        if (!Regex("[\\d)%][+*/^-]|%").containsMatchIn(t) || Regex("\\d+([-/.]\\d+){2,}").matches(t) || t.startsWith("+")) return null
        return try {
            var i = 0
            fun sum(): Double {
                fun atom(): Double {
                    if (i >= t.length) throw Bad()
                    if (t[i] == '-') { i++; return -atom() }
                    var v: Double
                    if (t[i] == '(') { i++; v = sum(); if (i >= t.length || t[i++] != ')') throw Bad() } else {
                        val from = i
                        while (i < t.length && (t[i].isDigit() || t[i] == '.')) i++
                        v = t.substring(from, i).toDoubleOrNull() ?: throw Bad()
                    }
                    if (i < t.length && t[i] == '%') { i++; v /= 100 }
                    if (i < t.length && t[i] == '^') { i++; v = v.pow(atom()) }
                    return v
                }
                fun product(): Double {
                    var v = atom()
                    while (i < t.length && t[i] in "*/") v = if (t[i++] == '*') v * atom() else v / atom()
                    return v
                }
                var v = product()
                while (i < t.length && t[i] in "+-") v = if (t[i++] == '+') v + product() else v - product()
                return v
            }
            val v = sum()
            if (i != t.length || v.isNaN() || v.isInfinite()) null
            else BigDecimal(v).round(MathContext(12)).stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }
        } catch (e: Bad) { null }
    }
}

/** Understands days, months and years: hier, 26 décembre, december 2025, 2024. */
object Days {
    private val months: Map<String, Int> = buildMap {
        for (l in listOf(Locale.FRENCH, Locale.ENGLISH, Locale.getDefault())) for (m in java.time.Month.entries)
            put(Search.normalize(m.getDisplayName(TextStyle.FULL, l)), m.value)
    }

    /** First and last day, or null when [query] is not a date. */
    fun range(query: String, today: LocalDate): Pair<LocalDate, LocalDate>? {
        val q = Search.normalize(query)
        when (q) {
            "aujourd'hui", "aujourdhui", "today" -> return today to today
            "hier", "yesterday" -> return today.minusDays(1).let { it to it }
            "avant-hier", "avant hier" -> return today.minusDays(2).let { it to it }
            "demain", "tomorrow" -> return today.plusDays(1).let { it to it }
            "cette semaine", "this week" -> return today.minusDays(today.dayOfWeek.value - 1L).let { it to it.plusDays(6) }
            "ce mois", "this month" -> return today.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        }
        val words = q.split(' ').filter { it.isNotEmpty() && it != "le" }
        if (words.isEmpty() || words.size > 3) return null
        val month = words.firstNotNullOfOrNull { months[it] }
        val numbers = words.filter { months[it] == null }.map { it.removeSuffix("er").toIntOrNull() ?: return null }
        val year = numbers.firstOrNull { it in 1990..2100 }
        val day = numbers.firstOrNull { it in 1..31 }
        if (numbers.size != listOfNotNull(year, day).size) return null
        if (month == null) return if (year != null && day == null) LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31) else null
        // Without a year, the last time it happened
        val y = year ?: if (month > today.monthValue || month == today.monthValue && (day ?: 1) > today.dayOfMonth) today.year - 1 else today.year
        val first = LocalDate.of(y, month, 1)
        if (day == null) return first to first.plusMonths(1).minusDays(1)
        return if (day <= first.lengthOfMonth()) first.withDayOfMonth(day).let { it to it } else null
    }
}
