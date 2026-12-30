package com.rawos.launcher

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Where the sun and the moon are, worked out here: good to a minute or two. */
object Stars {
    private const val RAD = PI / 180
    private const val TILT = RAD * 23.4397
    private const val DAY = 86_400_000.0

    private class Point(val ra: Double, val dec: Double, val far: Double)

    /** Days since noon of the first day of 2000. */
    private fun days(ms: Long) = ms / DAY - 0.5 + 2440588 - 2451545
    private fun ra(l: Double, b: Double) = atan2(sin(l) * cos(TILT) - tan(b) * sin(TILT), cos(l))
    private fun dec(l: Double, b: Double) = asin(sin(b) * cos(TILT) + cos(b) * sin(TILT) * sin(l))

    private fun sun(d: Double): Point {
        val m = RAD * (357.5291 + 0.98560028 * d)
        val l = m + RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m)) + RAD * 102.9372 + PI
        return Point(ra(l, 0.0), dec(l, 0.0), 149_598_000.0)
    }

    private fun moon(d: Double): Point {
        val l = RAD * (218.316 + 13.176396 * d); val m = RAD * (134.963 + 13.064993 * d); val f = RAD * (93.272 + 13.229350 * d)
        // How far from the sun, and where the sun is on its own way round
        val e = RAD * (297.8502 + 12.19074912 * d); val g = RAD * (357.5291 + 0.98560028 * d)
        val lon = l + RAD * (6.289 * sin(m) + 1.274 * sin(2 * e - m) + 0.658 * sin(2 * e) - 0.186 * sin(g) + 0.214 * sin(2 * m) - 0.114 * sin(2 * f) + 0.059 * sin(2 * e - 2 * m) + 0.057 * sin(2 * e - g - m) + 0.053 * sin(2 * e + m) + 0.046 * sin(2 * e - g))
        val lat = RAD * (5.128 * sin(f) + 0.281 * sin(m + f) + 0.278 * sin(m - f) + 0.173 * sin(2 * e - f) + 0.055 * sin(2 * e - m + f) + 0.046 * sin(2 * e - m - f))
        return Point(ra(lon, lat), dec(lon, lat), 385_001 - 20_905 * cos(m))
    }

    private fun height(p: Point, d: Double, lat: Double, lon: Double): Double {
        val h = RAD * (280.16 + 360.9856235 * d) + RAD * lon - p.ra
        return asin(sin(RAD * lat) * sin(p.dec) + cos(RAD * lat) * cos(p.dec) * cos(h)) / RAD
    }

    /** Degrees above the horizon. */
    fun sunHeight(ms: Long, lat: Double, lon: Double) = days(ms).let { height(sun(it), it, lat, lon) }
    fun moonHeight(ms: Long, lat: Double, lon: Double) = days(ms).let { height(moon(it), it, lat, lon) }

    /** Rising and setting between two moments; null when it does not. */
    private fun rise(from: Long, to: Long, edge: Double, height: (Long) -> Double): Pair<Long?, Long?> {
        var up: Long? = null; var down: Long? = null
        val step = 600_000L
        var a = height(from) - edge
        var t = from
        while (t < to) {
            val b = height(t + step) - edge
            val at = t + (step * a / (a - b)).toLong()
            if (a < 0 && b >= 0 && up == null) up = at
            if (a >= 0 && b < 0 && down == null) down = at
            a = b; t += step
        }
        return up to down
    }

    fun sunTimes(from: Long, to: Long, lat: Double, lon: Double) = rise(from, to, -0.833) { sunHeight(it, lat, lon) }
    fun moonTimes(from: Long, to: Long, lat: Double, lon: Double) = rise(from, to, 0.133) { moonHeight(it, lat, lon) }

    /** 0 and 1 are the new moon, 0.5 the full one. */
    fun phase(ms: Long): Double {
        val d = days(ms)
        val s = sun(d); val m = moon(d)
        val apart = acos(sin(s.dec) * sin(m.dec) + cos(s.dec) * cos(m.dec) * cos(s.ra - m.ra))
        val inc = atan2(s.far * sin(apart), m.far - s.far * cos(apart))
        val side = atan2(cos(s.dec) * sin(s.ra - m.ra), sin(s.dec) * cos(m.dec) - cos(s.dec) * sin(m.dec) * cos(s.ra - m.ra))
        return 0.5 + 0.5 * inc * (if (side < 0) -1 else 1) / PI
    }
}
