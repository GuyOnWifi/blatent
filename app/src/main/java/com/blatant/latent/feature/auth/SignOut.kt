package com.blatant.latent.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.friends.FriendsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Any sign-out entry point asks first; [SignOutConfirmationDialog] is hosted once at the root. */
object SignOutPrompt {
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible
    fun show() { _visible.value = true }
    fun hide() { _visible.value = false }
}

/**
 * Native's confirmation before leaving: signed-out sessions stay on the phone
 * and on the account, so the copy reassures before the destructive tap.
 */
@Composable
fun SignOutConfirmationDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .padding(horizontal = 28.dp)
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(LatentColors.Surface)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(26.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Sign out of Latent?",
                    style = LatentTypography.sansSemibold.copy(fontSize = 17.sp, lineHeight = 22.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Your sessions stay on your account. You can sign back in any time.",
                    style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                    color = LatentColors.Text2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(18.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button, onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Sign out",
                        style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                        color = LatentColors.Recording,
                    )
                }
            }
        }
    }
}

/**
 * Sign out and forget whose account this was: the friend lists and the cached
 * "me" profile (handle, name, friend count) are the previous account's, so a signed-out
 * profile page must not keep showing them. Sessions recorded on this phone stay; they
 * belong to the device.
 */
suspend fun signOutAndClear() {
    Supabase.signOutLocal()
    FriendsRepository.clear()
    runCatching { com.blatant.latent.feature.activity.ActivityRepository.clear() }
    runCatching { com.blatant.latent.feature.messages.MessagesRepository.clear() }
    runCatching { SocialRepository.shared.clearLocal() }
    runCatching { com.blatant.latent.data.remote.ClipCache.clear() }
    runCatching {
        AppDatabase.instance.profileDao().upsert(
            ProfileRow(
                id = "me", handle = "", displayName = "", avatarUrl = null, bio = null,
                kudos = 0, friendsCount = null, allTimeSec = null, longestSec = null,
            )
        )
    }
}
