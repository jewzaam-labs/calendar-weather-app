# Decisions and dependencies

## Decisions

- Android only, Kotlin, Gradle multi-module (`core` JVM, `app` Android).
- No server and no dependency on the k3s weather-service. The phone calls the providers.
- Authorization uses the Android `AuthorizationClient`. It needs no client ID or refresh token in the code. Google identifies the app by package name and signing SHA-1 (verified in the Android documentation for authorization). This replaces the planned client ID placeholder in `local.properties`.
- The Calendar API is called with OkHttp and `kotlinx.serialization` JSON trees. The Google API client libraries are not used.
- Change detection follows Google's sync guide: the initial full sync may use `timeMin` and `timeMax`, incremental sync sends only the sync token, the token is read from the last page, and HTTP 410 clears the token.
- State (sync tokens, fingerprints, geocode cache, settings, profiles) is stored in SharedPreferences. It is small key-value data and needs no database.
- 7Timer is called over HTTPS (it answers on HTTPS), so no cleartext traffic exception is needed.

## Tools and dependencies

Versions were read from Maven Central and Google Maven on 2026-12-29. Several are less than 14 days old, which the owner's rules prefer to avoid; none could be avoided because the toolchain is a matched set.

| Item | Version | Why |
| --- | --- | --- |
| Temurin JDK | 17 | Already installed by winget. Needed to run Gradle and compile. |
| Gradle | 9.9.4 | Not on winget. Downloaded from services.gradle.org into a quarantine folder, SHA-256 checked against the published value, then used to generate the wrapper, which pins the same checksum. |
| Android Gradle Plugin | 9.5.3 | Latest stable on Google Maven. Builds the app. |
| Kotlin | 2.5.0 | Latest stable. Compose compiler plugin has the same version. |
| kotlinx-serialization-json | 1.13.0 | JSON parsing in core, tree API only (no compiler plugin). |
| kotlinx-coroutines-core | 1.11.0 | Suspend helpers in the app. |
| OkHttp | 5.5.1 | HTTP in the app. Avoids the large Google client libraries. |
| JUnit Jupiter | 6.1.3 | Core unit tests. |
| Compose BOM, Material 3, activity-compose | 2026.12.00, BOM-managed, 1.13.1 | UI. |
| WorkManager | 2.12.0 | Periodic and one-time jobs. |
| play-services-auth | 22.0.0 | `AuthorizationClient` for the Calendar scope. |

## Android SDK platform

The app compiles against Android platform 37.2 (`platforms;android-37.2`, installed with `sdkmanager`). The current AndroidX libraries (core, Compose foundation, OkHttp 5.5.x) declare a minimum compileSdk of 37.1 in their metadata, so platform 36 does not build. The app still targets API 36 at run time and supports API 26 and later.
