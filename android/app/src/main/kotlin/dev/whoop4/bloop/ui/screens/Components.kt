// Shared building blocks: page, cards, buttons, folding boxes, rows. A change here shows on every screen.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.whoop4.bloop.analytics.Strain
import dev.whoop4.bloop.app.ActivityType
import dev.whoop4.bloop.ui.ActivityIcons
import dev.whoop4.bloop.ui.BloopIcons
import dev.whoop4.bloop.ui.theme.BloopColors

@Composable
internal fun Page(scroll: ScrollState? = null, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll ?: rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content(); Spacer(Modifier.height(8.dp)) }
}

@Composable
internal fun CardBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .background(BloopColors.Surface.copy(alpha = 0.92f), RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) { content() }
}

/** A card with a coloured stripe on its left edge, for a short coaching message. */
@Composable
internal fun AccentCard(accent: Color, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)
        .background(BloopColors.Surface.copy(alpha = 0.92f), RoundedCornerShape(16.dp))) {
        Box(Modifier.width(4.dp).fillMaxHeight().padding(vertical = 14.dp).background(accent, RoundedCornerShape(2.dp)))
        Box(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 16.dp)) { content() }
    }
}

/** Small spaced capitals above a section. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted, modifier = modifier)

@Composable
internal fun InfoCard(title: String, body: String) = CardBox(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(title)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = BloopColors.Muted)
    }
}

/**
 * A section that starts closed: tap the header (title, optional [summary], chevron) to show or hide [content].
 * Used for every long list so the screens stay short.
 */
@Composable
internal fun Dropdown(title: String, summary: String? = null, titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
                      content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = titleStyle, modifier = Modifier.weight(1f),
                color = if (titleStyle == MaterialTheme.typography.titleMedium) BloopColors.OnSurface else BloopColors.Muted)
            if (summary != null) Text(summary, color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Icon(dev.whoop4.bloop.ui.BloopIcons.Chevron, contentDescription = if (open) "Hide" else "Show",
                tint = BloopColors.Muted, modifier = Modifier.padding(start = 6.dp).size(20.dp).graphicsLayer { rotationZ = turn })
        }
        androidx.compose.animation.AnimatedVisibility(open) {
            Column(Modifier.padding(top = 4.dp)) { content() }
        }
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

@Composable
internal fun StatTile(label: String, value: String?, modifier: Modifier, unit: String = " BPM") = CardBox(modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        // One line always: on a narrow phone the text shrinks instead of wrapping "14.9" after the point.
        Text(value ?: "—", style = MaterialTheme.typography.headlineMedium, color = if (value == null) BloopColors.Muted else BloopColors.OnSurface,
            maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.headlineMedium.fontSize))
        Text(label.uppercase() + unit, style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted, maxLines = 1, softWrap = false)
    }
}

/** An activity's icon in a tinted circle. */
@Composable
internal fun IconDisc(type: ActivityType, color: Color, size: androidx.compose.ui.unit.Dp) =
    Box(Modifier.size(size).background(color.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(ActivityIcons.of(type), contentDescription = type.label, tint = color, modifier = Modifier.size(size * 0.5f))
    }

@Composable
internal fun ZoneBar(label: String, range: String, minutes: Double?, top: Double, color: Color, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.width(96.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(range, color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
    }
    Box(Modifier.weight(1f).height(10.dp).background(BloopColors.SurfaceHigh, RoundedCornerShape(5.dp))) {
        if (minutes != null && minutes > 0) Box(Modifier.fillMaxWidth((minutes / top).toFloat().coerceIn(0.02f, 1f)).height(10.dp).background(color, RoundedCornerShape(5.dp)))
    }
    Text(minutes?.let { fmtMinutes(it) } ?: "—", modifier = Modifier.width(72.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
}
