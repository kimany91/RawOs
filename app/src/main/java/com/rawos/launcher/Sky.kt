package com.rawos.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class Sky(val label: Int) {
    CLEAR(R.string.sky_clear), FAIR(R.string.sky_fair), CLOUDY(R.string.sky_cloudy), OVERCAST(R.string.sky_overcast), FOG(R.string.sky_fog),
    DRIZZLE(R.string.sky_drizzle), RAIN(R.string.sky_rain), HEAVY(R.string.sky_heavy), SLEET(R.string.sky_sleet), SNOW(R.string.sky_snow), STORM(R.string.sky_storm);

    val wet get() = this >= DRIZZLE
}

class Place(val name: String, val lat: Double, val lon: Double, val here: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("n", name).put("a", lat).put("o", lon).put("h", here)
    fun same(o: Place) = abs(lat - o.lat) < 0.02 && abs(lon - o.lon) < 0.02

    companion object { fun parse(s: String?): Place? = runCatching { JSONObject(s!!).run { Place(getString("n"), getDouble("a"), getDouble("o"), getBoolean("h")) } }.getOrNull() }
}

/** One hour, as all the models together see it. */
class Hour(
    val time: Long, val t: Float, val feels: Float, val rh: Float, val dew: Float,
    /** Millimetres of water, and the chance of any, from 0 to 100. */
    val mm: Float, val chance: Int,
    /** Share of it that is snow. */
    val snow: Float,
    val cloud: Float, val wind: Float, val gust: Float, val dir: Float, val hpa: Float, val km: Float, val uv: Float, val sun: Float,
    /** Temperature is this or that much away, four times out of five. */
    val margin: Float, val models: Int, val sky: Sky, val day: Boolean,
)

class Day(val date: LocalDate, val low: Float, val high: Float, val mm: Float, val chance: Int, val sky: Sky, val wind: Float, val uv: Float, val margin: Float, val models: Int)

/** What an airport measured. */
class Measure(val station: String, val km: Int, val time: Long, val t: Float, val wet: Boolean, val fog: Boolean, val km2see: Float)

/** How each model did lately, against what was measured. */
class Score(val station: String, val errors: Map<String, Float>, val mine: Float, val count: Int, val at: Long)

/** Turns what several models say into one forecast. */
object Blend {
    val MODELS = linkedMapOf("meteofrance_seamless" to "Météo-France", "icon_seamless" to "DWD ICON", "ecmwf_ifs025" to "ECMWF", "gfs_seamless" to "NOAA GFS", "ukmo_seamless" to "Met Office")
    const val HOURLY = "temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,precipitation,snowfall,weather_code,cloud_cover,visibility,wind_speed_10m,wind_gusts_10m,wind_direction_10m,pressure_msl,uv_index,shortwave_radiation,precipitation_probability"

    /**
     * A model counts for more when it was closer to the measures of the last days. Tried on eight cities
     * against real measures: the mean of the models beats each of them, and these weights beat the mean.
     */
    fun weights(s: Score?): Map<String, Float> = MODELS.keys.associateWith { m -> s?.errors?.get(m)?.let { 1 / (it + 0.3f) } ?: (s?.errors?.values?.average()?.toFloat()?.let { 1 / (it + 0.3f) } ?: 1f) }

    /** What is left, after some hours, of the gap between measure and forecast. */
    fun left(hours: Float) = exp(-abs(hours) / 6)

    private class Series(h: JSONObject, name: String) {
        val by = MODELS.keys.map { h.optJSONArray("${name}_$it") }
        fun at(i: Int, m: Int): Float { val a = by[m] ?: return Float.NaN; return if (i >= a.length() || a.isNull(i)) Float.NaN else a.optDouble(i).toFloat() }
        fun all(i: Int) = by.indices.map { at(i, it) }.filter { !it.isNaN() }
        fun mean(i: Int, none: Float = 0f) = all(i).let { if (it.isEmpty()) none else it.average().toFloat() }
        fun mean(i: Int, w: FloatArray): Float { var s = 0f; var k = 0f; for (m in by.indices) at(i, m).let { if (!it.isNaN()) { s += it * w[m]; k += w[m] } }; return if (k == 0f) Float.NaN else s / k }
    }

    /** What the hour looks like, always in line with the rain it announces. */
    fun sky(mm: Float, chance: Int, snow: Float, cloud: Float, km: Float, storms: Float, fogs: Float, t: Float): Sky = when {
        storms >= 0.4f && chance >= 40 -> Sky.STORM
        chance >= 50 && mm >= 0.1f -> when {
            snow > 0.65f -> Sky.SNOW
            snow > 0.2f && t < 4 -> Sky.SLEET
            mm < 0.4f -> Sky.DRIZZLE
            mm < 3f -> Sky.RAIN
            else -> Sky.HEAVY
        }
        km < 1f || fogs >= 0.5f -> Sky.FOG
        cloud < 15 -> Sky.CLEAR
        cloud < 45 -> Sky.FAIR
        cloud < 80 -> Sky.CLOUDY
        else -> Sky.OVERCAST
    }

    fun hours(j: JSONObject, score: Score?, measure: Measure?, now: Long, lat: Double, lon: Double): List<Hour> {
        val h = j.getJSONObject("hourly")
        val time = h.getJSONArray("time")
        fun s(n: String) = Series(h, n)
        val t = s("temperature_2m"); val feels = s("apparent_temperature"); val rh = s("relative_humidity_2m"); val dew = s("dew_point_2m")
        val rain = s("precipitation"); val snow = s("snowfall"); val code = s("weather_code"); val cloud = s("cloud_cover"); val see = s("visibility")
        val wind = s("wind_speed_10m"); val gust = s("wind_gusts_10m"); val dir = s("wind_direction_10m"); val hpa = s("pressure_msl")
        val uv = s("uv_index"); val sun = s("shortwave_radiation"); val chance = s("precipitation_probability")
        val w = weights(score).values.toFloatArray()
        val n = time.length()
        // The gap with the measure, brought to the time and the height of here
        val gap = measure?.let { m ->
            val i = (0 until n).minByOrNull { abs(time.getLong(it) * 1000 - m.time) } ?: return@let 0f
            val d = m.t - t.mean(i, w)
            if (d.isNaN() || abs(m.time - time.getLong(i) * 1000) > 3_600_000) 0f else d.coerceIn(-5f, 5f) * exp(-m.km / 60f)
        } ?: 0f
        val out = ArrayList<Hour>()
        for (i in 0 until n) {
            val at = time.getLong(i) * 1000
            val all = t.all(i)
            if (all.isEmpty()) break
            // The last measure still counts for a while
            val fix = if (measure == null) 0f else gap * left((at - measure.time) / 3_600_000f)
            val temp = t.mean(i, w) + fix
            val spread = all.average().let { a -> sqrt(all.sumOf { (it - a) * (it - a) } / all.size).toFloat() }
            val ahead = max(0f, (at - now) / 86_400_000f)
            val usual = (score?.mine ?: 0.8f) * (0.65f + 0.45f * min(1f, ahead) + 0.32f * max(0f, ahead - 1))
            val mms = rain.all(i)
            val mm = mms.average().toFloat().let { if (it.isNaN()) 0f else it }
            // Half what the models say of their own doubt, half how many of them see rain
            val agree = if (mms.isEmpty()) 0f else 100f * mms.count { it >= 0.1f } / mms.size
            val p = chance.all(i).let { if (it.isEmpty()) agree else (it.average().toFloat() + agree) / 2 }.let { Math.round(it).coerceIn(0, 100) }
            val white = if (mm < 0.05f) 0f else (snow.mean(i) / 0.7f / mm).coerceIn(0f, 1f)
            val codes = code.all(i)
            fun share(of: (Int) -> Boolean) = if (codes.isEmpty()) 0f else codes.count { of(it.toInt()) } / codes.size.toFloat()
            var x = 0f; var y = 0f
            for (m in MODELS.keys.indices) { val a = dir.at(i, m); if (!a.isNaN()) { val r = Math.toRadians(a.toDouble()); x += sin(r).toFloat(); y += cos(r).toFloat() } }
            val km = see.mean(i, 20_000f) / 1000
            val cl = cloud.mean(i)
            out += Hour(
                at, temp, feels.mean(i, w) + fix, rh.mean(i), dew.mean(i), mm, p, white, cl, wind.mean(i), max(gust.mean(i), wind.mean(i)),
                ((Math.toDegrees(atan2(x, y).toDouble()) + 360) % 360).toFloat(), hpa.mean(i, 1013f), km, uv.mean(i), sun.mean(i),
                1.45f * hypot(usual, spread * 0.55f), all.size, sky(mm, p, white, cl, km, share { it >= 95 }, share { it == 45 || it == 48 }, temp),
                Stars.sunHeight(at, lat, lon) > -0.8,
            )
        }
        return out
    }

    /** The day in a word: rain that lasts wins, then what the daylight looked like. */
    fun days(hours: List<Hour>, zone: ZoneId): List<Day> = hours.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() }.filter { it.value.size > 17 }.map { (date, h) ->
        val awake = h.filter { it.day }.ifEmpty { h }
        val wet = h.filter { it.sky.wet }
        // Dry all day is less likely than dry at any one hour, but the hours are not strangers to each other
        val top = h.map { it.chance }.sortedDescending()
        val chance = min(99f, top[0] + (100 - top[0]) * top[min(3, top.size - 1)] / 250f)
        val sky = when {
            wet.any { it.sky == Sky.STORM } -> Sky.STORM
            wet.size >= 3 -> wet.groupBy { it.sky }.maxByOrNull { (_, v) -> v.sumOf { it.mm.toDouble() } }!!.key
            // The picture never says dry when the number says rain
            chance >= 50 -> wet.maxByOrNull { it.mm }?.sky ?: if (h.maxBy { it.chance }.snow > 0.5f) Sky.SNOW else Sky.DRIZZLE
            awake.count { it.sky == Sky.FOG } > awake.size / 2 -> Sky.FOG
            else -> awake.map { it.cloud }.average().let { if (it < 20) Sky.CLEAR else if (it < 45) Sky.FAIR else if (it < 80) Sky.CLOUDY else Sky.OVERCAST }
        }
        Day(date, h.minOf { it.t }, h.maxOf { it.t }, h.sumOf { it.mm.toDouble() }.toFloat(), Math.round(chance), sky, h.maxOf { it.gust }, h.maxOf { it.uv }, h.map { it.margin }.average().toFloat(), h.minOf { it.models })
    }

    /** Compares what was forecast the day before with what was then measured, by hour. */
    fun score(station: String, j: JSONObject, measured: Map<Long, Float>, now: Long): Score? {
        val h = j.getJSONObject("hourly")
        val time = h.getJSONArray("time")
        val index = (0 until time.length()).associateBy { time.getLong(it) }
        val past = Series(h, "temperature_2m_previous_day1")
        val errors = LinkedHashMap<String, Float>()
        for ((m, name) in MODELS.keys.withIndex()) {
            val e = measured.mapNotNull { (at, t) -> index[at]?.let { past.at(it, m) }?.takeIf { !it.isNaN() }?.let { it - t } }
            if (e.size >= 12) errors[name] = e.sumOf { (it * it).toDouble() }.toFloat() / e.size
        }
        if (errors.isEmpty()) return null
        val w = MODELS.keys.map { errors[it]?.let { e -> 1 / (e + 0.3f) } ?: 0f }.toFloatArray()
        val mine = measured.mapNotNull { (at, t) -> index[at]?.let { past.mean(it, w) }?.takeIf { !it.isNaN() }?.let { abs(it - t) } }
        return Score(station, errors, mine.average().toFloat().coerceIn(0.3f, 4f), mine.size, now)
    }

    fun measures(a: JSONArray, lat: Double, lon: Double, height: Float, now: Long): Measure? = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { !it.isNull("temp") && now - it.optLong("obsTime") * 1000 < 5_400_000 }
        .groupBy { it.getString("icaoId") }.values.map { l -> l.maxByOrNull { it.getLong("obsTime") }!! }
        .map { o -> o to distance(lat, lon, o.getDouble("lat"), o.getDouble("lon")) }.minByOrNull { it.second }?.takeIf { it.second < 70 }?.let { (o, km) ->
            val said = o.optString("wxString").takeIf { !o.isNull("wxString") }.orEmpty()
            // "10+" miles is as far as they look
            val see = o.optString("visib").trimEnd('+').toFloatOrNull()?.let { if (it >= 6) 20f else it * 1.609f } ?: 20f
            val t = o.getDouble("temp").toFloat() + 0.0065f * (o.optDouble("elev", height.toDouble()).toFloat() - height)
            Measure(o.getString("icaoId") + "|" + o.optString("name").substringBefore(',').removeSuffix(" Arpt").removeSuffix(" Intl"), km.toInt(), o.getLong("obsTime") * 1000, t, Regex("RA|DZ|SN|SG|GS|GR|PL|UP|TS").containsMatchIn(said) && !said.startsWith("VC"), "FG" in said, see)
        }

    fun distance(a: Double, b: Double, c: Double, d: Double): Double {
        val x = Math.toRadians(d - b) * cos(Math.toRadians((a + c) / 2)); val y = Math.toRadians(c - a)
        return 6371 * sqrt(x * x + y * y)
    }
}
