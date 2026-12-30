package com.rawos.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/** Where the bytes come from. Replaced in tests. */
fun interface Source {
    /** The body, or null when it did not answer as it should. */
    fun get(url: String): ByteArray?

    companion object {
        val real = Source { url ->
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8000; c.readTimeout = 15000
                // Says what it is, not who uses it
                c.setRequestProperty("User-Agent", "RawOs")
                if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else { android.util.Log.w("RawOs", "${c.url.host} ${c.responseCode}"); null }
            } catch (e: java.io.IOException) { android.util.Log.w("RawOs", "weather", e); null } finally { c.disconnect() }
        }
    }
}

/** Air quality on the European scale, and the pollen, from 0, none, to 3, high. */
class Air(val index: Int, val pm25: Float, val no2: Float, val o3: Float, val pollen: List<Pair<Int, Int>>)

/** Everything known about the weather of a place. */
class Report(
    val place: Place, val zone: ZoneId, val read: Long, val hours: List<Hour>, val days: List<Day>,
    val measure: Measure?, val score: Score?, val air: Air?,
    /** Rain on the radar, oldest first, how far it goes from one map to the next, and whether a radar sees that place at all. */
    val radar: List<RadarMap>, val move: Pair<Int, Int>, val covered: Boolean,
) {
    /** The hour that holds [ms]. */
    fun hour(ms: Long): Hour? = hours.lastOrNull { it.time <= ms } ?: hours.firstOrNull()
    fun from(ms: Long): List<Hour> = hours.filter { it.time > ms - 3_600_000 }
    fun day(ms: Long): Day? = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().let { d -> days.firstOrNull { it.date == d } }

    /** Millimetres an hour at that moment: what the radar sees coming at first, then the models. */
    fun rain(ms: Long): Float {
        val h = hour(ms)
        val model = if (h == null || h.chance < 40) 0f else h.mm
        val last = radar.lastOrNull() ?: return model
        val ahead = ms - last.time
        if (!covered || ahead > 100 * 60_000L || ahead < 0) return model
        val seen = coming[(ahead / 600_000).toInt().coerceIn(0, coming.size - 1)]
        // Tried on real maps: good for an hour, then no better than the models
        val trust = (1.25f - ahead / 4_800_000f).coerceIn(0f, 1f)
        return seen * trust + model * (1 - trust)
    }

    private val coming by lazy { radar.lastOrNull()?.let { l -> Drift.next(l, move, max(1L, l.time - radar.first().time), 10) } ?: FloatArray(1) }

    /** The present, as the thermometer and the radar have it rather than the models. */
    fun now(ms: Long): Hour? {
        val h = hour(ms) ?: return null
        val next = hours.firstOrNull { it.time > ms }
        val k = if (next == null) 0f else ((ms - h.time) / 3_600_000f).coerceIn(0f, 1f)
        fun mix(a: Float, b: Float?) = if (b == null) a else a + (b - a) * k
        val fresh = radar.isNotEmpty() && covered && ms - radar.last().time < 1_500_000
        val near = measure != null && measure.km < 12 && ms - measure.time < 2_700_000
        val mm = if (fresh || ms - h.time < 0) rain(ms) else mix(h.mm, next?.mm)
        val wet = if (fresh) mm >= 0.15f else if (near) measure!!.wet else h.sky.wet
        val t = mix(h.t, next?.t)
        val sky = when {
            wet && h.sky == Sky.STORM -> Sky.STORM
            wet -> Blend.sky(max(0.1f, mm), 100, h.snow, h.cloud, h.km, 0f, 0f, t)
            near && measure!!.fog -> Sky.FOG
            else -> Blend.sky(0f, 0, 0f, mix(h.cloud, next?.cloud), h.km, 0f, 0f, t)
        }
        return Hour(ms, t, mix(h.feels, next?.feels), mix(h.rh, next?.rh), mix(h.dew, next?.dew), if (wet) max(0.1f, mm) else 0f, if (fresh || near) (if (wet) 100 else h.chance.coerceAtMost(45)) else h.chance, h.snow, mix(h.cloud, next?.cloud),
            mix(h.wind, next?.wind), mix(h.gust, next?.gust), h.dir, mix(h.hpa, next?.hpa), h.km, mix(h.uv, next?.uv), mix(h.sun, next?.sun), h.margin, h.models, sky, Stars.sunHeight(ms, place.lat, place.lon) > -0.8)
    }

    /** When it starts or stops raining: (true if it rains now, when that changes, or null if not within two days). */
    fun turn(ms: Long): Pair<Boolean, Long?> {
        val on = now(ms)?.sky?.wet ?: false
        fun wet(t: Long) = rain(t) >= (if (on) 0.12f else 0.18f)
        var t = ms + 600_000
        while (t < ms + 6 * 3_600_000L) { if (wet(t) != on && wet(t + 600_000) != on) return on to t; t += 600_000 }
        for (h in hours) if (h.time >= t && h.sky.wet != on) return on to h.time
        return on to null
    }
}

/** Reads the weather, puts it together and keeps it for when there is no network. */
class Weather private constructor(private val c: Context) {
    private val sp = c.getSharedPreferences("weather", Context.MODE_PRIVATE)
    private val file = File(c.noBackupFilesDir, "weather.json")
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    private val lead = Executors.newSingleThreadExecutor()
    private var tried = 0L

    @Volatile var report: Report? = null; private set
    @Volatile var busy = false; private set
    /** The last attempt did not work. */
    @Volatile var failed = false; private set

    /** A chosen town, or null to follow the phone. */
    var chosen: Place?
        get() = Place.parse(sp.getString("chosen", null))
        set(v) { sp.edit().putString("chosen", v?.json()?.toString()).apply(); tried = 0; refresh(true) }
    val places get() = runCatching { JSONArray(sp.getString("places", "[]")).let { a -> (0 until a.length()).mapNotNull { Place.parse(a.getString(it)) } } }.getOrDefault(emptyList())
    fun remember(p: Place) = sp.edit().putString("places", JSONArray((listOf(p) + places.filter { !it.same(p) }).take(6).map { it.json().toString() }).toString()).apply()

    /** How much more than others this person feels the cold, in clo. */
    var shy: Float
        get() = sp.getFloat("shy", 0f)
        set(v) { sp.edit().putFloat("shy", v.coerceIn(-0.6f, 0.6f)).apply(); tell() }

    fun allowed() = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val ready get() = chosen != null || allowed()

    fun listen(f: () -> Unit) { listeners += f }
    fun forget(f: () -> Unit) { listeners -= f }
    private fun tell() { main.post { listeners.toList().forEach { it() } } }

    /** Reads again if it is worth it: every quarter of an hour, or less after a failure. */
    fun refresh(force: Boolean = false) {
        val now = clock()
        if (busy || !ready) return
        if (!force && (now - tried < 60_000 || report != null && now - report!!.read < 900_000)) return
        tried = now; busy = true
        lead.execute {
            try {
                if (report == null && file.exists()) runCatching { build(JSONObject(file.readText()), emptyList(), true) }.getOrNull()?.let { report = it; tell() }
                val place = chosen ?: locate()
                failed = place == null || !read(place)
            } catch (e: Exception) { android.util.Log.w("RawOs", "weather", e); failed = true } finally { busy = false; tell() }
        }
    }

    // ---- Where ----------------------------------------------------------------------------

    /** Within a kilometre or so: no more is needed, and no more is sent. */
    private fun rough(v: Double) = Math.round(v * 100) / 100.0

    @SuppressLint("MissingPermission")
    private fun locate(): Place? {
        val last = Place.parse(sp.getString("last", null))
        if (!allowed()) return last
        val m = c.getSystemService(LocationManager::class.java)
        val on = m.getProviders(true).filter { it != LocationManager.GPS_PROVIDER || Build.VERSION.SDK_INT < 31 }
        var best = on.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (best == null || clock() - best.time > 1_800_000) {
            val wait = java.util.concurrent.CountDownLatch(1)
            val from = on.firstOrNull { it == "fused" } ?: on.firstOrNull { it == LocationManager.NETWORK_PROVIDER }
            val l = object : LocationListener {
                override fun onLocationChanged(l: Location) { best = l; wait.countDown() }
                @Deprecated("Called before Android 10") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            if (from != null) runCatching {
                @Suppress("DEPRECATION") m.requestSingleUpdate(from, l, Looper.getMainLooper())
                wait.await(8, TimeUnit.SECONDS)
                m.removeUpdates(l)
            }
        }
        val b = best ?: return last
        val p = Place("", rough(b.latitude), rough(b.longitude), true)
        if (last != null && last.name.isNotEmpty() && last.same(p)) return last
        val name = runCatching { @Suppress("DEPRECATION") Geocoder(c, Locale.getDefault()).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea } }.getOrNull()
        return Place(name.orEmpty(), p.lat, p.lon, true).also { sp.edit().putString("last", it.json().toString()).apply() }
    }

    /** Towns with that name. Blocking. */
    fun find(name: String): List<Pair<Place, String>> {
        val j = text("https://geocoding-api.open-meteo.com/v1/search?count=8&language=${Locale.getDefault().language}&name=" + Uri.encode(name.trim()))?.let(::JSONObject)?.optJSONArray("results") ?: return emptyList()
        return (0 until j.length()).map { j.getJSONObject(it) }.map { Place(it.getString("name"), rough(it.getDouble("latitude")), rough(it.getDouble("longitude"))) to listOf(it.optString("admin2"), it.optString("admin1"), it.optString("country")).filter { s -> s.isNotEmpty() }.distinct().takeLast(2).joinToString(", ") }
    }

    // ---- What -----------------------------------------------------------------------------

    private fun text(url: String) = source.get(url)?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }

    private fun read(place: Place): Boolean {
        val now = clock()
        val at = "latitude=${place.lat}&longitude=${place.lon}"
        val models = Blend.MODELS.keys.joinToString(",")
        val old = report?.takeIf { it.place.same(place) }
        val hands = Executors.newFixedThreadPool(4)
        try {
            val forecast = hands.submit(Callable { text("https://api.open-meteo.com/v1/forecast?$at&hourly=${Blend.HOURLY}&models=$models&forecast_days=11&timeformat=unixtime&timezone=auto&wind_speed_unit=ms") })
            val box = "%.2f,%.2f,%.2f,%.2f".format(Locale.ROOT, place.lat - 0.6, place.lon - 0.9, place.lat + 0.6, place.lon + 0.9)
            val metar = hands.submit(Callable { text("https://aviationweather.gov/api/data/metar?bbox=$box&format=json&hours=2") })
            val air = hands.submit(Callable { text("https://air-quality-api.open-meteo.com/v1/air-quality?$at&current=european_aqi,pm2_5,nitrogen_dioxide,ozone&hourly=alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,olive_pollen,ragweed_pollen&forecast_days=1&timeformat=unixtime&timezone=auto") })
            val radar = hands.submit(Callable { runCatching { maps(place, old) }.getOrDefault(emptyList()) })

            val j = JSONObject(forecast.get() ?: return false)
            if (!j.has("hourly")) return false
            val all = JSONObject().put("place", place.json()).put("read", now).put("forecast", j)
            metar.get()?.let { all.put("metar", JSONArray(it)) }
            air.get()?.let { all.put("air", JSONObject(it)) }
            val near = all.optJSONArray("metar")?.let { Blend.measures(it, place.lat, place.lon, j.optDouble("elevation", 0.0).toFloat(), now) }
            val station = near?.station?.substringBefore('|')
            val kept = parse(sp.getString("score", null))
            val score = if (station == null) kept?.takeIf { old != null } else if (kept?.station == station && now - kept.at < 20 * 3_600_000L) kept else runCatching { judge(station, all.getJSONArray("metar"), now) }.getOrNull() ?: kept?.takeIf { it.station == station }
            score?.let { all.put("score", json(it)); sp.edit().putString("score", json(it).toString()).apply() }
            val maps = radar.get()
            all.put("covered", if (old != null && old.radar.isNotEmpty()) old.covered else maps.isNotEmpty() && seen(place))
            report = build(all, maps, false)
            tell()
            file.writeText(all.toString())
            return true
        } finally { hands.shutdown() }
    }

    /** What each model said the day before, against what [station] measured for three days. */
    private fun judge(station: String, near: JSONArray, now: Long): Score? {
        val o = (0 until near.length()).map { near.getJSONObject(it) }.first { it.getString("icaoId") == station }
        val past = JSONArray(text("https://aviationweather.gov/api/data/metar?ids=$station&format=json&hours=72") ?: return null)
        val measured = HashMap<Long, Pair<Long, Float>>()
        for (i in 0 until past.length()) {
            val m = past.getJSONObject(i)
            if (m.isNull("temp")) continue
            val t = m.getLong("obsTime"); val hour = Math.round(t / 3600.0) * 3600
            if (abs(t - hour) < abs((measured[hour]?.first ?: Long.MAX_VALUE / 4) - hour)) measured[hour] = t to m.getDouble("temp").toFloat()
        }
        val said = JSONObject(text("https://previous-runs-api.open-meteo.com/v1/forecast?latitude=${o.getDouble("lat")}&longitude=${o.getDouble("lon")}&elevation=${o.optInt("elev")}&hourly=temperature_2m_previous_day1&models=${Blend.MODELS.keys.joinToString(",")}&past_days=3&forecast_days=1&timeformat=unixtime") ?: return null)
        return Blend.score(station, said, measured.mapValues { it.value.second }, now)
    }

    private fun json(s: Score) = JSONObject().put("s", s.station).put("m", s.mine.toDouble()).put("n", s.count).put("at", s.at).put("e", JSONObject(s.errors.mapValues { it.value.toDouble() }))
    private fun parse(s: String?): Score? = runCatching { JSONObject(s!!).run { val e = getJSONObject("e"); Score(getString("s"), e.keys().asSequence().associateWith { e.getDouble(it).toFloat() }, getDouble("m").toFloat(), getInt("n"), getLong("at")) } }.getOrNull()

    /** The last hour of radar, a map every ten minutes. Those already here are not asked for again. */
    private fun maps(place: Place, old: Report?): List<RadarMap> {
        val j = JSONObject(text("https://api.rainviewer.com/public/weather-maps.json") ?: return emptyList())
        val host = j.getString("host").takeIf { it.startsWith("https://") } ?: return emptyList()
        val past = j.getJSONObject("radar").getJSONArray("past")
        val had = old?.radar?.associateBy { it.time }.orEmpty()
        return (max(0, past.length() - 7) until past.length()).mapNotNull { i ->
            val o = past.getJSONObject(i); val t = o.getLong("time") * 1000
            had[t] ?: picture("$host${o.getString("path")}/$SIDE/$ZOOM/${place.lat}/${place.lon}/2/0_0.png")?.let { b ->
                val p = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                RadarMap.read(t, b.width, p, KM * Math.cos(Math.toRadians(place.lat)))
            }
        }
    }

    private fun picture(url: String): Bitmap? = source.get(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.takeIf { it.width == it.height }
    private fun seen(p: Place) = picture("https://tilecache.rainviewer.com/v2/coverage/0/256/$ZOOM/${p.lat}/${p.lon}/0/0_0.png")?.let { it.getPixel(it.width / 2, it.height / 2) ushr 24 < 60 } ?: false

    private fun build(all: JSONObject, maps: List<RadarMap>, stale: Boolean): Report {
        val place = Place.parse(all.getJSONObject("place").toString())!!
        val read = all.getLong("read")
        val j = all.getJSONObject("forecast")
        val zone = runCatching { ZoneId.of(j.getString("timezone")) }.getOrDefault(ZoneId.systemDefault())
        val score = parse(all.optJSONObject("score")?.toString())
        val near = all.optJSONArray("metar")?.let { Blend.measures(it, place.lat, place.lon, j.optDouble("elevation", 0.0).toFloat(), read) }
        val hours = Blend.hours(j, score, near, read, place.lat, place.lon)
        val move = if (maps.size > 2) Drift.between(maps[max(0, maps.size - 4)], maps.last()).let { (x, y) -> val k = (maps.size - 1f) / (maps.size - 1 - max(0, maps.size - 4)); Math.round(x * k) to Math.round(y * k) } else 0 to 0
        return Report(place, zone, if (stale) read else clock(), hours, Blend.days(hours, zone), near, score, all.optJSONObject("air")?.let { air(it, read) }, maps, move, all.optBoolean("covered"))
    }

    private fun air(j: JSONObject, now: Long): Air? {
        val c = j.optJSONObject("current") ?: return null
        if (c.isNull("european_aqi")) return null
        val h = j.optJSONObject("hourly")
        val i = h?.optJSONArray("time")?.let { t -> (0 until t.length()).lastOrNull { t.getLong(it) * 1000 <= now } } ?: 0
        // Grains for each cubic metre above which it is low, medium, high
        val pollen = listOf(
            Triple("alder", R.string.po_alder, listOf(1, 10, 70)), Triple("birch", R.string.po_birch, listOf(1, 10, 70)), Triple("grass", R.string.po_grass, listOf(1, 5, 30)),
            Triple("mugwort", R.string.po_mugwort, listOf(1, 10, 50)), Triple("olive", R.string.po_olive, listOf(1, 30, 200)), Triple("ragweed", R.string.po_ragweed, listOf(1, 5, 20)),
        ).mapNotNull { (n, label, at) -> h?.optJSONArray(n + "_pollen")?.takeIf { !it.isNull(i) }?.optDouble(i)?.let { v -> label to at.count { v >= it } } }
        fun f(n: String) = c.optDouble(n, 0.0).toFloat()
        return Air(c.getInt("european_aqi"), f("pm2_5"), f("nitrogen_dioxide"), f("ozone"), pollen)
    }

    companion object {
        internal var source = Source.real
        /** What time it is. Replaced in tests. */
        internal var clock: () -> Long = System::currentTimeMillis
        const val SIDE = 512
        private const val ZOOM = 6
        /** Width of a pixel at that zoom on the equator. */
        private const val KM = 40075.0 / 64 / SIDE

        @SuppressLint("StaticFieldLeak") // The application, not a screen
        private var one: Weather? = null
        fun of(c: Context) = one ?: Weather(c.applicationContext).also { one = it }
        internal fun reset() { one = null }
        /** Today there, which may not be today here. */
        fun today(r: Report): LocalDate = LocalDate.now(r.zone)
    }
}
