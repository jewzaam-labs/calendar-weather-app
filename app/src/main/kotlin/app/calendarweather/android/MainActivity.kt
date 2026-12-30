package app.calendarweather.android

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.calendarweather.core.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Root() } } }
    }

    override fun onStart() {
        super.onStart()
        Scheduler.syncNow(this) // sync on app foreground
    }
}

private enum class Screen { HOME, SETTINGS, PROFILES, CREDITS }

@Composable
private fun Root() {
    var screen by remember { mutableStateOf(Screen.HOME) }
    Column(Modifier.fillMaxSize().padding(16.dp).statusBarsPadding()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Screen.values().forEach { s ->
                if (s == screen) Button(onClick = {}) { Text(s.name.lowercase()) }
                else OutlinedButton(onClick = { screen = s }) { Text(s.name.lowercase()) }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (screen) {
                Screen.HOME -> Home()
                Screen.SETTINGS -> SettingsScreen()
                Screen.PROFILES -> ProfilesScreen()
                Screen.CREDITS -> Credits()
            }
        }
    }
}

@Composable
private fun Home() {
    val ctx = LocalContext.current
    val repo = remember { SettingsRepo(ctx) }
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf<Boolean?>(null) }
    var log by remember { mutableStateOf(RunLog.text(ctx)) }
    var authError by remember { mutableStateOf<String?>(null) }
    fun apply(s: AuthState) { signedIn = s is AuthState.Token; authError = (s as? AuthState.Error)?.cause?.toString() }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        scope.launch { apply(Auth.state(ctx)) }
    }
    LaunchedEffect(Unit) { apply(Auth.state(ctx)) }

    Text("Google Calendar: " + when (signedIn) { true -> "authorized"; false -> "not authorized"; null -> "checking" })
    authError?.let { Text("Authorization check failed: $it") }
    Button(onClick = {
        scope.launch {
            when (val s = Auth.state(ctx)) {
                is AuthState.NeedsConsent -> s.result.pendingIntent?.let { consent.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
                else -> apply(s)
            }
        }
    }) { Text("Sign in with Google") }
    Spacer(Modifier.height(8.dp))
    Text("Update now")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, a) in listOf("Today" to Action.TODAY, "Tomorrow" to Action.TOMORROW, "Future" to Action.FUTURE)) {
            Button(onClick = { scope.launch { Runner.run(ctx, a); log = RunLog.text(ctx) } }) { Text(label) }
        }
    }
    Button(onClick = { scope.launch { Runner.run(ctx, Action.REFRESH_ALL); log = RunLog.text(ctx) } }) { Text("Refresh all now") }
    Spacer(Modifier.height(12.dp))
    Text("Run history (latest first, last 10 of up to ${RunLog.MAX_ENTRIES})", style = MaterialTheme.typography.titleSmall)
    OutlinedButton(onClick = { log = RunLog.text(ctx) }) { Text("Reload log") }
    Text(log, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Field(label: String, value: String, minLines: Int = 1, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, minLines = minLines, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun SettingsScreen() {
    val ctx = LocalContext.current
    val repo = remember { SettingsRepo(ctx) }
    var main by remember { mutableStateOf(repo.mainCalendars) }
    var run by remember { mutableStateOf(repo.runCalendar) }
    var astro by remember { mutableStateOf(repo.astronomyCalendar) }
    var color by remember { mutableStateOf(repo.outsideColor) }
    var dlat by remember { mutableStateOf(repo.defaultLat) }
    var dlon by remember { mutableStateOf(repo.defaultLon) }
    var over by remember { mutableStateOf(repo.overrides) }
    Field("Main calendar names (one per line)", main, 2) { main = it; repo.mainCalendars = it }
    Field("Run calendar name", run) { run = it; repo.runCalendar = it }
    Field("Astronomy calendar name", astro) { astro = it; repo.astronomyCalendar = it }
    Field("Outdoor event color id (Google color id, default 7)", color) { color = it; repo.outsideColor = it }
    Field("Default latitude", dlat) { dlat = it; repo.defaultLat = it }
    Field("Default longitude", dlon) { dlon = it; repo.defaultLon = it }
    Field("Location overrides: text; latitude; longitude (one per line)", over, 4) { over = it; repo.overrides = it }
    repo.parse().problems.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    Text("Clothing rules and title patterns are edited on the profiles screen.", style = MaterialTheme.typography.bodySmall)
}

private const val MAX_IMPORT_BYTES = 1_000_000

private class TooLarge : java.io.IOException("file is larger than the limit")

/** Reads the stream, or throws [TooLarge] when it holds more than [limit] bytes. Never holds more than limit + 1 bytes. */
private fun readAtMost(input: java.io.InputStream, limit: Int): String {
    val buf = ByteArray(limit + 1)
    var n = 0
    while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
    if (n > limit) throw TooLarge()
    return String(buf, 0, n, Charsets.UTF_8)
}

private class RuleRow(where: String = "", what: String = "", min: String = "", max: String = "", cond: String = "") {
    var where by mutableStateOf(where)
    var what by mutableStateOf(what)
    var min by mutableStateOf(min)
    var max by mutableStateOf(max)
    var cond by mutableStateOf(cond)
}

private class ProfileEdit(p: ClothingProfile) {
    var name by mutableStateOf(p.name)
    var regex by mutableStateOf(p.titleRegex)
    var offset by mutableStateOf(p.tempOffsetF.toString())
    var isRun by mutableStateOf(p.isRun)
    var areas by mutableStateOf(p.areas.joinToString(", "))
    val rules = mutableStateListOf<RuleRow>().also { l ->
        p.rules.forEach { l += RuleRow(it.where, it.what, it.minF?.let(::jsNum) ?: "", it.maxF?.let(::jsNum) ?: "", it.condition ?: "") }
    }

    /** Non-blank number fields that do not parse. They must be reported, not read as 0 or as an open bound. */
    fun numberProblems(): List<String> {
        val out = mutableListOf<String>()
        if (offset.isNotBlank() && offset.trim().toDoubleOrNull() == null) out += "profile '${name.trim()}': temperature offset is not a number"
        rules.forEachIndexed { i, r ->
            if (r.min.isNotBlank() && r.min.trim().toDoubleOrNull() == null) out += "profile '${name.trim()}', rule ${i + 1}: min is not a number"
            if (r.max.isNotBlank() && r.max.trim().toDoubleOrNull() == null) out += "profile '${name.trim()}', rule ${i + 1}: max is not a number"
        }
        return out
    }

    fun build(): ClothingProfile = ClothingProfile(
        name.trim(), regex, offset.trim().toDoubleOrNull() ?: 0.0, isRun, areas.split(",").map { it.trim() }.filter { it.isNotEmpty() },
        rules.map { ClothingRule(it.where.trim(), it.what.trim(), it.min.trim().toDoubleOrNull(), it.max.trim().toDoubleOrNull(), it.cond.trim().ifEmpty { null }) },
    )
}

private fun problems(list: List<ClothingProfile>): List<String> {
    val e = mutableListOf<String>()
    for (p in list) {
        if (p.name.isBlank()) e += "a profile has no name"
        p.regexProblem()?.let { e += it }
        p.rules.forEach { r -> r.problem(p.areas)?.let { e += "profile '${p.name}': $it" } }
    }
    if (list.count { it.isRun } > 1) e += "only one profile may have isRun set"
    return e
}

@Composable
private fun ProfilesScreen() {
    val ctx = LocalContext.current
    val repo = remember { SettingsRepo(ctx) }
    val loaded = remember { ClothingJson.import(repo.profilesJson) }
    val edits = remember { mutableStateListOf<ProfileEdit>().also { l -> loaded.profiles.forEach { l += ProfileEdit(it) } } }
    var messages by remember { mutableStateOf(loaded.errors.map { "Stored profiles have problems: $it" }) }

    fun validate(): List<String> = edits.flatMap { it.numberProblems() } + problems(edits.map { it.build() })

    // Saving drops stored profiles or rules that failed to load. The stored text is re-read on every save (never a copy
    // from when the screen opened), warned about once, and kept as a backup before it is replaced.
    var confirmDiscard by remember { mutableStateOf(false) }
    fun save() {
        val list = edits.map { it.build() }
        val errs = validate()
        if (errs.isNotEmpty()) { messages = errs; return }
        val storedErrors = ClothingJson.import(repo.profilesJson).errors
        if (storedErrors.isNotEmpty() && !confirmDiscard) {
            confirmDiscard = true
            messages = listOf("Some stored profiles or rules could not be loaded and are not shown here. Press Save again to replace the stored profiles with what is shown (the old text is kept as a backup).") +
                storedErrors
            return
        }
        repo.profilesBackupJson = ClothingJson.backupToKeep(repo.profilesJson, repo.profilesBackupJson)
        repo.profilesJson = ClothingJson.export(list)
        confirmDiscard = false
        messages = listOf("Saved.")
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val errs = validate()
        messages = if (errs.isNotEmpty()) listOf("Export refused, fix these first:") + errs else try {
            ctx.contentResolver.openOutputStream(uri)?.use { o -> o.write(ClothingJson.export(edits.map { p -> p.build() }).toByteArray()) }
                ?: throw java.io.IOException("no output stream")
            listOf("Exported.")
        } catch (e: Exception) { listOf("Export failed: ${e.javaClass.simpleName}") }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val text = try {
            ctx.contentResolver.openInputStream(uri)?.use { readAtMost(it, MAX_IMPORT_BYTES) }
                ?: throw java.io.IOException("no input stream")
        } catch (e: Exception) {
            messages = listOf(if (e is TooLarge) "Import refused: file is larger than 1 MB." else "Import failed: ${e.javaClass.simpleName}")
            return@rememberLauncherForActivityResult
        }
        val r = ClothingJson.import(text)
        val errs = r.errors + problems(r.profiles).filter { it !in r.errors }
        if (errs.isEmpty()) {
            edits.clear(); r.profiles.forEach { edits += ProfileEdit(it) }
            repo.profilesBackupJson = ClothingJson.backupToKeep(repo.profilesJson, repo.profilesBackupJson)
            repo.profilesJson = ClothingJson.export(r.profiles); confirmDiscard = false
            messages = listOf("Imported ${r.profiles.size} profiles.")
        } else messages = listOf("Import refused, nothing changed:") + errs
    }

    Text("Clothing profiles. The first profile whose pattern matches the title applies.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { save() }) { Text("Save") }
        OutlinedButton(onClick = { import.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import") }
        OutlinedButton(onClick = { export.launch("clothing-profiles.json") }) { Text("Export") }
    }
    messages.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    edits.toList().forEach { p ->
      key(p) {
        Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Column(Modifier.padding(8.dp)) {
                Field("Name", p.name) { p.name = it }
                Field("Title pattern (regex, case insensitive)", p.regex) { p.regex = it }
                Field("Temperature offset (F, added before matching)", p.offset) { p.offset = it }
                Field("Areas in display order (comma separated)", p.areas) { p.areas = it }
                Row { Checkbox(p.isRun, { p.isRun = it }); Text("Run profile (reminders and race reminder)") }
                Text("Rules: area, item, min F (blank open), max F (blank open), condition flag")
                p.rules.toList().forEach { r ->
                    key(r) { // rows are keyed by the object, so deleting one never leaves its text on a neighbour
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(r.where, { r.where = it }, Modifier.weight(1f), singleLine = true, label = { Text("area") })
                            OutlinedTextField(r.what, { r.what = it }, Modifier.weight(1.4f), singleLine = true, label = { Text("item") })
                            OutlinedTextField(r.min, { r.min = it }, Modifier.weight(0.7f), singleLine = true, label = { Text("min") })
                            OutlinedTextField(r.max, { r.max = it }, Modifier.weight(0.7f), singleLine = true, label = { Text("max") })
                            OutlinedTextField(r.cond, { r.cond = it }, Modifier.weight(1.2f), singleLine = true, label = { Text("cond") })
                        }
                        TextButton(onClick = { p.rules.remove(r) }) { Text("Delete rule") }
                    }
                }
                Row {
                    TextButton(onClick = { p.rules += RuleRow(where = p.areas.split(",").firstOrNull()?.trim() ?: "") }) { Text("Add rule") }
                    TextButton(onClick = { edits.remove(p) }) { Text("Delete profile") }
                }
            }
        }
      }
    }
    OutlinedButton(onClick = { edits += ProfileEdit(ClothingProfile("New", "")) }) { Text("Add profile") }
}

@Composable
private fun Credits() {
    Text("Credits and terms", style = MaterialTheme.typography.titleMedium)
    Text(
        "Weather data for US locations comes from the U.S. National Weather Service (weather.gov), which is public domain. " +
            "This app is not endorsed by or affiliated with the National Weather Service.\n\n" +
            "Elsewhere, and as a fallback, weather data comes from Open-Meteo.com (https://open-meteo.com), licensed CC BY 4.0. " +
            "The free Open-Meteo API is for non-commercial use only.\n\n" +
            "Astronomy seeing and transparency come from 7Timer! (http://www.7timer.info), free for non-commercial use and provided at your own risk.\n\n" +
            "Sunrise, sunset and twilight times are computed on the device with the NOAA solar equations.\n\n" +
            "This is a personal, non-commercial app."
    )
}
