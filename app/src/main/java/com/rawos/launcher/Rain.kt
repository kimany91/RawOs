package com.rawos.launcher

import kotlin.math.pow

/** How hard it rains, on a square map centred on a place. One pixel is [km] wide. */
class RadarMap(val time: Long, val side: Int, val db: ByteArray, val km: Double) {
    operator fun get(x: Int, y: Int): Int = if (x in 0 until side && y in 0 until side) db[y * side + x].toInt() else NONE

    /** Strongest echo within two pixels: a drop next door will be here before one can close the window. */
    fun near(x: Int, y: Int): Int { var m = NONE; for (j in -2..2) for (i in -2..2) m = maxOf(m, this[x + i, y + j]); return m }

    companion object {
        const val NONE = 0
        /** Under this, what the radar sees does not reach the ground. */
        const val WET = 15

        // Colours of the radar service, from 15 dBZ up
        private const val TABLE = "88ddee6cd1eb51c5e836bae51baee200a3e0009ad50091ca0088bf007fb40077aa0070a300699c006295005b8e005588005180004e78004a70004768ffee00ffe000ffd200ffc500ffb700ffaa00ff9f00ff9500ff8b00ff8100ff4400f23600e62800d91b00cd0d00c10000a800008f00007600005d0000ffaaffff9fffff95ffff8bffff81ffff77ffff6cffff62ffff58ffff4effffffff"
        private val levels = HashMap<Int, Byte>().apply { for (i in 0 until TABLE.length / 6) putIfAbsent(TABLE.substring(i * 6, i * 6 + 6).toInt(16), (i + WET).toByte()) }

        fun read(time: Long, side: Int, pixels: IntArray, km: Double) =
            RadarMap(time, side, ByteArray(pixels.size) { i -> val p = pixels[i]; if (p ushr 24 < 255) 0 else levels[p and 0xFFFFFF] ?: 0 }, km)

        /** Millimetres in an hour, from the strength of the echo. */
        fun rate(db: Int): Float = if (db < WET) 0f else (10.0.pow(db / 10.0) / 200).pow(0.625).toFloat()
    }
}

/** Follows the rain from one map to the next, and sends it on its way. */
object Drift {
    private const val CELL = 8

    private fun small(s: RadarMap, q: Int): Array<FloatArray> {
        val n = s.side / q
        return Array(n) { y -> FloatArray(n) { x -> var t = 0; for (j in 0 until q) for (i in 0 until q) t += s.db[(y * q + j) * s.side + x * q + i]; t.toFloat() / (q * q) } }
    }

    private fun differ(a: Array<FloatArray>, b: Array<FloatArray>, dx: Int, dy: Int): Float {
        val n = a.size
        var sum = 0f; var k = 0
        for (y in maxOf(0, dy) until n + minOf(0, dy)) for (x in maxOf(0, dx) until n + minOf(0, dx)) { val e = b[y][x] - a[y - dy][x - dx]; sum += e * e; k++ }
        return if (k == 0) Float.MAX_VALUE else sum / k
    }

    /** How far the rain went from [a] to [b], in pixels. */
    fun between(a: RadarMap, b: RadarMap): Pair<Int, Int> {
        fun best(q: Int, cx: Int, cy: Int, reach: Int, tame: Float): Pair<Int, Int> {
            val p = small(a, q); val r = small(b, q)
            var least = Float.MAX_VALUE; var at = 0 to 0
            for (dy in cy - reach..cy + reach) for (dx in cx - reach..cx + reach) {
                val e = differ(p, r, dx, dy) * (1 + tame * (dx * dx + dy * dy))
                if (e < least) { least = e; at = dx to dy }
            }
            return at
        }
        if (a.db.all { it.toInt() == 0 } || b.db.all { it.toInt() == 0 }) return 0 to 0
        val (x, y) = best(CELL, 0, 0, 10, 0.002f)
        val (fx, fy) = best(4, x * 2, y * 2, 2, 0f)
        return fx * 4 to fy * 4
    }

    /** Millimetres in an hour at the centre of the map, every ten minutes from the last map on. */
    fun next(last: RadarMap, move: Pair<Int, Int>, over: Long, steps: Int): FloatArray = FloatArray(steps + 1) { k ->
        val f = k * 600_000f / over
        val c = last.side / 2
        RadarMap.rate(last.near(c - Math.round(move.first * f), c - Math.round(move.second * f)))
    }
}
