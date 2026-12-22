// Sending an activity to Strava's upload page, or sharing it as a file.
package dev.whoop4.bloop.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.whoop4.bloop.analytics.HrPoint
import dev.whoop4.bloop.app.Activities
import dev.whoop4.bloop.app.Tcx
import dev.whoop4.bloop.data.ActivitySessionEntity
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Strava's upload helper page on the GitHub Pages site (web/strava.html). */
private const val STRAVA_HELPER = "https://artursiudamartin.github.io/BLOOP/web/strava.html"

/**
 * Saves the activity as a .tcx in Downloads/Bloop and opens the upload helper page with its details.
 * Returns an error message, or null when the page was opened.
 */
internal fun uploadHelper(ctx: Context, a: ActivitySessionEntity, hr: List<HrPoint>, stats: SessionStats?): String? {
    if (android.os.Build.VERSION.SDK_INT < 29) { shareTcx(ctx, a, hr); return null }   // no MediaStore Downloads before Android 10
    val type = Activities.of(a.type)
    val date = Instant.ofEpochMilli(a.startUtcMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val name = "bloop-${type.key}-$date-${a.id}.tcx"
    val saved = runCatching {
        val r = ctx.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/vnd.garmin.tcx+xml")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Bloop")
        }
        // Replace an earlier save of the same activity instead of piling up "name (1).tcx" copies.
        r.delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name))
        val uri = r.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("could not create the file")
        r.openOutputStream(uri)!!.use { it.write(Tcx.build(a, hr, type).toByteArray()) }
    }
    saved.exceptionOrNull()?.let { return "Couldn't save the file: ${it.message}" }
    val end = a.endUtcMs ?: a.startUtcMs
    val sport = type.strava.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
    val url = Uri.parse(STRAVA_HELPER).buildUpon()
        .appendQueryParameter("file", name)
        .appendQueryParameter("title", a.title())
        .appendQueryParameter("sport", sport)
        .appendQueryParameter("when", dayLabel(date) + ", " + clock(a.startUtcMs) + "–" + clock(end))
        .appendQueryParameter("dur", elapsed(end - a.startUtcMs))
        .apply { stats?.let { appendQueryParameter("avg", "%.0f".format(it.avg)); appendQueryParameter("max", it.max.toString()) } }
        .build()
    ctx.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return null
}

internal fun shareTcx(ctx: Context, a: ActivitySessionEntity, hr: List<HrPoint>) {
    val type = Activities.of(a.type)
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val date = Instant.ofEpochMilli(a.startUtcMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val f = File(dir, "bloop-${type.key}-$date-${a.id}.tcx").apply { writeText(Tcx.build(a, hr, type)) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    val send = Intent(Intent.ACTION_SEND).setType("application/vnd.garmin.tcx+xml").putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, a.title()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Share TCX file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
