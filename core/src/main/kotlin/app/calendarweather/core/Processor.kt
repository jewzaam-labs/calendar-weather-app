package app.calendarweather.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.floor
import kotlin.math.max

enum class CalKind { MAIN, RUN, ASTRONOMY }

class EventProcessor(
    private val gw: CalendarGateway,
    private val forecasts: ForecastService,
    private val locator: LocationResolver,
    private val settings: Settings,
    private val clock: Clock,
    private val store: StateStore,
    private val log: (String) -> Unit = {},
    /** Per-run intent: ignore cached forecasts. Processors are built per run, so nothing is shared. */
    private val forceRefresh: Boolean = false,
) {
    private val problemList = mutableListOf<String>()
    private val forced = mutableSetOf<String>()       // locations already force-fetched in this run
    private val astroFailed = mutableSetOf<String>()  // per-run negative cache, not persisted

    /** Failures that were isolated to one event or provider during this processor's life; a run with any is partial. */
    val problems: List<String> get() = synchronized(problemList) { problemList.toList() }

    fun recordProblem(msg: String) { log("PROBLEM: $msg"); synchronized(problemList) { problemList += msg } }

    companion object {
        /** In-process stand-in for the old LockService: overlapping runs abort. */
        val lock = ReentrantLock()
        const val HORIZON_DAYS = 6L
        fun fpKey(calId: String, eventId: String) = "fp|$calId|$eventId"
    }

    /** Case-insensitive substring test; a blank needle matches nothing (it would match every title). */
    private fun titleHas(title: String, needle: String) = needle.isNotBlank() && title.uppercase().contains(needle.uppercase())

    fun baseTitle(e: CalEvent) = e.title.split(settings.delimiterTitle)[0].trim()

    fun qualifies(kind: CalKind, e: CalEvent): Boolean = when (kind) {
        CalKind.MAIN -> e.colorId == settings.outsideColor || titleHas(baseTitle(e), settings.soccerTitle)
        else -> true
    }

    fun fingerprint(kind: CalKind, e: CalEvent) =
        "${e.location}|${e.start.epochSecond}|${e.end.epochSecond}|${e.colorId ?: ""}|${qualifies(kind, e)}"

    /** Old can_process: the start hour (minutes and seconds dropped) must not be in the past. */
    fun canProcess(e: CalEvent): Boolean {
        // forecast hours are on UTC hours, so truncate in UTC (zones with :30 or :45 offsets differ from local hours)
        val x = e.start.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
        return !clock.now().isAfter(x)
    }

    fun calendars(): List<Pair<String, CalKind>> {
        val out = mutableListOf<Pair<String, CalKind>>()
        for (n in settings.mainCalendars) gw.calendarIdByName(n)?.let { out += it to CalKind.MAIN } ?: recordProblem("calendar not found: $n")
        gw.calendarIdByName(settings.runCalendar)?.let { out += it to CalKind.RUN } ?: recordProblem("calendar not found: ${settings.runCalendar}")
        gw.calendarIdByName(settings.astronomyCalendar)?.let { out += it to CalKind.ASTRONOMY } ?: recordProblem("calendar not found: ${settings.astronomyCalendar}")
        return out
    }

    /** Old process_events(days_from_today): window is [target-1h, target+24h]. Aborts when another run holds the lock. */
    fun processDay(daysFromToday: Int) {
        if (!lock.tryLock()) { recordProblem("another run is active, skipped process_events($daysFromToday)"); return }
        try {
            val target = clock.now().plus(Duration.ofDays(daysFromToday.toLong()))
            for ((id, kind) in calendars()) {
                try {
                    for (e in gw.listEvents(id, target.minus(Duration.ofHours(1)), target.plus(Duration.ofHours(24)))) {
                        if (e.cancelled || !qualifies(kind, e)) continue
                        try { processEvent(kind, e) } catch (ex: Exception) { recordProblem("event ${e.id} on ${calendarLabel(kind, id)}: ${ex.describe()}") }
                    }
                } catch (ex: Exception) { recordProblem("listing calendar ${calendarLabel(kind, id)}: ${ex.describe()}") }
            }
        } finally { lock.unlock() }
    }

    fun processDays(days: List<Int>) = days.forEach { processDay(it) }

    fun processEvent(kind: CalKind, e: CalEvent) {
        val base = baseTitle(e)
        // first matching profile wins; like the old code, clothing needs the event to be accepted
        val profile = matchProfile(settings.profiles, base, log)?.takeIf { e.accepted }
        val foundRun = profile?.isRun == true
        val foundRace = foundRun && titleHas(base, settings.raceTitle)
        if (!canProcess(e)) return
        try {
            if (foundRun && gw.calendarIdByName(settings.runCalendar) == null)
                throw ConfigException("No calendar named '${settings.runCalendar}' found.")
            val weather = hoursFor(kind, e)
            if (weather.isEmpty()) {
                // nothing is written, so no fingerprint either; the run is partial
                recordProblem("no forecast data for event ${e.id} (start hour missing from the forecast or no temperature)")
                return
            }
            val title = weatherTitle(weather)
            var desc = weatherDescription(weather, settings.legendUrl, kind == CalKind.ASTRONOMY && weather.any { it.seeing != null || it.transparency != null })
            var reminders: List<Int>? = null
            if (foundRun) reminders = runReminders(e, foundRace).takeIf { it.sorted() != e.popupReminders.sorted() }
            if (profile != null) desc += "\n${settings.delimiterDesc}\n" +
                clothingDescription(getClothingFor(weather, profile, log), profile.areas)
            desc += "\n${settings.delimiterDesc}\nUpdated: ${stamp()}"
            val t = e.title.split(settings.delimiterTitle)[0].trim() + settings.delimiterTitle + title
            val d = e.description.split(settings.delimiterDesc)[0].trim() + "\n${settings.delimiterDesc}\n" + desc
            gw.update(e.calendarId, e.id, t, d, reminders, e.otherReminders)
            // remembered only after the write succeeded, so a failed write is retried on the next change
            store.put(fpKey(e.calendarId, e.id), fingerprint(kind, e))
        } catch (ex: Exception) {
            recordProblem("event ${e.id}: ${ex.describe()}")
            var t = e.title.split(settings.delimiterTitleError)[0].trim() + settings.delimiterTitleError
            var d = e.description.split(settings.delimiterDescError)[0].trim() + settings.delimiterDescError
            d += "\nError At: ${stamp()}\n${safeErrorText(ex)}"
            if (e.location.isBlank()) { t += Emoji.get("misc", "location"); d += "\nMissing location!" }
            gw.update(e.calendarId, e.id, t, d, null)
            store.put(fpKey(e.calendarId, e.id), fingerprint(kind, e))
        }
    }

    /** Old save_run_reminders_for: 5 min, 60 min, and 19:00 the day before; races add a reminder 2 days earlier. */
    fun runReminders(e: CalEvent, race: Boolean): List<Int> {
        val s = e.start.atZone(settings.zone)
        val last = s.hour * 60 + 5 * 60 + s.minute
        return mutableListOf(5, 60, last).also { if (race) it += last + 24 * 60 * 2 }
    }

    private fun stamp(): String = ZonedDateTime.ofInstant(clock.now(), settings.zone)
        .format(DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT'xx '('zzzz')'", Locale.ENGLISH))

    private fun hm(i: Instant?): String =
        if (i == null) "unknown" else i.atZone(settings.zone).let { "${it.hour}:${"%02d".format(it.minute)}" }

    /** Port of weatherservice_get_forecast. */
    fun hoursFor(kind: CalKind, e: CalEvent): List<HourWeather> {
        val coords = locator.resolve(e.location) ?: settings.defaultLocation?.also {
            log("location of event ${e.id} not resolved, using the default location")
        } ?: throw ConfigException("Location not resolved and no default location set")
        val key = forecasts.key(coords)
        // force means "refresh once per run": later events at the same location reuse the fresh entry
        val series = forecasts.forecast(coords, forceRefresh && forced.add(key), log)
        val startHour = e.start.truncatedTo(java.time.temporal.ChronoUnit.HOURS).epochSecond
        val count = max(1, floor((e.end.epochSecond - e.start.epochSecond) / 3600.0).toInt())
        val idx = series.points.indexOfFirst { it.epochSec == startHour }
        if (idx < 0) return emptyList()
        // hours past the end of the forecast are dropped (the old script failed), as are hours without a temperature
        val pts = series.points.subList(idx, minOf(series.points.size, idx + count)).filter { it.tempC != null }
        // each hour is classified against the sun times of its own solar date (overnight events cross a dawn)
        val sunByDate = HashMap<java.time.LocalDate, SunTimes>()
        fun sunAt(t: Instant) = SunCalc.solarDateOf(t, coords.lon).let { d -> sunByDate.getOrPut(d) { SunCalc.compute(coords.lat, coords.lon, d) } }
        val startOffset = e.start.epochSecond - startHour
        val astro = if (kind == CalKind.ASTRONOMY) astroFor(coords, key) else null
        return pts.mapIndexed { i, p ->
            val hourInstant = Instant.ofEpochSecond(p.epochSec + startOffset) // the event's own minute offset, as the old start + i hours
            val sun = sunAt(hourInstant)
            val tod = timeOfDay(sun, hourInstant)
            val conditions = getConditionsFor(p.condition ?: "")
            val tempF = floor(cToF(p.tempC!!)).toInt()
            val wind = p.windKmh?.let { floor(it / 1.60934 * 10) / 10 }
            val dew = p.dewPointC?.let { floor(cToF(it)).toInt() }
            val a = astro?.minByOrNull { Math.abs(it.epochSec - p.epochSec) }?.takeIf { Math.abs(it.epochSec - p.epochSec) <= 2 * 3600 }
            HourWeather(
                tempF = tempF,
                relativeTempF = relativeTemperature(tempF, wind, tod, conditions),
                dewpointF = dew,
                windMph = wind,
                chanceOfRain = p.precipProbability?.let { floor(it).toInt() },
                cloudCover = p.cloudCover?.let { floor(it).toInt() },
                conditionRaw = p.condition,
                conditions = conditions,
                emoji = if (p.condition != null) getEmojis(conditions, wind, dew, settings.lightWindMax, settings.humidDewpointMin) else null,
                timeOfDay = tod,
                sunrise = hm(sun.sunrise),
                sunset = hm(sun.sunset),
                seeing = a?.seeing,
                transparency = a?.transparency,
            )
        }
    }

    /** 7Timer is optional: one failure is recorded once per location and run, and the provider is not asked again. */
    private fun astroFor(c: Coordinates, key: String): List<AstroPoint>? {
        if (key in astroFailed) return null
        return try { forecasts.astroStrict(c, forceRefresh && forced.add("astro|$key"), log) }
        catch (e: Exception) {
            astroFailed += key
            recordProblem("seeing and transparency unavailable, 7Timer failed: ${e.describe()}")
            null
        }
    }

    private fun timeOfDay(sun: SunTimes, t: Instant): String? {
        val rise = sun.sunrise ?: return null
        val set = sun.sunset ?: return null
        val dawn = rise.minus(Duration.ofMinutes(settings.sunriseLengthMin.toLong()))
        val dusk = set.plus(Duration.ofMinutes(settings.sunsetLengthMin.toLong()))
        return when {
            t < dawn -> "night"
            t < rise -> "dawn"
            t < set -> "day"
            t < dusk -> "dusk"
            else -> "night"
        }
    }
}
