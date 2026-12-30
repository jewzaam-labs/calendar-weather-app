package app.calendarweather.core

import java.time.Instant

data class Reminder(val method: String, val minutes: Int)

data class CalEvent(
    val id: String,
    val calendarId: String,
    val title: String,
    val description: String,
    val location: String,
    val start: Instant,
    val end: Instant,
    val colorId: String?,
    /** False when the signed-in user declined (old was_accepted). */
    val accepted: Boolean,
    val popupReminders: List<Int>,
    val cancelled: Boolean = false,
    /** Reminder overrides that are not popups (for example email). A reminder patch must carry them through. */
    val otherReminders: List<Reminder> = emptyList(),
)

/** Calendar ids are account identifiers (the primary calendar's id is an email): logs get this short label instead. */
fun calendarLabel(kind: CalKind, id: String): String {
    val h = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(3).joinToString("") { "%02x".format(it) }
    return "${kind.name.lowercase()}-$h"
}

class SyncResult(val events: List<CalEvent>, val nextSyncToken: String)

/** Thrown by a gateway when Google answers HTTP 410 for a sync token. */
class SyncGoneException : Exception("sync token expired")

interface CalendarGateway {
    /** Case-insensitive name lookup (old getCalendarsByName); null if none. */
    fun calendarIdByName(name: String): String?
    /** Events overlapping [from, to), recurring events expanded. */
    fun listEvents(calendarId: String, from: Instant, to: Instant): List<CalEvent>
    /**
     * Events.list with singleEvents=true, all pages read, returning the token from the last page.
     * With [syncToken] null this is a full sync restricted to [timeMin, timeMax); otherwise only the token is sent.
     * Deleted events come back as cancelled. Throws [SyncGoneException] on HTTP 410.
     */
    fun sync(calendarId: String, syncToken: String?, timeMin: Instant, timeMax: Instant): SyncResult
    /** Patch title and description, and the popup reminders when [reminders] is not null ([otherReminders] are kept as they were). */
    fun update(calendarId: String, eventId: String, title: String, description: String, reminders: List<Int>?, otherReminders: List<Reminder> = emptyList())
}
