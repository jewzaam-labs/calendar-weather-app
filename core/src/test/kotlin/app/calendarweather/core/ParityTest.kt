package app.calendarweather.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Cases worked out by hand from the old .gs sources (api_weather_general.gs, clothing.gs, weather.gs, calendar.gs). */
class ParityTest {
    private fun hour(rel: Double, emoji: String, raw: String = "clear", temp: Int = 50, wind: Double = 3.0) =
        HourWeather(temp, rel, 40, wind, 10, 20, raw, getConditionsFor(raw), emoji, "day", "7:15", "16:30")

    @Test fun conditionsPlainWords() {
        assertEquals(Conditions(isRain = true), getConditionsFor("rain"))
        assertEquals(Conditions(isRain = true, isLight = true), getConditionsFor("light drizzle"))
        assertEquals(Conditions(isCloudy = true), getConditionsFor("overcast"))
        assertEquals(Conditions(isCloudy = true, isLight = true), getConditionsFor("partial clouds"))
        assertEquals(Conditions(isSnow = true), getConditionsFor("snow"))
        assertEquals(Conditions(isRain = true, isHeavy = true), getConditionsFor("heavy squalls"))
        assertEquals(Conditions(), getConditionsFor(""))
    }

    @Test fun conditionsChanceAndSlight() {
        val c = getConditionsFor("slight chance light rain")
        assertTrue(c.isSlight && c.isChance && c.isLight && c.isRain)
        assertTrue(getConditionsFor("likely rain").isChance)
        assertTrue(getConditionsFor("isolated thunderstorm").isThunderstorm)
    }

    @Test fun conditionsAndSplitKeepsLastSegmentModifiers() {
        // "chance snow and rain": modifiers come from the last segment, kinds accumulate
        val c = getConditionsFor("chance snow and rain")
        assertTrue(c.isSnow && c.isRain)
        assertFalse(c.isChance)
    }

    @Test fun conditionsThunderstormStopsSegmentWalk() {
        val c = getConditionsFor("thunderstorm and heavy rain")
        assertTrue(c.isThunderstorm)
        assertFalse(c.isRain)
    }

    @Test fun relativeTemperature() {
        val clear = Conditions()
        assertEquals(55.0, relativeTemperature(50, 5.0, "day", clear))          // 50 - 5 + 10
        assertEquals(45.0, relativeTemperature(50, 5.0, "night", clear))
        assertEquals(50.0, relativeTemperature(50, 5.0, "dawn", clear))         // +5
        assertEquals(41.0, relativeTemperature(50, 20.0, "night", clear))        // wind drop capped at 9
        assertEquals(43.0, relativeTemperature(50, 0.0, "day", Conditions(isRain = true)))          // -7, wet: no sun bonus
        assertEquals(46.0, relativeTemperature(50, 0.0, "day", Conditions(isRain = true, isLight = true))) // -4
        assertEquals(40.0, relativeTemperature(50, 0.0, "day", Conditions(isRain = true, isHeavy = true))) // -10
        assertEquals(47.0, relativeTemperature(50, 0.0, "day", Conditions(isRain = true, isChance = true))) // -3
        assertEquals(40.0, relativeTemperature(50, 0.0, "day", Conditions(isThunderstorm = true)))
        assertEquals(46.0, relativeTemperature(50, 0.0, "day", Conditions(isThunderstorm = true, isChance = true)))
        assertEquals(47.0, relativeTemperature(50, 0.0, "day", Conditions(isSnow = true)))
        assertEquals(60.0, relativeTemperature(50, 0.0, "day", Conditions(isRain = true, isSlight = true)))  // slight chance: no wet adjustment, clear-day bonus applies
        assertEquals(52.0, relativeTemperature(50, 0.0, "day", Conditions(isCloudy = true)))                  // overcast +2
        assertEquals(55.0, relativeTemperature(50, 0.0, "day", Conditions(isCloudy = true, isLight = true))) // partly +5
        assertEquals(52.0, relativeTemperature(50, 0.0, "dusk", Conditions(isCloudy = true, isLight = true)))
    }

    @Test fun emojis() {
        fun e(raw: String, wind: Double? = 0.0, dew: Int? = 40) = getEmojis(getConditionsFor(raw), wind, dew, 9, 70)
        assertEquals("😎", e("clear"))
        assertEquals("😎🌬", e("clear", 10.0))
        assertEquals("😎", e("clear", 9.0))          // windy only above LIGHT_WIND_MAX
        assertEquals("😎💦", e("clear", 0.0, 70))    // humid at the minimum
        assertEquals("🌫", e("overcast"))
        assertEquals("🌤", e("partial clouds"))
        assertEquals("☔", e("rain"))
        assertEquals("☔", e("light rain"))
        assertEquals("🌨", e("heavy rain"))
        assertEquals("❄", e("snow"))
        assertEquals("⚡", e("thunderstorm"))
        assertEquals("❓☔", e("chance light rain"))
        assertEquals("❓❓☔", e("slight chance light rain"))
    }

    @Test fun clothingRulesEdges() {
        fun rel(r: Double, raw: String = "") = getClothingFor(listOf(hour(r, "", raw)), DEFAULT_RUN_PROFILE)[0]
        val cold = rel(30.0)
        assertEquals(listOf("ear covering"), cold["head"])
        assertEquals(listOf("light jacket"), cold["torso"])
        assertEquals(listOf("light mittens"), cold["hands"])     // min inclusive: 30 <= 30
        assertEquals(listOf("tights"), cold["legs"])
        val warm = rel(70.0)
        assertNull(warm["head"]); assertNull(warm["hands"])
        assertEquals(listOf("singlet"), warm["torso"]); assertEquals(listOf("shorts"), warm["legs"])
        assertEquals(listOf("short sleeves"), rel(50.0)["torso"])   // 50 belongs to [50,65), not long sleeves
        assertEquals(listOf("heavy hat", "ear covering"), rel(20.0)["head"])
        assertEquals(listOf("heavy jacket"), rel(19.0)["torso"])
        assertEquals(listOf("heavy mittens", "warmers"), rel(24.0)["hands"])
        assertEquals(listOf("ear covering", "visor / hat"), rel(37.0, "rain")["head"])
        assertEquals(listOf("visor / hat"), rel(60.0, "thunderstorm")["head"])
    }

    @Test fun titleFormatAndTransitions() {
        val a = hour(55.4, "😎"); val b = hour(60.0, "😎"); val c = hour(61.0, "☔")
        assertEquals("🔥55F😎", weatherTitle(listOf(a, b)))
        // transition reuses the first hour's temperature, as the old script did
        assertEquals("🔥55F😎🔥55F➡☔", weatherTitle(listOf(a, b, c)))
        assertEquals(56L, jsRound(55.5)); assertEquals(-55L, jsRound(-55.5))
    }

    @Test fun descriptionFormat() {
        val a = hour(55.0, "😎", temp = 50); val b = hour(52.5, "😎", temp = 52)
        val d = weatherDescription(listOf(a, b), "http://x/l.html", false)
        assertTrue(d.startsWith("<strong>🌡</strong>: 50 F ➡ 52 F<br><strong>🔥</strong>: 55 F ➡ 52.5 F<br>"), d)
        assertTrue(d.contains("<strong>🌞</strong>: day ➡ day<br>"))     // transitions are not de-duplicated for weather
        assertTrue(d.contains("<strong>🌄</strong>: 7:15<br><strong>🌛</strong>: 16:30<br>"))
        assertTrue(d.endsWith("<br><a href=\"http://x/l.html\">Legend</a>"))
        assertFalse(weatherDescription(listOf(a, b), "", false).contains("Legend"))
    }

    @Test fun clothingDescriptionDedupesAndJoinsWithComma() {
        val w = listOf(hour(30.0, ""), hour(30.0, ""), hour(55.0, ""))
        val s = clothingDescription(getClothingFor(w, DEFAULT_RUN_PROFILE))
        assertTrue(s.startsWith("<strong>🧢</strong>: ear covering<br>"), s)   // unchanged hour 2 skipped; hour 3 has no head item
        assertTrue(s.contains("<strong>👕</strong>: light jacket ➡ short sleeves<br><strong>🧤</strong>: light mittens<br>"), s)
        assertTrue(s.contains("<strong>👖</strong>: tights ➡ shorts<br>"), s)
        assertEquals("heavy hat,ear covering", descriptionData(listOf(listOf("heavy hat", "ear covering")), "head", null, true, true) { l, _ -> l.joinToString(",") }.substringAfter(": ").substringBefore("<"))
    }

    @Test fun wmoMapping() {
        fun c(code: Int) = getConditionsFor(wmoToCondition(code))
        assertEquals(Conditions(), c(0)); assertEquals(Conditions(), c(1))
        assertEquals(Conditions(isCloudy = true, isLight = true), c(2))
        assertEquals(Conditions(isCloudy = true), c(3))
        assertEquals(Conditions(isCloudy = true), c(45))
        assertEquals(Conditions(isRain = true, isLight = true), c(53))
        assertEquals(Conditions(isRain = true, isLight = true), c(61))
        assertEquals(Conditions(isRain = true), c(63))
        assertEquals(Conditions(isRain = true, isHeavy = true), c(65))
        assertEquals(Conditions(isRain = true, isHeavy = true), c(82))
        assertEquals(Conditions(isSnow = true, isLight = true), c(71))
        assertEquals(Conditions(isSnow = true), c(73))
        assertEquals(Conditions(isSnow = true, isHeavy = true), c(75))
        assertEquals(Conditions(isSnow = true, isHeavy = true), c(86))
        assertEquals(Conditions(isThunderstorm = true), c(95))
        assertEquals(Conditions(isThunderstorm = true), c(99))
    }
}
