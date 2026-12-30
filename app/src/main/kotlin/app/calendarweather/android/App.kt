package app.calendarweather.android

import android.app.Application
import app.calendarweather.core.*
import java.time.Instant

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Scheduler.ensure(this)
    }

    companion object {
        private var service: ForecastService? = null

        /** One forecast cache per process, so runs in the same process share the 1 hour cache. */
        @Synchronized
        fun forecastService(http: HttpClient): ForecastService = service ?: ForecastService(
            TierSelector(listOf(WeatherGovProvider(http), OpenMeteoProvider(http))),
            SevenTimerProvider(http), Clock { Instant.now() },
        ).also { service = it }
    }
}
