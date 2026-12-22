// SYNCING and its dots in the top bar.
package dev.whoop4.bloop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.ui.theme.BloopColors

/**
 * Top-bar sync status, centred in the bar: "SYNCING" with green dots counting 0, 1, 2, 3 and round again while
 * any sync runs (pull-down on Home, the Sync now button, or the hourly sync), then the result for a few seconds.
 */
@Composable
internal fun SyncStatus() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = androidx.compose.runtime.remember { dev.whoop4.bloop.app.BloopApplication.from(ctx) }
    val s by app.band.status.collectAsState()
    var shown by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Pair<String, Color>?>(null) }
    var wasSyncing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(s.syncing) {
        if (s.syncing) { wasSyncing = true; shown = "SYNCING" to BloopColors.Recovery }
        else if (wasSyncing) {
            wasSyncing = false
            shown = when (s.sync?.outcome) {
                "FAILED" -> "SYNC FAILED" to BloopColors.Strain
                "STOPPED" -> "SYNC STOPPED" to BloopColors.Muted
                else -> "SYNC COMPLETE" to BloopColors.Recovery
            }
            kotlinx.coroutines.delay(3_000)
            shown = null
        }
    }
    androidx.compose.animation.AnimatedVisibility(shown != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(400))) {
        val (label, color) = shown ?: return@AnimatedVisibility
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            AnimatedContent(label, label = "sync", transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) }) { t ->
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(t, color = color, style = MaterialTheme.typography.labelLarge)
                    if (t == "SYNCING") SyncDots(color)
                }
            }
        }
    }
}

/** Three dots that fill in one by one (0, 1, 2, 3) and then start again from none. */
@Composable
private fun SyncDots(color: Color) {
    var n by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(380); n = (n + 1) % 4 } }
    androidx.compose.foundation.layout.Row(Modifier.padding(start = 5.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(5.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (i < n) color else Color.Transparent))
        }
    }
}
