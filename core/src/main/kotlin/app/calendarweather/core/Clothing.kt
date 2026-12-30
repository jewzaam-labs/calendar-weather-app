package app.calendarweather.core

import kotlinx.serialization.json.*

/** One row of the old "Rules clothing" sheet. Blank min or max is open ended; min is inclusive, max exclusive. */
data class ClothingRule(val where: String, val what: String, val minF: Double? = null, val maxF: Double? = null, val condition: String? = null) {
    /** Null when the rule is usable, otherwise why not. */
    fun problem(areas: List<String>): String? = when {
        where.isBlank() || what.isBlank() -> "rule needs 'where' and 'what'"
        where !in areas -> "rule '$what': area '$where' is not in the profile's areas"
        minF != null && maxF != null && minF > maxF -> "rule '$what': min $minF is greater than max $maxF"
        condition != null && condition !in CONDITION_FLAGS -> "rule '$what': unknown condition '$condition'"
        else -> null
    }
}

val CONDITION_FLAGS = listOf("is_rain", "is_snow", "is_cloudy", "is_thunderstorm", "is_slight", "is_chance", "is_light", "is_heavy")

/** [tempOffsetF] is added to the relative temperature before the rules are matched. */
data class ClothingProfile(
    val name: String,
    val titleRegex: String,
    val tempOffsetF: Double = 0.0,
    /** Marks the profile that gets the old run behavior: popup reminders and the race reminder. */
    val isRun: Boolean = false,
    val areas: List<String> = listOf("head", "torso", "hands", "legs"),
    val rules: List<ClothingRule> = emptyList(),
) {
    fun regexProblem(): String? = if (titleRegex.isBlank()) "profile '$name': title pattern is empty (it would match every event)" else try { Regex(titleRegex, RegexOption.IGNORE_CASE); null } catch (e: Exception) { "profile '$name': bad regex: ${e.message?.lineSequence()?.first()}" }
}

/** The old sheet's "Rules clothing" tab and CLOTHING_EVENT_TITLE_REGEX, as the seed "Run" profile. */
val DEFAULT_RUN_PROFILE = ClothingProfile(
    name = "Run", titleRegex = "run|race|camp gladiator|ride|marathon", isRun = true,
    rules = listOf(
        ClothingRule("head", "heavy hat", maxF = 25.0),
        ClothingRule("head", "ear covering", maxF = 38.0),
        ClothingRule("head", "visor / hat", condition = "is_rain"),
        ClothingRule("head", "visor / hat", condition = "is_thunderstorm"),
        ClothingRule("torso", "heavy jacket", maxF = 20.0),
        ClothingRule("torso", "light jacket", 20.0, 35.0),
        ClothingRule("torso", "long sleeves", 35.0, 50.0),
        ClothingRule("torso", "short sleeves", 50.0, 65.0),
        ClothingRule("torso", "singlet", minF = 65.0),
        ClothingRule("hands", "gloves", 42.0, 55.0),
        ClothingRule("hands", "light mittens", 30.0, 42.0),
        ClothingRule("hands", "heavy mittens", maxF = 30.0),
        ClothingRule("hands", "warmers", maxF = 25.0),
        ClothingRule("legs", "shorts", minF = 42.0),
        ClothingRule("legs", "long pants", 35.0, 42.0),
        ClothingRule("legs", "tights", maxF = 35.0),
    ),
)

/** First profile whose regex matches the title wins; none means no clothing section. A bad regex never matches. */
fun matchProfile(profiles: List<ClothingProfile>, title: String, log: (String) -> Unit = {}): ClothingProfile? =
    profiles.firstOrNull { p ->
        // a blank pattern matches nothing (a blank regex would match every title)
        if (p.titleRegex.isBlank()) { log("clothing profile '${p.name}' skipped, its title pattern is empty"); return@firstOrNull false }
        try { Regex(p.titleRegex, RegexOption.IGNORE_CASE).containsMatchIn(title) }
        catch (e: Exception) { log("clothing profile '${p.name}' skipped, bad pattern: ${e.message?.lineSequence()?.first()}"); false }
    }

/** Port of get_clothing_for. Unusable rules are skipped and reported through [log]. */
fun getClothingFor(weather: List<HourWeather>, profile: ClothingProfile, log: (String) -> Unit = {}): List<Map<String, List<String>>> {
    val usable = profile.rules.filter { r -> r.problem(profile.areas).also { if (it != null) log("skipped clothing rule: $it") } == null }
    return weather.map { w ->
        val rel = (w.relativeTempF ?: 0.0) + profile.tempOffsetF
        val out = linkedMapOf<String, MutableList<String>>()
        for (r in usable) {
            if ((r.minF == null || r.minF <= rel) && (r.maxF == null || rel < r.maxF) &&
                (r.condition == null || w.conditions.flag(r.condition))
            ) out.getOrPut(r.where) { mutableListOf() }.add(r.what)
        }
        out
    }
}

class ProfileImport(val profiles: List<ClothingProfile>, val errors: List<String>)

/** JSON import and export of the profile list. Schema is documented in the README. */
object ClothingJson {
    fun export(profiles: List<ClothingProfile>): String = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), buildJsonObject {
        putJsonArray("profiles") {
            for (p in profiles) add(buildJsonObject {
                put("name", p.name); put("titleRegex", p.titleRegex); put("tempOffsetF", p.tempOffsetF); put("isRun", p.isRun)
                putJsonArray("areas") { p.areas.forEach { add(it) } }
                putJsonArray("rules") {
                    for (r in p.rules) add(buildJsonObject {
                        put("where", r.where); put("what", r.what)
                        r.minF?.let { put("minF", it) }; r.maxF?.let { put("maxF", it) }; r.condition?.let { put("condition", it) }
                    })
                }
            })
        }
    })

    /**
     * The backup to keep before stored profiles are overwritten: the stored text when it has problems (so what could not
     * be loaded is not lost), otherwise the backup that already exists. A clean overwrite never destroys a backup.
     */
    fun backupToKeep(storedRaw: String, existingBackup: String): String =
        if (import(storedRaw).errors.isNotEmpty()) storedRaw else existingBackup

    /** [errors] is empty only when every profile and rule is valid; callers should refuse an import with errors. */
    fun import(text: String): ProfileImport {
        val errors = mutableListOf<String>()
        val out = mutableListOf<ClothingProfile>()
        val arr = try { Json.parseToJsonElement(text).jsonObject["profiles"]!!.jsonArray }
        catch (e: Exception) { return ProfileImport(emptyList(), listOf("not a profile file: expected {\"profiles\": [...]}")) }
        for ((i, pe) in arr.withIndex()) try {
            val o = pe.jsonObject
            val name = o["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: run { errors += "profile #${i + 1}: missing name"; null } ?: continue
            val areas = o["areas"]?.jsonArray?.map { it.jsonPrimitive.content } ?: listOf("head", "torso", "hands", "legs")
            val rules = o["rules"]?.jsonArray?.map { r ->
                val ro = r.jsonObject
                ClothingRule(
                    ro["where"]?.jsonPrimitive?.content ?: "", ro["what"]?.jsonPrimitive?.content ?: "",
                    ro["minF"]?.jsonPrimitive?.doubleOrNull, ro["maxF"]?.jsonPrimitive?.doubleOrNull,
                    ro["condition"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
                )
            } ?: emptyList()
            val p = ClothingProfile(name, o["titleRegex"]?.jsonPrimitive?.content ?: "", o["tempOffsetF"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                o["isRun"]?.jsonPrimitive?.booleanOrNull ?: false, areas, rules)
            p.regexProblem()?.let { errors += it }
            for (r in rules) r.problem(areas)?.let { errors += "profile '$name': $it" }
            out += p
        } catch (e: Exception) { errors += "profile #${i + 1}: ${e.message?.lineSequence()?.first()}" }
        if (out.count { it.isRun } > 1) errors += "only one profile may have isRun=true"
        return ProfileImport(out, errors)
    }
}
