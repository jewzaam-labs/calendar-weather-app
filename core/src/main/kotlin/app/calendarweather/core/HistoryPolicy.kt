package app.calendarweather.core

class HistoryDecision(val record: Boolean, val failureKey: String?)

/**
 * Which runs go into the bounded run history. The 15 minute change poll would otherwise push real runs out:
 * a clean poll is never kept, and a failing poll is kept only when it fails differently from the previous
 * failing poll ([lastFailureKey]). Every other run is kept and leaves the key alone.
 */
fun historyDecision(isSyncPoll: Boolean, ok: Boolean, lines: List<String>, lastFailureKey: String?): HistoryDecision {
    if (!isSyncPoll) return HistoryDecision(true, lastFailureKey)
    val interesting = lines.filter { it != "done" }
    if (ok) return HistoryDecision(interesting.isNotEmpty(), null)
    val key = (interesting.firstOrNull() ?: "failed").take(80)
    return HistoryDecision(key != lastFailureKey, key)
}
