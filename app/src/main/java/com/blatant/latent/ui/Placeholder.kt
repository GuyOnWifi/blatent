package com.blatant.latent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography

/** Stands in for a feature screen until its agent lands. */
@Composable
fun PlaceholderScreen(title: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, color = LatentColors.Paper, style = LatentTypography.serif)
    }
}