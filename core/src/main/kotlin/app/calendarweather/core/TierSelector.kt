package app.calendarweather.core

/** Ordered tiers: skip a tier whose coverage excludes the point, fall through on error or empty data. */
class TierSelector(private val tiers: List<WeatherProvider>) {
    fun fetch(lat: Double, lon: Double, log: (String) -> Unit = {}): Series {
        val errors = mutableListOf<String>()
        for (t in tiers) {
            if (!t.covers(lat, lon)) continue
            try {
                val pts = t.fetch(lat, lon)
                if (pts.isNotEmpty()) {
                    if (errors.isNotEmpty()) log("${errors.joinToString("; ")}; used ${t.name}")
                    return Series(t.name, pts)
                }
                errors += "${t.name}: empty"
            } catch (e: Exception) {
                errors += "${t.name}: ${e.describe()}"
            }
        }
        throw ProviderException("No weather data. " + errors.joinToString("; "))
    }
}
