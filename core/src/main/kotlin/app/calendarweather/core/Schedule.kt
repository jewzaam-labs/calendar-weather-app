package app.calendarweather.core

import java.time.Duration
import java.time.ZonedDateTime

/** The old install(): hourly process_today and a daily 01:00 process_future. */
object Schedule {
    /** Next wall-clock [hour]:00 strictly after [now] in its own zone (a gap is moved forward by java.time). */
    fun nextDailyRun(now: ZonedDateTime, hour: Int = 1): ZonedDateTime {
        var next = now.toLocalDate().atTime(hour, 0).atZone(now.zone)
        if (!next.toInstant().isAfter(now.toInstant())) next = now.toLocalDate().plusDays(1).atTime(hour, 0).atZone(now.zone)
        return next
    }

    fun delayUntilNextDailyRun(now: ZonedDateTime, hour: Int = 1): Duration = Duration.between(now, nextDailyRun(now, hour))
}
