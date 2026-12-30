package app.calendarweather.core

data class Conditions(
    val isRain: Boolean = false,
    val isSnow: Boolean = false,
    val isCloudy: Boolean = false,
    val isThunderstorm: Boolean = false,
    val isSlight: Boolean = false,
    val isChance: Boolean = false,
    val isLight: Boolean = false,
    val isHeavy: Boolean = false,
) {
    /** Look up by the old sheet's column names (clothing rules use these). */
    fun flag(name: String): Boolean = when (name) {
        "is_rain" -> isRain
        "is_snow" -> isSnow
        "is_cloudy" -> isCloudy
        "is_thunderstorm" -> isThunderstorm
        "is_slight" -> isSlight
        "is_chance" -> isChance
        "is_light" -> isLight
        "is_heavy" -> isHeavy
        else -> false
    }
}

/** Port of get_conditions_for. Quirk kept: slight/chance/light/heavy reflect the last " and " segment. */
fun getConditionsFor(weather: String): Conditions {
    var rain = false; var snow = false; var cloudy = false; var thunder = false
    var slight = false; var chance = false; var light = false; var heavy = false
    for (c in weather.uppercase().split(" AND ")) {
        slight = "SLIGHT CHANCE" in c
        chance = "CHANCE" in c || "LIKELY" in c || "ISOLATED" in c
        light = "LIGHT" in c || "PARTIAL" in c || "PATCHES" in c || "SHALLOW" in c
        heavy = "HEAVY" in c
        when {
            "THUNDERSTORM" in c -> thunder = true
            "SNOW" in c || "HAIL" in c || "ICE" in c -> snow = true
            "SQUALLS" in c -> { rain = true; light = false; heavy = true }
            "RAIN" in c || "SHOWERS" in c -> rain = true
            "DRIZZLE" in c -> { rain = true; light = true; heavy = false }
            "FOG" in c || "HAZE" in c || "MIST" in c -> cloudy = true
            "OVERCAST" in c -> cloudy = true
            "CLOUDY" in c || "CLOUDS" in c -> cloudy = true
        }
        if (thunder) break
    }
    return Conditions(rain, snow, cloudy, thunder, slight, chance, light, heavy)
}

/** WMO weather interpretation code to weather.gov-style words, so [getConditionsFor] gives the flags. */
fun wmoToCondition(code: Int): String = when (code) {
    0, 1 -> "clear"
    2 -> "partial clouds"
    3 -> "overcast"
    45, 48 -> "fog"
    51, 53, 55, 56, 57 -> "drizzle"
    61 -> "light rain"
    63 -> "rain"
    65 -> "heavy rain"
    66 -> "freezing rain"
    67 -> "heavy freezing rain"
    71 -> "light snow"
    73, 77 -> "snow"
    75 -> "heavy snow"
    80 -> "light rain showers"
    81 -> "rain showers"
    82 -> "heavy rain showers"
    85 -> "light snow showers"
    86 -> "heavy snow showers"
    95, 96, 99 -> "thunderstorm"
    else -> "clear"
}
