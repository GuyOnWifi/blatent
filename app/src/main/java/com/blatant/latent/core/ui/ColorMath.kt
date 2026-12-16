package com.blatant.latent.core.ui

import androidx.compose.ui.graphics.Color

/** Straight RGB blend from [a] to [b] by [t]; the result is always opaque. */
internal fun lerpColor(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = 1f,
)
