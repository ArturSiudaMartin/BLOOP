// Device settings: the order of its cards, plus the Band and Sync cards. The other cards have their own files.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ble.BandStatus
import dev.whoop4.bloop.ble.ConnectionState
import dev.whoop4.bloop.ble.FoundDevice
import dev.whoop4.bloop.data.SyncRunEntity
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull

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

private fun statusText(s: BandStatus): Pair<String, Color> = when {
    s.syncing -> "Syncing" to BloopColors.Caution
    s.connection == ConnectionState.CONNECTED -> (if (s.liveRequested) "Live" else "Connected") to BloopColors.Recovery
    s.connection == ConnectionState.CONNECTING -> "Connecting…" to BloopColors.Caution
    s.connection == ConnectionState.ERROR -> "Couldn't connect" to BloopColors.Strain
    s.connection == ConnectionState.NO_BAND -> "No band chosen" to BloopColors.Muted
    else -> "Not connected" to BloopColors.Muted
}

@Composable
internal fun StatusLine(s: BandStatus) = Row(verticalAlignment = Alignment.CenterVertically) {
    val (t, c) = statusText(s)
    Box(Modifier.size(10.dp).background(c, CircleShape))
    Spacer(Modifier.width(8.dp))
    Text(t, color = c, style = MaterialTheme.typography.titleMedium)
}
