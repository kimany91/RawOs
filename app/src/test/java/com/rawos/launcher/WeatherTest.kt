package com.rawos.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

/** Real answers of the weather services for the centre of Paris, one rainy evening. */
object Paris {
    const val NOW = 1_798_654_500_000L
    val zone: ZoneId = ZoneId.of("Europe/Paris")
    fun bytes(n: String): ByteArray = Paris::class.java.getResourceAsStream("/weather/$n")!!.readBytes()
    fun text(n: String) = String(bytes(n))

    /** Stands for all the services at once. */
    val source = Source { u ->
        when {
            "api.open-meteo.com/v1/forecast" in u && "previous" !in u -> bytes("forecast.json")
            "previous-runs" in u -> bytes("previous.json")
            "metar?bbox" in u -> bytes("metar.json")
            "metar?ids" in u -> bytes("past.json")
            "air-quality" in u -> bytes("air.json")
            "weather-maps.json" in u -> """{"host":"https://tilecache.rainviewer.com","radar":{"past":[${listOf(3 to 90, 6 to 60, 9 to 30, 12 to 0).joinToString(",") { (n, ago) -> """{"time":${NOW / 1000 - 300 - ago * 60},"path":"/r$n"}""" }}]}}""".toByteArray()
            "coverage" in u -> java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            "/r" in u -> bytes("radar" + Regex("/r(\\d+)/").find(u)!!.groupValues[1] + ".png")
            else -> null
        }
    }
    fun map(n: Int): RadarMap {
        val b = android.graphics.BitmapFactory.decodeByteArray(bytes("radar$n.png"), 0, bytes("radar$n.png").size)
        val p = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return RadarMap.read(NOW + (n - 12) * 600_000L, b.width, p, 0.8)
    }
}

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-w392dp-h850dp-420dpi")
@RunWith(RobolectricTestRunner::class)
class WeatherTest {
    private fun ms(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 30, h, m, 0, 0, Paris.zone).toInstant().toEpochMilli()

    /** Compared with what a weather app shows for a place near Paris that day. */
    @Test fun `the sun and the moon are where they should be`() {
        val day = ms(0, 0)
        val (up, down) = Stars.sunTimes(day, day + 86_400_000, 48.7, 2.46)
        assertTrue(abs(up!! - ms(8, 43)) < 180_000); assertTrue(abs(down!! - ms(17, 2)) < 180_000)
        val (mu, md) = Stars.moonTimes(day, day + 86_400_000, 48.7, 2.46)
        assertTrue(abs(mu!! - ms(0, 16)) < 600_000); assertTrue(abs(md!! - ms(12, 2)) < 600_000)
        // Last quarter
        assertEquals(0.75, Stars.phase(ms(12, 0)), 0.04)
        // No sunset in the far north in June
        val june = ZonedDateTime.of(2026, 6, 21, 0, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertNull(Stars.sunTimes(june, june + 86_400_000, 70.0, 25.0).second)
    }

    private fun score() = Blend.score("LFPG", JSONObject(Paris.text("previous.json")), JSONArray(Paris.text("past.json")).let { a -> (0 until a.length()).associate { a.getJSONObject(it).getLong("obsTime") to a.getJSONObject(it).getDouble("temp").toFloat() } }, Paris.NOW)!!

    @Test fun `models are weighed by how wrong they were`() {
        val s = score()
        assertEquals(5, s.errors.size)
        val w = Blend.weights(s)
        assertEquals(s.errors.minByOrNull { it.value }!!.key, w.maxByOrNull { it.value }!!.key)
        // Together they do at least as well as the average one
        assertTrue("${s.mine}", s.mine <= s.errors.values.map { kotlin.math.sqrt(it) }.average())
        // Without anything to judge by they all count the same
        assertEquals(1, Blend.weights(null).values.distinct().size)
    }

    @Test fun `the forecast starts from the measure and forgets it slowly`() {
        val j = JSONObject(Paris.text("forecast.json"))
        val plain = Blend.hours(j, null, null, Paris.NOW, 48.85, 2.35)
        val warm = Blend.hours(j, null, Measure("X|X", 0, Paris.NOW, plain.first { it.time > Paris.NOW - 1_800_000 }.t + 3, false, false, 20f), Paris.NOW, 48.85, 2.35)
        fun gap(h: Int) = plain.indices.first { plain[it].time >= Paris.NOW + h * 3_600_000L }.let { warm[it].t - plain[it].t }
        assertTrue("${gap(0)}", gap(0) > 2.2f); assertTrue(gap(6) < 1.4f); assertTrue(gap(24) < 0.1f)
        assertTrue(plain.size > 230)
        // Less and less sure
        assertTrue(plain[200].margin > plain[30].margin)
        assertTrue(plain.all { it.chance in 0..100 && it.models in 1..5 && it.dir in 0f..360f })
    }

    @Test fun `picture and rain always agree`() {
        for (h in Blend.hours(JSONObject(Paris.text("forecast.json")), null, null, Paris.NOW, 48.85, 2.35)) if (h.sky.wet && h.sky != Sky.STORM) assertTrue(h.chance >= 50 && h.mm >= 0.1f)
        assertEquals(Sky.SNOW, Blend.sky(1f, 90, 1f, 100f, 5f, 0f, 0f, 0f)); assertEquals(Sky.CLEAR, Blend.sky(0f, 0, 0f, 5f, 20f, 0f, 0f, 20f))
        assertEquals(Sky.OVERCAST, Blend.sky(0.3f, 30, 0f, 100f, 20f, 0f, 0f, 10f)); assertEquals(Sky.HEAVY, Blend.sky(5f, 95, 0f, 100f, 5f, 0f, 0f, 10f))
    }

    @Test fun `the closest airport is the one that counts`() {
        val m = Blend.measures(JSONArray(Paris.text("metar.json")), 48.97, 2.43, 50f, Paris.NOW)!!
        assertTrue(m.station.startsWith("LFPB|")); assertTrue(m.wet); assertEquals(9f, m.t, 0.1f)
        assertNull(Blend.measures(JSONArray(Paris.text("metar.json")), 48.97, 2.43, 50f, Paris.NOW + 6 * 3_600_000))
        assertNull(Blend.measures(JSONArray(Paris.text("metar.json")), 43.3, 5.4, 50f, Paris.NOW))
    }

    /** Four real maps, half an hour apart, over a windy coast. */
    @Test fun `rain is followed on the radar`() {
        val a = Paris.map(3); val b = Paris.map(6); val c = Paris.map(9)
        val (dx, dy) = Drift.between(a, b)
        assertTrue("$dx $dy", dx > 15)
        fun right(x: Int, y: Int): Float {
            var ok = 0; var any = 0
            for (j in 156 until 356 step 3) for (i in 156 until 356 step 3) { val said = b[i - x, j - y] >= RadarMap.WET; val real = c[i, j] >= RadarMap.WET; if (said || real) any++; if (said && real) ok++ }
            return ok.toFloat() / any
        }
        // Moved along, the map of now is a better guess of the next one than left where it is
        assertTrue("${right(dx, dy)} ${right(0, 0)}", right(dx, dy) > right(0, 0) + 0.15f)
        assertEquals(0f, RadarMap.rate(10), 0f); assertEquals(1f, RadarMap.rate(23), 0.1f); assertTrue(RadarMap.rate(45) > 20)
    }

    private fun hour(t: Float, wind: Float = 2f, mm: Float = 0f, chance: Int = 0, sky: Sky = Sky.CLOUDY, uv: Float = 0f, gust: Float = wind * 1.6f, sun: Float = 0f) =
        Hour(0, t, t - wind * 0.7f, 75f, t - 3, mm, chance, if (sky == Sky.SNOW) 1f else 0f, 30f, wind, gust, 0f, 1013f, 20f, uv, sun, 1f, 5, sky, true)

    @Test fun `clothes follow the weather`() {
        fun look(vararg h: Hour) = Dress.look(h.toList())
        look(hour(31f, uv = 8f, sun = 700f)).let { assertTrue(Wear.SHORTS in it); assertNull(it.outer); assertNull(it.mid); assertTrue(Wear.SHADES in it && Wear.CAP in it) }
        look(hour(20f)).let { assertNull(it.outer); assertTrue(Wear.TROUSERS in it) }
        assertNotNull(look(hour(14f)).let { it.mid ?: it.outer })
        look(hour(8f, 3.6f, 1.4f, 95, Sky.RAIN)).let { assertTrue("$it ${it.items}", it.mid != null && it.outer != null); assertTrue(Wear.UMBRELLA in it && Wear.BOOTS in it) }
        look(hour(-6f, 4f, 0.8f, 90, Sky.SNOW)).let { assertEquals("${it.items}", Wear.PUFFER, it.outer); assertEquals(Wear.KNIT, it.mid); assertTrue(Wear.HAT in it && Wear.GLOVES in it && Wear.SCARF in it && Wear.UMBRELLA !in it) }
        // An umbrella would not survive that
        look(hour(11f, 11f, 3f, 95, Sky.HEAVY)).let { assertFalse(Wear.UMBRELLA in it); assertTrue("${it.items}", (it.outer?.rain ?: 0f) >= 0.7f) }
        // Rain on the way back counts
        assertTrue(Wear.UMBRELLA in look(hour(12f), hour(12f), hour(12f, 2f, 1f, 80, Sky.RAIN)))
    }

    @Test fun `colder never means lighter`() {
        var last = 9f
        for (t in -15..35) { val n = Dress.need(hour(t.toFloat())); assertTrue(n <= last); last = n }
        assertTrue(Dress.need(hour(8f, wind = 10f)) > Dress.need(hour(8f, wind = 1f)))
        assertTrue(Dress.need(hour(8f, sun = 500f)) < Dress.need(hour(8f)))
        // What is worn is never far from what is needed, as long as there are clothes for it
        for (t in -8..19) { val l = Dress.look(listOf(hour(t.toFloat()))); assertTrue("$t° ${l.clo} for ${l.need} ${l.items}", abs(l.clo - l.need) < 0.45f) }
        assertTrue(Dress.look(listOf(hour(12f)), 0.4f).clo > Dress.look(listOf(hour(12f))).clo)
    }
}
