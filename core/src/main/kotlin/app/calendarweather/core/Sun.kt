package app.calendarweather.core

import java.time.Instant
import java.time.LocalDate
import kotlin.math.*

data class SunTimes(
    val solarNoon: Instant,
    val sunrise: Instant?, val sunset: Instant?,
    val civilBegin: Instant?, val civilEnd: Instant?,
    val nauticalBegin: Instant?, val nauticalEnd: Instant?,
    val astronomicalBegin: Instant?, val astronomicalEnd: Instant?,
)

/**
 * NOAA solar calculator equations (Meeus based), accurate to about a minute.
 * [date] is the solar date at the location: the day whose solar noon is near 12:00 UTC minus lon/15 hours.
 * Polar day or night gives null for the events that do not occur.
 */
object SunCalc {
    fun solarDateOf(at: Instant, lon: Double): LocalDate =
        LocalDate.ofEpochDay(floor((at.epochSecond + lon / 15.0 * 3600.0) / 86400.0).toLong())

    fun compute(lat: Double, lon: Double, date: LocalDate): SunTimes {
        val dayStartMin = date.toEpochDay() * 1440.0 // minutes since epoch at 00:00 UTC of the date
        fun inst(min: Double) = Instant.ofEpochMilli(round(min * 60000.0).toLong())
        // eqTime and declination at a given minute-of-epoch
        fun sunAt(minEpoch: Double): Pair<Double, Double> {
            val jd = minEpoch / 1440.0 + 2440587.5
            val t = (jd - 2451545.0) / 36525.0
            val l0 = (280.46646 + t * (36000.76983 + t * 0.0003032)) % 360.0
            val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
            val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
            val mr = Math.toRadians(m)
            val c = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
            val omega = 125.04 - 1934.136 * t
            val lambda = l0 + c - 0.00569 - 0.00478 * sin(Math.toRadians(omega))
            val eps = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0 + 0.00256 * cos(Math.toRadians(omega))
            val decl = asin(sin(Math.toRadians(eps)) * sin(Math.toRadians(lambda)))
            val y = tan(Math.toRadians(eps) / 2).pow(2)
            val l0r = Math.toRadians(l0)
            val eq = 4 * Math.toDegrees(y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) -
                0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr))
            return eq to decl
        }
        val latR = Math.toRadians(lat)
        // hour angle in degrees for a zenith angle, or null when the sun never reaches it
        fun ha(zenith: Double, decl: Double): Double? {
            val x = cos(Math.toRadians(zenith)) / (cos(latR) * cos(decl)) - tan(latR) * tan(decl)
            return if (x < -1 || x > 1) null else Math.toDegrees(acos(x))
        }
        val noonGuess = dayStartMin + 720.0 - 4 * lon
        val noon = noonGuess.let { g -> val (eq, _) = sunAt(g); dayStartMin + 720.0 - 4 * lon - eq }
        fun event(zenith: Double, rising: Boolean): Instant? {
            val sign = if (rising) 1 else -1
            var guess = noon
            var result: Double? = null
            repeat(2) { // second pass re-evaluates the Sun at the estimated event time
                val (eq, decl) = sunAt(guess)
                val h = ha(zenith, decl) ?: return null
                result = dayStartMin + 720.0 - 4 * (lon + sign * h) - eq
                guess = result!!
            }
            return result?.let(::inst)
        }
        return SunTimes(
            inst(noon),
            event(90.833, true), event(90.833, false),
            event(96.0, true), event(96.0, false),
            event(102.0, true), event(102.0, false),
            event(108.0, true), event(108.0, false),
        )
    }
}
