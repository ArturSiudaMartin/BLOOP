// Device settings card: tune the scores to a WHOOP data export.
package dev.whoop4.bloop.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.theme.BloopColors
import java.io.File
import kotlinx.coroutines.launch

/**
 * Tune the scores to the user's own WHOOP data: pick the export (the zip WHOOP emails, or its CSV files), BLOOP
 * re-fits every formula on the phone (WhoopFit) and keeps each one that matches that person's WHOOP numbers at least
 * as well as before. Everything stays on the phone.
 */
@Composable
internal fun WhoopTuneCard(app: BloopApplication) {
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
