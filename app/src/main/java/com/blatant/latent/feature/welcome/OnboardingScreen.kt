package com.blatant.latent.feature.welcome

import android.util.Patterns
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.LaunchedEffect
import com.blatant.latent.data.Prefs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.blatant.latent.R
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One welcome page: a muted looping clip, a serif headline with a butter second
 * line (like the iPhone's store shots), and a sentence of copy.
 */
private data class WelcomePage(
    val lead: String,
    val accent: String,
    val body: String,
    val clips: List<String>,
)

/**
 * Page order follows the iPhone onboarding: the landing hero, then record,
 * friends' posts, nudges, history and finally sharing, where the account card
 * and the first-session button live.
 */
private val Pages = listOf(
    WelcomePage(
        "Your phone is", "accountability.",
        "Prop it up and hit record. Distracting apps stay blocked and the screen sleeps while the hours stack up.",
        listOf("OnboardingRecordDemo"),
    ),
    WelcomePage(
        "Watch friends", "put in the work.",
        "Every session becomes a timelapse your friends can see, from Friday grinds to late-night scripting.",
        listOf("OnboardingStreakPostFri", "OnboardingStreakPostMeetings", "OnboardingStreakPostScripting"),
    ),
    WelcomePage(
        "Lock in", "together.",
        "See who is live right now, and nudge the ones who aren't.",
        listOf("NudgeDemoClip"),
    ),
    WelcomePage(
        "Every hour,", "counted.",
        "Sessions, totals and streaks by tag, day and month. Every session saved.",
        listOf("OnboardingHistoryDemo"),
    ),
    WelcomePage(
        "Make every", "session yours.",
        "Stamp the time on it, pick a font, and share it straight to your story.",
        listOf("OnboardingShareDemo"),
    ),
)

/**
 * First launch. The landing hero with the definition, then a short paged tour
 * with the same demo clips the iPhone plays, ending on one butter button.
 * Skipping sign-in is a first-class choice, everything works on-device.
 */
@Composable
fun OnboardingScreen(nav: NavHostController) {
    // Land on Home with Record on top, whether welcome was the first screen or a deep-link replay.
    fun start() {
        nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
        nav.navigate(Routes.RECORD) { launchSingleTop = true }
    }

    // Read before marking seen: first launch gets the tour, a returning signed-out
    // user's Hold to begin goes straight in rather than replaying five pages.
    var firstRun by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        val seen = Prefs.welcomeSeen.first()
        firstRun = !seen
        Prefs.setWelcomeSeen()
    }

    // "Sign in" on the welcome screen opens auth directly. Once the session lands,
    // leave welcome for Home instead of dropping back into the onboarding tour.
    val signedIn = if (Supabase.enabled) rememberSignedIn() else null
    var signingIn by remember { mutableStateOf(false) }
    LaunchedEffect(signedIn) {
        if (signingIn && signedIn == true) {
            signingIn = false
            nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
        }
    }

    val pager = rememberPagerState { Pages.size + 1 }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == Pages.size
    fun next() = scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }

    Box(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink),
    ) {
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val active = pager.currentPage == page
            // Decoders are scarce: only the current page and the one ahead hold players.
            val load = page == pager.currentPage || page == pager.currentPage + 1
            if (page == 0) {
                LandingPage(
                    active = active,
                    load = load,
                    holdEnabled = firstRun != null,
                    onBegin = { if (firstRun == false) start() else next() },
                    onSignIn = if (Supabase.enabled && signedIn == false) {
                        {
                            signingIn = true
                            AuthPrompt.show()
                        }
                    } else null,
                )
            } else {
                TourPage(Pages[page - 1], active = active, load = load, isLast = page == Pages.size, onStart = { start() })
            }
        }

        // Dots + continue, hidden on the landing page (it has its own button).
        if (pager.currentPage > 0) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 28.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(Pages.size) { i ->
                        val on = pager.currentPage - 1 == i
                        Box(
                            Modifier
                                .height(6.dp)
                                .width(if (on) 18.dp else 6.dp)
                                .clip(CircleShape)
                                .background(if (on) LatentColors.Paper else LatentColors.Text3),
                        )
                    }
                }
                if (!last) {
                    Spacer(Modifier.height(18.dp))
                    ButterButton("Continue") { next() }
                }
            }
            if (!last) {
                Text(
                    "Skip",
                    style = LatentTypography.sans.copy(fontSize = 15.sp),
                    color = LatentColors.Text2,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { scope.launch { pager.animateScrollToPage(Pages.size) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * Full-bleed hero clip with the large wordmark, a demo session stamp over it,
 * the yellow hold-to-begin ring and the returning-user sign-in link.
 */
@Composable
private fun LandingPage(
    active: Boolean,
    load: Boolean,
    holdEnabled: Boolean,
    onBegin: () -> Unit,
    onSignIn: (() -> Unit)?,
) {
    Box(Modifier.fillMaxSize()) {
        OnboardingVideo("LandingHero", active = active, load = load, modifier = Modifier.fillMaxSize())
        // Scrim so the demo stamp, ring and link read over any frame.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to LatentColors.Ink.copy(alpha = 0.42f),
                        0.28f to LatentColors.Ink.copy(alpha = 0.20f),
                        0.52f to LatentColors.Ink.copy(alpha = 0.30f),
                        0.76f to LatentColors.Ink.copy(alpha = 0.62f),
                        1f to LatentColors.Ink.copy(alpha = 0.88f),
                    ),
                ),
        )
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.48f))
            Image(
                painterResource(R.drawable.wordmark),
                contentDescription = "Latent.",
                modifier = Modifier.height(64.dp),
            )
            Spacer(Modifier.weight(0.12f))
            DemoSessionStamp()
            Spacer(Modifier.weight(0.38f))
            HoldToBegin(enabled = holdEnabled, onBegin = onBegin)
            if (onSignIn != null) {
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onSignIn)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Already have an account? ",
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = LatentColors.Paper.copy(alpha = 0.72f),
                    )
                    Text(
                        "Sign in",
                        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The fixed demo session shown over the hero, like the landing page's preview. */
@Composable
private fun DemoSessionStamp() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "READING",
            style = LatentTypography.mono.copy(fontSize = 13.sp, letterSpacing = 2.4.sp),
            color = LatentColors.Paper.copy(alpha = 0.92f),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "32m 38s",
            style = LatentTypography.serif.copy(fontSize = 46.sp, lineHeight = 52.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "JUL 19 · 2:10 PM",
            style = LatentTypography.mono.copy(fontSize = 12.sp, letterSpacing = 1.6.sp),
            color = LatentColors.Paper.copy(alpha = 0.86f),
        )
    }
}

/**
 * Butter disc inside a ring of ticks. Press and hold until the ticks fill; letting
 * go early drains back. Only a completed hold fires [onBegin].
 */
@Composable
private fun HoldToBegin(enabled: Boolean, onBegin: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val latestOnBegin by rememberUpdatedState(onBegin)
    val latestEnabled by rememberUpdatedState(enabled)

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            modifier = Modifier
                .size(156.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        if (!latestEnabled) return@awaitEachGesture
                        val hold = scope.launch {
                            progress.animateTo(1f, tween(durationMillis = 1100, easing = LinearEasing))
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnBegin()
                        }
                        waitForUpOrCancellation()
                        hold.cancel()
                        scope.launch { progress.animateTo(0f, tween(durationMillis = 180)) }
                    }
                },
        ) {
            val p = progress.value
            val center = Offset(size.width / 2f, size.height / 2f)
            val unit = size.minDimension
            val circleR = unit * 0.327f
            drawCircle(LatentColors.Accent, radius = circleR, center = center)
            drawCircle(LatentColors.Paper.copy(alpha = 0.10f), radius = circleR * 0.70f, center = center)
            val ticks = 56
            val innerR = unit * 0.38f
            val outerR = unit * 0.455f
            for (i in 0 until ticks) {
                val t = (i + 0.5f) / ticks
                val rad = ((i * 360f / ticks) - 90f) * (PI / 180.0)
                val dx = cos(rad).toFloat()
                val dy = sin(rad).toFloat()
                val lit = t <= p
                drawLine(
                    color = LatentColors.Paper.copy(alpha = if (lit) 0.95f else 0.34f),
                    start = Offset(center.x + dx * innerR, center.y + dy * innerR),
                    end = Offset(center.x + dx * outerR, center.y + dy * outerR),
                    strokeWidth = (if (lit) 2.2.dp else 1.4.dp).toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Hold to begin",
            style = LatentTypography.sans.copy(fontSize = 15.sp),
            color = LatentColors.Paper.copy(alpha = 0.9f),
        )
    }
}

/** Headline on top, the clip(s) framed below, copy under that. */
@Composable
private fun TourPage(page: WelcomePage, active: Boolean, load: Boolean, isLast: Boolean, onStart: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            // Leave room for the dots (+ Continue on every page but the last).
            .padding(top = 56.dp, bottom = if (isLast) 44.dp else 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            page.lead,
            style = LatentTypography.serifBig,
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Text(
            page.accent,
            style = LatentTypography.serifBig,
            color = LatentColors.Accent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        val frame = RoundedCornerShape(28.dp)
        // The clip takes whatever height is left, phone-shaped, never pushing copy off screen.
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (page.clips.size == 1) {
            OnboardingVideo(
                page.clips.single(),
                active = active,
                load = load,
                modifier = Modifier
                    .padding(horizontal = 48.dp)
                    .aspectRatio(9f / 17f, matchHeightConstraintsFirst = true)
                    .clip(frame)
                    .border(1.dp, LatentColors.Border, frame),
            )
        } else {
            // Friends' posts: a row of story cards, the middle one forward.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                page.clips.forEachIndexed { i, clip ->
                    val mid = i == page.clips.size / 2
                    val shape = RoundedCornerShape(20.dp)
                    OnboardingVideo(
                        clip,
                        active = active,
                        load = load,
                        modifier = Modifier
                            .weight(if (mid) 1.2f else 1f)
                            .aspectRatio(9f / 16f)
                            .clip(shape)
                            .border(1.dp, LatentColors.Border, shape),
                    )
                }
            }
        }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            page.body,
            style = LatentTypography.sans.copy(fontSize = 16.sp, lineHeight = 23.sp),
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 460.dp).padding(horizontal = 32.dp),
        )
        if (isLast) {
            Column(Modifier.widthIn(max = 460.dp).padding(horizontal = 28.dp)) {
                Spacer(Modifier.height(20.dp))
                Text(
                    stringResource(R.string.prompt_first_session),
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Text2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
                ButterButton("Start your first session", onStart)
                // Once you're signed in the account card has nothing left to offer.
                if (Supabase.enabled && com.blatant.latent.feature.auth.rememberSignedIn() == false) {
                    Spacer(Modifier.height(20.dp))
                    SignInCard(onSkip = onStart)
                }
            }
        }
    }
}

@Composable
private fun ButterButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(27.dp))
            .background(LatentColors.Accent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.OnAccent,
        )
    }
}

/** Account creation lives in the shared sign-in sheet (email + password, emailed code). */
@Composable
private fun SignInCard(onSkip: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Surface)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(20.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("SIGN IN TO SHARE WITH FRIENDS", style = LatentTypography.mono, color = LatentColors.Text3)
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(LatentColors.Paper)
                .clickable { AuthPrompt.show() },
            contentAlignment = Alignment.Center,
        ) {
            Text("Sign in or create account", style = LatentTypography.sansSemibold, color = LatentColors.Ink)
        }
        Text(
            "Continue without an account",
            style = LatentTypography.sans.copy(fontSize = 14.sp),
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onSkip)
                .padding(vertical = 8.dp),
        )
    }
}
