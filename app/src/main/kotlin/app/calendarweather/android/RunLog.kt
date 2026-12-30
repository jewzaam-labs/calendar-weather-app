package app.calendarweather.android

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.*
import java.io.File

enum class Status { OK, PARTIAL, FAILED, NOT_SIGNED_IN }

data class RunEntry(val time: String, val action: String, val status: Status, val lines: List<String>)

const val TAG = "CalendarWeather"

/** Bounded run history in the app-private files directory (not readable by other apps, not backed up), newest last. */
object RunLog {
    const val MAX_ENTRIES = 50

    private fun file(c: Context) = File(c.filesDir, "runlog.jsonl")

    @Synchronized
    fun add(c: Context, e: RunEntry) {
        val line = buildJsonObject {
            put("time", e.time); put("action", e.action); put("status", e.status.name)
            // one line per entry in the display: no embedded line breaks
            putJsonArray("lines") { e.lines.forEach { add(it.replace(Regex("[\r\n]+"), " / ")) } }
        }.toString()
        val keep = readLines(c).takeLast(MAX_ENTRIES - 1) + line
        // write a sibling file and rename it over the history, so a crash mid-write leaves the old file intact
        val tmp = File(c.filesDir, "runlog.jsonl.tmp")
        tmp.writeText(keep.joinToString("\n") + "\n")
        if (!tmp.renameTo(file(c))) throw java.io.IOException("could not replace the run history")
    }

    private fun readLines(c: Context) = if (file(c).exists()) file(c).readLines().filter { it.isNotBlank() } else emptyList()

    @Synchronized
    fun recent(c: Context, n: Int): List<RunEntry> = readLines(c).takeLast(n).reversed().mapNotNull {
        try {
            val o = Json.parseToJsonElement(it).jsonObject
            RunEntry(o["time"]!!.jsonPrimitive.content, o["action"]!!.jsonPrimitive.content,
                Status.valueOf(o["status"]!!.jsonPrimitive.content), o["lines"]!!.jsonArray.map { l -> l.jsonPrimitive.content })
        } catch (ex: Exception) { Log.w(TAG, "skipping unreadable run log line: ${ex.javaClass.simpleName}"); null }
    }

    fun text(c: Context, n: Int = 10): String =
        recent(c, n).joinToString("\n\n") { "${it.time}  ${it.action}  ${it.status}\n" + it.lines.joinToString("\n") }
            .ifEmpty { "No run yet." }
}
