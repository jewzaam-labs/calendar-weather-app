# Deviations from the old script

The port keeps the old behavior unless listed here.

## Deliberate changes

1. Sun times are computed on the device with the NOAA solar equations. The old script used api.sunrise-sunset.org and always fetched today's times, shifting every event onto today. The app computes the times for the event's own date.
2. Providers: weather.gov, then Open-Meteo, replace the weather-service on k3s and OpenWeatherMap. For Open-Meteo, WMO weather codes are turned into condition words (`wmoToCondition`) and run through the same `getConditionsFor` as weather.gov text. Code 1 (mainly clear) counts as clear, code 2 as partial clouds. Precipitation probability does not set the "chance" flag.
3. 7Timer seeing and transparency are new. They appear as extra lines on astronomy calendar events, with two new legend emoji.
4. No lock sleep. The old script held its lock by sleeping for twice the quiet period. The app uses an in-process mutex and an overlapping run aborts.
5. Schedule. The old script used time triggers (hourly today, daily 01:00 days 1 to 5). The app uses WorkManager: periodic 1 hour work, and a one-time job that enqueues itself for the next local 01:00. WorkManager timing is not exact. Doze and standby buckets can delay a run, so the daily job can start later than 01:00 and the hourly job is not on the hour.
6. Change detection is new. The old per-calendar update triggers were commented out. Worst case, a moved event is updated about 15 minutes after the change (the WorkManager periodic minimum), plus any Doze deferral.
7. Locations: the overrides table is matched as in the old Locations sheet (an entry matches when the event location contains its text, the last match wins), then the Android geocoder with a cache, then the default location. The old script used the default location only for sun times and failed the event otherwise. A blank event location now uses the default location, and the "Missing location!" marker only appears when processing also fails.
8. The old "Updated:" stamp used the script time zone. The app uses the phone's zone and a JavaScript style date string.
9. Hours past the end of the available forecast are dropped. The old script failed the event. Hours without a temperature are dropped. A missing wind counts as zero instead of producing NaN.
10. Clothing is configurable. The sheet's rules and title regex become the seed profile `Run`. Several profiles with a temperature offset and extra areas are new. Clothing and run reminders now follow the first matching profile; reminders and the race reminder belong to the profile marked `isRun`. In the old code every title that matched the regex got reminders.
11. Error text written to the event is short. The old script wrote the whole exception into the description. The event is visible to other calendar members, so the app writes only the exception class, and for the app's own settings errors a one line message (at most 200 characters). Response bodies and provider messages stay in the private run history.
12. Reminders are compared as sorted lists, so the order Google returns them in causes no rewrite.
13. Forecast cache lives in process memory. A fresh process (for example after the system kills the app) fetches again.

## Old behavior kept on purpose

- The title delimiter `|` and the description delimiter `---` (and their error variants) are reserved: the app treats everything after the first one as its own output and replaces it.

- The title transition text uses the first hour's relative temperature for every later transition (`weather[0]` in `get_weather_title`).
- Conditions modifiers (slight, chance, light, heavy) come from the last segment of a `" and "` split.
- The error title is cut at the error delimiter only, so a title that still carries a success suffix keeps it in front of the error marker.
- The window for day N is `[now + N days - 1 hour, now + N days + 24 hours]`.

## Dropped

- The "Legend" link at the end of the description. The old one pointed at a private page. The formatter still adds one when the `legendUrl` setting is not blank, and the default is blank.
- `api.sunrise-sunset.org`, `sun.gs`, the Dark Sky and OpenWeatherMap keys, `EVENT_COLOR_ERROR`, `DEFAULT_MILES`, `MAX_EASY_RUN_MILES`, the unused cleanup helpers `delete_unrelated_events_on` and `find_related_event_for_on`, and the spreadsheet logging.
