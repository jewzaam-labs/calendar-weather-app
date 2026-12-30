package app.calendarweather.core

import java.time.Instant
import java.time.ZoneId

class FixedClock(var t: Instant) : Clock { override fun now() = t }

/** Hourly points from [from] for [hours] hours, every one with the same values. */
class FlatProvider(
    private val from: Instant, private val hours: Int = 72, private val tempC: Double = 10.0,
    private val condition: String = "clear", var fail: Boolean = false,
) : WeatherProvider {
    override val name = "flat"
    var fetches = 0
    override fun covers(lat: Double, lon: Double) = true
    override fun fetch(lat: Double, lon: Double): List<HourlyPoint> {
        fetches++
        if (fail) throw ProviderException("boom")
        return (0 until hours).map { HourlyPoint(from.epochSecond + it * 3600L, tempC = tempC, windKmh = 8.0, condition = condition) }
    }
}

/** A calendar server in memory. Every mutation (including our own updates) bumps a version, like Google does. */
class FakeGateway(private val clock: Clock) : CalendarGateway {
    val calendars = mutableMapOf<String, String>() // name (lower) -> id
    val events = mutableMapOf<String, CalEvent>()  // key calId|eventId
    private val changedAt = mutableMapOf<String, Int>()
    private var version = 0
    val updates = mutableListOf<Triple<String, String, String>>() // eventId, title, description
    val syncCalls = mutableListOf<String?>()
    val validTokens = mutableSetOf<String>()
    val failUpdatesFor = mutableSetOf<String>()
    val otherSeen = mutableMapOf<String, List<Reminder>>()
    var failCalendarLookup = false
    var updateAttempts = 0

    private fun key(c: String, id: String) = "$c|$id"
    fun addCalendar(name: String, id: String) { calendars[name.lowercase()] = id }
    fun put(e: CalEvent) { events[key(e.calendarId, e.id)] = e; changedAt[key(e.calendarId, e.id)] = ++version }
    fun change(calId: String, id: String, f: (CalEvent) -> CalEvent) = put(f(events[key(calId, id)]!!))
    fun delete(calId: String, id: String) { put(events[key(calId, id)]!!.copy(cancelled = true)) }
    fun invalidateTokens() = validTokens.clear()

    override fun calendarIdByName(name: String): String? {
        if (failCalendarLookup) throw java.io.IOException("lookup failed")
        return calendars[name.lowercase()]
    }

    override fun listEvents(calendarId: String, from: Instant, to: Instant) =
        events.values.filter { it.calendarId == calendarId && !it.cancelled && it.end > from && it.start < to }

    override fun sync(calendarId: String, syncToken: String?, timeMin: Instant, timeMax: Instant): SyncResult {
        syncCalls += syncToken
        val since = if (syncToken == null) 0 else {
            if (syncToken !in validTokens) throw SyncGoneException()
            syncToken.substringAfter(":v").toInt()
        }
        val items = events.entries.filter { it.value.calendarId == calendarId && changedAt[it.key]!! > since }
            .filter { syncToken != null || (!it.value.cancelled && it.value.end > timeMin && it.value.start < timeMax) }
            .map { it.value }
        return SyncResult(items, "$calendarId:v$version".also { validTokens += it })
    }

    override fun update(calendarId: String, eventId: String, title: String, description: String, reminders: List<Int>?, otherReminders: List<Reminder>) {
        otherSeen[eventId] = otherReminders
        updateAttempts++
        if (eventId in failUpdatesFor) throw java.io.IOException("write failed for $eventId")
        updates += Triple(eventId, title, description)
        val e = events[key(calendarId, eventId)]!!
        put(e.copy(title = title, description = description, popupReminders = reminders ?: e.popupReminders))
    }
}
