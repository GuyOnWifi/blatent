package com.blatant.latent.ui

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.blatant.latent.R
import com.blatant.latent.analytics.Analytics
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography

/**
 * Shown once when you come back after more than 30 days away. iOS words it exactly
 * like this: a plea, not a form. Your answer goes out through the share sheet.
 */
@Composable
fun RetentionSurvey(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var answer by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LatentColors.Surface,
        title = {
            Text(stringResource(R.string.retention_survey), style = LatentTypography.serif.copy(fontSize = 22.sp, lineHeight = 28.sp))
        },
        text = {
            Column {
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it.take(500) },
                    minLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LatentColors.Accent,
                        unfocusedBorderColor = LatentColors.Border,
                        cursorColor = LatentColors.Accent,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = answer.isNotBlank(),
                onClick = {
                    Analytics.capture(
                        "survey sent",
                        mapOf(
                            "\$survey_id" to "retention_30d",
                            "\$survey_response" to answer.trim(),
                        ),
                    )
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Why I stopped using Latent")
                        .putExtra(Intent.EXTRA_TEXT, answer.trim())
                    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    onDismiss()
                },
            ) { Text("Send", color = LatentColors.Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now", color = LatentColors.Text2) } },
    )
}
