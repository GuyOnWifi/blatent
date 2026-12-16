package com.blatant.latent.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.AccentPeriodText
import kotlinx.coroutines.flow.first

/**
 * The cold-start splash: pure black, a cream serif "L" whose full stop is the
 * mini record button. It sits over the app while the first screen (Record, for
 * a returning user) composes and binds its camera underneath, then fades away.
 * Once per process: a warm start or an activity recreation goes straight in.
 */
object LaunchSplash {
    /** Shortest time the mark stays up, so it reads as a beat rather than a flash. */
    const val MIN_VISIBLE_MS = 800L

    /** Cross-fade into the app. */
    const val FADE_MS = 280

    /** Set once the splash has been shown in this process. */
    @Volatile
    var done: Boolean = false
        internal set
}

/**
 * Draws the splash over everything until [ready] is true and [LaunchSplash.MIN_VISIBLE_MS]
 * has passed, then fades out and calls [onFinished]. Swallows touches while up so
 * nothing underneath (the record button) can be hit blind.
 */
@Composable
fun LaunchSplashOverlay(ready: Boolean, onFinished: () -> Unit) {
    var gone by remember { mutableStateOf(LaunchSplash.done) }
    if (gone) return
    val alpha = remember { Animatable(1f) }
    val readyState = remember { mutableStateOf(ready) }
    readyState.value = ready
    LaunchedEffect(Unit) {
        val shownAt = android.os.SystemClock.uptimeMillis()
        snapshotFlow { readyState.value }.first { it }
        val left = LaunchSplash.MIN_VISIBLE_MS - (android.os.SystemClock.uptimeMillis() - shownAt)
        if (left > 0) kotlinx.coroutines.delay(left)
        LaunchSplash.done = true
        alpha.animateTo(0f, tween(LaunchSplash.FADE_MS))
        gone = true
        onFinished()
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value }
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                        if (event.changes.none { it.pressed }) break
                    }
                }
            }
            .semantics { contentDescription = "Latent" },
        contentAlignment = Alignment.Center,
    ) {
        AccentPeriodText(
            "L",
            style = LatentTypography.serif.copy(fontSize = 112.sp, lineHeight = 120.sp, letterSpacing = 0.sp),
            // The mark "L." is centred as one unit, like the app icon.
            color = LatentColors.Paper,
        )
    }
}
