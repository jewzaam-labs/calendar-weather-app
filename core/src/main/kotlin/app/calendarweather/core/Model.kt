package app.calendarweather.core

import java.time.Instant

/** One hour of normalized forecast data. Units are fixed: Celsius, km/h, percent, metres. */
data class HourlyPoint(
    val epochSec: Long,
    val tempC: Double? = null,
    val apparentC: Double? = null,
    val dewPointC: Double? = null,
    val windKmh: Double? = null,
    val precipProbability: Double? = null,
    val cloudCover: Double? = null,
    val cloudLow: Double? = null,
    val cloudMid: Double? = null,
    val cloudHigh: Double? = null,
    val humidity: Double? = null,
    val visibilityM: Double? = null,
    /** Free text condition, fed to [getConditionsFor] (weather.gov style words). */
    val condition: String? = null,
)

data class Series(val source: String, val points: List<HourlyPoint>)

/** 7Timer astro slot, valid at [epochSec]. */
data class AstroPoint(val epochSec: Long, val seeing: Int?, val transparency: Int?)

data class Coordinates(val lat: Double, val lon: Double)

class ProviderException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A problem with the user's settings, worded for the user: its message is safe to show on the event. */
class ConfigException(message: String) : Exception(message)

/**
 * Error text that may be written into the event description, which other calendar members can read: the exception
 * class, plus the message only for our own settings errors, one line and bounded. Never a response body.
 */
fun safeErrorText(ex: Throwable): String = when (ex) {
    // provider messages embed the text of underlying errors, so only a fixed summary goes on the event
    is ProviderException -> "ProviderException: no forecast data could be fetched"
    is ConfigException -> "${ex.javaClass.simpleName}: ${ex.message.orEmpty().lineSequence().joinToString(" ").take(200)}"
    else -> ex.javaClass.simpleName
}

/** Exception text for logs: class, message and the first line of the cause, so wrapped failures keep their root. */
fun Throwable.describe(): String {
    val c = cause?.let { " (cause: ${it.javaClass.simpleName}: ${it.message?.lineSequence()?.firstOrNull()})" } ?: ""
    return "${javaClass.simpleName}: $message$c"
}

interface WeatherProvider {
    val name: String
    /** False when the point is outside this provider's coverage; the tier is then skipped. */
    fun covers(lat: Double, lon: Double): Boolean
    /** Throws [ProviderException] on HTTP or parse errors. */
    fun fetch(lat: Double, lon: Double): List<HourlyPoint>
}

interface AstroProvider {
    fun fetch(lat: Double, lon: Double): List<AstroPoint>
}

fun interface Clock {
    fun now(): Instant
}

class HttpResponse(val code: Int, val body: String)

interface HttpClient {
    /** Never throws for HTTP status codes; may throw IOException for network failure. */
    fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResponse
}
