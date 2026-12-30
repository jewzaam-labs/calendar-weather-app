package app.calendarweather.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant

fun fixture(name: String): String = object {}.javaClass.getResource("/fixtures/$name")!!.readText()

class FakeHttp(val routes: Map<String, HttpResponse>) : HttpClient {
    val calls = mutableListOf<Pair<String, Map<String, String>>>()
    override fun get(url: String, headers: Map<String, String>): HttpResponse {
        calls += url to headers
        return routes.entries.firstOrNull { url.startsWith(it.key) }?.value ?: HttpResponse(404, "")
    }
}

class ProvidersTest {
    private fun ok(name: String) = HttpResponse(200, fixture(name))

    @Test fun weatherGovExpandsRangesToHours() {
        val http = FakeHttp(mapOf(
            "https://api.weather.gov/points/40.7128,-74.006" to ok("wg-points-nyc.json"),
            "https://api.weather.gov/gridpoints/OKX/33,42" to ok("wg-grid-nyc.json"),
        ))
        val pts = WeatherGovProvider(http).fetch(40.7128, -74.006)
        // first temperature value is 6.11C valid for PT3H from 2026-12-29T12:00Z: three consecutive hours
        val t0 = Instant.parse("2026-12-29T12:00:00Z").epochSecond
        val byT = pts.associateBy { it.epochSec }
        for (i in 0..2) assertEquals(6.111111111111111, byT[t0 + i * 3600]!!.tempC!!, 1e-9)
        assertEquals(25.928, byT[t0]!!.windKmh!!, 1e-9)       // PT2H block
        assertEquals(25.928, byT[t0 + 3600]!!.windKmh!!, 1e-9)
        assertEquals(24.076, byT[t0 + 2 * 3600]!!.windKmh!!, 1e-9)
        assertEquals(5.0, byT[t0 + 5 * 3600]!!.precipProbability!!, 1e-9) // PT6H block
        assertEquals(60.0, byT[t0]!!.cloudCover!!, 1e-9)
        assertEquals(0.5555555555555556, byT[t0 + 6 * 3600]!!.dewPointC!!, 1e-9) // PT7H block
        assertTrue(pts.zipWithNext().all { (a, b) -> a.epochSec < b.epochSec }, "sorted, no duplicates")
        assertEquals(USER_AGENT, http.calls[0].second["User-Agent"])
    }

    @Test fun weatherGovWeatherTextMatchesOldService() {
        val http = FakeHttp(mapOf(
            "https://api.weather.gov/points/" to ok("wg-points-nyc.json"),
            "https://api.weather.gov/gridpoints/" to ok("wg-grid-nyc.json"),
        ))
        val byT = WeatherGovProvider(http).fetch(40.7128, -74.006).associateBy { it.epochSec }
        assertEquals("likely light rain", byT[Instant.parse("2026-12-30T06:00:00Z").epochSecond]!!.condition)
        assertEquals("chance light snow and slight chance light rain", byT[Instant.parse("2026-12-30T11:00:00Z").epochSecond]!!.condition)
        assertEquals("", byT[Instant.parse("2026-12-29T12:00:00Z").epochSecond]!!.condition)
        val c = getConditionsFor(byT[Instant.parse("2026-12-30T11:00:00Z").epochSecond]!!.condition!!)
        assertTrue(c.isSnow || c.isRain)
    }

    @Test fun weatherGov404OnPointsFails() {
        val http = FakeHttp(mapOf("https://api.weather.gov/points/" to HttpResponse(404, fixture("wg-points-rome-404.json"))))
        val e = assertThrows(ProviderException::class.java) { WeatherGovProvider(http).fetch(41.9, 12.5) }
        assertTrue(e.message!!.contains("404"))
    }

    @Test fun weatherGovCoverage() {
        val p = WeatherGovProvider(FakeHttp(emptyMap()))
        assertTrue(p.covers(40.7128, -74.006))   // New York
        assertTrue(p.covers(61.2, -149.9))       // Anchorage
        assertTrue(p.covers(21.3, -157.9))       // Honolulu
        assertTrue(p.covers(18.4, -66.1))        // San Juan
        assertFalse(p.covers(41.9028, 12.4964))  // Rome
        assertFalse(p.covers(51.5, -0.12))       // London
    }

    @Test fun openMeteoParsesFixtures() {
        val rome = OpenMeteoProvider(FakeHttp(emptyMap())).parse(fixture("om-rome.json"))
        assertEquals(72, rome.size)
        assertEquals(1798502400L, rome[0].epochSec)
        assertEquals("clear", rome[0].condition)           // WMO 1
        assertEquals("fog", rome[1].condition)             // WMO 45
        assertNotNull(rome[0].tempC); assertNotNull(rome[0].windKmh); assertNotNull(rome[0].cloudLow)
        assertNotNull(rome[0].visibilityM); assertNotNull(rome[0].humidity); assertNotNull(rome[0].dewPointC)
        val nyc = OpenMeteoProvider(FakeHttp(emptyMap())).parse(fixture("om-nyc.json"))
        assertEquals(72, nyc.size)
        assertTrue(nyc.all { it.tempC != null && it.condition != null })
    }

    @Test fun openMeteoRequestUrl() {
        val http = FakeHttp(mapOf("https://api.open-meteo.com/v1/forecast" to ok("om-rome.json")))
        OpenMeteoProvider(http).fetch(41.9028, 12.4964)
        val u = http.calls[0].first
        assertTrue(u.contains("latitude=41.9028") && u.contains("longitude=12.4964") && u.contains("timeformat=unixtime"))
        assertTrue(u.contains("weather_code") && u.contains("cloud_cover_high") && u.contains("wind_speed_10m"))
    }

    @Test fun sevenTimerParsesFixture() {
        val pts = SevenTimerProvider(FakeHttp(emptyMap())).parse(fixture("7t-rome.json"))
        assertEquals(24, pts.size)
        // init 2026122918 UTC, first timepoint +3h
        assertEquals(Instant.parse("2026-12-29T21:00:00Z").epochSecond, pts[0].epochSec)
        assertEquals(6, pts[0].seeing); assertEquals(4, pts[0].transparency)
        assertEquals(Instant.parse("2026-12-29T18:00:00Z").epochSecond + 72 * 3600, pts.last().epochSec)
    }

    @Test fun sevenTimerMissingValuesAreNull() {
        val body = """{"init":"2026122900","dataseries":[{"timepoint":3,"seeing":-9999,"transparency":3}]}"""
        val p = SevenTimerProvider(FakeHttp(emptyMap())).parse(body)[0]
        assertNull(p.seeing); assertEquals(3, p.transparency)
    }
}
