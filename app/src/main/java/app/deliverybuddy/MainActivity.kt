package app.deliverybuddy

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as SysSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Calendar

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) { Root(vm) }
        }
        if (savedInstanceState == null) readPart(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readPart(intent) }

    private fun readPart(i: Intent) { i.getIntExtra(PART, 0).let { if (it > 0) vm.wantPart.value = it } }

    companion object {
        private const val PART = "part"
        fun partIntent(ctx: Context, number: Int): Intent = Intent(ctx, MainActivity::class.java).putExtra(PART, number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onStart() {
        super.onStart()
        Repo.dropOld()
        Updater.checkOnOpen(this)
        // Android may have closed the app mid-run; pick the reminders back up.
        if (Repo.data.value.run != null && !RunService.running && has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            RunService.start(this); Reminders.schedule(this)
        }
    }
}

private const val MAPS = "com.google.android.apps.maps"

private fun Context.locationOn() = getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)

fun openMaps(ctx: Context, link: String) {
    val i = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try { ctx.startActivity(Intent(i).setPackage(MAPS)) }
    catch (e: ActivityNotFoundException) {
        try { ctx.startActivity(i) } catch (e: ActivityNotFoundException) { Toast.makeText(ctx, "Google Maps isn't installed", Toast.LENGTH_LONG).show() }
    }
}

private fun openWeb(ctx: Context, url: String) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    catch (e: ActivityNotFoundException) { Toast.makeText(ctx, "No web browser found. The address is $url", Toast.LENGTH_LONG).show() }
}

private fun open(ctx: Context, vararg intents: Intent) {
    for (i in intents) try { ctx.startActivity(i); return } catch (_: Exception) {}
    Toast.makeText(ctx, "Couldn't open that settings page", Toast.LENGTH_LONG).show()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(vm: MainViewModel) {
    val ctx = LocalContext.current
    val data by vm.data.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val other by vm.otherDriver.collectAsStateWithLifecycle()
    val launch by vm.launchRun.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var openLicense by rememberSaveable { mutableStateOf<Int?>(null) }
    val licenses by produceState(emptyList<LicenseText>(), showAbout) { if (showAbout && value.isEmpty()) value = LicenseText.load(ctx) }
    val setup = !settings.setupDone
    // Each page keeps its own place. A new run and About always open at the top.
    val mainScroll = key(data.run?.startedAt) { rememberLazyListState() }
    val settingsScroll = key(showSettings) { rememberLazyListState() }
    val aboutScroll = key(showAbout) { rememberLazyListState() }

    LaunchedEffect(launch) {
        if (launch) {
            vm.launchRun.value = false
            RunService.start(ctx)
            Reminders.schedule(ctx)
            Parts.start(ctx, 1)
        }
    }
    val wanted by vm.wantPart.collectAsStateWithLifecycle()
    wanted?.let { number ->
        val notDone = Parts.notDoneBefore(data, number)
        if (Parts.of(data).none { it.number == number }) LaunchedEffect(number) { vm.wantPart.value = null }
        else if (notDone.isEmpty()) LaunchedEffect(number) { vm.wantPart.value = null; Parts.start(ctx, number) }
        else AlertDialog(
            onDismissRequest = { vm.wantPart.value = null }, title = { Text("Are these done?") },
            text = { Text(notDone.joinToString("\n") { "• ${it.title}" } + "\n\nThey come before part $number and aren't marked done. Part $number won't take you back to them.", Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ vm.wantPart.value = null; Parts.markDoneBefore(ctx, number); Parts.start(ctx, number) }) { Text("All done, start part $number") } },
            dismissButton = { TextButton({ vm.wantPart.value = null }) { Text("Not yet") } },
        )
    }
    BackHandler(showSettings && !setup) { showSettings = false }
    BackHandler(showAbout) { showAbout = false }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (showAbout) "About and licenses" else if (setup) "Set up" else if (showSettings) "Settings" else if (data.run != null) "Current run" else "Delivery Buddy") },
            navigationIcon = { if (showAbout) IconButton(onClick = { showAbout = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } else if (showSettings && !setup) IconButton(onClick = { showSettings = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { if (!showSettings && !setup) IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "Settings") } },
        )
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(), if (showAbout) aboutScroll else if (setup || showSettings) settingsScroll else mainScroll, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                showAbout -> aboutPage(licenses, openLicense) { openLicense = it }
                setup || showSettings -> item { SettingsPage(vm, settings, setup, onAbout = { showAbout = true }) { showSettings = false } }
                data.run != null -> runPage(vm, data)
                else -> { item { UpdateCard(onlyIfFound = true) }; item { ScanButtons(vm) }; stopsPage(vm, data) }
            }
        }
    }

    busy?.let { AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(); Spacer(Modifier.width(16.dp)); Text(it) } }) }
    other?.let { scan -> AlertDialog(
        onDismissRequest = {}, title = { Text("This screen is for a different driver") },
        text = { Text("It says ${scan.driver}. The list so far is for ${data.driver}. Add these orders too?") },
        confirmButton = { TextButton({ vm.addOtherDriver(true) }) { Text("Add them") } }, dismissButton = { TextButton({ vm.addOtherDriver(false) }) { Text("Don't add") } },
    ) }
    message?.let { AlertDialog(onDismissRequest = { vm.message.value = null }, confirmButton = { TextButton({ vm.message.value = null }) { Text("OK") } }, text = { Text(it) }) }
}

// ---------------------------------------------------------------- checking the stops

@Composable
private fun ScanButtons(vm: MainViewModel) {
    val ctx = LocalContext.current
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> photo?.let { if (ok) vm.scan(it) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::scan) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            photo = vm.newPhotoUri()
            try { take.launch(photo!!) } catch (e: ActivityNotFoundException) { Toast.makeText(ctx, "No camera app found", Toast.LENGTH_LONG).show() }
        }, modifier = Modifier.fillMaxWidth().height(60.dp)) { Text("Take a picture of the delivery screen") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f)) { Text("Pick a photo") }
            OutlinedButton({ vm.addStop() }, Modifier.weight(1f)) { Text("Type one in") }
        }
    }
}

private fun LazyListScope.stopsPage(vm: MainViewModel, data: Data) {
    if (data.stops.isEmpty()) return
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Check these against the screen", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ vm.clear() }) { Text("Clear all") }
        }
    }
    val warning = listOf(data.countWarning(), tooMany(data.stops.count { it.listed })).filter { it.isNotEmpty() }.joinToString("\n")
    if (warning.isNotEmpty()) item { Text(warning, color = MaterialTheme.colorScheme.error) }
    items(data.stops, key = { it.id }) { StopCard(vm, it) }
    item { StartButton(vm, data) }
}

@Composable
private fun StartButton(vm: MainViewModel, data: Data) {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf<String?>(null) }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) vm.startRun() else vm.message.value = "The app needs precise location to know when you're close. Turn it on in Settings, under Permissions."
    }
    fun go() {
        if (!ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) location.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        else if (!ctx.locationOn()) vm.message.value = "Turn on Location in the phone's quick settings first."
        else vm.startRun()
    }
    Button({
        fun list(title: String, which: List<Stop>) = if (which.isEmpty()) null else title + "\n" + which.joinToString("\n") { "• ${it.title.ifBlank { "Order ${it.orderId}" }}" }
        val stops = data.stops.filter { it.address.isNotBlank() }; val noPhone = stops.filter { it.phone.filter(Char::isDigit).length !in 10..11 }
        val look = listOfNotNull(data.countWarning().ifEmpty { null }, list("Phone number missing or incomplete:", noPhone), list("Red note not checked yet:", stops.filter { it.scanNote.isNotBlank() && it !in noPhone }))
        if (look.isEmpty()) go() else ask = look.joinToString("\n\n")
    }, Modifier.fillMaxWidth().height(64.dp)) { Text("Looks right. Open Google Maps", style = MaterialTheme.typography.titleMedium) }
    ask?.let { AlertDialog(
        onDismissRequest = { ask = null }, title = { Text("Check before you go") }, text = { Text(it, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton({ ask = null; go() }) { Text("Go anyway") } }, dismissButton = { TextButton({ ask = null }) { Text("Fix it") } },
    ) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopCard(vm: MainViewModel, s: Stop) {
    var pickTime by remember { mutableStateOf(false) }
    var showReminder by rememberSaveable { mutableStateOf(false) }
    val needsLook = s.warning.isNotBlank() && s.acceptedFor != s.address
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (s.orderId.isNotBlank()) Text("Order ${s.orderId}", style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField2("Address", s.address, Modifier.weight(1f), error = needsLook) { v -> vm.edit(s.id) { it.copy(address = v) } }
                IconButton({ vm.remove(s.id) }) { Icon(Icons.Filled.Close, "Remove this stop") }
            }
            if (needsLook) {
                Text(s.warning, color = MaterialTheme.colorScheme.error)
                if (s.lat != null) OutlinedButton({ vm.edit(s.id) { it.copy(acceptedFor = it.address) } }) { Text("That's right, use it") }
            }
            if (s.scanNote.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.scanNote, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton({ vm.edit(s.id) { it.copy(scanNote = "") } }) { Text("Checked") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField2("Phone", s.phone, Modifier.weight(1f), KeyboardType.Phone) { v -> vm.edit(s.id) { it.copy(phone = v) } }
                TextField2("Name", s.name, Modifier.weight(1f)) { v -> vm.edit(s.id) { it.copy(name = v) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton({ pickTime = true }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text(s.dueAt?.let { "Due ${clock(it)}" } ?: "Set due time") }
                TextButton({ showReminder = !showReminder }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    val parts = listOfNotNull(if (s.usesTime) s.remindAt?.let(::clock) ?: "set due time" else null, if (s.usesMiles) "${trim(s.miles)} mi" else null)
                    Text("Reminder: " + parts.joinToString(" or ").ifEmpty { "none" }, Modifier.weight(1f))
                    Icon(if (showReminder) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (showReminder) "Hide reminder choices" else "Change reminder")
                }
            }
            if (showReminder) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.remind == Remind.LOCATION, { vm.edit(s.id) { it.copy(remind = Remind.LOCATION) } }, { Text(Remind.LOCATION.chip) })
                FilterChip(s.remind == Remind.TIME, { if (s.dueAt == null) pickTime = true; vm.edit(s.id) { it.copy(remind = Remind.TIME) } }, { Text(Remind.TIME.chip) })
                FilterChip(s.remind == Remind.OFF, { vm.edit(s.id) { it.copy(remind = Remind.OFF) } }, { Text(Remind.OFF.chip) })
            }
            if (showReminder && s.remind != Remind.OFF) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.usesTime) NumberField("Minutes before", s.minutesBefore.toDouble(), Modifier.weight(1f), whole = true) { v -> vm.edit(s.id) { it.copy(minutesBefore = v.toInt()) } }
                if (s.usesMiles) NumberField("Miles away", s.miles, Modifier.weight(1f)) { v -> vm.edit(s.id) { it.copy(miles = v) } }
            }
        }
    }
    if (pickTime) {
        val c = Calendar.getInstance().apply { s.dueAt?.let { timeInMillis = it } }
        val t = rememberTimePickerState(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), is24Hour = false)
        AlertDialog(
            onDismissRequest = { pickTime = false }, title = { Text("Deliver by") }, text = { TimeInput(t) },
            confirmButton = { TextButton({
                val due = ClockTime(if (t.hour % 12 == 0) 12 else t.hour % 12, t.minute, t.hour >= 12).resolve(System.currentTimeMillis())
                vm.edit(s.id) { it.copy(dueAt = due, remind = Remind.TIME) }; pickTime = false
            }) { Text("Set") } },
            dismissButton = {
                if (s.dueAt != null) TextButton({ vm.edit(s.id) { it.copy(dueAt = null, remind = if (it.remind == Remind.TIME) Remind.LOCATION else it.remind) }; pickTime = false }) { Text("Remove time") }
                TextButton({ pickTime = false }) { Text("Cancel") }
            },
        )
    }
}

// ---------------------------------------------------------------- during the run

private fun LazyListScope.runPage(vm: MainViewModel, data: Data) {
    item {
        val parts = Parts.of(data)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.forEach { p ->
                val finished = p.left.isEmpty() && !p.endsAtStore
                Button({ vm.wantPart.value = p.number }, Modifier.fillMaxWidth().height(60.dp), enabled = !finished) { Text(p.label + if (finished) " (done)" else "") }
            }
            if (parts.size > 1) Text("Google Maps only takes 10 stops at a time. A popup offers the next part when you reach the end of one, or you can start it here. $MAPS_TIP")
            Text(data.run?.source ?: "", style = MaterialTheme.typography.bodySmall)
            if (data.run?.source == REAL_TIMES) LinkText(ORS_CREDIT, style = MaterialTheme.typography.bodySmall)
        }
    }
    itemsIndexed(data.stops, key = { _, s -> s.id }) { i, s ->
        val ctx = LocalContext.current
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("${i + 1}. ${s.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (s.name.isNotBlank()) Text(s.address)
                val late = s.dueAt != null && s.etaAt != null && s.etaAt > s.dueAt
                Text(
                    listOfNotNull(s.etaAt?.let { "There around ${clock(it)}" }, s.dueAt?.let { "due ${clock(it)}" }).joinToString(", ") + if (late) ". Might be late" else "",
                    color = if (late) MaterialTheme.colorScheme.error else LocalContentColor.current,
                )
                Text(when {
                    s.visited -> "Done"
                    s.reminded -> "Reminder already popped up"
                    else -> s.reminderText()
                })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.phone.isNotBlank()) Button({ placeCall(ctx, s.phone) }) { Text("Call ${s.phone}") }
                    TextButton({ Repo.updateStop(s.id) { it.copy(visited = !it.visited) }; if (!s.visited) Reminders.done(ctx, listOf(s)); Parts.check(ctx) }) { Text(if (s.visited) "Not done" else "Mark done") }
                }
            }
        }
    }
    item {
        var confirm by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ vm.changeStops() }, Modifier.fillMaxWidth()) { Text("Change stops") }
            OutlinedButton({ confirm = true }, Modifier.fillMaxWidth()) { Text("End run") }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false }, title = { Text("End this run?") }, text = { Text("This stops the reminders and deletes the customer info from the phone.") },
            confirmButton = { TextButton({ confirm = false; vm.endRun() }) { Text("End run") } }, dismissButton = { TextButton({ confirm = false }) { Text("Keep going") } },
        )
    }
}

// ---------------------------------------------------------------- settings and setup

@Composable
private fun SettingsPage(vm: MainViewModel, s: Settings, setup: Boolean, onAbout: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var store by rememberSaveable { mutableStateOf(s.store) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        refresh++
        if (r.values.any { !it }) Toast.makeText(ctx, "If Android didn't ask, turn it on under App info, Permissions", Toast.LENGTH_LONG).show()
    }
    val pkg = Uri.parse("package:${ctx.packageName}")

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Store", style = MaterialTheme.typography.titleMedium)
        TextField2("Store address, with city and state", store, Modifier.fillMaxWidth()) { store = it }
        if (s.storeFound.isNotBlank()) Text("Using: ${s.storeFound}", style = MaterialTheme.typography.bodySmall)
        if (store.trim() != s.store) Button({ vm.saveStore(store) }, enabled = store.isNotBlank()) { Text("Save store address") }

        if (!setup) {
            HorizontalDivider()
            Text("Defaults for new deliveries", style = MaterialTheme.typography.titleMedium)
            NumberField("Remind when this many miles away", s.miles) { if (it > 0) Repo.saveSettings(vm.settings.value.copy(miles = it)) }
            NumberField("Or this many minutes before the delivery time", s.minutesBefore.toDouble(), whole = true) { Repo.saveSettings(vm.settings.value.copy(minutesBefore = it.toInt())) }
            NumberField("Minutes spent at each door", s.minutesPerStop.toDouble(), whole = true) { Repo.saveSettings(vm.settings.value.copy(minutesPerStop = it.toInt())) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("End the route back at the store", Modifier.weight(1f))
                Switch(s.returnToStore, { Repo.saveSettings(vm.settings.value.copy(returnToStore = it)) })
            }
            HorizontalDivider()
            Text("Drive times", style = MaterialTheme.typography.titleMedium)
            Text("With no key, the app estimates drive times from distance. For real road times, add a free openrouteservice key. The stops' map locations are then sent to that service, but no names or phone numbers.")
            Text("1. Tap Get a free key and sign up.\n2. On your account page, tap the copy button next to the key. The version shown with stars won't work.\n3. Come back and paste it below.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ openWeb(ctx, "https://account.heigit.org/signup") }) { Text("Get a free key") }
                TextButton({ openWeb(ctx, "https://account.heigit.org") }) { Text("I have an account") }
            }
            TextField2("openrouteservice key (optional)", s.orsKey, Modifier.fillMaxWidth()) { Repo.saveSettings(vm.settings.value.copy(orsKey = it.trim())) }
        }

        if (!setup) {
            HorizontalDivider()
            Text("App updates", style = MaterialTheme.typography.titleMedium)
            Text("This is version ${BuildConfig.VERSION_NAME}.")
            UpdateCard(onlyIfFound = false)
        }

        HorizontalDivider()
        Text("Permissions", style = MaterialTheme.typography.titleMedium)
        key(refresh) {
            Permission("Location", "Choose Precise and While using the app.", ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) {
                ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            if (Build.VERSION.SDK_INT >= 33) Permission("Notifications", "Backup in case the popup can't show.", ctx.has(Manifest.permission.POST_NOTIFICATIONS)) { ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
            Permission("Phone", "So Call dials right away.", ctx.has(Manifest.permission.CALL_PHONE)) { ask.launch(arrayOf(Manifest.permission.CALL_PHONE)) }
            Permission("Location for Google Maps", "Open Google Maps once and allow location. The first time it asks, it can drop all but the first stop of a route.", ctx.packageManager.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, MAPS) == PackageManager.PERMISSION_GRANTED) {
                open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")).setPackage(MAPS))
            }
            Permission("Popup over Google Maps", "Find Delivery Buddy in the list and turn it on. If it's grayed out: App info, the three dots at the top, Allow restricted settings, then try again.", SysSettings.canDrawOverlays(ctx)) {
                open(ctx, Intent(SysSettings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg), Intent(SysSettings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
            Permission("Keep running in the background", "On a Samsung, also go to Settings, Battery, Background usage limits, Never sleeping apps, and add Delivery Buddy.", ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)) {
                @Suppress("BatteryLife")
                open(ctx, Intent(SysSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg), Intent(SysSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        OutlinedButton({ open(ctx, Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }) { Text("Open App info") }
        OutlinedButton({ Reminders.test(ctx) }) { Text("Show a test popup") }
        OutlinedButton(onAbout) { Text("About and licenses") }
        if (setup) Button({
            if (s.storePlace == null || store.trim() != s.store) vm.message.value = "Save the store address first."
            else { Repo.saveSettings(vm.settings.value.copy(setupDone = true)); onClose() }
        }, Modifier.fillMaxWidth().height(60.dp)) { Text("Done") }
    }
}

@Composable
private fun Permission(name: String, hint: String, on: Boolean, fix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(name); if (!on) Text(hint, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.width(8.dp))
        if (on) Text("On", color = MaterialTheme.colorScheme.primary) else Button(fix) { Text("Turn on") }
    }
}

// ---------------------------------------------------------------- fields

@Composable
private fun TextField2(label: String, value: String, modifier: Modifier, type: KeyboardType = KeyboardType.Text, error: Boolean = false, onChange: (String) -> Unit) {
    // Local copy, so a late save can't overwrite what is being typed. Outside changes only apply when the field isn't focused.
    var focused by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(value) }
    LaunchedEffect(value, focused) { if (!focused && value.trim() != text.trim()) text = value }
    OutlinedTextField(text, { text = it; onChange(it) }, modifier.onFocusChanged { focused = it.isFocused }, label = { Text(label) }, singleLine = type == KeyboardType.Phone, isError = error, keyboardOptions = KeyboardOptions(keyboardType = type))
}


@Composable
private fun NumberField(label: String, value: Double, modifier: Modifier = Modifier.fillMaxWidth(), whole: Boolean = false, onChange: (Double) -> Unit) {
    var text by remember { mutableStateOf(trim(value)) }
    val parsed = text.toDoubleOrNull()?.takeIf { it in 0.0..500.0 && (!whole || it == it.toInt().toDouble()) }
    OutlinedTextField(
        text, { t -> text = t; t.toDoubleOrNull()?.takeIf { it in 0.0..500.0 && (!whole || it == it.toInt().toDouble()) }?.let(onChange) },
        modifier, label = { Text(label) }, singleLine = true, isError = parsed == null,
        keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal),
    )
}

// ---------------------------------------------------------------- updates

/** [onlyIfFound] is for the main screen, which stays quiet unless there is a new version. */
@Composable
private fun UpdateCard(onlyIfFound: Boolean) {
    val ctx = LocalContext.current
    val state by Updater.state.collectAsStateWithLifecycle()
    val data by Repo.data.collectAsStateWithLifecycle()
    val s = state
    if (data.run != null) { if (!onlyIfFound) Text("Finish the current run before updating."); return }

    var waitingForPermission by rememberSaveable { mutableStateOf(false) }
    fun install(ready: Updater.State.Ready) {
        if (!Updater.mayInstall(ctx)) {
            waitingForPermission = true
            open(ctx, Updater.unknownAppsPage(ctx), Intent(SysSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
        } else if (!Updater.install(ctx, ready.file)) Toast.makeText(ctx, "Couldn't open the installer. Try the update again.", Toast.LENGTH_LONG).show()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val ready = Updater.state.value as? Updater.State.Ready
        if (waitingForPermission && ready != null && Updater.mayInstall(ctx)) install(ready)
        waitingForPermission = false
    }

    val body: @Composable ColumnScope.() -> Unit = {
        when (s) {
            Updater.State.Idle -> OutlinedButton({ Updater.check(ctx, asked = true) }) { Text("Check for updates") }
            Updater.State.Checking -> Text("Checking for updates…")
            is Updater.State.Note -> { Text(s.text); OutlinedButton({ Updater.check(ctx, asked = true) }) { Text("Check for updates") } }
            is Updater.State.Available -> {
                Text("Version ${s.version} is ready to download.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ Updater.download(ctx, s.version, s.url) }) { Text("Download update") }; TextButton({ Updater.later() }) { Text("Later") } }
            }
            is Updater.State.Downloading -> {
                Text("Downloading version ${s.version}${s.percent?.let { ", $it%" } ?: "…"}")
                if (s.percent == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ s.percent / 100f }, Modifier.fillMaxWidth())
            }
            is Updater.State.Ready -> {
                Text("Version ${s.version} is downloaded and checked. Your settings stay as they are.")
                if (!Updater.mayInstall(ctx)) Text("Android will first ask you to allow updates from this app. Turn that on, then come back here.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ install(s) }) { Text("Install update") }; TextButton({ Updater.later() }) { Text("Later") } }
            }
            is Updater.State.Failed -> {
                Text(s.text, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ Updater.download(ctx, s.version, s.url) }) { Text("Try again") }; TextButton({ Updater.later() }) { Text("Later") } }
            }
        }
    }
    if (!onlyIfFound) Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = body)
    else if (s is Updater.State.Available || s is Updater.State.Downloading || s is Updater.State.Ready || s is Updater.State.Failed)
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = body) }
}
