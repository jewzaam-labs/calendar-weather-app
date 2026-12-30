package app.calendarweather.core

import kotlinx.serialization.json.*
import java.time.Duration
import java.time.OffsetDateTime

const val CONTACT_PLACEHOLDER = "https://github.com/thelenorith/calendar-weather-app"
const val USER_AGENT = "(calendar-weather-app, $CONTACT_PLACEHOLDER)"

/** weather.gov gridpoint adapter. Port of weathergov.py, hours expanded from validTime ranges. */
class WeatherGovProvider(private val http: HttpClient, private val base: String = "https://api.weather.gov") : WeatherProvider {
    override val name = "weather.gov"

    // shortcut: coarse bounding boxes (CONUS, Alaska, Hawaii, PR/USVI); a 404 on /points covers the rest.
    override fun covers(lat: Double, lon: Double): Boolean = BOXES.any { (a, b, c, d) -> lat in a..b && lon in c..d }

    override fun fetch(lat: Double, lon: Double): List<HourlyPoint> {
        val hdr = mapOf("User-Agent" to USER_AGENT, "Accept" to "application/geo+json")
        val pts = http.get("$base/points/$lat,$lon", hdr)
        if (pts.code != 200) throw ProviderException("weather.gov points HTTP ${pts.code}")
        val gridUrl = try {
            Json.parseToJsonElement(pts.body).jsonObject["properties"]!!.jsonObject["forecastGridData"]!!.jsonPrimitive.content
        } catch (e: Exception) { throw ProviderException("weather.gov points parse", e) }
        val grid = http.get(gridUrl, hdr)
        if (grid.code != 200) throw ProviderException("weather.gov grid HTTP ${grid.code}")
        return parseGrid(grid.body)
    }

    fun parseGrid(body: String): List<HourlyPoint> = try { parseGridUnchecked(body) } catch (e: ProviderException) { throw e }
    catch (e: Exception) { throw ProviderException("weather.gov grid parse", e) }

    private fun parseGridUnchecked(body: String): List<HourlyPoint> {
        val props = Json.parseToJsonElement(body).jsonObject["properties"]?.jsonObject ?: error("no 'properties' object")
        val byHour = sortedMapOf<Long, MutableMap<String, Any>>()
        for (key in KEYS) {
            val values = props[key]?.jsonObject?.get("values")?.jsonArray ?: continue
            for (v in values) {
                val o = v.jsonObject
                val validTime = o["validTime"]?.jsonPrimitive?.content ?: error("$key value without validTime")
                val parts = validTime.split("/")
                if (parts.size != 2) error("$key validTime '$validTime' is not start/duration")
                val t0 = OffsetDateTime.parse(parts[0]).toEpochSecond()
                val hours = Duration.parse(parts[1]).toHours().coerceAtMost(MAX_RANGE_HOURS)
                if (hours <= 0) continue
                val value: Any? = if (key == "weather") weatherText(o["value"]) else o["value"]?.jsonPrimitive?.doubleOrNull
                if (value == null) continue
                for (i in 0 until hours) byHour.getOrPut(t0 + i * 3600) { mutableMapOf() }[key] = value
            }
        }
        return byHour.map { (t, m) ->
            HourlyPoint(
                epochSec = t,
                tempC = m["temperature"] as Double?,
                apparentC = m["apparentTemperature"] as Double?,
                dewPointC = m["dewpoint"] as Double?,
                windKmh = m["windSpeed"] as Double?,
                precipProbability = m["probabilityOfPrecipitation"] as Double?,
                cloudCover = m["skyCover"] as Double?,
                humidity = m["relativeHumidity"] as Double?,
                visibilityM = m["visibility"] as Double?,
                condition = m["weather"] as String?,
            )
        }
    }

    /** Same joining as weathergov.py: "<coverage> <intensity> <weather>" parts joined with "and". */
    private fun weatherText(v: JsonElement?): String? {
        val arr = (v as? JsonArray) ?: return null
        var out = ""
        for (e in arr) {
            val o = e.jsonObject
            if (out != "") out += "and "
            for (k in listOf("coverage", "intensity", "weather")) {
                val s = o[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                if (s != null) out += "$s "
            }
        }
        return out.replace("_", " ").trim()
    }

    companion object {
        /** A validTime range longer than this is clamped, so a bad response cannot expand without bound. */
        const val MAX_RANGE_HOURS = 24L * 14
        private val KEYS = listOf(
            "temperature", "apparentTemperature", "dewpoint", "relativeHumidity", "skyCover",
            "windSpeed", "probabilityOfPrecipitation", "visibility", "weather",
        )
        private val BOXES = listOf(
            listOf(24.3, 49.5, -125.0, -66.8),   // contiguous US
            listOf(51.0, 71.6, -170.0, -129.0),  // Alaska (east of the dateline)
            listOf(18.8, 22.4, -160.6, -154.7),  // Hawaii
            listOf(17.6, 18.6, -68.0, -64.4),    // Puerto Rico, US Virgin Islands
        )
    }
}
