// Frames around pages opened from a button: title bar, back swipe, and the X on drop-down pages.
package dev.whoop4.bloop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * A page opened from a button: its own top bar with a back arrow, no bottom bar. With [swipeBack], a swipe to the
 * right goes back (the page then slides out the way it came). Anything inside that takes a horizontal drag first
 * (a chart's long-press scrub) keeps it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Detail(title: String, onBack: () -> Unit, swipeBack: Boolean = false, content: @Composable () -> Unit) = Page {
    Box(if (swipeBack) Modifier.swipeRightTo(onBack) else Modifier) { DetailScaffold(title, onBack, content) }
}

/**
 * A swipe to the right calls [onBack]; the page follows the finger and springs back if the swipe is too short.
 * It watches touches before the page's own scrolling does, and claims any drag that goes right at up to about
 * 60° from horizontal (dx > 0.6 × |dy|) once it has moved a little, so a slightly diagonal swipe goes back instead
 * of jiggling the page up and down. Steeper drags are left to the scroll, and left swipes are never taken.
 */
@Composable
private fun Modifier.swipeRightTo(onBack: () -> Unit): Modifier {
    val back by androidx.compose.runtime.rememberUpdatedState(onBack)
    val density = LocalDensity.current
    val trigger = with(density) { 80.dp.toPx() }
    val claim = with(density) { 6.dp.toPx() }
    val shift = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    val shield = LocalSwipeShield.current
    return this
        .graphicsLayer { translationX = shift.value }
        .pointerInput(Unit) {
            val Initial = androidx.compose.ui.input.pointer.PointerEventPass.Initial
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = Initial)
                shield.touched = false             // a chart under the finger sets it again while this touch goes down
                var dx = 0f; var dy = 0f
                var mine = false
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                while (true) {
                    val ev = awaitPointerEvent(Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (!mine && ch.isConsumed) break                      // something inside took it first
                    val d = ch.positionChange()
                    dx += d.x; dy += d.y
                    tracker.addPosition(ch.uptimeMillis, ch.position)
                    if (!mine) {
                        if (shield.touched) break                                  // started on a chart: it's the chart's
                        // Held still past a long press first: that's a chart scrub, not a swipe.
                        if (ch.uptimeMillis - down.uptimeMillis > viewConfiguration.longPressTimeoutMillis) break
                        when {
                            dx > claim && dx > 0.6f * abs(dy) -> mine = true                         // sideways enough: ours
                            abs(dy) > viewConfiguration.touchSlop && abs(dy) > 1.7f * dx -> break  // a scroll
                            dx < -viewConfiguration.touchSlop -> break                              // a left swipe
                        }
                    }
                    if (mine) {
                        ch.consume()
                        val to = dx.coerceAtLeast(0f)
                        scope.launch { shift.snapTo(to) }
                    }
                }
                if (mine) {
                    val fling = tracker.calculateVelocity().x
                    if (dx > trigger || (dx > trigger / 3 && fling > 1200f)) back()            // the page leaves from where it is
                    else scope.launch { shift.animateTo(0f, androidx.compose.animation.core.spring(stiffness = 400f)) }
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        containerColor = Color.Transparent,
        contentColor = BloopColors.OnSurface,
        topBar = {
            TopAppBar(
                title = { Text(title.uppercase(), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(BloopIcons.Back, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding -> Box(Modifier.padding(padding)) { content() } }
}

/** A drop-down page, full screen, closed with the X at the top right or a swipe to the right. */
@Composable
internal fun DropDownPage(title: String, onClose: () -> Unit, content: @Composable () -> Unit) = Page {
    Box(Modifier.swipeRightTo(onClose)) { DropDownScaffold(title, onClose, content) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropDownScaffold(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        containerColor = Color.Transparent,
        contentColor = BloopColors.OnSurface,
        topBar = {
            TopAppBar(
                title = { Text(title.uppercase(), style = MaterialTheme.typography.titleLarge) },
                actions = { IconButton(onClick = onClose) { Icon(BloopIcons.Close, contentDescription = "Close") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding -> Box(Modifier.padding(padding)) { content() } }
}

/** Every screen draws its own opaque background, so a page sliding over another fully covers it. */
@Composable
internal fun Page(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().background(BloopColors.Background).background(BloopColors.PageBrush)) { content() }
