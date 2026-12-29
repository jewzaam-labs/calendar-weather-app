package app.calendarweather.core

/** The old sheet's "Emojis" tab. Keys are "category|key". */
object Emoji {
    private val table = mapOf(
        "legend|temp_f" to "🌡", "legend|dewpoint_f" to "💦", "legend|condition_raw" to "🌈",
        "legend|chance_of_rain" to "🌧", "legend|cloud_cover" to "🌫", "legend|wind_mph" to "🌬",
        "legend|time_of_day" to "🌞", "legend|time_of_day_sunrise" to "🌄", "legend|time_of_day_sunset" to "🌛",
        "legend|forecast_datetime" to "⌛", "legend|relative_temp_f" to "🔥",
        "legend|head" to "🧢", "legend|torso" to "👕", "legend|hands" to "🧤", "legend|legs" to "👖",
        "legend|seeing" to "🔭", "legend|transparency" to "🌌", // new, astronomy extras
        "weather|night" to "🌛", "weather|dawn" to "🌄", "weather|dusk" to "🌄", "weather|day" to "🌞",
        "weather|humid" to "💦", "weather|thunderstorm" to "⚡", "weather|snow" to "❄", "weather|cloudy" to "🌫",
        "weather|partly cloudy" to "🌤", "weather|clear" to "😎", "weather|unknown" to "❓",
        "weather|heavy rain" to "🌨", "weather|rain" to "☔", "weather|light rain" to "☔",
        "weather|windy" to "🌬", "weather|chance_of" to "❓",
        "misc|arrow" to "➡", "misc|location" to "🗺️",
    )

    /** Missing keys yield "" (the old script would print "undefined"; no key is missing in practice). */
    fun get(category: String, key: String): String = table["$category|$key"] ?: ""
}
