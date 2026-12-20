package dev.whoop4.bloop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.remember
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.whoop4.bloop.ui.screens.AlarmScreen
import dev.whoop4.bloop.ui.screens.DeviceScreen
import dev.whoop4.bloop.ui.screens.HomeScreen
import dev.whoop4.bloop.ui.screens.LiveScreen
import dev.whoop4.bloop.ui.screens.RecoveryScreen
import dev.whoop4.bloop.ui.screens.SessionScreen
import dev.whoop4.bloop.ui.screens.SleepScreen
import dev.whoop4.bloop.ui.screens.StrainScreen
import dev.whoop4.bloop.ui.screens.StravaUploadScreen
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.launch
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateDp
import androidx.compose.ui.draw.clip
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlin.math.abs
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity

enum class Dest(val label: String, val icon: ImageVector) {
    Home("Home", BloopIcons.Home),
    Recovery("Recovery", BloopIcons.Recovery),
    Sleep("Sleep", BloopIcons.Sleep),
    Strain("Strain", BloopIcons.Strain),
    Activity("Activity", BloopIcons.Live),
}

/**
 * Set by a chart when a touch lands on it, cleared when the next touch starts: while set, the page-level swipe
 * (swipe right to go back) leaves that touch alone, so dragging along a chart never exits the page.
 */
class SwipeShield { var touched = false }
val LocalSwipeShield = compositionLocalOf { SwipeShield() }

/** True for the tab page currently on screen (pages next to it stay composed while swiping). */
val LocalPageActive = compositionLocalOf { true }

private const val TABS_ROUTE = "tabs"
private const val SESSION_ROUTE = "session/{id}"
private const val STRAVA_ROUTE = "strava/{id}"

/** Material "emphasized" easing: quick start, long soft landing. */
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val TAB_MS = 380
/** Pages opened by a button slide like the tabs, but more gradually. */
private const val PUSH_MS = 560
private const val DEVICE_ROUTE = "device"
private const val ALARM_ROUTE = "alarm"
/** Pages that drop down from an icon in the top bar (and dim the tabs underneath instead of sliding them). */
private val DROP_DOWNS = setOf(DEVICE_ROUTE, ALARM_ROUTE)
private const val SETTINGS_MS = 520
private const val SETTINGS_OUT_MS = 360
/** Material's emphasized decelerate / accelerate curves: soft landings when opening, a quick tuck away when closing. */
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
/** Where the settings (sliders) icon sits: the top-right corner; the alarm icon is just left of it. */
private val SettingsCorner = TransformOrigin(0.94f, 0.04f)
private val AlarmCorner = TransformOrigin(0.82f, 0.04f)

/**
 * Five tabs in a horizontal pager (swipe, or tap the bottom bar, and the pages slide). Pages opened from a button
 * (an activity, Strava) slide in from the right over the tabs, more slowly; Device settings grows out of the
 * sliders icon's corner to fill the screen and shrinks back into it when closed.
 */
@Composable
fun BloopApp() {
    val nav = rememberNavController()
    val openSession = { id: Long -> nav.navigate("session/$id") { launchSingleTop = true } }

    val shield = androidx.compose.runtime.remember { SwipeShield() }
    CompositionLocalProvider(LocalSwipeShield provides shield) {
    Box(Modifier.fillMaxSize().background(BloopColors.Background)) {
        NavHost(
            nav, startDestination = TABS_ROUTE,
            enterTransition = { slideInHorizontally(tween(PUSH_MS, easing = Emphasized)) { it } },
            exitTransition = { slideOutHorizontally(tween(PUSH_MS, easing = Emphasized)) { -it / 4 } + fadeOut(tween(PUSH_MS), 0.6f) },
            popEnterTransition = { slideInHorizontally(tween(PUSH_MS, easing = Emphasized)) { -it / 4 } + fadeIn(tween(PUSH_MS), 0.6f) },
            popExitTransition = { slideOutHorizontally(tween(PUSH_MS, easing = Emphasized)) { it } },
        ) {
            composable(
                TABS_ROUTE,
                // Under a drop-down the tabs stay put and just dim a little.
                exitTransition = {
                    if (targetState.destination.route in DROP_DOWNS) fadeOut(tween(SETTINGS_MS), 0.5f)
                    else slideOutHorizontally(tween(PUSH_MS, easing = Emphasized)) { -it / 4 } + fadeOut(tween(PUSH_MS), 0.6f)
                },
                popEnterTransition = {
                    if (initialState.destination.route in DROP_DOWNS) fadeIn(tween(SETTINGS_MS), 0.5f)
                    else slideInHorizontally(tween(PUSH_MS, easing = Emphasized)) { -it / 4 } + fadeIn(tween(PUSH_MS), 0.6f)
                },
            ) {
                Tabs(onOpenSession = openSession,
                    onOpenSettings = { nav.navigate(DEVICE_ROUTE) { launchSingleTop = true } },
                    onOpenAlarm = { nav.navigate(ALARM_ROUTE) { launchSingleTop = true } })
            }
            composable(SESSION_ROUTE) { e ->
                val id = e.arguments?.getString("id")?.toLongOrNull() ?: return@composable
                // Only pop while this page is still on top: a second swipe or tap during the slide-out must not pop the tabs.
                val back = { if (nav.currentBackStackEntry == e) nav.popBackStack() }
                Detail("Activity", onBack = { back() }, swipeBack = true) {
                    SessionScreen(id, onClosed = { back() }, onUploadStrava = { sid -> nav.navigate("strava/$sid") { launchSingleTop = true } })
                }
            }
            composable(STRAVA_ROUTE) { e ->
                val id = e.arguments?.getString("id")?.toLongOrNull() ?: return@composable
                val back = { if (nav.currentBackStackEntry == e) nav.popBackStack() }
                Detail("Strava", onBack = { back() }) { StravaUploadScreen(id, onDone = { back() }) }
            }
            dropDown(DEVICE_ROUTE, SettingsCorner, "Device settings", nav) { DeviceScreen() }
            dropDown(ALARM_ROUTE, AlarmCorner, "Alarm", nav) { AlarmScreen() }
        }
    }
    }
}

/**
 * A page that drops down from its icon: a plain rounded panel grows out of [corner] to fill the screen, the page's
 * contents only fade in once it is nearly full size (so no miniature of the page is visible), and on closing they
 * fade out first and the panel tucks back into the corner. Closed with the X or a swipe to the right.
 */
private fun androidx.navigation.NavGraphBuilder.dropDown(
    route: String, corner: TransformOrigin, title: String, nav: androidx.navigation.NavHostController, content: @Composable () -> Unit,
) = composable(
    route,
    enterTransition = {
        scaleIn(tween(SETTINGS_MS, easing = EmphasizedDecelerate), initialScale = 0.08f, transformOrigin = corner) +
            fadeIn(tween(SETTINGS_MS / 4))
    },
    popExitTransition = {
        scaleOut(tween(SETTINGS_OUT_MS, delayMillis = 70, easing = EmphasizedAccelerate), targetScale = 0.08f, transformOrigin = corner) +
            fadeOut(tween(SETTINGS_OUT_MS / 3, delayMillis = 70 + SETTINGS_OUT_MS * 2 / 3))
    },
) { e ->
    val radius by transition.animateDp(label = "corner", transitionSpec = { tween(SETTINGS_MS, easing = EmphasizedDecelerate) }) {
        if (it == EnterExitState.Visible) 0.dp else 48.dp
    }
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(radius)).background(BloopColors.SurfaceHigh)) {
        Box(Modifier.animateEnterExit(
            enter = fadeIn(tween(200, delayMillis = SETTINGS_MS * 3 / 5)),
            exit = fadeOut(tween(80)),
        )) { DropDownPage(title, onClose = { if (nav.currentBackStackEntry == e) nav.popBackStack() }, content) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tabs(onOpenSession: (Long) -> Unit, onOpenSettings: () -> Unit, onOpenAlarm: () -> Unit) {
    val pager = rememberPagerState { Dest.entries.size }
    val scope = rememberCoroutineScope()
    val app = dev.whoop4.bloop.app.BloopApplication.from(androidx.compose.ui.platform.LocalContext.current)
    fun go(d: Dest) { scope.launch { pager.animateScrollToPage(d.ordinal, animationSpec = tween(TAB_MS, easing = Emphasized)) } }
    // Back from another tab returns to Home first.
    BackHandler(enabled = pager.currentPage != Dest.Home.ordinal) { go(Dest.Home) }
    // An earlier day shown on Home, picked from the calendar under the TODAY title (null = today). Back returns to today.
    var homeDay by remember { androidx.compose.runtime.mutableStateOf<java.time.LocalDate?>(null) }
    var calendar by remember { androidx.compose.runtime.mutableStateOf(false) }
    BackHandler(enabled = pager.currentPage == Dest.Home.ordinal && homeDay != null) { homeDay = null }
    val homeTitle = homeDay?.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))?.uppercase() ?: "TODAY"

    Page {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = BloopColors.OnSurface,
            topBar = {
              Box {
                TopAppBar(
                    title = {
                        AnimatedContent(pager.targetPage to homeTitle, label = "title", transitionSpec = {
                            if (targetState.first == initialState.first) fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                            else {
                                val dir = if (targetState.first > initialState.first) 1 else -1
                                (slideInHorizontally(tween(TAB_MS, easing = Emphasized)) { dir * it / 3 } + fadeIn(tween(TAB_MS))) togetherWith
                                    (slideOutHorizontally(tween(TAB_MS, easing = Emphasized)) { -dir * it / 3 } + fadeOut(tween(TAB_MS / 2)))
                            }
                        }) { (p, title) ->
                            if (p == Dest.Home.ordinal) {
                                // Tap to open the calendar of the last month.
                                androidx.compose.foundation.layout.Row(
                                    Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                        .clickable { calendar = true }.padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                ) {
                                    Text(title, style = MaterialTheme.typography.titleLarge,
                                        color = if (homeDay != null) BloopColors.Recovery else BloopColors.OnSurface)
                                    Text(" ▾", style = MaterialTheme.typography.titleMedium, color = BloopColors.Muted)
                                }
                            } else Text(Dest.entries[p].label.uppercase(), style = MaterialTheme.typography.titleLarge)
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenAlarm) { Icon(BloopIcons.Alarm, contentDescription = "Alarm") }
                        val profileMissing by app.settings.profileMissing.collectAsState()
                        IconButton(onClick = onOpenSettings) {
                            Box {
                                Icon(BloopIcons.Settings, contentDescription = if (profileMissing) "Device settings, profile not finished" else "Device settings")
                                // Date of birth, weight or sex not set yet.
                                if (profileMissing) dev.whoop4.bloop.ui.screens.AlertDot(Modifier.align(androidx.compose.ui.Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp))
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                // Centred in the bar's 64 dp row (below the status bar), level with the title and buttons.
                Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).height(64.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { SyncStatus() }
              }
            },
            bottomBar = {
                NavigationBar(containerColor = BloopColors.Background, tonalElevation = 0.dp) {
                    Dest.entries.forEach { d ->
                        NavigationBarItem(
                            selected = pager.targetPage == d.ordinal,
                            onClick = { go(d) },
                            icon = { Icon(d.icon, contentDescription = d.label) },
                            label = { Text(d.label.uppercase(), style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = BloopColors.OnSurface, selectedTextColor = BloopColors.OnSurface,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = BloopColors.Muted, unselectedTextColor = BloopColors.Muted,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            HorizontalPager(pager, Modifier.padding(padding), beyondViewportPageCount = 1, key = { it }) { p ->
                CompositionLocalProvider(LocalPageActive provides (p == pager.currentPage)) {
                    when (Dest.entries[p]) {
                        Dest.Home -> HomeScreen(onOpenSession = onOpenSession, onOpenTab = ::go, day = homeDay, onBackToToday = { homeDay = null })
                        Dest.Recovery -> RecoveryScreen()
                        Dest.Sleep -> SleepScreen(onOpenSession = onOpenSession)
                        Dest.Strain -> StrainScreen()
                        Dest.Activity -> LiveScreen(onOpenSession = onOpenSession)
                    }
                }
            }
        }
        if (calendar) dev.whoop4.bloop.ui.screens.PastDayDialog(homeDay,
            onPick = { homeDay = it.takeIf { d -> d != java.time.LocalDate.now() }; calendar = false },
            onDismiss = { calendar = false })
    }
}

/**
 * Top-bar sync status, centred in the bar: "SYNCING" with green dots counting 0, 1, 2, 3 and round again while
 * any sync runs (pull-down on Home, the Sync now button, or the hourly sync), then the result for a few seconds.
 */
@Composable
private fun SyncStatus() {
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

/**
 * A page opened from a button: its own top bar with a back arrow, no bottom bar. With [swipeBack], a swipe to the
 * right goes back (the page then slides out the way it came). Anything inside that takes a horizontal drag first
 * (a chart's long-press scrub) keeps it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Detail(title: String, onBack: () -> Unit, swipeBack: Boolean = false, content: @Composable () -> Unit) = Page {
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
private fun DropDownPage(title: String, onClose: () -> Unit, content: @Composable () -> Unit) = Page {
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
private fun Page(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().background(BloopColors.Background).background(BloopColors.PageBrush)) { content() }
