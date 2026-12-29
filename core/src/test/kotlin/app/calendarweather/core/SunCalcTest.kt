package app.calendarweather.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.*

/**
 * Reference values: U.S. Naval Observatory "Rise, set and transit" API, retrieved 2026-12-29:
 *   https://aa.usno.navy.mil/api/rstt/oneday?date=<date>&coords=<lat>,<lon>&tz=<offset>
 * (times are rounded to the minute) and, for astronomical twilight, api.sunrise-sunset.org
 *   https://api.sunrise-sunset.org/json?lat=40.7128&lng=-74.0060&date=2026-12-21&formatted=0
 * Tolerance is 2 minutes: the references are minute-rounded and the algorithm is good to about a minute.
 */
class SunCalcTest {
    private fun assertNear(expected: String, actual: Instant?, date: LocalDate, offsetH: Int, what: String) {
        assertNotNull(actual, what)
        val (h, m) = expected.split(":").map { it.toInt() }
        val exp = date.atTime(h, m).toInstant(ZoneOffset.ofHours(offsetH))
        val diff = Math.abs(Duration.between(exp, actual).seconds)
        assertTrue(diff <= 120, "$what expected $expected (offset $offsetH) but differs by ${diff}s: $actual")
    }

    private fun check(lat: Double, lon: Double, date: String, off: Int, civilB: String, rise: String, noon: String, set: String, civilE: String) {
        val d = LocalDate.parse(date)
        val s = SunCalc.compute(lat, lon, d)
        assertNear(civilB, s.civilBegin, d, off, "civil begin")
        assertNear(rise, s.sunrise, d, off, "sunrise")
        assertNear(noon, s.solarNoon, d, off, "solar noon")
        assertNear(set, s.sunset, d, off, "sunset")
        assertNear(civilE, s.civilEnd, d, off, "civil end")
    }

    @Test fun newYorkWinterSolstice() = check(40.7128, -74.0060, "2026-12-21", -5, "06:46", "07:17", "11:54", "16:32", "17:03")
    @Test fun romeSummerSolstice() = check(41.9028, 12.4964, "2026-06-21", 2, "05:00", "05:35", "13:12", "20:49", "21:23")
    @Test fun sydneyEquinox() = check(-33.8688, 151.2093, "2026-03-20", 11, "06:33", "06:58", "13:03", "19:07", "19:32")
    @Test fun reykjavikEquinox() = check(64.1466, -21.9426, "2026-09-23", 0, "06:26", "07:14", "13:20", "19:25", "20:13")
    @Test fun equatorJune() = check(0.0, -78.5, "2026-06-21", -5, "05:50", "06:12", "12:16", "18:20", "18:42")

    @Test fun astronomicalTwilightNewYork() {
        val d = LocalDate.parse("2026-12-21")
        val s = SunCalc.compute(40.7128, -74.0060, d)
        assertNear("10:37", s.astronomicalBegin, d, 0, "astro begin (UTC 10:37:50)")
        assertNear("23:10", s.astronomicalEnd, d, 0, "astro end (UTC 23:10:33)")
    }

    @Test fun astronomicalTwilightRome() {
        val d = LocalDate.parse("2026-06-21")
        val s = SunCalc.compute(41.9028, 12.4964, d)
        assertNear("01:22", s.astronomicalBegin, d, 0, "astro begin (UTC 01:22:38)")
        assertNear("21:01", s.astronomicalEnd, d, 0, "astro end (UTC 21:01:01)")
    }

    @Test fun twilightOrderingHolds() {
        val s = SunCalc.compute(40.7128, -74.0060, LocalDate.parse("2026-12-21"))
        assertTrue(s.astronomicalBegin!! < s.nauticalBegin!! && s.nauticalBegin!! < s.civilBegin!! && s.civilBegin!! < s.sunrise!!)
        assertTrue(s.sunset!! < s.civilEnd!! && s.civilEnd!! < s.nauticalEnd!! && s.nauticalEnd!! < s.astronomicalEnd!!)
    }

    @Test fun polarSummerHasNoAstronomicalNight() {
        val s = SunCalc.compute(64.1466, -21.9426, LocalDate.parse("2026-06-21"))
        assertNotNull(s.sunrise)
        assertNull(s.astronomicalBegin)
        assertNull(s.civilEnd)
    }

    @Test fun solarDateFollowsLongitude() {
        // 23:30 UTC at 150E is already the next solar day
        assertEquals(LocalDate.parse("2026-03-21"), SunCalc.solarDateOf(Instant.parse("2026-03-20T23:30:00Z"), 150.0))
        assertEquals(LocalDate.parse("2026-03-20"), SunCalc.solarDateOf(Instant.parse("2026-03-20T23:30:00Z"), -75.0))
    }
}
