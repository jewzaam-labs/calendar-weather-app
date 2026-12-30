package app.calendarweather.core

fun interface Geocoding {
    fun lookup(query: String): Coordinates?
}

/** Simple string key-value store; the app backs it with SharedPreferences. */
interface StateStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
    fun keys(prefix: String): List<String>
}

class MemoryStore : StateStore {
    private val m = java.util.TreeMap<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String) { m[key] = value }
    override fun remove(key: String) { m.remove(key) }
    override fun keys(prefix: String) = m.keys.filter { it.startsWith(prefix) }
}

/** Overrides table first (port of spreadsheet_get_coordinates), then geocoder with a persistent cache. */
class LocationResolver(
    private val settings: Settings, private val geocoder: Geocoding?, private val store: StateStore,
    private val log: (String) -> Unit = {},
) {
    fun resolve(location: String?): Coordinates? {
        if (location.isNullOrBlank()) return null
        val up = location.uppercase()
        var found: Coordinates? = null
        for ((k, v) in settings.locationOverrides) if (up.contains(k.uppercase())) found = v
        if (found != null) return found
        val key = "geo|$up"
        store.get(key)?.let { s -> val p = s.split(","); return Coordinates(p[0].toDouble(), p[1].toDouble()) }
        val c = try { geocoder?.lookup(location) } catch (e: Exception) { log("geocoder failed for '$location': $e"); null } ?: return null
        store.put(key, "${c.lat},${c.lon}")
        return c
    }
}
