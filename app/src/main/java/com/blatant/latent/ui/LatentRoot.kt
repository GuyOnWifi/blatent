package com.blatant.latent.ui

import com.blatant.latent.core.ui.NativeIcons

import android.content.res.Configuration

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.blatant.latent.analytics.Analytics
import com.blatant.latent.data.Prefs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.blatant.latent.core.LatentColors
import com.blatant.latent.record.SessionManager
import com.blatant.latent.feature.activity.ActivityScreen
import com.blatant.latent.feature.auth.AuthSheetHost
import com.blatant.latent.feature.auth.SignOutConfirmationDialog
import com.blatant.latent.feature.auth.SignOutPrompt
import com.blatant.latent.feature.auth.signOutAndClear
import com.blatant.latent.feature.edit.EditScreen
import com.blatant.latent.feature.friends.FriendsOfScreen
import com.blatant.latent.feature.friends.FriendsScreen
import com.blatant.latent.feature.friends.SearchPeopleScreen
import com.blatant.latent.feature.history.HistoryScreen
import com.blatant.latent.feature.home.HomeScreen
import com.blatant.latent.feature.messages.ChatScreen
import com.blatant.latent.feature.messages.MessagesScreen
import com.blatant.latent.feature.profile.ProfileScreen
import com.blatant.latent.feature.record.RecordScreen
import com.blatant.latent.feature.session.SessionDetailScreen
import com.blatant.latent.feature.settings.SettingsScreen
import com.blatant.latent.feature.welcome.OnboardingScreen
import androidx.activity.compose.BackHandler
import androidx.navigation.navDeepLink

object Routes {
    const val HOME = "home"
    const val RECORD = "record"
    const val PROFILE = "profile"
    const val SESSION = "session/{sessionId}"
    const val HISTORY = "history/{sessionId}"
    const val FRIEND = "friend/{handle}"
    const val EDIT = "edit/{sessionId}"
    const val SETTINGS = "settings"
    /** Settings with an optional pane to open on (see SETTINGS_PANE_EDIT_PROFILE). */
    const val SETTINGS_PATTERN = "settings?pane={pane}"
    const val EDIT_PROFILE = "settings?pane=edit"
    const val WELCOME = "welcome"
    const val FRIENDS = "friends"
    const val FRIEND_REQUESTS = "friend_requests"
    const val SEARCH = "search"
    const val FRIENDS_OF = "friends_of/{handle}"
    const val ACTIVITY = "activity"
    const val MESSAGES = "messages"
    const val CHAT = "chat/{conversationId}"

    fun session(id: String) = "session/$id"
    fun history(id: String) = "history/$id"
    fun friend(handle: String) = "friend/$handle"
    fun edit(id: String) = "edit/$id"
    fun friendsOf(handle: String) = "friends_of/$handle"
    fun chat(conversationId: String) = "chat/$conversationId"

    /** The three bottom-bar destinations: replaced, never pushed. */
    val TAB_ROUTES = setOf(HOME, RECORD, PROFILE)
}

/**
 * Server tag colours for every screen: [com.blatant.latent.data.TagColors]
 * tracks the signed-in user and is provided as `LocalTagStyles` app-wide.
 */
@Composable
fun LatentRoot(nav: NavHostController) {
    LaunchedEffect(Unit) {
        com.blatant.latent.data.TagColors.load()
        com.blatant.latent.data.remote.Supabase.userId.collect { com.blatant.latent.data.TagColors.setSignedIn(it) }
    }
    val tagStyles by com.blatant.latent.data.TagColors.styles.collectAsState()
    // Where the graph starts, read once from Prefs. Null until known; the splash
    // stays up at least that long so the blank frame never shows.
    val startRoute = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { startRoute.value = launchStartRoute() }
    var splashUp by remember { mutableStateOf(!LaunchSplash.done) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Everything off-screen (Home feed and live list, friends, inbox, activity,
    // profile) warms up once Record is showing, on background threads.
    LaunchedEffect(splashUp) { if (!splashUp) LaunchPrewarm.start(ctx) }
    androidx.compose.runtime.CompositionLocalProvider(com.blatant.latent.core.LocalTagStyles provides tagStyles) {
        Box(Modifier.fillMaxSize()) {
            LatentRootContent(nav, startRoute.value, splashUp)
            if (splashUp) {
                LaunchSplashOverlay(ready = startRoute.value != null, onFinished = { splashUp = false })
            }
        }
    }
}

/**
 * Cold start lands on Record: the camera is the app. A first launch still
 * opens on the Welcome flow, which itself ends on Record.
 */
private suspend fun launchStartRoute(): String =
    if (Prefs.welcomeSeen.first()) Routes.RECORD else Routes.WELCOME

@Composable
private fun LatentRootContent(nav: NavHostController, start: String?, splashUp: Boolean) {
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val rootScope = rememberCoroutineScope()
    val signOutVisible by SignOutPrompt.visible.collectAsState()
    AuthSheetHost()
    if (signOutVisible) {
        SignOutConfirmationDialog(
            onDismiss = { SignOutPrompt.hide() },
            onConfirm = {
                SignOutPrompt.hide()
                rootScope.launch {
                    signOutAndClear()
                    nav.navigate(Routes.WELCOME) { popUpTo(nav.graph.id) { inclusive = true } }
                }
            },
        )
    }
    com.blatant.latent.feature.nudge.NudgeSheetHost()
    LaunchedEffect(Unit) { com.blatant.latent.feature.nudge.NudgeGate.warm() }
    com.blatant.latent.feature.nudge.NudgeGateHost(onStartSession = {
        com.blatant.latent.feature.nudge.NudgeSheetPrompt.hide()
        runCatching {
            nav.navigate(Routes.RECORD) {
                popUpTo(Routes.HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    })

    // A notification tapped while we're open (single-top activity) leaves its URI
    // here; navigate to it the same way a cold start would.
    LaunchedEffect(Unit) {
        // Wait until the graph exists. A restored session posts latent://record from
        // Application.onCreate, which used to reach this collector before NavHost had
        // set a graph — "Cannot navigate to record" and an instant crash on launch.
        while (runCatching { nav.currentDestination }.getOrNull() == null) {
            kotlinx.coroutines.delay(50)
        }
        DeepLinks.pending.collect { uri ->
            if (uri == null) return@collect
            when {
                uri.startsWith("latent://record") -> {
                    DeepLinks.take()
                    runCatching { nav.navigate(Routes.RECORD) {
                        popUpTo(Routes.HOME) { saveState = true }
                        launchSingleTop = true
                    } }
                }
                uri.startsWith("latent://welcome") -> {
                    DeepLinks.take()
                    nav.navigate(Routes.WELCOME) { launchSingleTop = true }
                }
                // https://trylatent.co/i/<code>: a friend's invite (QR scanned with the
                // phone camera, or a shared link). Friends runs the add flow.
                com.blatant.latent.feature.friends.InviteLinks.codeFrom(uri) != null -> {
                    DeepLinks.take()
                    com.blatant.latent.feature.friends.InviteLinks.codeFrom(uri)
                        ?.let(com.blatant.latent.feature.friends.InviteLinks::submit)
                    runCatching { nav.navigate(Routes.FRIENDS) { launchSingleTop = true } }
                }
            }
        }
    }

    // Back after 30+ days away: ask once why. The gap is measured between app opens.
    var surveyOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val last = Prefs.lastOpenedSec.first()
        val now = System.currentTimeMillis() / 1000
        if (last > 0 && now - last > 30 * 86_400L && Prefs.surveyShownForSec.first() != last) {
            surveyOpen = true
            Prefs.setSurveyShownFor(last)
            Analytics.capture(
                "survey shown",
                mapOf("\$survey_id" to "retention_30d"),
            )
        }
        Prefs.setLastOpenedSec(now)
    }
    if (surveyOpen && !splashUp) RetentionSurvey { surveyOpen = false }

    // No bottom tab pill while a session is on Record (recording, paused,
    // review or dimmed); it returns as soon as the session ends.
    val activeSession by SessionManager.state.collectAsState()
    val showBar = route == null ||
        route == Routes.HOME ||
        (route == Routes.RECORD && activeSession == null) ||
        route == Routes.PROFILE

    // System back on a pushed page with an empty stack underneath: go Home rather
    // than closing the app over the page. (Root tabs keep the normal exit.)
    val rootRoute = route == null || route == Routes.HOME || route == Routes.RECORD ||
        route == Routes.PROFILE || route == Routes.WELCOME
    BackHandler(enabled = route != null && !rootRoute && nav.previousBackStackEntry == null) {
        nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    // The tab pill keeps its place at the bottom in every orientation. Rotating
    // must not move a control group to another edge; landscape Record hides the
    // system bars and draws this pill over the full-bleed camera instead.
    Scaffold(
        containerColor = LatentColors.Ink,
        contentColor = LatentColors.Paper,
        // Insets that ignore system-bar visibility: Record hiding/restoring the
        // bars must never reflow Home's header or the nav pill.
        contentWindowInsets = WindowInsets.statusBarsIgnoringVisibility
            .union(WindowInsets.displayCutout),
        bottomBar = {
            if (showBar) {
                LatentBottomBar(nav)
            } else if (route == Routes.RECORD) {
                // Hide only the pill, keeping its exact height reserved so the
                // Record controls don't jump when a session starts/stops.
                LatentBottomBar(nav, hidden = true)
            }
        },
    ) { inner ->
        // Record runs its camera edge-to-edge under the floating bar, so it only
        // takes the top inset; it pads its own controls above the bar instead.
        // The bar now floats over every tab: content fills to the bottom edge and
        // scrollable screens pad their own end so the last item clears the pill.
        val underBar = route == Routes.RECORD
        val barInset = inner.calculateBottomPadding()
        val layoutDirection = LocalLayoutDirection.current
        // Home and Profile sit below the status bar/cutout; Record's camera fills
        // the whole screen edge to edge and pads its own controls if needed.
        val tabPad = PaddingValues(
            start = inner.calculateLeftPadding(layoutDirection),
            top = inner.calculateTopPadding(),
            end = inner.calculateRightPadding(layoutDirection),
        )
        val contentPad = if (underBar) PaddingValues(0.dp) else tabPad
        // First launch opens on the welcome flow, everyone else on Record; wait for
        // the saved answer so the graph is built once with the right start (the
        // splash covers the wait). Read once: the flow flips to "seen" the moment
        // Welcome appears, and a changed startDestination would rebuild the graph.
        val startRoute = start ?: return@Scaffold
        Box(Modifier.fillMaxSize()) {
            // The three tabs live in one swipeable pager underneath the NavHost
            // (#194). Their NavHost destinations stay (deep links, back stack, the
            // pill all still key off the route) but draw nothing, so the pager
            // shows through and takes the horizontal drags.
            TabPagerLayer(
                nav = nav,
                tabPad = tabPad,
                barInset = barInset,
                // No swiping off Record mid-session: the pill is hidden then too.
                swipeEnabled = tabSwipeEnabled(route, activeSession != null),
            )
            // consumeWindowInsets: the top inset is already applied here, so screens that
            // also call statusBarsPadding() (Home, Messages, Activity...) resolve it to zero
            // instead of stacking a second status-bar band above their header.
            Box(Modifier.fillMaxSize().padding(contentPad).consumeWindowInsets(contentPad)) {
                // Navigation's stock transitions are a 700ms fade with a slight scale,
                // which reads as a zoom-out on every tap — and it is most of the ~0.9s
                // a tab switch used to cost. Pushed pages slide the way iOS pushes
                // (in from the right, back out to the right). Tab to tab is the pager's
                // job, so the (empty) tab destinations swap with no transition.
                val quick = tween<Float>(durationMillis = 220)
                val slide = TabSlideSpec
                NavHost(
                    nav,
                    startDestination = startRoute,
                    enterTransition = {
                        val from = initialState.destination.route
                        val to = targetState.destination.route
                        when {
                            to in Routes.TAB_ROUTES && from in Routes.TAB_ROUTES -> EnterTransition.None
                            to in Routes.TAB_ROUTES -> fadeIn(quick)
                            else -> slideIntoContainer(SlideDirection.Start, slide)
                        }
                    },
                    exitTransition = {
                        val from = initialState.destination.route
                        val to = targetState.destination.route
                        when {
                            to in Routes.TAB_ROUTES && from in Routes.TAB_ROUTES -> ExitTransition.None
                            to in Routes.TAB_ROUTES -> fadeOut(quick)
                            else -> slideOutOfContainer(SlideDirection.Start, slide)
                        }
                    },
                    popEnterTransition = {
                        val from = initialState.destination.route
                        val to = targetState.destination.route
                        when {
                            to in Routes.TAB_ROUTES && from in Routes.TAB_ROUTES -> EnterTransition.None
                            from in Routes.TAB_ROUTES -> fadeIn(quick)
                            else -> slideIntoContainer(SlideDirection.End, slide)
                        }
                    },
                    popExitTransition = {
                        val from = initialState.destination.route
                        val to = targetState.destination.route
                        when {
                            to in Routes.TAB_ROUTES && from in Routes.TAB_ROUTES -> ExitTransition.None
                            to in Routes.TAB_ROUTES -> fadeOut(quick)
                            else -> slideOutOfContainer(SlideDirection.End, slide)
                        }
                    },
                ) {
                    // Tab destinations: drawn by TabPagerLayer underneath.
                    composable(Routes.HOME) { }
                    // latent://record is the reminder notification's target: it must open
                    // the camera, not the home screen.
                    composable(
                        Routes.RECORD,
                        deepLinks = listOf(navDeepLink { uriPattern = "latent://record" }),
                    ) { }
                    composable(Routes.PROFILE) { }
                    composable(Routes.FRIEND) { entry ->
                        ProfileScreen(nav, handle = entry.arguments?.getString("handle"))
                    }
                    composable(Routes.SESSION) { entry ->
                        SessionDetailScreen(nav, entry.arguments?.getString("sessionId") ?: "")
                    }
                    composable(Routes.HISTORY) { entry ->
                        HistoryScreen(nav, entry.arguments?.getString("sessionId") ?: "")
                    }
                    composable(Routes.EDIT) { entry ->
                        EditScreen(nav, entry.arguments?.getString("sessionId") ?: "")
                    }
                    composable(Routes.FRIENDS) { FriendsScreen(nav) }
                    composable(Routes.FRIEND_REQUESTS) { com.blatant.latent.feature.friends.FriendRequestsScreen(nav) }
                    composable(Routes.SEARCH) { SearchPeopleScreen(nav) }
                    composable(Routes.MESSAGES) { MessagesScreen(nav) }
                    composable(Routes.CHAT) { entry ->
                        ChatScreen(entry.arguments?.getString("conversationId").orEmpty(), nav)
                    }
                    composable(Routes.ACTIVITY) { ActivityScreen(nav) }
                    composable(Routes.FRIENDS_OF) { entry ->
                        FriendsOfScreen(entry.arguments?.getString("handle").orEmpty(), nav)
                    }
                    composable(
                        Routes.SETTINGS_PATTERN,
                        arguments = listOf(
                            androidx.navigation.navArgument("pane") {
                                type = androidx.navigation.NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry -> SettingsScreen(nav, startPane = entry.arguments?.getString("pane")) }
                    // latent://welcome reopens the flow (handy for QA without signing out).
                    composable(Routes.WELCOME, deepLinks = listOf(navDeepLink { uriPattern = "latent://welcome" })) {
                        OnboardingScreen(nav)
                    }
                }
            }
        }
    }

    // Composed after the Scaffold on purpose: BackHandler instances are consulted
    // newest-first, and NavHost registers its own inside the Scaffold. Registered
    // earlier, ours never saw the gesture and Android finished the activity — the
    // "whole screen zooms out" the user reported. Here it wins at a root tab.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val backing = remember { mutableStateOf(false) }
    LaunchedEffect(route) { backing.value = false }
    androidx.activity.compose.BackHandler(enabled = route != null && route in Routes.TAB_ROUTES) {
        when {
            // Record can be the root (cold start lands there): goTab rebuilds Home
            // as the root when it isn't on the stack, instead of stacking it on top.
            // While a session is live, back (including the edge-swipe gesture)
            // stays on Record just like the tab pager does.
            route == Routes.RECORD -> if (activeSession == null) goTab(nav, route, Routes.HOME)
            backing.value -> (ctx as? android.app.Activity)?.finish()
            else -> {
                backing.value = true
                android.widget.Toast
                    .makeText(ctx, "Press back again to leave Latent", android.widget.Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }
}

private val TabOrder = listOf(Routes.HOME, Routes.RECORD, Routes.PROFILE)

/** Record is a one-way tab while a session is active; Home/Profile remain swipeable. */
internal fun tabSwipeEnabled(route: String?, sessionActive: Boolean): Boolean =
    !(route == Routes.RECORD && sessionActive)

/** The tab slide, shared by pager taps and the push/pop slides it mirrors. */
private val TabSlideSpec = tween<IntOffset>(durationMillis = 280, easing = FastOutSlowInEasing)
private val TabSlideFloat = tween<Float>(durationMillis = 280, easing = FastOutSlowInEasing)

/**
 * Children (feed media carousel, story row, tag chips, week strip, sliders)
 * scroll first; whatever horizontal travel or fling they leave over at their
 * own edge is swallowed here instead of turning the whole tab.
 */
private val KeepChildHorizontalScroll = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(available.x, 0f)
}

/**
 * Home, Record and Profile in one [HorizontalPager] (#194): the page follows the
 * finger, past 2/3 of the width it snaps on to the next tab, short of that it
 * springs back. The route stays the source of truth: a settled swipe calls
 * [goTab] exactly as a pill tap does, and any route change (pill, deep link,
 * back) scrolls the pager to match.
 *
 * Pushed routes (session, settings...) still come from the NavHost drawn above.
 * The pager mirrors the transitions the tab used to run as a NavHost entry
 * (slide out left on push, in from the left on pop, fade in on a fresh
 * navigate) and then leaves composition, like a covered NavHost entry would;
 * [rememberSaveableStateHolder] keeps each tab's saved state for its return.
 */
@Composable
private fun TabPagerLayer(
    nav: NavHostController,
    tabPad: PaddingValues,
    barInset: Dp,
    swipeEnabled: Boolean,
) {
    val top by nav.currentBackStackEntryAsState()
    val stack by nav.currentBackStack.collectAsState()
    val route = top?.destination?.route
    val onTab = route in Routes.TAB_ROUTES
    val pager = rememberPagerState(initialPage = TabOrder.indexOf(route).coerceAtLeast(0)) { TabOrder.size }
    val holder = rememberSaveableStateHolder()
    // Layer offset as a fraction of the width, and its alpha, for push/pop.
    val shift = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(onTab) }
    // The back stack as of the last top-entry change: the new top already on it
    // means we got here by popping.
    val prevIds = remember { mutableListOf<String>() }
    var prevRoute by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(top?.id) {
        val wasTab = prevRoute in Routes.TAB_ROUTES
        val first = prevRoute == null
        val pop = top?.id != null && top?.id in prevIds
        prevRoute = route
        prevIds.clear()
        nav.currentBackStack.value.mapTo(prevIds) { it.id }
        val page = TabOrder.indexOf(route)
        when {
            page >= 0 && (wasTab || first) -> {
                shown = true
                if (first) {
                    pager.scrollToPage(page)
                } else if (pager.currentPage != page || pager.currentPageOffsetFraction != 0f) {
                    // A swipe that just settled here already matches; a pill tap,
                    // deep link or back slides over like the old tab transition.
                    if (!pager.isScrollInProgress || pager.targetPage != page) {
                        pager.animateScrollToPage(page, animationSpec = TabSlideFloat)
                    }
                }
            }
            page >= 0 -> {
                // Still mid slide-out (popped straight back): reverse from there.
                val wasShown = shown
                pager.scrollToPage(page)
                shown = true
                if (pop) {
                    fade.snapTo(1f)
                    if (!wasShown) shift.snapTo(-1f)
                    shift.animateTo(0f, TabSlideFloat)
                } else {
                    shift.snapTo(0f)
                    fade.snapTo(0f)
                    fade.animateTo(1f, tween(220))
                }
            }
            wasTab && shown -> {
                // Pushed over a tab (or the tab was popped): slide away with it.
                fade.snapTo(1f)
                shift.animateTo(if (pop) 1f else -1f, TabSlideFloat)
                shown = false
                shift.snapTo(0f)
            }
            else -> shown = false
        }
    }

    // A user swipe that settles on another page switches tabs the normal way.
    var swiping by remember { mutableStateOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) swiping = true
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.isScrollInProgress }.collect { scrolling ->
            if (scrolling || !swiping) return@collect
            swiping = false
            val current = nav.currentBackStackEntry?.destination?.route
            val target = TabOrder[pager.settledPage]
            if (current in Routes.TAB_ROUTES && current != target) goTab(nav, current, target)
        }
    }

    if (!shown) return
    // The current Home entry: Home's "Try again" re-navigates HOME to rebuild it.
    val homeEntry = stack.lastOrNull { it.destination.route == Routes.HOME }?.id
    HorizontalPager(
        state = pager,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationX = shift.value * size.width
                alpha = fade.value
            },
        userScrollEnabled = swipeEnabled && onTab,
        beyondViewportPageCount = 0,
        key = { TabOrder[it] },
        flingBehavior = PagerDefaults.flingBehavior(
            state = pager,
            snapPositionalThreshold = 2f / 3f,
        ),
    ) { page ->
        val tab = TabOrder[page]
        // Compose a page for real only while it is (or is becoming) the tab, or
        // the finger is dragging it into view: a pill tap from Home to Profile
        // must not spin up Record's camera on the way through.
        val live = swiping || page == pager.settledPage || page == pager.targetPage
        val pad = if (tab == Routes.RECORD) PaddingValues(0.dp) else tabPad
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .consumeWindowInsets(pad)
                .nestedScroll(KeepChildHorizontalScroll),
        ) {
            if (live) {
                holder.SaveableStateProvider(tab) {
                    when (tab) {
                        Routes.HOME -> androidx.compose.runtime.key(homeEntry) { HomeScreen(nav) }
                        Routes.RECORD -> RecordScreen(nav, bottomInset = barInset)
                        else -> ProfileScreen(nav, handle = null)
                    }
                }
            }
        }
    }
}

/**
 * How much bottom room a scrolling root tab needs so its last item scrolls
 * fully clear of the floating bar (and the system gesture inset below it).
 */
@Composable
fun tabBarClearance(): Dp {
    val nav = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
    return nav + TabBarPillHeight + TabBarChrome + 22.dp
}

private val TabBarPillHeight = 60.dp
private val TabBarChrome = 14.dp   // 6dp above + 8dp below the pill

/**
 * Switch root tabs. Shared by the bottom pill and the landscape left rail, so
 * both behave identically (deep links can build a stack with no HOME on it).
 */
private fun goTab(nav: NavHostController, route: String?, target: String) {
    if (route == target) return
    // A deep link (latent://record) can build a back stack without HOME on it.
    // popUpTo(HOME) + restoreState then leaves you stuck on the current tab:
    // tapping Home is a no-op. Pop to HOME when it exists, otherwise rebuild a
    // fresh Home entry as the root of the stack.
    val homeOnStack = nav.currentBackStack.value.any { it.destination.route == Routes.HOME }
    if (target == Routes.HOME) {
        if (!nav.popBackStack(Routes.HOME, inclusive = false, saveState = true)) {
            nav.navigate(Routes.HOME) {
                popUpTo(nav.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
        return
    }
    if (!homeOnStack) {
        nav.navigate(Routes.HOME) {
            popUpTo(nav.graph.id) { inclusive = true }
        }
    }
    nav.navigate(target) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * The three-tab bar: a floating frosted pill, icons only. The selected tab sits
 * in a warm-white pill, exactly like the iPhone. It overlays the page (content
 * scrolls underneath it) and deliberately draws no opaque strip behind itself.
 */
@Composable
private fun LatentBottomBar(nav: NavHostController, hidden: Boolean = false) {
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    fun go(target: String) = goTab(nav, route, target)

    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Bottom)
            )
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Stay a phone-sized pill; on tablets and unfolded foldables it centers
        // instead of stretching edge to edge.
        val pillShape = RoundedCornerShape(30.dp)
        // Frosted glass: a translucent warm-dark gradient lets the scrolled content
        // ghost through while a faint white rim keeps the pill's edge legible.
        val frost = Brush.verticalGradient(
            listOf(
                Color(0xCC2B2825),
                Color(0xB3141211),
            )
        )
        Row(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .height(TabBarPillHeight)
                .then(
                    if (hidden) Modifier
                    else Modifier
                        .shadow(18.dp, pillShape, clip = false)
                        .clip(pillShape)
                        .background(frost)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), pillShape)
                        .padding(6.dp)
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!hidden) {
                TabSlot(NativeIcons.HomeFill, "Home", route == Routes.HOME || route == null) { go(Routes.HOME) }
                TabSlot(NativeIcons.CameraFill, "Record", route == Routes.RECORD) { go(Routes.RECORD) }
                TabSlot(NativeIcons.PersonFill, "Profile", route == Routes.PROFILE) { go(Routes.PROFILE) }
            }
        }
    }
}

@Composable
private fun RowScope.TabSlot(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(RoundedCornerShape(24.dp))
            .background(if (selected) LatentColors.Paper else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) LatentColors.Ink else LatentColors.Text3,
            modifier = Modifier.size(24.dp),
        )
    }
}
