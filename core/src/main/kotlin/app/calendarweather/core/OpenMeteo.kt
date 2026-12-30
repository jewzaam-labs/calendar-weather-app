package app.calendarweather.core

import kotlinx.serialization.json.*

/** Open-Meteo global fallback. Times are requested as unix seconds, so no zone handling. */
class OpenMeteoProvider(private val http: HttpClient, private val base: String = "https://api.open-meteo.com") : WeatherProvider {
    override val name = "Open-Meteo"
    override fun covers(lat: Double, lon: Double) = true

    override fun fetch(lat: Double, lon: Double): List<HourlyPoint> {
        val url = "$base/v1/forecast?latitude=$lat&longitude=$lon&hourly=$HOURLY&forecast_days=7&timeformat=unixtime"
        val r = http.get(url, mapOf("User-Agent" to USER_AGENT))
        if (r.code != 200) throw ProviderException("Open-Meteo HTTP ${r.code}")
        return parse(r.body)
    }

    fun parse(body: String): List<HourlyPoint> {
        try {
            val h = Json.parseToJsonElement(body).jsonObject["hourly"]!!.jsonObject
            val times = h["time"]!!.jsonArray
            fun col(k: String): List<Double?> = h[k]?.jsonArray?.map { (it as? JsonPrimitive)?.doubleOrNull } ?: emptyList()
            val c = listOf("temperature_2m", "apparent_temperature", "dew_point_2m", "wind_speed_10m", "precipitation_probability",
                "cloud_cover", "cloud_cover_low", "cloud_cover_mid", "cloud_cover_high", "relative_humidity_2m", "visibility", "weather_code").map { col(it) }
            fun at(i: Int, j: Int) = c[j].getOrNull(i)
            return times.indices.map { i ->
                HourlyPoint(
                    epochSec = times[i].jsonPrimitive.long,
                    tempC = at(i, 0), apparentC = at(i, 1), dewPointC = at(i, 2), windKmh = at(i, 3),
                    precipProbability = at(i, 4), cloudCover = at(i, 5), cloudLow = at(i, 6), cloudMid = at(i, 7),
                    cloudHigh = at(i, 8), humidity = at(i, 9), visibilityM = at(i, 10),
                    condition = at(i, 11)?.let { wmoToCondition(it.toInt()) },
                )
            }
        } catch (e: Exception) { throw ProviderException("Open-Meteo parse", e) }
    }

    companion object {
        const val HOURLY = "temperature_2m,apparent_temperature,dew_point_2m,wind_speed_10m,precipitation_probability," +
            "cloud_cover,cloud_cover_low,cloud_cover_mid,cloud_cover_high,relative_humidity_2m,visibility,weather_code"
    }
}
