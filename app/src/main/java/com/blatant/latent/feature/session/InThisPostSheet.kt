package com.blatant.latent.feature.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FriendProfile
import com.blatant.latent.feature.home.Avatar

/**
 * "In this post": the people tagged in a session, as a bottom sheet over the
 * post. Rows lead to that person's profile when the caller can navigate.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InThisPostSheet(
    people: List<FriendProfile>,
    onDismiss: () -> Unit,
    onPerson: ((String) -> Unit)? = null,
) {
    if (people.isEmpty()) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                "In this post",
                style = LatentTypography.serif.copy(fontSize = 26.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(10.dp))
            people.forEach { person ->
                val name = person.displayName.ifBlank {
                    person.handle.ifBlank { "Someone" }
                }
                val handle = person.handle.takeIf(String::isNotBlank)
                val targetHandle = handle.orEmpty()
                val go: (() -> Unit)? = onPerson?.let { f ->
                    if (targetHandle.isNotEmpty()) {
                        val action: () -> Unit = { f(targetHandle) }
                        action
                    } else null
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .then(go?.let { Modifier.clickable(onClick = it) } ?: Modifier)
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(person.avatarUrl, name, 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            name,
                            style = LatentTypography.sansSemibold,
                            color = LatentColors.Paper,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (handle != null) {
                            Text(
                                "@$handle",
                                style = LatentTypography.sans.copy(fontSize = 13.sp),
                                color = LatentColors.Text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (go != null) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = LatentColors.Text3,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
