package dev.whoop4.bloop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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

enum class Dest(val label: String, val icon: ImageVector) {
    Home("Home", BloopIcons.Home),
    Recovery("Recovery", BloopIcons.Recovery),
    Sleep("Sleep", BloopIcons.Sleep),
    Strain("Strain", BloopIcons.Strain),
    Activity("Activity", BloopIcons.Live),
}

/** True for the tab page currently on screen (pages next to it stay composed while swiping). */
val LocalPageActive = compositionLocalOf { true }

private const val TABS_ROUTE = "tabs"
private const val DEVICE_ROUTE = "device"
private const val SESSION_ROUTE = "session/{id}"
private const val STRAVA_ROUTE = "strava/{id}"

/** Material "emphasized" easing: quick start, long soft landing. */
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val TAB_MS = 380
/** Pages opened by a button slide like the tabs, but more gradually. */
private const val PUSH_MS = 560
private const val SETTINGS_MS = 480
/** Where the settings (sliders) icon sits: the top-right corner. */
private val SettingsCorner = TransformOrigin(0.94f, 0.04f)

/**
 * Five tabs in a horizontal pager (swipe, or tap the bottom bar, and the pages slide). Pages opened from a button
 * (an activity, Strava) slide in from the right over the tabs, more slowly; Device settings grows out of the
 * sliders icon's corner to fill the screen and shrinks back into it when closed.
 */
@Composable
fun BloopApp() {
    val nav = rememberNavController()
    val openSession = { id: Long -> nav.navigate("session/$id") { launchSingleTop = true } }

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
                // Under Device settings the tabs stay put and just dim a little.
                exitTransition = {
                    if (targetState.destination.route == DEVICE_ROUTE) fadeOut(tween(SETTINGS_MS), 0.5f)
                    else slideOutHorizontally(tween(PUSH_MS, easing = Emphasized)) { -it / 4 } + fadeOut(tween(PUSH_MS), 0.6f)
                },
                popEnterTransition = {
                    if (initialState.destination.route == DEVICE_ROUTE) fadeIn(tween(SETTINGS_MS), 0.5f)
                    else slideInHorizontally(tween(PUSH_MS, easing = Emphasized)) { -it / 4 } + fadeIn(tween(PUSH_MS), 0.6f)
                },
            ) { Tabs(onOpenSession = openSession, onOpenSettings = { nav.navigate(DEVICE_ROUTE) { launchSingleTop = true } }) }
            composable(SESSION_ROUTE) { e ->
                val id = e.arguments?.getString("id")?.toLongOrNull() ?: return@composable
                Detail("Activity", onBack = { nav.popBackStack() }) {
                    SessionScreen(id, onClosed = { nav.popBackStack() }, onUploadStrava = { sid -> nav.navigate("strava/$sid") { launchSingleTop = true } })
                }
            }
            composable(STRAVA_ROUTE) { e ->
                val id = e.arguments?.getString("id")?.toLongOrNull() ?: return@composable
                Detail("Strava", onBack = { nav.popBackStack() }) { StravaUploadScreen(id, onDone = { nav.popBackStack() }) }
            }
            composable(
                DEVICE_ROUTE,
                enterTransition = {
                    scaleIn(tween(SETTINGS_MS, easing = Emphasized), initialScale = 0.06f, transformOrigin = SettingsCorner) +
                        fadeIn(tween(SETTINGS_MS / 2))
                },
                popExitTransition = {
                    scaleOut(tween(SETTINGS_MS, easing = Emphasized), targetScale = 0.06f, transformOrigin = SettingsCorner) +
                        fadeOut(tween(SETTINGS_MS, delayMillis = SETTINGS_MS / 3))
                },
            ) { SettingsPage(onClose = { nav.popBackStack() }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tabs(onOpenSession: (Long) -> Unit, onOpenSettings: () -> Unit) {
    val pager = rememberPagerState { Dest.entries.size }
    val scope = rememberCoroutineScope()
    fun go(d: Dest) { scope.launch { pager.animateScrollToPage(d.ordinal, animationSpec = tween(TAB_MS, easing = Emphasized)) } }
    // Back from another tab returns to Home first.
    BackHandler(enabled = pager.currentPage != Dest.Home.ordinal) { go(Dest.Home) }

    Page {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = BloopColors.OnSurface,
            topBar = {
                TopAppBar(
                    title = {
                        AnimatedContent(pager.targetPage, label = "title", transitionSpec = {
                            val dir = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(tween(TAB_MS, easing = Emphasized)) { dir * it / 3 } + fadeIn(tween(TAB_MS))) togetherWith
                                (slideOutHorizontally(tween(TAB_MS, easing = Emphasized)) { -dir * it / 3 } + fadeOut(tween(TAB_MS / 2)))
                        }) { p ->
                            Text(if (p == Dest.Home.ordinal) "TODAY" else Dest.entries[p].label.uppercase(), style = MaterialTheme.typography.titleLarge)
                        }
                    },
                    actions = { IconButton(onClick = onOpenSettings) { Icon(BloopIcons.Settings, contentDescription = "Device settings") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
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
                        Dest.Home -> HomeScreen(onOpenSession = onOpenSession, onOpenTab = ::go)
                        Dest.Recovery -> RecoveryScreen()
                        Dest.Sleep -> SleepScreen()
                        Dest.Strain -> StrainScreen()
                        Dest.Activity -> LiveScreen(onOpenSession = onOpenSession)
                    }
                }
            }
        }
    }
}

/** A page opened from a button: its own top bar with a back arrow, no bottom bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Detail(title: String, onBack: () -> Unit, content: @Composable () -> Unit) = Page {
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

/** Device settings, full screen, closed with the X where the sliders icon was. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPage(onClose: () -> Unit) = Page {
    Scaffold(
        containerColor = Color.Transparent,
        contentColor = BloopColors.OnSurface,
        topBar = {
            TopAppBar(
                title = { Text("DEVICE SETTINGS", style = MaterialTheme.typography.titleLarge) },
                actions = { IconButton(onClick = onClose) { Icon(BloopIcons.Close, contentDescription = "Close") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding -> Box(Modifier.padding(padding)) { DeviceScreen() } }
}

/** Every screen draws its own opaque background, so a page sliding over another fully covers it. */
@Composable
private fun Page(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().background(BloopColors.Background).background(BloopColors.PageBrush)) { content() }
