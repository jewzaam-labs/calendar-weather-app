package app.calendarweather.android

import android.content.Context
import android.location.Geocoder
import app.calendarweather.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Action { TODAY, TOMORROW, FUTURE, REFRESH_ALL, HOURLY, DAILY, SYNC }

object Runner {
    private val systemClock = Clock { Instant.now() }

    /** Runs [action] and stores a log of it. Returns the log lines. */
    suspend fun run(context: Context, action: Action): List<String> = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        val log = { m: String -> synchronized(lines) { lines += m } }
        val repo = SettingsRepo(context)
        try {
            val token = Auth.token(context)
            if (token == null) log("Not signed in: open the app and sign in.")
            else execute(context, repo, token, action, log)
        } catch (e: Exception) {
            log("FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
        val stamp = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH))
        repo.lastLog = "$stamp  $action\n" + lines.joinToString("\n")
        lines
    }

    private fun execute(context: Context, repo: SettingsRepo, token: String, action: Action, log: (String) -> Unit) {
        val settings = repo.toSettings().copy(zone = ZoneId.systemDefault())
        val http = OkHttpAdapter()
        val store = PrefStore(context)
        val forecasts = App.forecastService(http)
        val geocoder = Geocoding { q ->
            @Suppress("DEPRECATION")
            Geocoder(context, Locale.getDefault()).getFromLocationName(q, 1)?.firstOrNull()?.let { Coordinates(it.latitude, it.longitude) }
        }
        val gw = GoogleCalendarGateway(token, settings.zone)
        val proc = EventProcessor(gw, forecasts, LocationResolver(settings, geocoder, store), settings, systemClock, store, log)
        val sync = ChangeSync(gw, proc, systemClock, store, log)
        forecasts.forceRefresh = action == Action.REFRESH_ALL
        try {
            when (action) {
                Action.TODAY -> proc.processDay(0)
                Action.TOMORROW -> proc.processDay(1)
                Action.FUTURE, Action.DAILY -> proc.processDays((1..5).toList())
                Action.REFRESH_ALL -> proc.processDays((0..5).toList())
                Action.HOURLY -> { sync.poll(); proc.processDay(0) }
                Action.SYNC -> sync.poll()
            }
        } finally { forecasts.forceRefresh = false }
        log("done")
    }
}
