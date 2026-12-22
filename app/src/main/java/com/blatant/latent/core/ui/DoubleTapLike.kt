package com.blatant.latent.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal const val DOUBLE_TAP_HEART_POP_MS = 240L
internal const val DOUBLE_TAP_HEART_HOLD_MS = 300L
internal const val DOUBLE_TAP_HEART_FADE_MS = 180L
internal const val DOUBLE_TAP_HEART_TOTAL_MS =
    DOUBLE_TAP_HEART_POP_MS + DOUBLE_TAP_HEART_HOLD_MS + DOUBLE_TAP_HEART_FADE_MS

/** Scale and opacity of the double-tap heart at a point on its timeline. */
internal data class DoubleTapHeartState(val scale: Float, val alpha: Float)

/**
 * Pure heart animation timeline: a quick spring pop past 1, a ~300ms hold,
 * then a fade out. Returns alpha 0 before the burst starts and after it ends.
 */
internal fun doubleTapHeartState(elapsedMs: Long): DoubleTapHeartState {
    if (elapsedMs < 0L || elapsedMs >= DOUBLE_TAP_HEART_TOTAL_MS) {
        return DoubleTapHeartState(scale = 1f, alpha = 0f)
    }
    val scale = if (elapsedMs < DOUBLE_TAP_HEART_POP_MS) {
        springScale(elapsedMs.toFloat() / DOUBLE_TAP_HEART_POP_MS)
    } else {
        1f
    }
    val fadeStart = DOUBLE_TAP_HEART_POP_MS + DOUBLE_TAP_HEART_HOLD_MS
    val alpha = if (elapsedMs < fadeStart) {
        1f
    } else {
        (1f - (elapsedMs - fadeStart).toFloat() / DOUBLE_TAP_HEART_FADE_MS).coerceIn(0f, 1f)
    }
    return DoubleTapHeartState(scale = scale, alpha = alpha)
}

/**
 * Analytic underdamped spring from 0 to 1 over [t] in 0..1: overshoots past
 * 1, then rings down to rest.
 */
private fun springScale(t: Float): Float {
    val damping = 0.55f
    val omega = 6.5f
    val damped = omega * sqrt(1f - damping * damping)
    val decay = exp(-damping * omega * t)
    val value = 1f - decay * (
        cos(damped * t) + (damping * omega / damped) * sin(damped * t)
        )
    return value.coerceAtLeast(0f)
}

/**
 * Wraps media with a double-tap-to-like gesture. A double tap calls [onLike]
 * only when [liked] is false (never un-likes) and pops a white heart centred
 * in the overlay. Single taps pass through to [onTap] after the gesture detector's
 * normal double-tap window; when both are supplied, `detectTapGestures` adds
 * no extra delay beyond resolving the double tap.
 */
@Composable
fun DoubleTapLikeOverlay(
    liked: Boolean,
    onLike: () -> Unit,
    onTap: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val likedState = rememberUpdatedState(liked)
    val onLikeState = rememberUpdatedState(onLike)
    val onTapState = rememberUpdatedState(onTap)

    var burstId by remember { mutableIntStateOf(0) }
    val elapsed = remember { Animatable(DOUBLE_TAP_HEART_TOTAL_MS.toFloat()) }
    LaunchedEffect(burstId) {
        if (burstId == 0) return@LaunchedEffect
        elapsed.snapTo(0f)
        elapsed.animateTo(
            targetValue = DOUBLE_TAP_HEART_TOTAL_MS.toFloat(),
            animationSpec = tween(
                durationMillis = DOUBLE_TAP_HEART_TOTAL_MS.toInt(),
                easing = LinearEasing,
            ),
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTapState.value?.invoke() },
                    onDoubleTap = {
                        if (!likedState.value) {
                            onLikeState.value()
                            burstId++
                        }
                    },
                )
            },
    ) {
        content()
        if (burstId > 0) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val heartSize = maxWidth * 0.22f
                Box(
                    Modifier
                        .size(heartSize)
                        .graphicsLayer {
                            val state = doubleTapHeartState(elapsed.value.toLong())
                            scaleX = state.scale
                            scaleY = state.scale
                            alpha = state.alpha
                        },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
