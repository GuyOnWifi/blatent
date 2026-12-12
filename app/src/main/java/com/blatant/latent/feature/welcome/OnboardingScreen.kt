package com.blatant.latent.feature.welcome

import android.util.Patterns
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.painterResource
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
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.OTP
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
 * with the same demo clips the iPhone plays, ending on one butter button. If
 * the shared backend is configured, the last page also offers a magic link;
 * skipping it is a first-class choice, everything works on-device.
 */
@Composable
fun OnboardingScreen(nav: NavHostController) {
    // Land on Home with Record on top, whether welcome was the first screen or a deep-link replay.
    fun start() {
        nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
        nav.navigate(Routes.RECORD) { launchSingleTop = true }
    }
    LaunchedEffect(Unit) { Prefs.setWelcomeSeen() }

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
                LandingPage(active = active, load = load, onNext = { next() })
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

/** Full-bleed hero clip, the wordmark, the definition and the site's line. */
@Composable
private fun LandingPage(active: Boolean, load: Boolean, onNext: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        OnboardingVideo("LandingHero", active = active, load = load, modifier = Modifier.fillMaxSize())
        // Ink scrim so paper copy reads over the footage.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to LatentColors.Ink.copy(alpha = 0.45f),
                        0.22f to Color.Transparent,
                        0.5f to Color.Transparent,
                        0.9f to LatentColors.Ink,
                    ),
                ),
        )
        Image(
            painterResource(R.drawable.wordmark),
            contentDescription = "Latent.",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 28.dp)
                .height(36.dp),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 460.dp)
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "la·tent /ˈleɪ.tənt/ adj.\npresent and real, but hidden.",
                style = LatentTypography.mono,
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "Your work was always there.",
                style = LatentTypography.serifBig,
                color = LatentColors.Paper,
                textAlign = TextAlign.Center,
            )
            Text(
                "Latent makes it visible.",
                style = LatentTypography.serifBig,
                color = LatentColors.Accent,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            ButterButton("Get started", onNext)
        }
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
