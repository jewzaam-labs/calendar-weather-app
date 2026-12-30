# Architecture

The project has two Gradle modules. `core` is pure Kotlin and holds all logic. `app` is the Android shell. The core reaches the outside world only through interfaces, so every path except Google sign-in and the real Calendar service is covered by unit tests with fakes.

```mermaid
flowchart TD
    A[WorkManager jobs and buttons] --> B[Runner]
    B --> C[ChangeSync]
    B --> D[EventProcessor]
    C -->|changed events| D
    C <--> S[(StateStore: tokens, fingerprints, geocode cache)]
    D --> G[CalendarGateway]
    G --> GC[Google Calendar REST]
    D --> L[LocationResolver]
    D --> F[ForecastService with 1 hour cache]
    D --> U[SunCalc and formatting]
    F --> T[TierSelector]
    T --> W1[weather.gov]
    T --> W2[Open-Meteo]
    F --> W3[7Timer astro extras]
```

## Flow of one event

1. A job or button asks the runner to do an action: process day N, process days 1 to 5, refresh all, or poll for changes.
2. `ChangeSync` asks Google for the events changed since the stored sync token. For each changed event inside the window it compares the fingerprint (location, start, end, color id, qualifies) with the stored one and hands the event to `EventProcessor` only if it differs.
3. `EventProcessor` resolves the location (overrides table, geocoder, default), asks `ForecastService` for the hourly series, and builds one `HourWeather` per event hour. Relative temperature, conditions, emoji and time of day follow the old script.
4. The title and description are formatted, the clothing profile is matched, and `CalendarGateway.update` writes them (and the run reminders) in one patch.
5. The fingerprint is stored. The write comes back through the next sync as a change, but the fingerprint is the same, so nothing more happens.

## Locking

`EventProcessor.lock` is a process-wide mutex. A run that cannot take it aborts, as the old `LockService` did. Both day processing and sync polls take it.

## Where things live

- Providers: `WeatherGov.kt`, `OpenMeteo.kt`, `SevenTimer.kt`; selection in `TierSelector.kt`.
- Old script logic: `Conditions.kt`, `Weather.kt`, `Clothing.kt`, `Format.kt`, `Emoji.kt`, `Processor.kt`.
- Sun: `Sun.kt` (NOAA solar equations).
- Sync and schedule: `ChangeSync.kt`, `Schedule.kt`.
- Android: `app/src/main/kotlin/app/calendarweather/android/`.
