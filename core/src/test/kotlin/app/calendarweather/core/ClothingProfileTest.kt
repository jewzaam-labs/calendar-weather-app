package app.calendarweather.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ClothingProfileTest {
    private fun hour(rel: Double, raw: String = "") =
        HourWeather(50, rel, 40, 3.0, 10, 20, raw, getConditionsFor(raw), "", "day", "7:15", "16:30")

    private val bike = ClothingProfile(
        "Bike", "bike|cycl", tempOffsetF = -8.0, areas = listOf("head", "torso", "hands", "legs", "feet"),
        rules = DEFAULT_RUN_PROFILE.rules + ClothingRule("feet", "shoe covers", maxF = 45.0),
    )

    /** Seed rows copied from the owner's sheet cells (Rules clothing, rows 2-17) at relative temps around every boundary. */
    @Test fun runSeedMatchesOldSheetOnBoundaries() {
        fun items(rel: Double, raw: String = "") = getClothingFor(listOf(hour(rel, raw)), DEFAULT_RUN_PROFILE)[0].mapValues { it.value.joinToString("+") }
        assertEquals(mapOf("head" to "heavy hat+ear covering", "torso" to "heavy jacket", "hands" to "heavy mittens+warmers", "legs" to "tights"), items(10.0))
        assertEquals(mapOf("head" to "ear covering", "torso" to "light jacket", "hands" to "light mittens", "legs" to "tights"), items(30.0))
        assertEquals(mapOf("head" to "ear covering", "torso" to "long sleeves", "hands" to "light mittens", "legs" to "long pants"), items(35.0 + 0.0).let { it })
        assertEquals(mapOf("torso" to "short sleeves", "hands" to "gloves", "legs" to "shorts"), items(50.0))
        assertEquals(mapOf("torso" to "singlet", "legs" to "shorts"), items(65.0))
        assertEquals("visor / hat", items(70.0, "rain")["head"])
        assertEquals("visor / hat", items(70.0, "thunderstorm")["head"])
        assertNull(items(70.0)["head"])
    }

    @Test fun bikeOffsetShiftsSelectionToHeavierGloves() {
        val w = listOf(hour(48.0))
        assertEquals(listOf("gloves"), getClothingFor(w, DEFAULT_RUN_PROFILE)[0]["hands"])
        assertEquals(listOf("light mittens"), getClothingFor(w, bike)[0]["hands"]) // 48 - 8 = 40
        val cold = listOf(hour(38.0))
        assertEquals(listOf("light mittens"), getClothingFor(cold, DEFAULT_RUN_PROFILE)[0]["hands"])
        assertEquals(listOf("heavy mittens"), getClothingFor(cold, bike.copy(tempOffsetF = -9.0))[0]["hands"]) // 29
    }

    @Test fun offsetAppliesBeforeMatchingAndKeepsDisplayedValue() {
        val h = hour(52.0)
        getClothingFor(listOf(h), bike)
        assertEquals(52.0, h.relativeTempF)
    }

    @Test fun firstMatchWins() {
        val a = ClothingProfile("A", "ride", rules = listOf(ClothingRule("head", "a-hat")))
        val b = ClothingProfile("B", "ride|bike", rules = listOf(ClothingRule("head", "b-hat")))
        assertEquals("A", matchProfile(listOf(a, b), "Group Ride")!!.name)
        assertEquals("B", matchProfile(listOf(a, b), "Bike to work")!!.name)
        assertEquals("B", matchProfile(listOf(b, a), "Group Ride")!!.name)
    }

    @Test fun regexMissMeansNoClothing() {
        assertNull(matchProfile(listOf(DEFAULT_RUN_PROFILE, bike), "Dentist"))
        assertNotNull(matchProfile(listOf(DEFAULT_RUN_PROFILE), "MARATHON training")) // case insensitive
    }

    @Test fun badRegexProfileNeverMatches() {
        assertNull(matchProfile(listOf(ClothingProfile("bad", "([")), "anything"))
    }

    @Test fun blankMinAndMaxAreOpenEnded() {
        val p = ClothingProfile("P", "x", rules = listOf(
            ClothingRule("head", "always"), ClothingRule("head", "cold", maxF = 0.0), ClothingRule("head", "hot", minF = 90.0)))
        assertEquals(listOf("always"), getClothingFor(listOf(hour(50.0)), p)[0]["head"])
        assertEquals(listOf("always", "cold"), getClothingFor(listOf(hour(-40.0)), p)[0]["head"])
        assertEquals(listOf("always", "hot"), getClothingFor(listOf(hour(120.0)), p)[0]["head"])
    }

    @Test fun badRuleIsSkippedAndLogged() {
        val p = ClothingProfile("P", "x", rules = listOf(
            ClothingRule("head", "inverted", minF = 50.0, maxF = 10.0),
            ClothingRule("head", "flagless", condition = "is_sunny"),
            ClothingRule("elbow", "pad"),
            ClothingRule("head", "ok")))
        val log = mutableListOf<String>()
        assertEquals(mapOf("head" to listOf("ok")), getClothingFor(listOf(hour(30.0)), p) { log += it }[0])
        assertEquals(3, log.size)
    }

    @Test fun descriptionUsesProfileAreasAndLabelFallback() {
        val s = clothingDescription(getClothingFor(listOf(hour(30.0)), bike.copy(tempOffsetF = 0.0)), bike.areas)
        assertTrue(s.contains("<strong>🧢</strong>: ear covering<br>"), s)
        assertTrue(s.contains("<strong>feet</strong>: shoe covers<br>"), s)
    }

    @Test fun jsonRoundTrip() {
        val r = ClothingJson.import(ClothingJson.export(listOf(DEFAULT_RUN_PROFILE, bike)))
        assertTrue(r.errors.isEmpty(), r.errors.toString())
        assertEquals(listOf(DEFAULT_RUN_PROFILE, bike), r.profiles)
    }

    @Test fun importReportsBadRegexMinMaxAndCondition() {
        val json = """{"profiles":[{"name":"X","titleRegex":"([","areas":["head"],"rules":[
          {"where":"head","what":"a","minF":50,"maxF":10},{"where":"head","what":"b","condition":"is_sunny"}]}]}"""
        val r = ClothingJson.import(json)
        assertEquals(3, r.errors.size, r.errors.toString())
        assertTrue(r.errors.any { it.contains("bad regex") } && r.errors.any { it.contains("greater than max") } && r.errors.any { it.contains("unknown condition") })
    }

    @Test fun backupIsKeptOnlyFromStoredTextWithProblems() {
        val bad = """{"profiles":[{"name":"X","titleRegex":"([","rules":[]}]}"""
        val clean = ClothingJson.export(listOf(DEFAULT_RUN_PROFILE))
        // first overwrite of broken stored text: it becomes the backup
        val b1 = ClothingJson.backupToKeep(bad, "")
        assertEquals(bad, b1)
        // the next overwrite sees clean stored text (the earlier save): the backup must survive
        assertEquals(bad, ClothingJson.backupToKeep(clean, b1))
        // clean text and no backup stays empty
        assertEquals("", ClothingJson.backupToKeep(clean, ""))
        // a newer broken text replaces the older backup
        val bad2 = """{"profiles":[{"name":"Y","titleRegex":"(("}]}"""
        assertEquals(bad2, ClothingJson.backupToKeep(bad2, b1))
    }

    @Test fun importRejectsGarbageAndSecondRunProfile() {
        assertEquals(1, ClothingJson.import("nope").errors.size)
        assertEquals(1, ClothingJson.import("""{"profiles":[{"name":"A","titleRegex":"a","isRun":true},{"name":"B","titleRegex":"b","isRun":true}]}""").errors.size)
    }
}
