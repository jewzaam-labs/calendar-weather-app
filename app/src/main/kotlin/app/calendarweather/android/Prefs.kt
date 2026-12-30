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

    private fun put(k: String, v: String) = p.edit().putString(k, v).apply()

    class Parsed(val settings: Settings, val problems: List<String>)

    /** Settings plus a message for every part that was not applied (bad override line, bad coordinates, bad profile). */
    fun parse(): Parsed {
        val problems = mutableListOf<String>()
        val over = linkedMapOf<String, Coordinates>()
        for (line in overrides.lines()) {
            if (line.isBlank()) continue
            val parts = line.split(";").map { it.trim() }
            val lat = parts.getOrNull(1)?.toDoubleOrNull(); val lon = parts.getOrNull(2)?.toDoubleOrNull()
            if (parts[0].isNotEmpty() && lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) over[parts[0]] = Coordinates(lat, lon)
            else problems += "location override ignored (expected 'text; latitude; longitude'): $line"
        }
        val dl = defaultLat.trim().toDoubleOrNull(); val dn = defaultLon.trim().toDoubleOrNull()
        if ((defaultLat.isNotBlank() || defaultLon.isNotBlank()) && (dl == null || dn == null || dl !in -90.0..90.0 || dn !in -180.0..180.0))
            problems += "default location ignored, latitude and longitude must both be valid numbers"
        val imported = ClothingJson.import(profilesJson)
        imported.errors.forEach { problems += "clothing profiles: $it" }
        val s = Settings(
            mainCalendars = mainCalendars.lines().map { it.trim() }.filter { it.isNotEmpty() },
            runCalendar = runCalendar.trim(), astronomyCalendar = astronomyCalendar.trim(),
            outsideColor = outsideColor.trim(),
            profiles = imported.profiles,
            defaultLocation = if (dl != null && dn != null && dl in -90.0..90.0 && dn in -180.0..180.0) Coordinates(dl, dn) else null,
            locationOverrides = over,
        )
        return Parsed(s, problems)
    }

    fun toSettings(): Settings = parse().settings
}
