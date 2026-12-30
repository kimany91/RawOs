package com.rawos.launcher

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Something to wear: how warm it is, in clo, how much wind it stops and how much rain, from 0 to 1. */
enum class Wear(val label: Int, val clo: Float, val wind: Float = 0f, val rain: Float = 0f) {
    TEE(R.string.wr_tee, 0.09f),
    PULL(R.string.wr_pull, 0.30f), KNIT(R.string.wr_knit, 0.45f),
    JACKET(R.string.wr_jacket, 0.30f, 0.6f, 0.3f), RAINCOAT(R.string.wr_raincoat, 0.25f, 1f, 1f), COAT(R.string.wr_coat, 0.62f, 0.8f, 0.7f), PUFFER(R.string.wr_puffer, 0.80f, 0.95f, 0.6f),
    SHORTS(R.string.wr_shorts, 0.07f), TROUSERS(R.string.wr_trousers, 0.25f),
    SNEAKERS(R.string.wr_sneakers, 0.04f), BOOTS(R.string.wr_boots, 0.10f),
    SCARF(R.string.wr_scarf, 0.07f), HAT(R.string.wr_hat, 0.08f), GLOVES(R.string.wr_gloves, 0.07f), THERMAL(R.string.wr_thermal, 0.32f),
    UMBRELLA(R.string.wr_umbrella, 0f), SHADES(R.string.wr_shades, 0f), CAP(R.string.wr_cap, 0f),
}

/** An outfit, from the skin out, and how warm it is next to what the body needs. */
class Look(val items: Set<Wear>, val clo: Float, val need: Float) {
    val outer get() = items.firstOrNull { it == Wear.JACKET || it == Wear.RAINCOAT || it == Wear.COAT || it == Wear.PUFFER }
    val mid get() = items.firstOrNull { it == Wear.PULL || it == Wear.KNIT }
    operator fun contains(w: Wear) = w in items
    override fun equals(other: Any?) = other is Look && other.items == items
    override fun hashCode() = items.hashCode()
}

/**
 * Works out what to wear from the heat the body makes while walking and the heat the air, the wind and
 * the rain take from it, along the lines of ISO 11079. Then looks for the clothes that make up for it.
 */
object Dress {
    /** Walking about town, in watts for each square metre of skin. */
    private const val MADE = 1.9f * 58.2f

    private fun vapour(t: Float) = 0.6105f * exp(17.27f * t / (t + 237.3f))
    /** Wind at the height of people, between houses, and that of walking. */
    private fun air(wind: Float) = sqrt((wind * 0.6f) * (wind * 0.6f) + 1.2f)
    private fun layer(v: Float) = (0.092f * exp(-0.15f * v) - 0.0045f) / 0.155f

    /** Clothes needed to be neither cold nor hot, in clo: 1 is a suit. */
    fun need(h: Hour): Float {
        val skin = 33.34f - 0.0354f * MADE
        val v = air(h.wind)
        val breath = 0.0173f * MADE * (5.87f - h.rh / 100 * vapour(h.t)) + 0.0014f * MADE * (34 - h.t)
        val left = MADE * 0.9f - breath
        val around = h.t + h.sun * 0.0075f / (1 + 0.3f * v)
        // Damp clothes keep less warmth
        val damp = if (h.sky.wet) 0.08f else 0f
        return ((skin - around) / left / 0.155f - layer(v) + damp).coerceIn(-0.6f, 4f)
    }

    fun clo(items: Collection<Wear>, wind: Float): Float {
        val stop = items.maxOf { it.wind }
        val loss = min(0.35f, 0.05f * air(wind)) * (1 - stop)
        return items.sumOf { it.clo.toDouble() }.toFloat() * (1 - loss) + 0.04f
    }

    /** What to wear for the next [hours]. [shy] is how much more than others this person needs. */
    fun look(hours: List<Hour>, shy: Float = 0f): Look {
        val now = hours.first()
        val needs = hours.map(::need)
        // Mostly for now, but no one wants to be cold on the way back
        val need = 0.6f * needs[0] + 0.4f * needs.max() + shy
        val feels = min(now.feels, hours.minOf { it.feels }) - shy * 8
        val wind = hours.maxOf { it.wind }; val gust = hours.maxOf { it.gust }
        val rain = hours.maxOf { if (it.sky.wet) max(0.3f, it.mm) else if (it.chance >= 40) 0.2f else 0f }
        val snow = hours.any { it.sky == Sky.SNOW || it.sky == Sky.SLEET }
        val umbrella = rain > 0 && !snow && gust < 14
        var best: Set<Wear>? = null; var least = Float.MAX_VALUE; var warmth = 0f
        for (mid in listOf(null, Wear.PULL, Wear.KNIT)) for (outer in listOf(null, Wear.JACKET, Wear.RAINCOAT, Wear.COAT, Wear.PUFFER)) for (low in listOf(Wear.SHORTS, Wear.TROUSERS)) for (more in 0..4) {
            if (low == Wear.SHORTS && (feels < 21 || rain > 1)) continue
            if (outer == Wear.PUFFER && feels > 7 || outer == Wear.COAT && feels > 15 || mid == Wear.KNIT && feels > 14) continue
            // The scarf first, then the hat, the gloves, and something under it all
            if (more > 0 && feels > 8 || more > 1 && feels > 3 || more > 2 && feels > 1 || more > 3 && feels > -3) continue
            if (more > 0 && outer == null) continue
            val items = linkedSetOf(Wear.TEE)
            mid?.let(items::add); outer?.let(items::add); items += low
            items += if (rain >= 1 || snow) Wear.BOOTS else Wear.SNEAKERS
            items += listOf(Wear.SCARF, Wear.HAT, Wear.GLOVES, Wear.THERMAL).take(more)
            val clo = clo(items, wind)
            val gap = clo - need
            val wet = if (rain == 0f) 0f else (1 - (outer?.rain ?: 0f)) * min(1.6f, 0.5f + 0.4f * rain) * (if (umbrella) 0.45f else 1f)
            val cost = 6 * abs(gap) * (if (gap < 0) 1.35f else 1f) + wet + 0.05f * items.size + (if (outer == Wear.RAINCOAT && rain == 0f) 0.5f else 0f) +
                // Down hates the rain, and no one wears a coat straight on a t-shirt
                (if (outer == Wear.PUFFER && rain > 0.4f && !snow) 0.5f else 0f) + (if (mid == null && (outer == Wear.COAT || outer == Wear.PUFFER)) 0.5f else 0f)
            if (cost < least) { least = cost; best = items; warmth = clo }
        }
        val items = LinkedHashSet(best!!)
        if (umbrella) items += Wear.UMBRELLA
        val uv = hours.maxOf { it.uv }
        if (uv >= 3 && now.cloud < 60 && !umbrella) items += Wear.SHADES
        if (uv >= 6 && Wear.HAT !in items && !umbrella) items += Wear.CAP
        return Look(items, warmth, need)
    }
}
