// The Activity tab: activities at the top (see ActivityList.kt), Go live at the bottom.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.BloopIcons
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.delay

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
