package dev.whoop4.bloop.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.animateContentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.whoop4.bloop.app.BandService
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ble.BandStatus
import dev.whoop4.bloop.ble.ConnectionState
import dev.whoop4.bloop.ble.FoundDevice
import dev.whoop4.bloop.data.SyncRunEntity
import dev.whoop4.bloop.ui.BloopIcons
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.DateFormat
import java.util.Date

// ------------------------------------------------------------------ permissions

private fun requiredPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT) }
    else add(Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

private fun bluetoothGranted(c: Context) = requiredPermissions()
    .filter { it != Manifest.permission.POST_NOTIFICATIONS }
    .all { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }

/** Returns (granted, request). */
@Composable
internal fun rememberBluetoothPermission(): Pair<Boolean, () -> Unit> {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(bluetoothGranted(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = bluetoothGranted(ctx) }
    return granted to { launcher.launch(requiredPermissions()) }
}

@Composable
private fun PermissionCard(request: () -> Unit) = CardBox(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Bluetooth permission needed", style = MaterialTheme.typography.titleMedium)
        Text("BLOOP needs the Nearby devices permission to find and talk to your band, and notifications to show a sync or live session in progress.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
        PrimaryButton("Grant permission", onClick = request)
    }
}

// ------------------------------------------------------------------ shared bits

@Composable
internal fun PrimaryButton(text: String, enabled: Boolean = true, color: Color = BloopColors.OnSurface,
                           icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) = Button(
    onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(50.dp),
    colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = BloopColors.Background),
) {
    icon?.let { Icon(it, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
    Text(text.uppercase(), style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true,
                             icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.height(46.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, BloopColors.Outline),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
        val c = if (enabled) BloopColors.OnSurface else BloopColors.Muted
        icon?.let { Icon(it, contentDescription = null, tint = c, modifier = Modifier.size(18.dp)); if (text.isNotEmpty()) Spacer(Modifier.width(6.dp)) }
        if (text.isNotEmpty()) Text(text, color = c, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }

@Composable
internal fun Row2(label: String, value: String, valueColor: Color = BloopColors.OnSurface) = Row(Modifier.fillMaxWidth()) {
    Text(label, color = BloopColors.Muted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, color = valueColor, style = MaterialTheme.typography.bodyMedium)
}

private fun statusText(s: BandStatus): Pair<String, Color> = when {
    s.syncing -> "Syncing" to BloopColors.Caution
    s.connection == ConnectionState.CONNECTED -> (if (s.liveRequested) "Live" else "Connected") to BloopColors.Recovery
    s.connection == ConnectionState.CONNECTING -> "Connecting…" to BloopColors.Caution
    s.connection == ConnectionState.ERROR -> "Couldn't connect" to BloopColors.Strain
    s.connection == ConnectionState.NO_BAND -> "No band chosen" to BloopColors.Muted
    else -> "Not connected" to BloopColors.Muted
}

@Composable
private fun StatusLine(s: BandStatus) = Row(verticalAlignment = Alignment.CenterVertically) {
    val (t, c) = statusText(s)
    Box(Modifier.size(10.dp).background(c, CircleShape))
    Spacer(Modifier.width(8.dp))
    Text(t, color = c, style = MaterialTheme.typography.titleMedium)
}

private fun fmtTime(ms: Long?) = ms?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: "never"

internal fun act(ctx: Context, block: (BloopApplication) -> Unit) {
    BandService.ensureRunning(ctx)
    block(BloopApplication.from(ctx))
}

// ------------------------------------------------------------------ Live

@Composable
fun LiveScreen(onOpenSession: (Long) -> Unit = {}) {
    val ctx = LocalContext.current
    val app = remember { BloopApplication.from(ctx) }
    val s by app.band.status.collectAsStateWithLifecycle()
    val (granted, request) = rememberBluetoothPermission()
    val hist = remember { mutableStateListOf<Int>() }
    LaunchedEffect(Unit) { app.band.heartRate.collect { m -> if (m.hr > 0) { hist.add(m.hr); if (hist.size > 180) hist.removeAt(0) } } }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1_000); value = System.currentTimeMillis() } }
    val fresh = s.lastHrAtUtcMs?.let { now - it < 10_000 } == true && s.liveRequested

    Page {
        if (!granted) PermissionCard(request)
        SessionsSection(granted, onOpenSession)

        // ---- live heart rate: only the button until you go live, then the panel opens above it
        androidx.compose.animation.AnimatedVisibility(
            s.liveRequested,
            enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(420)) + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(320)) + androidx.compose.animation.fadeOut(),
        ) {
            AccentCard(BloopColors.Live) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Live", Modifier.weight(1f))
                        StatusLine(s)
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Icon(BloopIcons.Heart, contentDescription = null, tint = BloopColors.Live, modifier = Modifier.size(28.dp).padding(bottom = 10.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (fresh) "${s.lastHr}" else "--", style = MaterialTheme.typography.displayLarge, color = BloopColors.OnSurface)
                        Text(" BPM", style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted, modifier = Modifier.padding(bottom = 14.dp))
                    }
                    if (hist.size >= 2) Sparkline(hist)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LiveFact("RR", s.lastRrMs?.let { "%.0f ms".format(it) } ?: "--")
                        LiveFact("Source", s.liveSource ?: "--")
                        LiveFact("Updated", s.lastHrAtUtcMs?.let { "${(now - it) / 1000} s" } ?: "--")
                    }
                    s.liveNote?.let { Text(it, color = BloopColors.Caution, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        when {
            s.address == null -> Text("Choose your band in Device settings (sliders icon, top right).", color = BloopColors.Muted,
                style = MaterialTheme.typography.bodyMedium)
            s.liveRequested -> PrimaryButton("Stop live", color = BloopColors.Strain, icon = dev.whoop4.bloop.ui.BloopIcons.Stop) { app.band.stopLive() }
            else -> PrimaryButton("Go live", enabled = granted && !s.syncing, color = BloopColors.Live, icon = BloopIcons.Heart) { act(ctx) { it.band.startLive() } }
        }
    }
}

@Composable
private fun LiveFact(label: String, value: String) = Column {
    Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
    Text(value, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Sparkline(values: List<Int>) = Canvas(Modifier.fillMaxWidth().height(70.dp)) {
    val lo = values.min() - 3f; val hi = values.max() + 3f
    val p = Path()
    values.forEachIndexed { i, v ->
        val x = i / (values.size - 1f) * size.width
        val y = size.height - (v - lo) / (hi - lo) * size.height
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    drawPath(p, BloopColors.Live, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
}

// ------------------------------------------------------------------ Device

@Composable
fun DeviceScreen() {
    val ctx = LocalContext.current
    val app = remember { BloopApplication.from(ctx) }
    val s by app.band.status.collectAsStateWithLifecycle()
    val (granted, request) = rememberBluetoothPermission()
    var scanning by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var readOnly by remember { mutableStateOf(app.settings.readOnlySync) }
    var autoSync by remember { mutableStateOf(app.settings.autoSyncEnabled) }
    var batteryAlert by remember { mutableStateOf(app.settings.batteryAlertEnabled) }
    var chargeAlert by remember { mutableStateOf(app.settings.batteryChargeAlertEnabled) }
    val charging by dev.whoop4.bloop.app.BatteryAlert.charging.collectAsStateWithLifecycle()
    val devices by app.db.devices().observeAll().collectAsStateWithLifecycle(emptyList())
    val device = devices.firstOrNull { it.address == s.address }
    val runs by remember(s.address) { s.address?.let { app.db.syncRuns().observeRecent(it, 5) } ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    val lastComplete by remember(s.address) { s.address?.let { app.db.syncRuns().observeLastComplete(it) } ?: flowOf(null) }
        .collectAsStateWithLifecycle(null)

    Page {
        UpdateCard(onlyWhenAvailable = false)
        if (!granted) PermissionCard(request)

        // ---- band
        Collapsible("Band", summary = device?.lastBatteryPct?.let { "%.0f%%%s".format(it, if (charging) " · charging" else "") }
            ?: if (s.active) "connected" else null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusLine(s)
                Row2("Band", s.name ?: s.address ?: "none chosen")
                if (s.address != null) Row2("Address", s.address!!)
                Row2("Battery", device?.lastBatteryPct?.let { "%.0f%%%s (%s)".format(it, if (charging) " · charging" else "", fmtTime(device.lastBatteryAtUtcMs)) } ?: "not reported yet",
                    valueColor = if (charging) BloopColors.Recovery else BloopColors.OnSurface)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Low battery alert", style = MaterialTheme.typography.bodyMedium)
                        Text(if (batteryAlert) "Notifies you once when the band drops below ${dev.whoop4.bloop.app.BatteryAlert.LOW_PCT.toInt()} %." else "Off.",
                            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(batteryAlert, onCheckedChange = { batteryAlert = it; app.settings.batteryAlertEnabled = it; if (it) app.settings.batteryAlerted = false },
                        colors = SwitchDefaults.colors(checkedTrackColor = BloopColors.Recovery))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Charging alerts", style = MaterialTheme.typography.bodyMedium)
                        Text(if (chargeAlert) "Notifies you when the band starts charging and when it's full (seen at the next sync)." else "Off.",
                            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(chargeAlert, onCheckedChange = { chargeAlert = it; app.settings.batteryChargeAlertEnabled = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = BloopColors.Recovery))
                }
                s.error?.takeIf { s.connection == ConnectionState.ERROR }?.let { Text(it, color = BloopColors.Strain, style = MaterialTheme.typography.bodyMedium) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(if (s.address == null) "Find band" else "Change band", Modifier.weight(1f), enabled = granted && !s.syncing) { scanning = true }
                    if (s.address != null) {
                        if (s.active) SecondaryButton("Disconnect", Modifier.weight(1f)) { app.band.disconnect() }
                        else SecondaryButton("Connect", Modifier.weight(1f), enabled = granted) { act(ctx) { it.band.connect() } }
                    }
                }
                Text("Close the official Whoop app first: it holds the band's Bluetooth connection.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }

        // ---- sync
        Collapsible("Sync", summary = if (s.syncing) "syncing…" else lastComplete?.endedAtUtcMs?.let { fmtTime(it) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row2("Last complete sync", fmtTime(lastComplete?.endedAtUtcMs))
                s.sync?.let { p ->
                    Row2("Status", if (s.syncing) "running" else p.outcome.lowercase(), if (p.outcome == "FAILED") BloopColors.Strain else BloopColors.OnSurface)
                    Row2("Pass / batches", "${p.pass} / ${p.batches}")
                    Row2("Records received", "%,d".format(p.packets))
                    Row2("New samples saved", "%,d".format(p.newSamples))
                    p.latestRecordUtcS?.let { Row2("Newest record", fmtTime(it * 1000)) }
                    p.hwRtc?.let { Row2("Band clock", if (p.rtcInvalid) "INVALID ($it)" else "OK, drift ${p.rtcDriftS} s", if (p.rtcInvalid) BloopColors.Strain else BloopColors.OnSurface) }
                    if (p.rebootDetected) Text("The band's clock went backwards: it probably rebooted.", color = BloopColors.Caution)
                    p.error?.let { Text(it, color = BloopColors.Strain, style = MaterialTheme.typography.bodyMedium) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read-only sync", style = MaterialTheme.typography.bodyMedium)
                        Text(if (readOnly) "Downloads without acknowledging: nothing is freed on the band. One pass only."
                             else "Each batch is saved, then acknowledged so the band frees that storage.",
                            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(readOnly, onCheckedChange = { readOnly = it; app.settings.readOnlySync = it }, enabled = !s.syncing,
                        colors = SwitchDefaults.colors(checkedTrackColor = BloopColors.Recovery))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync every hour", style = MaterialTheme.typography.bodyMedium)
                        Text(if (autoSync) app.settings.autoSyncNextAt.takeIf { it > 0 }?.let { "Next: ${fmtTime(it)}" } ?: "Syncs in the background, also with the app closed."
                             else "Off: syncs only when you tap Sync now.",
                            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(autoSync, onCheckedChange = { autoSync = it; app.settings.autoSyncEnabled = it; dev.whoop4.bloop.app.AutoSync.reschedule(ctx, fromNow = true) },
                        colors = SwitchDefaults.colors(checkedTrackColor = BloopColors.Recovery))
                }
                if (s.syncing) PrimaryButton("Stop sync", color = BloopColors.Strain) { confirmStop = true }
                else PrimaryButton("Sync now", enabled = granted && s.address != null) { act(ctx) { it.band.sync(readOnly) } }
                if (runs.isNotEmpty()) {
                    Text("History", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                    runs.forEach { RunRow(it) }
                }
            }
        }

        // ---- profile (inputs for the metrics)
        val account by app.account.state.collectAsStateWithLifecycle()
        AccountCard(app)
        androidx.compose.runtime.key(account.profileVersion) {   // reload the forms when the account changed the profile
            ProfileCard(app)
            WhoopTuneCard(app)
        }
        StravaCard(app)

        // ---- debug log
        DebugLogCard(app)

        // ---- about
        AboutCard(app)
    }

    if (scanning) ScanDialog(app, onDismiss = { scanning = false })
    // "Stop sync" appears where "Sync now" was, so a double tap would stop a sync that just started.
    if (confirmStop) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text("Stop the sync?") },
        text = { Text("Everything downloaded so far is kept. The next sync continues where this one stopped.") },
        confirmButton = { TextButton({ confirmStop = false; app.band.stopSync() }) { Text("Stop sync", color = BloopColors.Strain) } },
        dismissButton = { TextButton({ confirmStop = false }) { Text("Keep syncing") } },
        containerColor = BloopColors.Surface,
    )
}

@Composable
private fun RunRow(r: SyncRunEntity) = Row(Modifier.fillMaxWidth()) {
    Text(fmtTime(r.startedAtUtcMs), color = BloopColors.Muted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text("${r.outcome.lowercase()} · +%,d".format(r.newSamples) + if (r.readOnly) " · read-only" else "",
        color = if (r.outcome == "FAILED") BloopColors.Strain else BloopColors.OnSurface, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ScanDialog(app: BloopApplication, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val found = remember { mutableStateListOf<FoundDevice>() }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withTimeoutOrNull(12_000) { app.band.scanner.scan().collect { found.clear(); found.addAll(it) } }
        done = true
    }
    val list = found.filter { it.isWhoop }.ifEmpty { if (done) found.toList() else emptyList() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (done) (if (found.any { it.isWhoop }) "Choose your band" else "No Whoop found: all devices") else "Searching…") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (list.isEmpty()) Text(if (done) "Nothing found. Make sure Bluetooth is on, the band is nearby and the official Whoop app is closed." else "Looking for your band (up to 12 s)…", color = BloopColors.Muted)
                list.forEach { d ->
                    Column(Modifier.fillMaxWidth().clickable {
                        app.chooseBand(d.address, d.name); onDismiss()
                    }.padding(vertical = 10.dp)) {
                        Text(d.name ?: "Unnamed device")
                        Text("${d.address} · ${d.via}" + (d.rssi?.let { " · $it dBm" } ?: ""), color = BloopColors.Muted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

@Composable
private fun DebugLogCard(app: BloopApplication) {
    val ctx = LocalContext.current
    val lines by app.log.lines.collectAsStateWithLifecycle()
    Collapsible("Debug log", summary = "${lines.size} lines") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Every connection step and message exchanged with the band. If something doesn't work, tap Share and send the file.",
                color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            Text(lines.takeLast(14).joinToString("\n") { it.substringAfter(' ').substringAfter(' ') }.ifEmpty { "(empty)" },
                fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp, color = BloopColors.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Share log", Modifier.weight(1f)) { shareLog(ctx, app) }
                SecondaryButton("Clear", Modifier.weight(1f)) { app.log.clear() }
            }
        }
    }
}

private fun shareLog(ctx: Context, app: BloopApplication) {
    val header = buildString {
        appendLine("BLOOP ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName} debug log")
        appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Status: ${app.band.status.value}")
        appendLine("----")
    }
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val f = File(dir, "bloop-debug-log.txt").apply { writeText(app.log.exportText(header)) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "BLOOP debug log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Share debug log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun ProfileCard(app: BloopApplication) = Collapsible("Profile", summary = app.settings.age?.let { "Age $it" },
    alert = app.settings.profileMissing.collectAsStateWithLifecycle().value) {
    var dob by remember { mutableStateOf(app.settings.birthDate) }
    var pickingDob by remember { mutableStateOf(false) }
    var maxText by remember { mutableStateOf(app.settings.maxHr?.toString().orEmpty()) }
    var restText by remember { mutableStateOf(app.settings.restingHr?.toString().orEmpty()) }
    val maxOk = maxText.isEmpty() || maxText.toIntOrNull() in 120..230
    val restOk = restText.isEmpty() || restText.toIntOrNull() in 30..100
    var weightText by remember { mutableStateOf(app.settings.weightKg?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }.orEmpty()) }
    val weightOk = weightText.isEmpty() || weightText.toDoubleOrNull()?.let { it in 30.0..250.0 } == true
    var sex by remember { mutableStateOf(app.settings.sex) }
    var customZones by remember { mutableStateOf(app.settings.zoneBounds != null) }
    val zoneText = remember { (app.settings.zoneBounds ?: DEFAULT_ZONES).map { mutableStateOf(it.toString()) } }
    val bounds = zoneText.map { it.value.toIntOrNull() }
    val zonesValid = bounds.all { it != null && it in 40..240 } && bounds.filterNotNull().zipWithNext().all { (a, b) -> a < b }
    // What the form holds vs what was last saved: while they differ, the save button gets a gold ring.
    val form = listOf(dob, maxText.toIntOrNull(), restText.toIntOrNull(), weightText.toDoubleOrNull(), sex,
        if (customZones && zonesValid) bounds.filterNotNull() else null)
    var saved by remember { mutableStateOf(form) }
    val unsaved = form != saved
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Date of birth: tap to pick (the age for the maximum-HR formula follows from it).
        Box { Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BloopColors.SurfaceHigh)
                .clickable { pickingDob = !pickingDob }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(BloopIcons.Calendar, contentDescription = null, tint = BloopColors.Muted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("DATE OF BIRTH", style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
                Text(dob?.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG)) ?: "Not set",
                    style = MaterialTheme.typography.bodyLarge)
            }
            dob?.let { Text("${java.time.Period.between(it, java.time.LocalDate.now()).years} y", color = BloopColors.Muted) }
        }
            if (dob == null) AlertDot(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp))
        }
        // The calendar slides open right here, under the date (no pop-up window).
        androidx.compose.animation.AnimatedVisibility(
            pickingDob,
            enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing), expandFrom = Alignment.Top) +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200, delayMillis = 100)),
            exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing), shrinkTowards = Alignment.Top) +
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
        ) { DobPicker(dob, onDismiss = { pickingDob = false }) { dob = it; pickingDob = false } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedTextField(
                value = maxText,
                onValueChange = { v -> maxText = v.filter { it.isDigit() }.take(3) },
                label = { Text("Max HR (bpm)") },
                placeholder = { Text("auto") },
                isError = !maxOk,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.OutlinedTextField(
                value = restText,
                onValueChange = { v -> restText = v.filter { it.isDigit() }.take(3) },
                label = { Text("Resting HR (bpm)") },
                placeholder = { Text("auto") },
                isError = !restOk,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        if (!maxOk || !restOk) Text("Max HR must be 120–230 bpm and resting HR 30–100 bpm, or leave them empty.",
            color = BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { androidx.compose.material3.OutlinedTextField(
                value = weightText,
                onValueChange = { v -> weightText = v.filter { it.isDigit() || it == '.' }.take(5) },
                label = { Text("Weight (kg)") },
                placeholder = { Text("not set") },
                isError = !weightOk,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
                if (weightText.toDoubleOrNull() == null) AlertDot(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 4.dp))
            }
            // Sex: tap to choose; tap the chosen one again to clear it.
            Box(Modifier.weight(1f).padding(top = 8.dp)) { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("M" to "Male", "F" to "Female").forEach { (code, label) ->
                    val on = sex == code
                    Box(
                        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) BloopColors.Recovery.copy(alpha = 0.22f) else BloopColors.SurfaceHigh)
                            .clickable { sex = if (on) null else code },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (on) BloopColors.Recovery else BloopColors.OnSurface, style = MaterialTheme.typography.bodyMedium) }
                }
            }
                // Sits in the gap above the pair (it's for the choice, not for Female).
                if (sex == null) AlertDot(Modifier.align(Alignment.TopEnd).offset(y = (-3).dp).padding(end = 2.dp))
            }
        }
        if (!weightOk) Text("Weight must be 30–250 kg, or leave it empty.", color = BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Custom heart-rate zones")
                Text("Set where each zone starts, in bpm", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            androidx.compose.material3.Switch(customZones, onCheckedChange = { customZones = it })
        }
        if (customZones) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (z in 0 until 5) androidx.compose.material3.OutlinedTextField(
                    value = zoneText[z].value,
                    onValueChange = { v -> zoneText[z].value = v.filter { it.isDigit() }.take(3) },
                    label = { Text("Z${z + 1}") },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(if (zonesValid) (0 until 5).joinToString("   ") { z -> "Z${z + 1}: ${bounds[z]}" + if (z < 4) "–${bounds[z + 1]!! - 1}" else "+" }
                else "Each zone must start higher than the one before (40–240 bpm).",
                color = if (zonesValid) BloopColors.Muted else BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
        }
        // A gold ring around the button while there are changes that haven't been saved; with nothing to save it greys out.
        val ring by androidx.compose.animation.animateColorAsState(if (unsaved) BloopColors.Gold else Color.Transparent, label = "save ring")
        Box(Modifier.border(2.dp, ring, CircleShape).padding(4.dp)) {
            PrimaryButton("Save and recompute metrics", enabled = unsaved && (!customZones || zonesValid) && maxOk && restOk && weightOk) {
                app.settings.maxHr = maxText.toIntOrNull()
                app.settings.restingHr = restText.toIntOrNull()
                app.settings.zoneBounds = if (customZones && zonesValid) bounds.filterNotNull() else null
                app.settings.birthDate = dob
                app.settings.weightKg = weightText.toDoubleOrNull()
                app.settings.sex = sex
                saved = form
                app.recomputeAll()
            }
        }
        Text("Kept on this phone, and in your BLOOP account if you log in. Leave max and resting HR empty to have BLOOP work them out: max HR from your date of birth " +
            "(or, without an age, from the highest heart rate seen, which makes strain read high) and resting HR from your nights. " +
            "Weight, sex and age give the calories burned, which count towards day strain.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A card whose body opens and closes when its title row is tapped. Starts closed. */
@Composable
internal fun Collapsible(title: String, summary: String? = null, alert: Boolean = false, content: @Composable () -> Unit) = Box {
  CardBox(Modifier.fillMaxWidth()) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) -90f else 90f, androidx.compose.animation.core.tween(320), label = "chevron")
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            ) { open = !open }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            androidx.compose.animation.AnimatedVisibility(!open && summary != null, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                Text(summary.orEmpty(), color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.width(8.dp))
            Icon(BloopIcons.Open, contentDescription = if (open) "Close" else "Open", tint = BloopColors.Muted,
                modifier = Modifier.size(20.dp).rotate(turn))
        }
        // The body slides open from under the title (height and fade together), and stays composed while it closes.
        androidx.compose.animation.AnimatedVisibility(
            open,
            enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing), expandFrom = Alignment.Top) +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 80)),
            exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing), shrinkTowards = Alignment.Top) +
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
        ) { Box(Modifier.padding(top = 10.dp)) { content() } }
    }
  }
    // Something here needs the user: a red dot on the card's top-right corner.
    if (alert) AlertDot(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp))
}

/** A small red "needs attention" dot. */
@Composable
internal fun AlertDot(modifier: Modifier = Modifier) =
    Box(modifier.size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(BloopColors.Strain))

/** An inline calendar for the date of birth, with Cancel / Set under it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DobPicker(current: java.time.LocalDate?, onDismiss: () -> Unit, onPick: (java.time.LocalDate) -> Unit) {
    val dayMs = 86_400_000L
    val thisYear = java.time.LocalDate.now().year
    val state = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = (current ?: java.time.LocalDate.now().minusYears(30)).toEpochDay() * dayMs,
        yearRange = (thisYear - 100)..(thisYear - 10),
        initialDisplayMode = androidx.compose.material3.DisplayMode.Picker,
    )
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BloopColors.SurfaceHigh)) {
        androidx.compose.material3.DatePicker(state, title = null, headline = null, showModeToggle = false,
            colors = androidx.compose.material3.DatePickerDefaults.colors(
                containerColor = BloopColors.SurfaceHigh,
                selectedDayContainerColor = BloopColors.Recovery, selectedDayContentColor = BloopColors.Background,
                selectedYearContainerColor = BloopColors.Recovery, selectedYearContentColor = BloopColors.Background,
                todayDateBorderColor = BloopColors.Muted, todayContentColor = BloopColors.OnSurface,
            ))
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onDismiss) { Text("CANCEL", color = BloopColors.Muted) }
            TextButton({ state.selectedDateMillis?.let { onPick(java.time.LocalDate.ofEpochDay(Math.floorDiv(it, dayMs))) } },
                enabled = state.selectedDateMillis != null) { Text("SET", color = BloopColors.Recovery) }
        }
    }
}

/** Starting values for custom zones: zone 2 = 140–154 bpm, 15 bpm per zone. */
private val DEFAULT_ZONES = listOf(125, 140, 155, 170, 185)

@Composable
private fun AboutCard(app: BloopApplication) = CardBox(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("About", style = MaterialTheme.typography.titleMedium)
        Row2("Version", app.updater.currentVersion)
        Text("BLOOP is an independent project, not affiliated with or endorsed by WHOOP, Inc. WHOOP is a trademark of WHOOP, Inc.",
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Tune the scores to the user's own WHOOP data: pick the export (the zip WHOOP emails, or its CSV files), BLOOP
 * re-fits every formula on the phone (WhoopFit) and keeps each one that matches that person's WHOOP numbers at least
 * as well as before. Everything stays on the phone.
 */
@Composable
private fun WhoopTuneCard(app: BloopApplication) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var report by remember { mutableStateOf(dev.whoop4.bloop.app.ScoreParamsJson.decodeReport(app.settings.scoreFitReport)) }
    var tuned by remember { mutableStateOf(app.settings.scoreParamsJson != null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true; error = null
        scope.launch {
            val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    val files = readExportFiles(ctx, uris)
                    val export = dev.whoop4.bloop.analytics.WhoopExport.from(files)
                        ?: error("No physiological_cycles file found. Pick the WHOOP export zip, or its CSV files.")
                    dev.whoop4.bloop.analytics.WhoopFit.fit(export)
                }
            }
            busy = false
            outcome.onSuccess { r ->
                if (r.fits.none { it.used }) { error = "Not enough data in this export to tune anything (${r.cycles} days)."; return@onSuccess }
                app.settings.scoreParamsJson = dev.whoop4.bloop.app.ScoreParamsJson.encode(r.params)
                app.settings.scoreFitReport = dev.whoop4.bloop.app.ScoreParamsJson.encodeReport(r, System.currentTimeMillis())
                report = dev.whoop4.bloop.app.ScoreParamsJson.decodeReport(app.settings.scoreFitReport); tuned = true
                app.recomputeAll()
            }.onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }
    Collapsible("Tune to your WHOOP data", summary = if (tuned) "Tuned" else "Standard") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Have a WHOOP data export? BLOOP can fit its formulas to your own WHOOP scores, so recovery, strain and sleep read more like yours. " +
                "Request the export in the WHOOP app (you get a zip by email), then pick the zip or its CSV files here. The export itself stays on this phone.",
                color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            report?.let { r ->
                Text("Tuned ${java.time.Instant.ofEpochMilli(r.atMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()} from ${r.cycles} days. " +
                    "Average difference from your WHOOP numbers, before → after:", style = MaterialTheme.typography.bodyMedium)
                r.fits.forEach { f ->
                    Row2(f.name, if (f.rows == 0) "no data" else
                        "%.1f → %.1f%s".format(f.errorBefore, if (f.used) f.errorAfter else f.errorBefore, if (f.unit.isEmpty()) "" else " ${f.unit}") +
                            if (f.used) "" else " (kept)",
                        valueColor = if (f.used) BloopColors.Recovery else BloopColors.Muted)
                }
                Text("\"Kept\" = too little data, or the fit wasn't better, so the standard formula stays.", color = BloopColors.Muted,
                    style = MaterialTheme.typography.labelSmall)
            }
            error?.let { Text(it, color = BloopColors.Strain, style = MaterialTheme.typography.bodyMedium) }
            if (busy) Text("Reading and fitting…", color = BloopColors.Recovery, style = MaterialTheme.typography.bodyMedium)
            PrimaryButton(if (tuned) "Tune again with a new export" else "Choose WHOOP export", enabled = !busy) {
                pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream"))
            }
            if (tuned) SecondaryButton("Back to the standard formulas", Modifier.fillMaxWidth(), enabled = !busy) {
                app.settings.scoreParamsJson = null; app.settings.scoreFitReport = null
                report = null; tuned = false; error = null
                app.recomputeAll()
            }
        }
    }
}

/** File name → text for every CSV picked, reading CSVs inside zips too. */
private fun readExportFiles(ctx: android.content.Context, uris: List<android.net.Uri>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (u in uris) {
        val name = ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: u.lastPathSegment ?: "file"
        val bytes = ctx.contentResolver.openInputStream(u)?.use { it.readBytes() } ?: continue
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory && e.name.lowercase().endsWith(".csv")) out[e.name.substringAfterLast('/')] = z.readBytes().toString(Charsets.UTF_8)
                    e = z.nextEntry
                }
            }
        } else out[name] = bytes.toString(Charsets.UTF_8)
    }
    return out
}
