package com.blatant.latent.feature.session

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.remote.Engagement

/** "Kudos": everyone who gave kudos to a session, loaded when the sheet opens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KudosSheet(
    sessionId: String,
    onDismiss: () -> Unit,
    onProfile: ((String) -> Unit)? = null,
) {
    var people by remember(sessionId) { mutableStateOf<List<FriendProfile>?>(null) }
    LaunchedEffect(sessionId) {
        people = Engagement.fetchKudosers(sessionId) ?: emptyList()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Ink,
        contentColor = LatentColors.Paper,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .navigationBarsPadding(),
        ) {
            Text(
                "Kudos",
                style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                color = LatentColors.Paper,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 2.dp, bottom = 12.dp),
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(LatentColors.Border))

            val loaded = people
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                when {
                    loaded == null -> item(key = "kudos-loading") {
                        Text(
                            "Loading kudos…",
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = LatentColors.Text2,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                    loaded.isEmpty() -> item(key = "no-kudos") {
                        Text(
                            "No kudos yet",
                            style = LatentTypography.sans.copy(fontSize = 14.sp),
                            color = LatentColors.Text2,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                    else -> itemsIndexed(
                        loaded,
                        key = { index, person -> "${person.id.ifBlank { person.handle }}-$index" },
                    ) { _, person ->
                        KudoserRow(person = person, onProfile = onProfile)
                    }
                }
            }
        }
    }
}

@Composable
private fun KudoserRow(person: FriendProfile, onProfile: ((String) -> Unit)?) {
    val name = person.displayName.ifBlank { person.handle.ifBlank { "Someone" } }
    val handle = person.handle.takeIf(String::isNotBlank)
    val go: (() -> Unit)? = if (handle != null) {
        onProfile?.let { f -> { f(handle) } }
    } else {
        null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (go != null) {
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button, onClick = go)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KudosAvatar(person.avatarUrl, name, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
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
    }
}

@Composable
private fun KudosAvatar(url: String?, name: String, size: Dp) {
    if (!url.isNullOrBlank()) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(LatentColors.Control),
        )
    } else {
        val initial = name.trim().removePrefix("@").firstOrNull()?.uppercaseChar()?.toString() ?: "·"
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(LatentColors.Control),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initial,
                style = LatentTypography.sansSemibold.copy(fontSize = (size.value * 0.42f).sp),
                color = LatentColors.Paper,
            )
        }
    }
}
