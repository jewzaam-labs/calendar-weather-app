package app.calendarweather.android

import app.calendarweather.core.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ApiException(val code: Int, message: String) : IOException(message)

/** Google Calendar REST v3 over OkHttp. Not exercised against the real service by the unit tests. */
class GoogleCalendarGateway(private val token: String, private val zone: ZoneId) : CalendarGateway {
    private val base = "https://www.googleapis.com/calendar/v3"
    private var calendars: Map<String, String>? = null

    private fun call(req: Request): JsonObject = okHttp.newCall(req).execute().use { r ->
        val body = r.body.string()
        if (!r.isSuccessful) throw ApiException(r.code, "Calendar API HTTP ${r.code}: ${body.take(200)}")
        if (body.isEmpty()) JsonObject(emptyMap()) else Json.parseToJsonElement(body).jsonObject
    }

    private fun get(url: okhttp3.HttpUrl) = call(Request.Builder().url(url).header("Authorization", "Bearer $token").build())

    override fun calendarIdByName(name: String): String? {
        if (calendars == null) {
            val m = linkedMapOf<String, String>()
            var page: String? = null
            do {
                val u = "$base/users/me/calendarList".toHttpUrl().newBuilder().apply { page?.let { addQueryParameter("pageToken", it) } }.build()
                val o = get(u)
                for (c in o["items"]?.jsonArray ?: JsonArray(emptyList())) {
                    val c0 = c.jsonObject
                    val n = (c0["summaryOverride"] ?: c0["summary"])?.jsonPrimitive?.content ?: continue
                    m.putIfAbsent(n.lowercase(), c0["id"]!!.jsonPrimitive.content)
                }
                page = o["nextPageToken"]?.jsonPrimitive?.content
            } while (page != null)
            calendars = m
        }
        return calendars!![name.lowercase()]
    }

    private fun events(calId: String, build: okhttp3.HttpUrl.Builder.() -> Unit): Pair<List<CalEvent>, String?> {
        val all = mutableListOf<CalEvent>()
        var page: String? = null
        var token: String?
        do {
            val u = "$base/calendars/${java.net.URLEncoder.encode(calId, "UTF-8")}/events".toHttpUrl().newBuilder().apply {
                addQueryParameter("singleEvents", "true"); addQueryParameter("maxResults", "250")
                build(); page?.let { addQueryParameter("pageToken", it) }
            }.build()
            val o = get(u)
            for (e in o["items"]?.jsonArray ?: JsonArray(emptyList())) all += parse(calId, e.jsonObject)
            page = o["nextPageToken"]?.jsonPrimitive?.content
            token = o["nextSyncToken"]?.jsonPrimitive?.content // only on the last page
        } while (page != null)
        return all to token
    }

    override fun listEvents(calendarId: String, from: Instant, to: Instant) =
        events(calendarId) {
            addQueryParameter("timeMin", from.toString()); addQueryParameter("timeMax", to.toString())
        }.first.filter { !it.cancelled }

    override fun sync(calendarId: String, syncToken: String?, timeMin: Instant, timeMax: Instant): SyncResult {
        val (items, next) = try {
            events(calendarId) {
                if (syncToken != null) addQueryParameter("syncToken", syncToken)
                else { addQueryParameter("timeMin", timeMin.toString()); addQueryParameter("timeMax", timeMax.toString()) }
            }
        } catch (e: ApiException) {
            // 410 means the sync token is gone; it is meaningful only for the sync list call
            if (e.code == 410 && syncToken != null) throw SyncGoneException() else throw e
        }
        return SyncResult(items, next ?: throw IOException("No nextSyncToken in response"))
    }

    override fun update(calendarId: String, eventId: String, title: String, description: String, reminders: List<Int>?, otherReminders: List<Reminder>) {
        val body = buildJsonObject {
            put("summary", title); put("description", description)
            if (reminders != null) putJsonObject("reminders") {
                put("useDefault", false)
                putJsonArray("overrides") {
                    reminders.forEach { add(buildJsonObject { put("method", "popup"); put("minutes", it) }) }
                    // the patch replaces the whole list, so reminders of other kinds are carried through
                    otherReminders.forEach { add(buildJsonObject { put("method", it.method); put("minutes", it.minutes) }) }
                }
            }
        }.toString()
        val u = "$base/calendars/${java.net.URLEncoder.encode(calendarId, "UTF-8")}/events/${java.net.URLEncoder.encode(eventId, "UTF-8")}"
        call(Request.Builder().url(u).header("Authorization", "Bearer $token")
            .patch(body.toRequestBody("application/json".toMediaType())).build())
    }

    private fun time(o: JsonObject?): Instant {
        o ?: return Instant.EPOCH
        o["dateTime"]?.jsonPrimitive?.content?.let { return java.time.OffsetDateTime.parse(it).toInstant() }
        o["date"]?.jsonPrimitive?.content?.let { return LocalDate.parse(it).atStartOfDay(zone).toInstant() }
        return Instant.EPOCH
    }

    private fun parse(calId: String, o: JsonObject): CalEvent {
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull ?: ""
        val me = o["attendees"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it["self"]?.jsonPrimitive?.booleanOrNull == true }
        val rem = o["reminders"]?.jsonObject
        val popups = if (rem?.get("useDefault")?.jsonPrimitive?.booleanOrNull == true) emptyList() else
            rem?.get("overrides")?.jsonArray?.map { it.jsonObject }?.filter { it["method"]?.jsonPrimitive?.content == "popup" }
                ?.map { it["minutes"]!!.jsonPrimitive.int } ?: emptyList()
        val others = if (rem?.get("useDefault")?.jsonPrimitive?.booleanOrNull == true) emptyList() else
            rem?.get("overrides")?.jsonArray?.map { it.jsonObject }?.filter { it["method"]?.jsonPrimitive?.content != "popup" }
                ?.map { Reminder(it["method"]!!.jsonPrimitive.content, it["minutes"]!!.jsonPrimitive.int) } ?: emptyList()
        return CalEvent(
            id = s("id"), calendarId = calId, title = s("summary"), description = s("description"), location = s("location"),
            start = time(o["start"]?.jsonObject), end = time(o["end"]?.jsonObject),
            colorId = o["colorId"]?.jsonPrimitive?.contentOrNull,
            accepted = me?.get("responseStatus")?.jsonPrimitive?.content != "declined",
            popupReminders = popups, cancelled = s("status") == "cancelled", otherReminders = others,
        )
    }
}
