package app.calendarweather.core

import kotlin.math.floor
import kotlin.math.min

/** One hour as the old script's weather_data[i]. */
data class HourWeather(
    val tempF: Int?,
    var relativeTempF: Double?,
    val dewpointF: Int?,
    val windMph: Double?,
    val chanceOfRain: Int?,
    val cloudCover: Int?,
    val conditionRaw: String?,
    val conditions: Conditions,
    val emoji: String?,
    val timeOfDay: String?,
    val sunrise: String,
    val sunset: String,
    val seeing: Int? = null,
    val transparency: Int? = null,
) {
    /** Value shown in the description for [key], or null when absent. Numbers print like JavaScript. */
    fun value(key: String): String? = when (key) {
        "temp_f" -> tempF?.toString()
        "relative_temp_f" -> relativeTempF?.let { jsNum(it) }
        "dewpoint_f" -> dewpointF?.toString()
        "condition_raw" -> conditionRaw
        "chance_of_rain" -> chanceOfRain?.toString()
        "cloud_cover" -> cloudCover?.toString()
        "wind_mph" -> windMph?.let { jsNum(it) }
        "time_of_day" -> timeOfDay
        "time_of_day_sunrise" -> sunrise
        "time_of_day_sunset" -> sunset
        "seeing" -> seeing?.toString()
        "transparency" -> transparency?.toString()
        else -> null
    }
}

fun jsNum(d: Double): String = if (d == floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()

/** JavaScript Math.round: halves round toward +infinity. */
fun jsRound(d: Double): Long = floor(d + 0.5).toLong()

fun cToF(c: Double) = c * 9 / 5 + 32

/** Port of get_emojis. */
fun getEmojis(c: Conditions, windMph: Double?, dewpointF: Int?, lightWindMax: Int, humidDewpointMin: Int): String {
    var e = ""
    if (c.isSlight) e += Emoji.get("weather", "chance_of")
    if (c.isChance) e += Emoji.get("weather", "chance_of")
    e += when {
        c.isThunderstorm -> Emoji.get("weather", "thunderstorm")
        c.isSnow -> Emoji.get("weather", "snow")
        c.isCloudy -> Emoji.get("weather", if (c.isLight) "partly cloudy" else "cloudy")
        c.isRain -> Emoji.get("weather", (if (c.isLight) "light " else if (c.isHeavy) "heavy " else "") + "rain")
        else -> Emoji.get("weather", "clear")
    }
    if (windMph != null && windMph > lightWindMax) e += Emoji.get("weather", "windy")
    if (dewpointF != null && dewpointF >= humidDewpointMin) e += Emoji.get("weather", "humid")
    return e
}

/** Port of get_relative_temperature. A missing wind counts as 0 (the old script produced NaN). */
fun relativeTemperature(tempF: Int, windMph: Double?, timeOfDay: String?, c: Conditions): Double {
    var r = tempF.toDouble()
    var wet = false
    if (!c.isSlight) {
        if (c.isRain) {
            wet = true
            r -= if (c.isChance) 3 else if (c.isLight) 4 else if (c.isHeavy) 10 else 7
        } else if (c.isThunderstorm) {
            wet = true
            r -= if (c.isChance) 4 else 10
        } else if (c.isSnow) {
            wet = true
            r -= 3
        }
    }
    r -= min(9.0, windMph ?: 0.0)
    if (!wet) {
        when (timeOfDay) {
            "day" -> r += if (c.isCloudy) (if (c.isLight) 5 else 2) else 10
            "dawn", "dusk" -> r += if (c.isCloudy && c.isLight) 2 else 5
            else -> {}
        }
    }
    return r
}
