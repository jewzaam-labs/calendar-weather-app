package app.calendarweather.android

import android.content.Context
import android.content.pm.ApplicationInfo
import android.location.Geocoder
import android.util.Log
import app.calendarweather.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Action { TODAY, TOMORROW, FUTURE, REFRESH_ALL, HOURLY, DAILY, SYNC }

class RunResult(val status: Status, val lines: List<String>)

object Runner {
    private const val SYNC_FAILURE_KEY = "history|sync-failure"
    private val systemClock = Clock { Instant.now() }

    /** Runs [action], records it in the run history and Logcat, and reports the outcome to the caller. */
    suspend fun run(context: Context, action: Action): RunResult = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        // Logcat is shared storage: only debuggable builds get the text, which may name calendars or hold errors. Release builds get counts.
        val log = { m: String -> if (debuggable) Log.d(TAG, m); synchronized(lines) { lines += m } }
        val repo = SettingsRepo(context)
        var status = Status.OK
        try {
            when (val auth = Auth.state(context)) {
                is AuthState.Token -> if (execute(context, repo, auth.value, action, log) > 0) status = Status.PARTIAL
                is AuthState.NeedsConsent -> { log("Not signed in: open the app and sign in."); status = Status.NOT_SIGNED_IN }
                is AuthState.Error -> { log("Authorization failed (will retry): ${auth.cause}"); status = Status.FAILED }
            }
        } catch (e: Exception) {
            Log.e(TAG, "run $action failed: ${e.javaClass.simpleName}")
            log("FAILED: ${e.javaClass.simpleName}: ${e.message}")
            status = Status.FAILED
        }
        if (status == Status.PARTIAL) log("PARTIAL: some events or calendars failed, see PROBLEM lines")
        // quiet or repeatedly failing change polls must not push real runs out of the history
        Log.i(TAG, "run $action: $status, ${lines.size} log lines")
        val store = PrefStore(context)
        val decision = historyDecision(action == Action.SYNC, status == Status.OK, lines, store.get(SYNC_FAILURE_KEY))
        if (action == Action.SYNC) { decision.failureKey?.let { store.put(SYNC_FAILURE_KEY, it) } ?: store.remove(SYNC_FAILURE_KEY) }
        if (decision.record) {
            val stamp = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH))
            // the history is only a record: failing to write it must not hide the outcome from the caller
            try { RunLog.add(context, RunEntry(stamp, action.name, status, lines.toList())) }
            catch (e: Exception) { Log.e(TAG, "could not write the run history: ${e.javaClass.simpleName}") }
        }
        RunResult(status, lines)
    }

    /** Returns the number of isolated problems (0 for a clean run). */
    private fun execute(context: Context, repo: SettingsRepo, token: String, action: Action, log: (String) -> Unit): Int {
        val parsed = repo.parse()
        var problems = parsed.problems.size
        parsed.problems.forEach { log("PROBLEM: settings: $it") }
        val settings = parsed.settings.copy(zone = ZoneId.systemDefault())
        val http = OkHttpAdapter()
        val store = PrefStore(context)
        val forecasts = App.forecastService(http)
        val geocoder = Geocoding { q ->
            @Suppress("DEPRECATION")
            Geocoder(context, Locale.getDefault()).getFromLocationName(q, 1)?.firstOrNull()?.let { Coordinates(it.latitude, it.longitude) }
        }
        val gw = GoogleCalendarGateway(token, settings.zone)
        val proc = EventProcessor(gw, forecasts, LocationResolver(settings, geocoder, store, log), settings, systemClock, store, log,
            forceRefresh = action == Action.REFRESH_ALL)
        val sync = ChangeSync(gw, proc, systemClock, store, log)
        when (action) {
            Action.TODAY -> proc.processDay(0)
            Action.TOMORROW -> proc.processDay(1)
            Action.FUTURE, Action.DAILY -> proc.processDays((1..5).toList())
            Action.REFRESH_ALL -> proc.processDays((0..5).toList())
            Action.HOURLY -> { sync.poll(); proc.processDay(0) } // poll() isolates its own failures
            Action.SYNC -> sync.poll()
        }
        log("done")
        return problems + proc.problems.size
    }
}
