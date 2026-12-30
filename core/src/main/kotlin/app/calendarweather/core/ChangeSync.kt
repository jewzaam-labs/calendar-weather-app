package app.calendarweather.core

import java.time.Duration

/**
 * Incremental sync per processed calendar (Google guide "Synchronize resources efficiently").
 * A changed event is reprocessed only when its fingerprint {location, start, end, colorId, qualifies}
 * differs from the stored one, so our own title and description writes echoing back cause no work.
 */
class ChangeSync(
    private val gw: CalendarGateway,
    private val processor: EventProcessor,
    private val clock: Clock,
    private val store: StateStore,
    private val log: (String) -> Unit = {},
) {
    private fun tokenKey(calId: String) = "sync|$calId"

    /** Returns false when another run held the lock (nothing was fetched). */
    fun poll(): Boolean {
        if (!EventProcessor.lock.tryLock()) { processor.recordProblem("another run is active, skipped the change poll"); return false }
        try {
            for ((id, kind) in processor.calendars()) {
                // one failing calendar must not stop the others; its token stays, so it is retried next poll
                try { syncCalendar(id, kind, retryOn410 = true) } catch (e: Exception) { processor.recordProblem("sync of calendar ${calendarLabel(kind, id)}: ${e.describe()}") }
            }
        } catch (e: Exception) {
            // listing the calendars failed: the poll is lost but must not take the caller's other work with it
            processor.recordProblem("change poll: ${e.describe()}")
        } finally { EventProcessor.lock.unlock() }
        return true
    }

    private fun syncCalendar(calId: String, kind: CalKind, retryOn410: Boolean) {
        val now = clock.now()
        val from = now.minus(Duration.ofHours(1))
        val to = now.plus(Duration.ofDays(EventProcessor.HORIZON_DAYS))
        val token = store.get(tokenKey(calId))
        val r = try {
            gw.sync(calId, token, from, to)
        } catch (e: SyncGoneException) {
            log("sync token expired for ${calendarLabel(kind, calId)}, full sync")
            store.remove(tokenKey(calId))
            if (retryOn410) return syncCalendar(calId, kind, false) else throw e
        }
        var failed = false
        for (e in r.events) if (!handle(calId, kind, e, from, to)) failed = true
        val failKey = "syncfail|$calId"
        if (failed) {
            // the token stays put, so the next poll replays the changes (events that were written are skipped by their
            // fingerprint). Bounded: after MAX_FAILED_POLLS in a row the token moves on and the event waits for the hourly run.
            val n = (store.get(failKey)?.toIntOrNull() ?: 0) + 1
            if (n < MAX_FAILED_POLLS) { store.put(failKey, n.toString()); return }
            processor.recordProblem("gave up retrying changes of ${calendarLabel(kind, calId)} after $n polls")
        }
        store.remove(failKey)
        if (token == null) {
            // full sync: fingerprints of events no longer returned for the window are stale
            val seen = r.events.map { it.id }.toSet()
            for (k in store.keys("fp|$calId|")) if (k.substringAfterLast('|') !in seen) store.remove(k)
        }
        store.put(tokenKey(calId), r.nextSyncToken)
    }

    companion object { const val MAX_FAILED_POLLS = 3 }

    /** False when the event could not be written (it will be replayed). */
    private fun handle(calId: String, kind: CalKind, e: CalEvent, from: java.time.Instant, to: java.time.Instant): Boolean {
        val key = EventProcessor.fpKey(calId, e.id)
        if (e.cancelled) { store.remove(key); return true }
        // outside the forecast window or already past: nothing to do (and nothing stored)
        if (!(e.end > from && e.start < to) || !processor.canProcess(e)) return true
        val fp = processor.fingerprint(kind, e)
        if (fp == store.get(key)) return true
        if (!processor.qualifies(kind, e)) { store.put(key, fp); return true }
        return try { processor.processEvent(kind, e); true }
        catch (ex: Exception) { processor.recordProblem("sync event ${e.id} on ${calendarLabel(kind, calId)}: ${ex.describe()}"); false }
    }
}
