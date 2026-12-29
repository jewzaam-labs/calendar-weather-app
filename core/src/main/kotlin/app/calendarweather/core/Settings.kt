package app.calendarweather.core

import java.time.ZoneId

data class Settings(
    val mainCalendars: List<String> = emptyList(),
    val runCalendar: String = "Exercise",
    val astronomyCalendar: String = "Astronomy",
    val outsideColor: String = "7",
    val soccerTitle: String = "SOCCER",
    val raceTitle: String = "RACE",
    val profiles: List<ClothingProfile> = listOf(DEFAULT_RUN_PROFILE),
    val delimiterTitle: String = "|",
    val delimiterDesc: String = "---",
    val delimiterTitleError: String = "|❌",
    val delimiterDescError: String = "---❌",
    val sunriseLengthMin: Int = 30,
    val sunsetLengthMin: Int = 30,
    val humidDewpointMin: Int = 70,
    val lightWindMax: Int = 9,
    val defaultLocation: Coordinates? = null,
    /** Insertion ordered: later matches win, as in the old Locations sheet. */
    val locationOverrides: Map<String, Coordinates> = emptyMap(),
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Optional link to a legend page; no link is added when blank. */
    val legendUrl: String = "",
)
