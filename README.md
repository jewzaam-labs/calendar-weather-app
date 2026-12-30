# calendar-weather-app

An Android app that adds weather and astronomy forecasts to Google Calendar events. It replaces a Google Sheet with Apps Script that did the same job. The app runs on the phone, calls the weather providers directly, and needs no server.

For each qualifying event the app writes a weather summary after a delimiter in the title (for example `Run|🔥55F😎`) and a table after a delimiter in the description: temperature, relative temperature, dew point, conditions, rain chance, cloud cover, wind, time of day, sunrise and sunset. Events that match a clothing profile also get a clothing section. Events on the astronomy calendar also get 7Timer seeing and transparency.

## Status

Built and unit tested, not run against a real Google account. Google sign-in and the Calendar REST calls need the owner's OAuth setup (below) and have not been exercised. The event-processing logic is tested against an in-memory calendar fake.

## Modules

- `core`: pure Kotlin. Providers, tier selection, condition mapping, relative temperature, emoji, clothing profiles, sun times, title and description formatting, event processing, change detection and schedule maths. Talks to the outside world only through the `CalendarGateway`, `HttpClient`, `Clock`, `Geocoding` and `StateStore` interfaces.
- `app`: Android. Compose UI, WorkManager jobs, Google authorization, Calendar REST gateway on OkHttp.

See `docs/ARCHITECTURE.md`, `docs/TERMS.md`, `docs/DEVIATIONS.md` and `docs/decisions.md`.

## What gets processed

The rules are those of the old script.

- Events on the main calendars (names set in Settings) are processed when their color is the outdoor color (default color id 7) or the title contains `SOCCER`.
- Every event on the run calendar (default name `Exercise`) and the astronomy calendar (default `Astronomy`) is processed.
- Events already in the past (by start hour) are skipped.
- The first clothing profile whose title pattern matches the title (case insensitive) gives the event a clothing section. The profile marked as the run profile also gets popup reminders at 5 minutes, 60 minutes and 19:00 the previous day, and a title containing `RACE` gets a reminder two days earlier as well.
- If something fails, the title ends with `|❌`, the description gets `---❌` with the error, and a missing location adds a map emoji. The next success removes the markers.

## Weather providers

Tiers are tried in order. A tier is skipped when the point is outside its coverage, and the next tier is used after an HTTP error or empty data.

1. weather.gov for US points (bounding boxes, and a 404 from `/points` also falls through).
2. Open-Meteo anywhere.

7Timer is not a tier. It only adds seeing and transparency to astronomy calendar events. Sunrise, sunset and twilight are computed on the device.

A forecast is cached for one hour per location (rounded to two decimals) in the running process, and one request is made per location per run.

## When it runs

| What | How |
| --- | --- |
| Today, every hour | WorkManager periodic work, 1 hour. It first runs a change poll. |
| Days 1 to 5, every day at 01:00 local | One-time work that enqueues the next one with the delay to the next 01:00. |
| Moved or changed events, about every 15 minutes | WorkManager periodic work, 15 minutes (the platform minimum), network required. Also run at app start. |
| Manual | Buttons Today, Tomorrow, Future (days 1 to 5) and Refresh all now. |

WorkManager timing is not exact, especially under Doze. See `docs/DEVIATIONS.md`.

### Change detection

The old script's calendar trigger was too costly and is off, so moved events stayed stale. The app uses Google Calendar incremental sync (`events.list` with `syncToken`) on each processed calendar. The first sync is limited to the forecast window. Only changed events come back, so a poll with no changes is one small request per calendar. A `410` drops the token and does a full sync. Deleted events drop their stored fingerprint.

An event is reprocessed only when its fingerprint differs from the stored one. The fingerprint is the location, start, end, color id, and whether the event qualifies for a forecast. The app's own title and description writes come back through sync as changes, but they do not alter the fingerprint, so there is no feedback loop. Other field changes, such as attendees, are ignored. "Refresh all now" ignores the cache and the fingerprints.

## Clothing profiles

Profiles are edited on the profiles screen or imported and exported as a JSON file through the file picker. On import every profile and rule is validated and the whole import is refused with a list of errors if any is bad. A bad rule that is already stored is skipped with a log line and never stops a run.

Schema:

- `profiles`: ordered list. The first profile whose `titleRegex` matches wins. No match, no clothing section.
- `name`: string.
- `titleRegex`: Java regular expression, matched case insensitively anywhere in the title.
- `tempOffsetF`: number, default 0. Added to the relative temperature before rules are matched.
- `isRun`: boolean, default false. At most one profile. It enables the run reminders.
- `areas`: list of area names in display order. Default `head`, `torso`, `hands`, `legs`.
- `rules`: list of `{where, what, minF, maxF, condition}`. `where` must be one of the areas. `minF` is inclusive and `maxF` exclusive, and either may be left out for an open end. `condition` is optional and is one of `is_rain`, `is_snow`, `is_cloudy`, `is_thunderstorm`, `is_slight`, `is_chance`, `is_light`, `is_heavy`.

Example with a run profile and a bike profile (only a few rules shown):

```json
{
  "profiles": [
    {
      "name": "Run",
      "titleRegex": "run|race|camp gladiator|marathon",
      "tempOffsetF": 0.0,
      "isRun": true,
      "areas": ["head", "torso", "hands", "legs"],
      "rules": [
        {"where": "head", "what": "ear covering", "maxF": 38},
        {"where": "head", "what": "visor / hat", "condition": "is_rain"},
        {"where": "torso", "what": "long sleeves", "minF": 35, "maxF": 50},
        {"where": "hands", "what": "gloves", "minF": 42, "maxF": 55},
        {"where": "legs", "what": "shorts", "minF": 42}
      ]
    },
    {
      "name": "Bike",
      "titleRegex": "bike|ride|cycl",
      "tempOffsetF": -8,
      "isRun": false,
      "areas": ["head", "torso", "hands", "legs", "feet"],
      "rules": [
        {"where": "hands", "what": "gloves", "minF": 42, "maxF": 55},
        {"where": "hands", "what": "light mittens", "minF": 30, "maxF": 42},
        {"where": "feet", "what": "shoe covers", "maxF": 45}
      ]
    }
  ]
}
```

The first start seeds one profile, `Run`, with the rules and title pattern from the old sheet. Because profiles are matched in order, a title such as "Group ride" is claimed by the seed `Run` profile (its pattern contains `ride`) unless the profile is edited or reordered.

## Build

You need JDK 17, the Android SDK (set `sdk.dir` in `local.properties`, which is git ignored) and GNU make.

```
export JAVA_HOME=<path to JDK 17>
make check     # core unit tests, Android lint, debug APK
make apk       # debug APK only: app/build/outputs/apk/debug/app-debug.apk
```

## Setup: Google OAuth (owner, once)

The app asks Google for calendar access with the Android `AuthorizationClient`. There is no client ID in the code and no refresh token to manage. Google identifies the app by its package name and signing certificate.

1. In Google Cloud Console create a project and enable the Google Calendar API.
2. Configure the OAuth consent screen. Add the scopes `.../auth/calendar.events` and `.../auth/calendar.calendarlist.readonly`. Set the publishing status to In production. In Testing status, authorizations expire after 7 days. Because these scopes are sensitive, an app in production that has not been verified shows an "unverified app" warning and is limited to 100 users, which is enough for personal use.
3. Under Clients create an OAuth client of type Android with package name `app.calendarweather` and the SHA-1 of the key that signs the APK. For the debug build, get it with `keytool -list -v -keystore %USERPROFILE%\.android\debug.keystore -alias androiddebugkey -storepass android`.
4. Install the APK, open it and tap Sign in with Google. Then fill in Settings (calendar names, default location) and tap Update now.

Locations come from the event's location field: first the overrides table in Settings (a line `text; latitude; longitude` matches any event location containing the text), then the Android geocoder (results are cached), then the default location.

## Privacy

The run history (the last 50 runs) is a plain text file in the app's private files directory. Other apps cannot read it and it is excluded from backups. It is not encrypted. It can name calendars and carries error text, but event location text and Google calendar ids (the primary calendar id is the account email) are not written to it; calendars appear as a kind plus a short hash. Android's shared Logcat receives only a one-line summary per run in release builds. The detailed lines go to Logcat only in debuggable builds, and even those do not contain event locations (events are named by id).

## Terms

Data attribution and usage limits are in `docs/TERMS.md` and on the Credits screen. The app is personal and non-commercial.
