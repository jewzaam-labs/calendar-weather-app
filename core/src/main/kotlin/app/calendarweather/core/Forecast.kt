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
) {
    private class Entry<T>(val at: Instant, val value: T)
    private val series = HashMap<String, Entry<Series>>()
    private val astroCache = HashMap<String, Entry<List<AstroPoint>>>()

    /** When true, cached entries are ignored (but refreshed). */
    @Volatile var forceRefresh = false

    private fun key(lat: Double, lon: Double) = "${round(lat * 100) / 100},${round(lon * 100) / 100}"

    @Synchronized
    fun forecast(c: Coordinates): Series {
        val k = key(c.lat, c.lon)
        val now = clock.now()
        series[k]?.takeIf { !forceRefresh && Duration.between(it.at, now) < ttl }?.let { return it.value }
        return tiers.fetch(c.lat, c.lon).also { series[k] = Entry(now, it) }
    }

    /** Null when no astro provider is configured or the call fails (extras are optional). */
    @Synchronized
    fun astro(c: Coordinates): List<AstroPoint>? {
        val a = astro ?: return null
        val k = key(c.lat, c.lon)
        val now = clock.now()
        astroCache[k]?.takeIf { !forceRefresh && Duration.between(it.at, now) < ttl }?.let { return it.value }
        return try { a.fetch(c.lat, c.lon).also { astroCache[k] = Entry(now, it) } } catch (e: Exception) { null }
    }
}
