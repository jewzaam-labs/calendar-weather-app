package app.calendarweather.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

class TierAndScheduleTest {
    private val ny = fixture("wg-points-nyc.json")

    private fun http(vararg r: Pair<String, HttpResponse>) = FakeHttp(mapOf(*r))
    private fun selector(h: FakeHttp) = TierSelector(listOf(WeatherGovProvider(h), OpenMeteoProvider(h)))

    @Test fun usPointUsesWeatherGovFirst() {
        val h = http(
            "https://api.weather.gov/points/" to HttpResponse(200, ny),
            "https://api.weather.gov/gridpoints/" to HttpResponse(200, fixture("wg-grid-nyc.json")),
            "https://api.open-meteo.com" to HttpResponse(200, fixture("om-nyc.json")),
        )
        val s = selector(h).fetch(40.7128, -74.006)
        assertEquals("weather.gov", s.source)
        assertTrue(h.calls.none { it.first.contains("open-meteo") })
    }

    @Test fun romeSkipsWeatherGovWithoutCallingIt() {
        val h = http("https://api.open-meteo.com" to HttpResponse(200, fixture("om-rome.json")))
        val s = selector(h).fetch(41.9028, 12.4964)
        assertEquals("Open-Meteo", s.source)
        assertTrue(h.calls.none { it.first.contains("weather.gov") })
    }

    @Test fun usPointFallsThroughOnHttpError() {
        val h = http(
            "https://api.weather.gov/points/" to HttpResponse(500, "oops"),
            "https://api.open-meteo.com" to HttpResponse(200, fixture("om-nyc.json")),
        )
        assertEquals("Open-Meteo", selector(h).fetch(40.7128, -74.006).source)
    }

    @Test fun usPointFallsThroughOnEmptyData() {
        val h = http(
            "https://api.weather.gov/points/" to HttpResponse(200, ny),
            "https://api.weather.gov/gridpoints/" to HttpResponse(200, """{"properties":{}}"""),
            "https://api.open-meteo.com" to HttpResponse(200, fixture("om-nyc.json")),
        )
        assertEquals("Open-Meteo", selector(h).fetch(40.7128, -74.006).source)
    }

    @Test fun allTiersFailingThrows() {
        val h = http("https://api.open-meteo.com" to HttpResponse(503, ""))
        val e = assertThrows(ProviderException::class.java) { selector(h).fetch(41.9, 12.5) }
        assertTrue(e.message!!.contains("Open-Meteo"))
    }

    private fun z(s: String, zone: String) = ZonedDateTime.parse("$s[$zone]")

    @Test fun nextDailyRunSimple() {
        val now = z("2026-12-29T22:30:00-05:00", "America/New_York")
        assertEquals(z("2026-12-30T01:00:00-05:00", "America/New_York"), Schedule.nextDailyRun(now))
        assertEquals(Duration.ofMinutes(150), Schedule.delayUntilNextDailyRun(now))
    }

    @Test fun nextDailyRunBeforeAndAtOneAm() {
        val before = z("2026-12-29T00:10:00-05:00", "America/New_York")
        assertEquals(z("2026-12-29T01:00:00-05:00", "America/New_York"), Schedule.nextDailyRun(before))
        val exactly = z("2026-12-29T01:00:00-05:00", "America/New_York")
        assertEquals(z("2026-12-30T01:00:00-05:00", "America/New_York"), Schedule.nextDailyRun(exactly)) // strictly after
    }

    @Test fun nextDailyRunAcrossSpringForward() {
        // US DST starts 2026-03-08 at 02:00 local, so the day is 23 hours long
        val now = z("2026-03-08T01:30:00-05:00", "America/New_York")
        val next = Schedule.nextDailyRun(now)
        assertEquals(z("2026-03-09T01:00:00-04:00", "America/New_York"), next)
        assertEquals(Duration.ofMinutes(22 * 60 + 30), Schedule.delayUntilNextDailyRun(now))
        val eve = z("2026-03-07T23:00:00-05:00", "America/New_York")
        assertEquals(Duration.ofHours(2), Schedule.delayUntilNextDailyRun(eve))
    }

    @Test fun nextDailyRunAcrossFallBack() {
        // US DST ends 2026-11-01 at 02:00 local, so the day is 25 hours long
        val now = z("2026-11-01T01:30:00-04:00", "America/New_York")
        val next = Schedule.nextDailyRun(now)
        // the first 01:00 (EDT) has passed; the repeated hour is not a second run, so the next one is the following night
        assertEquals(z("2026-11-02T01:00:00-05:00", "America/New_York"), next)
        val eve = z("2026-10-31T23:00:00-04:00", "America/New_York")
        assertEquals(Duration.ofHours(2), Schedule.delayUntilNextDailyRun(eve))
        val after = z("2026-11-01T01:30:00-05:00", "America/New_York") // second 01:30, EST
        assertEquals(z("2026-11-02T01:00:00-05:00", "America/New_York"), Schedule.nextDailyRun(after))
    }

    @Test fun nextDailyRunSouthernHemisphere() {
        // Sydney DST starts 2026-10-04 at 02:00 local
        val now = z("2026-10-04T01:30:00+10:00", "Australia/Sydney")
        assertEquals(z("2026-10-05T01:00:00+11:00", "Australia/Sydney"), Schedule.nextDailyRun(now))
    }
}
