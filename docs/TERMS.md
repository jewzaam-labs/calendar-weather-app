# Data terms

The app is personal and non-commercial. It shows no advertising. This file records what each data source requires. The same credits appear on the Credits screen.

## weather.gov (National Weather Service)

- The data is public domain.
- The app must not suggest that the National Weather Service endorses it. The Credits screen says it is not endorsed or affiliated.
- Requests send an identifying `User-Agent` of the form `(calendar-weather-app, <contact URL>)`. The contact is a project URL held in the constant `CONTACT_PLACEHOLDER` in `WeatherGov.kt`. It must be a project contact, never a personal email address.
- The API must not be abused. The app makes two requests per location per run (points, then grid data) and caches the result for one hour.

## Open-Meteo

- The free API is for non-commercial use only and allows fewer than 10,000 calls per day. The app makes one call per location per run and caches for one hour, far below that.
- The data is licensed CC BY 4.0. The Credits screen names Open-Meteo and links to https://open-meteo.com.

## 7Timer

- The data is free for non-commercial use and is provided at your own risk.
- The author asks developers who use it to notify them. The owner does this.
- The Credits screen credits 7Timer and links to http://www.7timer.info.
- It is requested only for events on the astronomy calendar.

## Request volume rules

- Forecasts are cached per location (rounded to two decimals) for about one hour.
- Only events inside the forecast window (today to five days ahead) cause a fetch.
- One request per location per run, and no request at all for a location already cached.
- The change poll talks only to Google Calendar, not to weather providers.

## Google

Calendar access is limited to the scopes `calendar.events` and `calendar.calendarlist.readonly`. The app stores tokens and settings only on the phone.
