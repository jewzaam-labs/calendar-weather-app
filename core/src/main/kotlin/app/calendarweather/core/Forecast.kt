package app.calendarweather.core

import java.time.Duration
import java.time.Instant
import kotlin.math.round

/** Forecast access with a per-(lat,lon) cache, one request per location per run. */
class ForecastService(
    private val tiers: TierSelector,
    private val astro: AstroProvider?,
    private val clock: Clock,
    private val ttl: Duration = Duration.ofHours(1),
    private val log: (String) -> Unit = {},
) {
    private class Entry<T>(val at: Instant, val value: T)
    private val series = HashMap<String, Entry<Series>>()
    private val astroCache = HashMap<String, Entry<List<AstroPoint>>>()

    private fun key(lat: Double, lon: Double) = "${round(lat * 100) / 100},${round(lon * 100) / 100}"

    @Synchronized
    /** With [force] the cached entry is ignored (but refreshed). */
    fun forecast(c: Coordinates, force: Boolean = false, log: (String) -> Unit = this.log): Series {
        val k = key(c.lat, c.lon)
        val now = clock.now()
        series[k]?.takeIf { !force && Duration.between(it.at, now) < ttl }?.let { return it.value }
        return tiers.fetch(c.lat, c.lon, log).also { series[k] = Entry(now, it) }
    }

    /** Null when no astro provider is configured or the call fails (extras are optional). */
    @Synchronized
    fun astro(c: Coordinates, force: Boolean = false, log: (String) -> Unit = this.log): List<AstroPoint>? {
        val a = astro ?: return null
        val k = key(c.lat, c.lon)
        val now = clock.now()
        astroCache[k]?.takeIf { !force && Duration.between(it.at, now) < ttl }?.let { return it.value }
        return try { a.fetch(c.lat, c.lon).also { astroCache[k] = Entry(now, it) } } catch (e: Exception) {
            log("7Timer failed, no seeing or transparency: ${e.describe()}")
            null
        }
    }
}
