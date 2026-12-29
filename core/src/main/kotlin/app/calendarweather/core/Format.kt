package app.calendarweather.core

private const val TITLE_KEY = "relative_temp_f"

/** Port of create_description_data. [data] values come from [valueOf]; null or empty are skipped. */
fun <T> descriptionData(
    data: List<T>, key: String, uom: String?, showTransitions: Boolean, uniqueOnly: Boolean = false,
    valueOf: (T, String) -> String?,
): String {
    var out = "<strong>${Emoji.get("legend", key).ifEmpty { key }}</strong>: "
    var last = ""
    for (d in data) {
        var next = valueOf(d, key)
        if (next.isNullOrEmpty()) continue
        if (uom != null) next += " $uom"
        if (last == "") {
            out += next
            if (!showTransitions) { last = next; break }
        } else if (showTransitions) {
            if (uniqueOnly && next == last) continue
            out += " ${Emoji.get("misc", "arrow")} $next"
        }
        last = next
    }
    return out + "<br>"
}

/** Port of get_weather_title (including its use of the first hour's temperature on every transition). */
fun weatherTitle(w: List<HourWeather>): String {
    val t = Emoji.get("legend", TITLE_KEY)
    fun temp() = jsRound(w[0].relativeTempF ?: 0.0)
    var title = t + temp() + "F" + (w[0].emoji ?: "")
    for (i in 1 until w.size) {
        if (w[i - 1].emoji != w[i].emoji) title += t + temp() + "F" + Emoji.get("misc", "arrow") + (w[i].emoji ?: "")
    }
    return title
}

fun weatherDescription(w: List<HourWeather>, legendUrl: String, astro: Boolean): String {
    fun d(key: String, uom: String?, tr: Boolean) = descriptionData(w, key, uom, tr) { h, k -> h.value(k) }
    var s = d("temp_f", "F", true) + d("relative_temp_f", "F", true) + d("dewpoint_f", "F", true) +
        d("condition_raw", null, true) + d("chance_of_rain", "%", true) + d("cloud_cover", "%", true) +
        d("wind_mph", "mph", true) + d("time_of_day", null, true) + d("time_of_day_sunrise", null, false) +
        d("time_of_day_sunset", null, false)
    if (astro) s += d("seeing", null, true) + d("transparency", null, true)
    return if (legendUrl.isBlank()) s else s + "<br><a href=\"$legendUrl\">Legend</a>"
}

fun clothingDescription(c: List<Map<String, List<String>>>, areas: List<String> = listOf("head", "torso", "hands", "legs")): String =
    areas.joinToString("") { k ->
        descriptionData(c, k, null, true, true) { m, key -> m[key]?.joinToString(",") } // JS array toString joins with ","
    }
