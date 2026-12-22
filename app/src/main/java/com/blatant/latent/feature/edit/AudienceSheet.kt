package com.blatant.latent.feature.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.Privacy

/**
 * The real audiences this build can persist. There is no "Everyone"/public row
 * because the backend only accepts private, friends and group for a session.
 */
internal val AUDIENCE_CHOICES: List<Privacy> = listOf(
    Privacy.Friends,
    Privacy.Private,
    Privacy.Group,
)

internal fun audienceChoiceTitle(p: Privacy): String = when (p) {
    Privacy.Friends -> "Friends"
    Privacy.Private -> "Private"
    Privacy.Group -> "Group"
}

internal fun audienceChoiceCaption(p: Privacy): String = when (p) {
    Privacy.Friends -> "Only your friends"
    Privacy.Private -> "Only you"
    Privacy.Group -> "Your study groups"
}

private fun audienceChoiceIcon(p: Privacy) = when (p) {
    Privacy.Friends -> NativeIcons.Group
    Privacy.Private -> NativeIcons.Lock
    Privacy.Group -> NativeIcons.Contacts
}

/**
 * "Who can see this" sheet opened from the Save session audience pill. Tapping
 * a row changes the pending choice; Done commits it to the session, matching
 * the native sheet's confirm step so a swipe-away never changes visibility.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudienceSheet(
    current: Privacy,
    onSelect: (Privacy) -> Unit,
    onDismiss: () -> Unit,
) {
    var pending by remember(current) { mutableStateOf(current) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Ink,
        contentColor = LatentColors.Paper,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 18.dp, bottom = 26.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                Text(
                    "Who can see this",
                    style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                    color = LatentColors.Paper,
                    modifier = Modifier.align(Alignment.Center),
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                        .clickable(role = Role.Button) { onSelect(pending) }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Done",
                        style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                        color = LatentColors.Paper,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(LatentColors.Surface)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(18.dp)),
            ) {
                AUDIENCE_CHOICES.forEachIndexed { index, choice ->
                    if (index > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp)
                                .height(1.dp)
                                .background(LatentColors.Border.copy(alpha = 0.65f)),
                        )
                    }
                    val selected = choice == pending
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) LatentColors.Accent.copy(alpha = 0.10f)
                                else LatentColors.Surface
                            )
                            .clickable(role = Role.RadioButton) { pending = choice }
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            audienceChoiceIcon(choice),
                            contentDescription = null,
                            tint = LatentColors.Paper,
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                audienceChoiceTitle(choice),
                                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                                color = LatentColors.Paper,
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                audienceChoiceCaption(choice),
                                style = LatentTypography.sans.copy(fontSize = 12.sp),
                                color = LatentColors.Text2,
                            )
                        }
                        if (selected) {
                            Icon(
                                NativeIcons.Check,
                                contentDescription = "Selected",
                                tint = LatentColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
