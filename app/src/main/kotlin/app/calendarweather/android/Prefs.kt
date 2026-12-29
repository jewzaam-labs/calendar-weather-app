package app.calendarweather.android

import android.content.Context
import app.calendarweather.core.ClothingJson
import app.calendarweather.core.Coordinates
import app.calendarweather.core.DEFAULT_RUN_PROFILE
import app.calendarweather.core.Settings
import app.calendarweather.core.StateStore

/** StateStore on SharedPreferences: sync tokens, fingerprints, geocode cache. */
class PrefStore(context: Context) : StateStore {
    private val p = context.getSharedPreferences("state", Context.MODE_PRIVATE)
    override fun get(key: String) = p.getString(key, null)
    override fun put(key: String, value: String) = p.edit().putString(key, value).apply()
    override fun remove(key: String) = p.edit().remove(key).apply()
    override fun keys(prefix: String) = p.all.keys.filter { it.startsWith(prefix) }
}

/** Editable settings as plain text fields; [toSettings] builds the core object. */
class SettingsRepo(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var mainCalendars: String get() = p.getString("main", "") ?: ""; set(v) = put("main", v)
    var runCalendar: String get() = p.getString("run", "Exercise") ?: ""; set(v) = put("run", v)
    var astronomyCalendar: String get() = p.getString("astro", "Astronomy") ?: ""; set(v) = put("astro", v)
    var outsideColor: String get() = p.getString("color", "7") ?: ""; set(v) = put("color", v)
    /** Clothing profiles as JSON (core ClothingJson schema); seeded with the old Run rules on first read. */
    var profilesJson: String
        get() = p.getString("profiles", null) ?: ClothingJson.export(listOf(DEFAULT_RUN_PROFILE))
        set(v) = put("profiles", v)
    var defaultLat: String get() = p.getString("dlat", "") ?: ""; set(v) = put("dlat", v)
    var defaultLon: String get() = p.getString("dlon", "") ?: ""; set(v) = put("dlon", v)
    /** One override per line: "text found in the location; latitude; longitude". */
    var overrides: String get() = p.getString("overrides", "") ?: ""; set(v) = put("overrides", v)

    var lastLog: String get() = p.getString("lastlog", "No run yet.") ?: ""; set(v) = put("lastlog", v)

    private fun put(k: String, v: String) = p.edit().putString(k, v).apply()

    fun toSettings(): Settings {
        val over = linkedMapOf<String, Coordinates>()
        for (line in overrides.lines()) {
            val parts = line.split(";").map { it.trim() }
            val lat = parts.getOrNull(1)?.toDoubleOrNull(); val lon = parts.getOrNull(2)?.toDoubleOrNull()
            if (parts[0].isNotEmpty() && lat != null && lon != null) over[parts[0]] = Coordinates(lat, lon)
        }
        val dl = defaultLat.trim().toDoubleOrNull(); val dn = defaultLon.trim().toDoubleOrNull()
        return Settings(
            mainCalendars = mainCalendars.lines().map { it.trim() }.filter { it.isNotEmpty() },
            runCalendar = runCalendar.trim(), astronomyCalendar = astronomyCalendar.trim(),
            outsideColor = outsideColor.trim(),
            profiles = ClothingJson.import(profilesJson).profiles,
            defaultLocation = if (dl != null && dn != null) Coordinates(dl, dn) else null,
            locationOverrides = over,
        )
    }
}
