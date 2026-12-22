// Device settings card: the debug log, with Share and Clear.
package dev.whoop4.bloop.ui.screens

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.theme.BloopColors
import java.io.File

@Composable
internal fun DebugLogCard(app: BloopApplication) {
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
