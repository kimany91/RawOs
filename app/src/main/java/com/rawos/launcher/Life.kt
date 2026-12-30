package com.rawos.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

/** A life counted in weeks: one row per year of age, 52 weeks each. */
class Life(val birth: LocalDate, private val hope: Int, today: LocalDate = LocalDate.now()) {
    /** Rows. Someone older than expected still has the year under way. */
    val years = max(hope, age(today) + 1)
    val end: LocalDate = birth.plusYears(years.toLong())

    /** Counted from the same birthdays as the rows, also for someone born on 29 February. */
    private fun age(day: LocalDate): Int {
        val n = day.year - birth.year
        return if (day < birth.plusYears(n.toLong())) n - 1 else n
    }

    /** Square of the week that holds [day]. The last one of a year is a day or two longer. */
    fun week(day: LocalDate): Int {
        if (day < birth) return 0
        val age = age(day)
        val days = ChronoUnit.DAYS.between(birth.plusYears(age.toLong()), day)
        return min(age * 52 + min(51, days.toInt() / 7), years * 52 - 1)
    }

    fun start(week: Int): LocalDate = birth.plusYears(week / 52L).plusWeeks(week % 52L)

    /** Part of it that is over, between 0 and 1. */
    fun share(now: ZonedDateTime): Double {
        val a = birth.atStartOfDay(now.zone).toInstant().toEpochMilli()
        val z = end.atStartOfDay(now.zone).toInstant().toEpochMilli()
        return ((now.toInstant().toEpochMilli() - a).toDouble() / (z - a)).coerceIn(0.0, 1.0)
    }
}

/** The dots that make up the letters of the display font, to move them one by one. */
object Dots {
    /** Dots from one letter to the next, and lines from accents to tails. */
    const val ADVANCE = 6
    const val ROWS = 11
    /** Lines above the baseline. Digits and capitals take the lowest 7 of them. */
    const val ABOVE = 9
    /** Size of the text for dots 1 apart. */
    const val EM = 10f
    private const val Q = 8
    private val known = HashMap<Char, IntArray>()

    /** Each dot as line * ADVANCE + column. */
    fun of(ch: Char): IntArray = known.getOrPut(ch) {
        val b = Bitmap.createBitmap(ADVANCE * Q, ROWS * Q, Bitmap.Config.ARGB_8888)
        Canvas(b).drawText(ch.toString(), 0f, ABOVE * Q.toFloat(), Skin.text(Skin.dots, EM * Q).apply { color = Color.WHITE })
        (0 until ROWS * ADVANCE).filter { Color.alpha(b.getPixel(it % ADVANCE * Q + Q / 2, it / ADVANCE * Q + Q / 2)) > 127 }.toIntArray()
    }
}
