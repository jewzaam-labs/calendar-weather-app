package app.calendarweather.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class ProcessorTest {
    private val ny = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-12-29T15:00:00Z") // 10:00 EST
    private val clock = FixedClock(now)
    private lateinit var gw: FakeGateway
    private lateinit var provider: FlatProvider
    private lateinit var store: MemoryStore
    private lateinit var proc: EventProcessor
    private lateinit var sync: ChangeSync
    private val settings = Settings(
        mainCalendars = listOf("Main"), zone = ny, defaultLocation = Coordinates(40.7128, -74.006),
        locationOverrides = linkedMapOf("PARK" to Coordinates(41.0, -73.9)),
    )

    @BeforeEach fun setUp() {
        gw = FakeGateway(clock)
        gw.addCalendar("Main", "main"); gw.addCalendar("Exercise", "run"); gw.addCalendar("Astronomy", "astro")
        provider = FlatProvider(Instant.parse("2026-12-29T00:00:00Z"), hours = 24 * 6)
        store = MemoryStore()
        val fs = ForecastService(TierSelector(listOf(provider)), null, clock)
        proc = EventProcessor(gw, fs, LocationResolver(settings, null, store), settings, clock, store)
        sync = ChangeSync(gw, proc, clock, store)
    }

    private fun ev(
        id: String, cal: String = "main", title: String = "Game", color: String? = null, loc: String = "Field",
        startH: Int = 5, hours: Int = 2, desc: String = "", accepted: Boolean = true,
    ) = CalEvent(id, cal, title, desc, loc, now.plus(Duration.ofHours(startH.toLong())), now.plus(Duration.ofHours((startH + hours).toLong())),
        color, accepted, emptyList())

    @Test fun mainCalendarOnlyOutdoorColorOrSoccer() {
        gw.put(ev("a", color = "7")); gw.put(ev("b", color = "3")); gw.put(ev("c", title = "Soccer practice")); gw.put(ev("d"))
        proc.processDay(0)
        assertEquals(setOf("a", "c"), gw.updates.map { it.first }.toSet())
    }

    @Test fun titleAndDescriptionFormat() {
        gw.put(ev("a", color = "7", title = "Picnic", desc = "bring food"))
        proc.processDay(0)
        val (_, title, desc) = gw.updates.single()
        assertTrue(Regex("""Picnic\|🔥\d+F😎""").containsMatchIn(title), title)
        assertTrue(desc.startsWith("bring food\n---\n<strong>🌡</strong>: "), desc)
        assertTrue(desc.contains("\n---\nUpdated: "), desc)
        assertFalse(desc.contains("<strong>🧢</strong>"), "no clothing for a non-run")
    }

    @Test fun rerunReplacesOldSuffix() {
        gw.put(ev("a", color = "7", title = "Picnic", desc = "bring food"))
        proc.processDay(0); proc.processDay(0)
        val e = gw.events["main|a"]!!
        assertEquals(1, e.title.split("|").size - 1)
        assertEquals(1, Regex("---\nUpdated").findAll(e.description).count())
        assertTrue(e.description.startsWith("bring food\n---\n"))
    }

    @Test fun runEventGetsClothingAndReminders() {
        // 14:00Z = 09:00 EST
        gw.put(ev("r", cal = "run", title = "Long Run", startH = 23))
        proc.processDay(0); proc.processDay(1)
        val e = gw.events["run|r"]!!
        assertTrue(e.description.contains("<strong>🧢</strong>"), e.description)
        assertTrue(e.description.contains("\n---\n<strong>🧢</strong>"))
        assertEquals(listOf(5, 60, 9 * 60 + 300 + 0), e.popupReminders) // start 10:00 EST next day
    }

    @Test fun raceAddsThirdReminder() {
        gw.put(ev("r", cal = "run", title = "City RACE", startH = 5))
        proc.processDay(0)
        val start = (5 + 10) // 15:00 EST? start = 15:00Z+5h = 20:00Z = 15:00 EST
        assertEquals(listOf(5, 60, 15 * 60 + 300, 15 * 60 + 300 + 2880), gw.events["run|r"]!!.popupReminders, "start=$start")
    }

    @Test fun declinedRunIsTreatedAsPlainEvent() {
        gw.put(ev("r", cal = "run", title = "Run", accepted = false))
        proc.processDay(0)
        assertFalse(gw.events["run|r"]!!.description.contains("<strong>🧢</strong>"))
        assertEquals(emptyList<Int>(), gw.events["run|r"]!!.popupReminders)
    }

    @Test fun halfHourOffsetZoneFindsForecastHour() {
        // Asia/Kolkata is UTC+5:30: an event at 10:15 local is 04:45Z and belongs to the 04:00Z forecast hour
        val kolkata = settings.copy(zone = ZoneId.of("Asia/Kolkata"))
        val p = EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), null, clock), LocationResolver(kolkata, null, store), kolkata, clock, store)
        val start = Instant.parse("2026-12-30T04:45:00Z")
        gw.put(ev("k", cal = "run").copy(start = start, end = start.plusSeconds(3600)))
        p.processDay(0)
        val e = gw.events["run|k"]!!
        assertFalse(e.title.contains("❌"), e.title)
        assertTrue(e.title.contains("|🔥"), e.title)
    }

    @Test fun pastEventIsSkipped() {
        gw.put(ev("p", cal = "run", startH = -3))
        proc.processDay(0)
        assertTrue(gw.updates.isEmpty())
    }

    @Test fun eventStartingInCurrentHourIsStillProcessed() {
        // 10:30 EST starts in the current hour; the hour is floored before the comparison
        gw.put(ev("c", cal = "run").copy(start = now.plusSeconds(1800), end = now.plusSeconds(1800 + 3600)))
        proc.processDay(0)
        assertEquals(1, gw.updates.size)
    }

    @Test fun providerFailureMarksTitleAndDescription() {
        provider.fail = true
        gw.put(ev("a", cal = "run", title = "Run|old", desc = "notes\n---\nstale"))
        proc.processDay(0)
        val e = gw.events["run|a"]!!
        assertEquals("Run|old|❌", e.title) // only the error delimiter is cut, as in the old script
        // old code cuts only at the error delimiter, so a success block without it is kept
        assertTrue(e.description.startsWith("notes\n---\nstale---❌\nError At: "), e.description)
        assertFalse(e.description.contains("Missing location"))
    }

    @Test fun blankLocationFailureAddsLocationMarker() {
        provider.fail = true
        gw.put(ev("a", cal = "run", loc = ""))
        proc.processDay(0)
        val e = gw.events["run|a"]!!
        assertTrue(e.title.endsWith("|❌🗺️"), e.title)
        assertTrue(e.description.endsWith("\nMissing location!"))
    }

    @Test fun nextSuccessClearsErrorMarker() {
        provider.fail = true
        gw.put(ev("a", cal = "run", title = "Run"))
        proc.processDay(0)
        provider.fail = false
        proc = EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), null, clock), LocationResolver(settings, null, store), settings, clock, store)
        proc.processDay(0)
        val e = gw.events["run|a"]!!
        assertFalse(e.title.contains("❌")); assertFalse(e.description.contains("❌"))
    }

    @Test fun locationOverrideThenDefault() {
        val r = LocationResolver(settings, null, store)
        assertEquals(Coordinates(41.0, -73.9), r.resolve("Central Park, somewhere"))
        assertNull(r.resolve("Nowhere"))
        assertNull(r.resolve(""))
    }

    @Test fun geocoderResultIsCached() {
        var calls = 0
        val r = LocationResolver(settings, Geocoding { calls++; Coordinates(1.0, 2.0) }, store)
        assertEquals(Coordinates(1.0, 2.0), r.resolve("Some Stadium"))
        assertEquals(Coordinates(1.0, 2.0), r.resolve("some stadium"))
        assertEquals(1, calls)
    }

    @Test fun oneForecastRequestPerLocationPerRun() {
        gw.put(ev("a", color = "7")); gw.put(ev("b", color = "7", startH = 8)); gw.put(ev("c", cal = "run"))
        proc.processDay(0)
        assertEquals(1, provider.fetches)
    }

    @Test fun overlappingRunAborts() {
        gw.put(ev("a", color = "7"))
        EventProcessor.lock.lock()
        try {
            val t = Thread { proc.processDay(0) }
            t.start(); t.join()
        } finally { EventProcessor.lock.unlock() }
        assertTrue(gw.updates.isEmpty())
    }

    @Test fun windowUsesDayOffset() {
        gw.put(ev("far", cal = "run", startH = 24 * 3 + 2))
        proc.processDay(0); assertTrue(gw.updates.isEmpty())
        proc.processDay(3); assertEquals(1, gw.updates.size)
    }

    @Test fun forceRefreshBypassesCache() {
        val fs = ForecastService(TierSelector(listOf(provider)), null, clock)
        fs.forecast(Coordinates(1.0, 1.0)); fs.forecast(Coordinates(1.0, 1.0))
        assertEquals(1, provider.fetches)
        clock.t = now.plus(Duration.ofMinutes(61)); fs.forecast(Coordinates(1.0, 1.0))
        assertEquals(2, provider.fetches)
        fs.forecast(Coordinates(1.0, 1.0), force = true)
        assertEquals(3, provider.fetches)
    }

    // ---- change detection ----

    private fun primeSync() {
        gw.put(ev("a", color = "7", title = "Game"))
        sync.poll()           // full sync: processes the qualifying event and stores the token
        gw.updates.clear()
    }

    @Test fun initialSyncProcessesQualifyingEventsOnce() {
        gw.put(ev("a", color = "7")); gw.put(ev("b", color = "3"))
        sync.poll()
        assertEquals(listOf("a"), gw.updates.map { it.first })
        assertEquals(listOf<String?>(null, null, null), gw.syncCalls) // one full sync per processed calendar
    }

    @Test fun ownWriteEchoedBackDoesNotReprocess() {
        primeSync()
        sync.poll()           // the echo of our own title/description write comes back here
        assertTrue(gw.updates.isEmpty())
        sync.poll()
        assertTrue(gw.updates.isEmpty())
    }

    @Test fun nothingChangedIsOneRequestPerCalendar() {
        primeSync()
        sync.poll(); gw.syncCalls.clear(); sync.poll()
        assertEquals(3, gw.syncCalls.size)
        assertTrue(gw.syncCalls.all { it != null })
    }

    @Test fun locationMoveReprocesses() {
        primeSync(); sync.poll()
        gw.change("main", "a") { it.copy(location = "Other Field") }
        sync.poll()
        assertEquals(listOf("a"), gw.updates.map { it.first })
    }

    @Test fun timeMoveReprocesses() {
        primeSync(); sync.poll()
        gw.change("main", "a") { it.copy(start = it.start.plusSeconds(3600), end = it.end.plusSeconds(3600)) }
        sync.poll()
        assertEquals(1, gw.updates.size)
    }

    @Test fun colorChangeThatQualifiesReprocesses() {
        gw.put(ev("b", color = "3"))
        sync.poll(); assertTrue(gw.updates.isEmpty())
        gw.change("main", "b") { it.copy(colorId = "7") }
        sync.poll()
        assertEquals(listOf("b"), gw.updates.map { it.first })
    }

    @Test fun titleChangeThatQualifiesReprocesses() {
        gw.put(ev("b", title = "Practice"))
        sync.poll(); assertTrue(gw.updates.isEmpty())
        gw.change("main", "b") { it.copy(title = "Soccer practice") }
        sync.poll()
        assertEquals(1, gw.updates.size)
    }

    @Test fun unrelatedChangeDoesNotReprocess() {
        primeSync(); sync.poll()
        // attendees are not modelled; a description edit by the user and a reminder change are unrelated fields too
        gw.change("main", "a") { it.copy(description = "user note", popupReminders = listOf(10)) }
        sync.poll()
        assertTrue(gw.updates.isEmpty())
    }

    @Test fun expiredTokenFullResyncs() {
        primeSync(); sync.poll()
        gw.invalidateTokens()
        gw.syncCalls.clear()
        sync.poll()
        // each calendar: the stale token is rejected, then a full sync (token null) follows
        assertEquals(6, gw.syncCalls.size)
        assertEquals(3, gw.syncCalls.count { it == null })
        assertTrue(gw.updates.isEmpty(), "unchanged events are not reprocessed after a resync")
    }

    @Test fun deletedEventDropsFingerprint() {
        primeSync()
        assertNotNull(store.get("fp|main|a"))
        gw.delete("main", "a")
        sync.poll()
        assertNull(store.get("fp|main|a"))
        assertTrue(gw.updates.isEmpty())
    }

    @Test fun fullSyncPrunesFingerprintsOfVanishedEvents() {
        primeSync()
        store.put("fp|main|ghost", "x")
        gw.invalidateTokens()
        sync.poll()
        assertNull(store.get("fp|main|ghost"))
        assertNotNull(store.get("fp|main|a"))
    }

    @Test fun eventsOutsideWindowOrPastAreIgnoredBySync() {
        gw.put(ev("far", color = "7", startH = 24 * 10)); gw.put(ev("old", color = "7", startH = -5))
        sync.poll()
        assertTrue(gw.updates.isEmpty())
        gw.change("main", "far") { it.copy(location = "x") }
        sync.poll()
        assertTrue(gw.updates.isEmpty())
        assertNull(store.get("fp|main|far"))
    }

    @Test fun pollSkippedWhenLocked() {
        gw.put(ev("a", color = "7"))
        EventProcessor.lock.lock()
        try {
            var ran = true
            val t = Thread { ran = sync.poll() }
            t.start(); t.join()
            assertFalse(ran)
        } finally { EventProcessor.lock.unlock() }
        assertTrue(gw.syncCalls.isEmpty())
    }

    @Test fun forceRefreshReprocessesEverythingInWindow() {
        primeSync()
        val fs = ForecastService(TierSelector(listOf(provider)), null, clock)
        val p = EventProcessor(gw, fs, LocationResolver(settings, null, store), settings, clock, store, forceRefresh = true)
        p.processDays((0..5).toList())
        assertEquals(1, gw.updates.size) // the one qualifying event, even though its fingerprint matches
    }

    // ---- review round 1: isolation, fingerprint ordering, logging ----

    @Test fun oneFailingWriteDoesNotAbortTheDay() {
        gw.put(ev("bad", color = "7")); gw.put(ev("good", color = "7", startH = 6))
        gw.failUpdatesFor += "bad"
        proc.processDay(0)
        assertEquals(listOf("good"), gw.updates.map { it.first })
        // the write failure and the failed error-marker write are both recorded, both for the bad event only
        assertTrue(proc.problems.isNotEmpty() && proc.problems.all { it.contains("bad") })
    }

    @Test fun missingRunCalendarMarksOnlyThatEvent() {
        gw.calendars.remove("exercise")
        gw.put(ev("r", color = "7", title = "Run club")); gw.put(ev("other", color = "7", title = "Picnic", startH = 6))
        proc.processDay(0)
        val r = gw.events["main|r"]!!
        assertTrue(r.title.endsWith("|❌"), r.title)
        assertTrue(r.description.contains("No calendar named 'Exercise' found."))
        assertTrue(gw.events["main|other"]!!.title.contains("|🔥"))
        assertTrue(proc.problems.isNotEmpty())
    }

    @Test fun missingCalendarNameIsAProblem() {
        gw.calendars.remove("astronomy")
        proc.processDay(0)
        assertTrue(proc.problems.any { it.contains("Astronomy") })
    }

    @Test fun fingerprintWrittenOnlyAfterSuccessfulWrite() {
        gw.put(ev("a", color = "7"))
        gw.failUpdatesFor += "a"
        proc.processDay(0)
        assertNull(store.get("fp|main|a"))
        gw.failUpdatesFor.clear()
        proc.processDay(0)
        assertNotNull(store.get("fp|main|a"))
    }

    @Test fun failedWriteIsRetriedByNextSyncAfterChange() {
        gw.put(ev("a", color = "7"))
        gw.failUpdatesFor += "a"
        sync.poll()
        assertTrue(gw.updates.isEmpty())
        assertNull(store.get("fp|main|a"))
        assertTrue(proc.problems.isNotEmpty())
        gw.failUpdatesFor.clear()
        gw.change("main", "a") { it.copy(location = "elsewhere") }
        sync.poll()
        assertEquals(listOf("a"), gw.updates.map { it.first })
    }

    @Test fun syncFailureOnOneEventDoesNotStopOthersOrTheToken() {
        gw.put(ev("bad", color = "7")); gw.put(ev("good", color = "7", startH = 6))
        gw.failUpdatesFor += "bad"
        sync.poll()
        assertEquals(listOf("good"), gw.updates.map { it.first })
        // round 4: the token no longer moves past a failed event (it is replayed next poll, bounded by MAX_FAILED_POLLS)
        assertNull(store.get("sync|main"))
    }

    @Test fun astroFailureIsLogged() {
        val logs = mutableListOf<String>()
        val fs = ForecastService(TierSelector(listOf(provider)), object : AstroProvider {
            override fun fetch(lat: Double, lon: Double): List<AstroPoint> = throw ProviderException("down")
        }, clock, log = { logs += it })
        assertNull(fs.astro(Coordinates(1.0, 1.0)))
        assertTrue(logs.single().contains("7Timer failed"))
    }

    @Test fun geocoderFailureAndDefaultFallbackAreLogged() {
        val logs = mutableListOf<String>()
        val r = LocationResolver(settings, Geocoding { throw java.io.IOException("no network") }, store) { logs += it }
        assertNull(r.resolve("Some Stadium"))
        assertTrue(logs.single().contains("geocoder failed") && logs.single().contains("no network"))
        val logs2 = mutableListOf<String>()
        val p = EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), null, clock), LocationResolver(settings, null, store), settings, clock, store, { logs2 += it })
        gw.put(ev("a", color = "7", loc = "Unknown Place")); proc = p
        p.processDay(0)
        assertTrue(logs2.any { it.contains("using the default location") })
    }

    @Test fun badProfilePatternIsLogged() {
        val logs = mutableListOf<String>()
        assertNull(matchProfile(listOf(ClothingProfile("bad", "([")), "x") { logs += it })
        assertTrue(logs.single().contains("bad pattern"))
    }

    @Test fun forceRefreshIsPerRunNotSharedState() {
        gw.put(ev("a", cal = "run"))
        val fs = ForecastService(TierSelector(listOf(provider)), null, clock)
        fun p(force: Boolean) = EventProcessor(gw, fs, LocationResolver(settings, null, store), settings, clock, store, forceRefresh = force)
        p(false).processDay(0); assertEquals(1, provider.fetches)
        p(false).processDay(0); assertEquals(1, provider.fetches)  // cached
        p(true).processDay(0); assertEquals(2, provider.fetches)   // forced
        p(false).processDay(0); assertEquals(2, provider.fetches)  // the flag did not stick
    }

    // ---- review round 2 ----

    private fun loggingProcessor(logs: MutableList<String>, astro: AstroProvider? = null, geo: Geocoding? = null) =
        EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), astro, clock), LocationResolver(settings, geo, store) { logs += it },
            settings, clock, store, { logs += it })

    @Test fun astroFailureReachesTheRunLogThroughTheProcessor() {
        val logs = mutableListOf<String>()
        gw.put(ev("s", cal = "astro", title = "Imaging"))
        loggingProcessor(logs, astro = object : AstroProvider {
            override fun fetch(lat: Double, lon: Double): List<AstroPoint> = throw ProviderException("down")
        }).processDay(0)
        assertTrue(logs.any { it.contains("7Timer failed") }, logs.toString())
        assertEquals(1, gw.updates.size) // the event is still written
    }

    @Test fun lockSkippedRunsAreReportedAsProblems() {
        EventProcessor.lock.lock()
        try {
            val t = Thread { proc.processDay(0); sync.poll() }
            t.start(); t.join()
        } finally { EventProcessor.lock.unlock() }
        assertEquals(2, proc.problems.size)
        assertTrue(proc.problems.all { it.contains("another run is active") })
    }

    @Test fun locationTextNeverReachesTheLog() {
        val logs = mutableListOf<String>()
        gw.put(ev("a", color = "7", loc = "Secret Street 1, Hometown"))
        loggingProcessor(logs, geo = Geocoding { null }).processDay(0)
        assertTrue(logs.any { it.contains("geocoder found no match") }, logs.toString())
        assertTrue(logs.any { it.contains("using the default location") })
        assertTrue(logs.none { it.contains("Secret") || it.contains("Hometown") }, logs.toString())
        val failing = mutableListOf<String>()
        LocationResolver(settings, Geocoding { throw java.io.IOException("offline") }, MemoryStore()) { failing += it }.resolve("Secret Street 1")
        assertTrue(failing.none { it.contains("Secret") })
    }

    @Test fun duplicateOverrideTextKeepsLineOrderSoLastLineWins() {
        val p = parseOverrides(listOf("PARK; 1.0; 1.0", "ZOO; 2.0; 2.0", "PARK; 3.0; 3.0", "", "bad line", "X; 99; 0").joinToString(System.lineSeparator()))
        assertEquals(listOf("ZOO", "PARK"), p.overrides.keys.toList())
        assertEquals(2, p.problems.size)
        assertTrue(p.problems.all { !it.contains("bad line") }, "problem text must not echo the line")
        val s = settings.copy(locationOverrides = p.overrides)
        // both keys match: the later line (PARK) wins
        assertEquals(Coordinates(3.0, 3.0), LocationResolver(s, null, MemoryStore()).resolve("zoo by the park"))
    }

    @Test fun tierFallbackIsLoggedWithCause() {
        val logs = mutableListOf<String>()
        val h = FakeHttp(mapOf(
            "https://api.weather.gov/points/" to HttpResponse(200, "not json"),
            "https://api.open-meteo.com" to HttpResponse(200, fixture("om-nyc.json")),
        ))
        val s = TierSelector(listOf(WeatherGovProvider(h), OpenMeteoProvider(h))).fetch(40.7128, -74.006) { logs += it }
        assertEquals("Open-Meteo", s.source)
        val line = logs.single()
        assertTrue(line.startsWith("weather.gov:") && line.endsWith("used Open-Meteo"), line)
        assertTrue(line.contains("cause:") && line.contains("Exception"), line)
    }

    @Test fun finalFailureKeepsCauses() {
        val h = FakeHttp(mapOf("https://api.open-meteo.com" to HttpResponse(200, "garbage")))
        val e = assertThrows(ProviderException::class.java) { TierSelector(listOf(OpenMeteoProvider(h))).fetch(41.9, 12.5) }
        assertTrue(e.message!!.contains("cause:"), e.message)
    }

    // ---- review round 3 ----

    @Test fun nonPopupRemindersAreCarriedThroughAReminderPatch() {
        val email = listOf(Reminder("email", 30))
        gw.put(ev("r", cal = "run", title = "Long Run").copy(otherReminders = email))
        proc.processDay(0)
        assertEquals(email, gw.otherSeen["r"])
    }

    @Test fun changePollFailureDoesNotAbortTheCaller() {
        gw.failCalendarLookup = true
        assertDoesNotThrow { sync.poll() }
        assertTrue(proc.problems.any { it.contains("change poll") })
        assertFalse(EventProcessor.lock.isLocked, "lock released")
    }

    @Test fun refreshAllFetchesEachLocationOncePerRun() {
        gw.put(ev("a", color = "7")); gw.put(ev("b", color = "7", startH = 7)); gw.put(ev("c", cal = "run", startH = 9))
        val fs = ForecastService(TierSelector(listOf(provider)), null, clock)
        fun p() = EventProcessor(gw, fs, LocationResolver(settings, null, store), settings, clock, store, forceRefresh = true)
        p().processDay(0)
        assertEquals(1, provider.fetches)  // forced once, then reused for the other two events
        p().processDay(0)
        assertEquals(2, provider.fetches)  // the next forced run refreshes again
    }

    @Test fun astroFailureIsRecordedOnceAndNotRetriedWithinARun() {
        var calls = 0
        val astro = object : AstroProvider {
            override fun fetch(lat: Double, lon: Double): List<AstroPoint> { calls++; throw ProviderException("down") }
        }
        gw.put(ev("s1", cal = "astro", title = "Imaging")); gw.put(ev("s2", cal = "astro", title = "Imaging 2", startH = 8))
        val p = EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), astro, clock), LocationResolver(settings, null, store), settings, clock, store)
        p.processDay(0)
        assertEquals(1, calls)
        assertEquals(1, p.problems.count { it.contains("7Timer failed") })
        assertEquals(2, gw.updates.size)
        // a new run (new processor) asks again: the negative cache is per run
        EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), astro, clock), LocationResolver(settings, null, store), settings, clock, store).processDay(0)
        assertEquals(2, calls)
    }

    @Test fun eventWithoutForecastDataMakesTheRunPartial() {
        val short = FlatProvider(Instant.parse("2026-12-29T00:00:00Z"), hours = 10)
        val p = EventProcessor(gw, ForecastService(TierSelector(listOf(short)), null, clock), LocationResolver(settings, null, store), settings, clock, store)
        gw.put(ev("far", cal = "run", startH = 8))
        p.processDay(0)
        assertTrue(gw.updates.isEmpty())
        assertTrue(p.problems.single().contains("no forecast data for event far"))
        assertNull(store.get("fp|run|far"))
    }

    @Test fun malformedGridValueIsLabelled() {
        val bad = """{"properties":{"temperature":{"values":[{"validTime":"2026-12-29T12:00:00+00:00/PT3H","value":1},{"validTime":"garbage","value":2}]}}}"""
        val e = assertThrows(ProviderException::class.java) { WeatherGovProvider(FakeHttp(emptyMap())).parseGrid(bad) }
        assertTrue(e.message!!.contains("grid parse"))
        assertNotNull(e.cause)
        val e2 = assertThrows(ProviderException::class.java) { WeatherGovProvider(FakeHttp(emptyMap())).parseGrid("""{"properties":{"temperature":{"values":[{"value":2}]}}}""") }
        assertTrue(e2.cause!!.message!!.contains("without validTime"))
    }

    @Test fun historyKeepsRealRunsAndOnlyNewPollFailures() {
        assertFalse(historyDecision(true, true, listOf("done"), null).record)
        assertTrue(historyDecision(true, true, listOf("PROBLEM: x", "done"), null).record)
        assertTrue(historyDecision(false, true, listOf("done"), "old").record)
        val first = historyDecision(true, false, listOf("FAILED: IOException: offline"), null)
        assertTrue(first.record)
        val repeat = historyDecision(true, false, listOf("FAILED: IOException: offline"), first.failureKey)
        assertFalse(repeat.record)
        assertTrue(historyDecision(true, false, listOf("FAILED: other"), first.failureKey).record)
        assertNull(historyDecision(true, true, listOf("done"), first.failureKey).failureKey) // recovery resets the key
        assertEquals(first.failureKey, historyDecision(false, false, listOf("x"), first.failureKey).failureKey) // other runs leave it alone
    }

    // ---- review round 4 ----

    private fun changeThenFail(id: String = "a") {
        primeSync(); sync.poll()
        gw.change("main", id) { it.copy(location = "Elsewhere") }
        gw.failUpdatesFor += id
    }

    @Test fun failedEventIsReplayedByTheNextPoll() {
        changeThenFail()
        sync.poll()
        assertTrue(gw.updates.isEmpty())
        gw.failUpdatesFor.clear()
        sync.poll()
        assertEquals(listOf("a"), gw.updates.map { it.first })
        gw.updates.clear(); sync.poll()
        assertTrue(gw.updates.isEmpty(), "after a success the echo and the replay cause no more work")
    }

    @Test fun permanentlyFailingEventIsRetriedBoundedTimes() {
        changeThenFail()
        val before = gw.updateAttempts
        repeat(ChangeSync.MAX_FAILED_POLLS) { sync.poll() }
        val attempts = gw.updateAttempts - before
        assertTrue(attempts > 0)
        assertTrue(proc.problems.any { it.contains("gave up retrying") })
        sync.poll(); sync.poll()
        assertEquals(before + attempts, gw.updateAttempts, "no retries after giving up")
    }

    @Test fun calendarIdsStayOutOfProblemsAndLogs() {
        val g = FakeGateway(clock)
        g.addCalendar("Main", "alice@example.com"); g.addCalendar("Exercise", "run"); g.addCalendar("Astronomy", "astro")
        g.put(ev("a", cal = "alice@example.com", color = "7")); g.failUpdatesFor += "a"
        val logs = mutableListOf<String>()
        val st = MemoryStore()
        val p = EventProcessor(g, ForecastService(TierSelector(listOf(provider)), null, clock), LocationResolver(settings, null, st), settings, clock, st, { logs += it })
        p.processDay(0)
        ChangeSync(g, p, clock, st) { logs += it }.poll()
        assertTrue(p.problems.isNotEmpty())
        assertTrue((p.problems + logs).none { it.contains("alice@example.com") }, (p.problems + logs).toString())
        assertTrue(p.problems.any { it.contains("main-") }, "a short label is used instead")
        assertEquals(calendarLabel(CalKind.MAIN, "x"), calendarLabel(CalKind.MAIN, "x"))
        assertNotEquals(calendarLabel(CalKind.MAIN, "x"), calendarLabel(CalKind.MAIN, "y"))
    }

    @Test fun overnightEventUsesEachHoursOwnSunTimes() {
        // New York, 2026-12-30 02:00Z (21:00 EST on the 29th) to 16:00Z: sunrise on the 30th is about 12:17Z
        val start = Instant.parse("2026-12-30T02:00:00Z")
        gw.put(ev("night", cal = "astro", title = "Imaging").copy(start = start, end = Instant.parse("2026-12-30T16:00:00Z")))
        proc.processDay(0)
        val d = gw.events["astro|night"]!!.description
        val line = d.substringAfter("<strong>🌞</strong>: ").substringBefore("<br>")
        val phases = line.split(" ➡ ")
        assertEquals("night", phases.first())
        assertTrue(line.contains("dawn ➡ day"), line)
        assertEquals("day", phases.last())
    }

    @Test fun hugeAndMalformedValidTimeDurationsAreBounded() {
        val p = WeatherGovProvider(FakeHttp(emptyMap()))
        fun grid(dur: String) = """{"properties":{"temperature":{"values":[{"validTime":"2026-12-29T12:00:00+00:00/$dur","value":1}]}}}"""
        assertEquals(WeatherGovProvider.MAX_RANGE_HOURS.toInt(), p.parseGrid(grid("PT2000000H")).size)
        assertTrue(p.parseGrid(grid("PT0H")).isEmpty())
        for (bad in listOf("PT99999999999999999999H", "PTxH", "garbage")) {
            val e = assertThrows(ProviderException::class.java) { p.parseGrid(grid(bad)) }
            assertTrue(e.message!!.contains("grid parse"), bad)
        }
    }

    // ---- review round 5 ----

    @Test fun blankTitlePatternMatchesNothingAndIsRejectedOnImport() {
        val logs = mutableListOf<String>()
        assertNull(matchProfile(listOf(ClothingProfile("all", ""), ClothingProfile("ws", "   ")), "Anything") { logs += it })
        assertEquals(2, logs.size)
        assertNotNull(ClothingProfile("all", " ").regexProblem())
        val r = ClothingJson.import("""{"profiles":[{"name":"NoRegex"}]}""")
        assertTrue(r.errors.any { it.contains("title pattern is empty") }, r.errors.toString())
        // a profile after the blank one can still match
        assertEquals("B", matchProfile(listOf(ClothingProfile("A", ""), ClothingProfile("B", "run")), "Run")!!.name)
    }

    @Test fun blankSoccerAndRaceSettingsMatchNothing() {
        val s = settings.copy(soccerTitle = "", raceTitle = " ")
        val p = EventProcessor(gw, ForecastService(TierSelector(listOf(provider)), null, clock), LocationResolver(s, null, store), s, clock, store)
        assertFalse(p.qualifies(CalKind.MAIN, ev("x", title = "Anything")))
        gw.put(ev("r", cal = "run", title = "Long Run", startH = 5))
        p.processDay(0)
        assertEquals(listOf(5, 60, 15 * 60 + 300), gw.events["run|r"]!!.popupReminders) // no race reminder
    }

    @Test fun eventDescriptionGetsOnlyASanitizedErrorSummary() {
        val secret = "private body for someone@example.com"
        val boom = object : WeatherProvider {
            override val name = "x"
            override fun covers(lat: Double, lon: Double) = true
            override fun fetch(lat: Double, lon: Double): List<HourlyPoint> = throw java.io.IOException("Calendar API HTTP 403: $secret")
        }
        val p = EventProcessor(gw, ForecastService(TierSelector(listOf(boom)), null, clock), LocationResolver(settings, null, store), settings, clock, store)
        gw.put(ev("e", cal = "run", title = "Run"))
        p.processDay(0)
        val d = gw.events["run|e"]!!.description
        assertTrue(d.contains("Error At: "), d)
        // the provider error is ours (ProviderException), but the cause text (an IOException message) is not copied over
        assertFalse(d.contains("someone@example.com") || d.contains("private body"), d)
        assertTrue(p.problems.isNotEmpty())
        assertEquals("ConfigException: No calendar named 'X' found.", safeErrorText(ConfigException("No calendar named 'X' found.")))
        assertEquals("IOException", safeErrorText(java.io.IOException("secret")))
        assertEquals("ProviderException: no forecast data could be fetched", safeErrorText(ProviderException("anything")))
        val long = safeErrorText(ConfigException("a" + "b".repeat(500) + System.lineSeparator() + "c"))
        assertTrue(long.length < 260 && !long.contains(System.lineSeparator()), long)
    }
}
