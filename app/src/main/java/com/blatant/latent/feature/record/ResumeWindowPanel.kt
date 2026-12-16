package com.blatant.latent.feature.record

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.record.RecordController

/**
 * Drop-in resume-window card: a wall-clock countdown plus Resume and Save/Done.
 * Reads [RecordController.resumeWindow]; Resume continues the same session,
 * clip and clock, Save finishes immediately, and the controller auto-saves
 * when the deadline passes.
 */
@Composable
fun ResumeWindowPanel(
    modifier: Modifier = Modifier,
    onResume: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val state by RecordController.resumeWindow.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        RecordController.restorePendingResumeWindow(context)
    }

    if (!state.active || state.sessionId == null) return

    val minutes = state.remainingSec / 60
    val seconds = state.remainingSec % 60
    val countdown = "%d:%02d".format(minutes, seconds)

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Session stopped",
                color = LatentColors.Paper,
                style = LatentTypography.serif.copy(fontSize = 20.sp),
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Resume within $countdown before it saves automatically",
                color = LatentColors.Paper.copy(alpha = 0.82f),
                style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 18.sp),
                textAlign = TextAlign.Center,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        if (onResume != null) onResume()
                        else RecordController.resumeStoppedSession(context)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LatentColors.Accent,
                        contentColor = LatentColors.Ink,
                    ),
                ) {
                    Text("Resume")
                }
                TextButton(
                    onClick = {
                        if (onSave != null) onSave()
                        else RecordController.saveStoppedSession(context)
                    },
                ) {
                    Text("Save", color = LatentColors.Paper)
                }
            }
        }
    }
}
