package com.blatant.latent.feature.settings

import com.blatant.latent.core.ui.NativeIcons
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import kotlin.coroutines.cancellation.CancellationException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WavingHand
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.BuildConfig
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.BackChevronEdgeInset
import com.blatant.latent.feature.profile.saveMyProfile
import com.blatant.latent.R
import com.blatant.latent.analytics.Analytics
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.InviteRepository
import com.blatant.latent.data.Prefs
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.record.findActivity
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.TagRules
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.notify.Reminders
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.blatant.latent.core.EmojiPickerDialog
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.feature.auth.SignOutPrompt
import com.blatant.latent.feature.profile.ProfileRemote
import com.blatant.latent.ui.Routes
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SUPPORT_EMAIL = "support@trylatent.co"
private const val DISCORD_URL = "https://discord.gg/NQBfWz6Zdr"
private val InviteGreen = androidx.compose.ui.graphics.Color(0xFF62C66F)
private val InviteTileColor = androidx.compose.ui.graphics.Color(0xFF2C2926)

@Composable
internal fun MainPane(nav: NavHostController, onOpen: (Pane) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sync by Prefs.syncOverCellular.collectAsState(initial = true)
    val haptics by Prefs.haptics.collectAsState(initial = true)
    val nudge by Prefs.nudgeReveals.collectAsState(initial = true)
    val weekStart by Prefs.streakWeekStart.collectAsState(initial = null)
    val weekStartChangedAt by Prefs.streakWeekStartChangedAt.collectAsState(initial = null)
    val me by produceState<ProfileRow?>(null) {
        AppDatabase.instance.profileDao().observeAll().collect { rows ->
            value = rows.firstOrNull { it.id == "me" }
        }
    }
    var showLanguage by remember { mutableStateOf(false) }
    var pickingWeekStart by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding(),
    ) {
        // Your profile row: avatar, name, @handle.
        val displayName = me?.displayName?.takeIf { it.isNotBlank() } ?: "You"
        val handle = me?.handle?.takeIf { it.isNotBlank() }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClickLabel = "Edit profile") { onOpen(Pane.EditProfile) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfileAvatar(displayName, handle, me?.avatarUrl)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    displayName,
                    style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (handle != null) {
                    Text(
                        "@$handle",
                        style = LatentTypography.sans.copy(fontSize = 14.sp),
                        color = LatentColors.Text2,
                    )
                }
            }
            Icon(NativeIcons.ChevronRight, null, tint = LatentColors.Text3)
        }
        Spacer(Modifier.height(10.dp))

        InviteTilesCard()
        Spacer(Modifier.height(18.dp))

        SectionLabel("PREFERENCES")
        PrefRow(NativeIcons.Bell, "Notifications") { onOpen(Pane.Notifications) }
        PrefRow(NativeIcons.Shield, "Privacy") { onOpen(Pane.Privacy) }
        PrefRow(NativeIcons.Block, "Blocked accounts") { onOpen(Pane.BlockedAccounts) }
        PrefRow(NativeIcons.Trash, "Recently deleted") { onOpen(Pane.Deleted) }
        PrefRow(NativeIcons.Lock, "App blocking") { onOpen(Pane.BlockedApps) }
        PrefRow(null, "Language", subtitle = "English", glyph = "Aa") { showLanguage = true }
        PrefRow(
            NativeIcons.Flame,
            "Streak week starts on",
            subtitle = streakStartLabel(weekStart),
        ) { pickingWeekStart = true }
        ToggleRow(NativeIcons.Globe, "Sync over cellular", sync) { on ->
            scope.launch { Prefs.setSyncOverCellular(on) }
        }
        ToggleRow(NativeIcons.Sparkle, "Haptics", haptics) { on ->
            scope.launch { Prefs.setHaptics(on) }
        }
        ToggleRow(Icons.Outlined.WavingHand, "Nudge reveals", nudge) { on ->
            scope.launch { Prefs.setNudgeReveals(on) }
        }

        Spacer(Modifier.height(18.dp))
        SectionLabel("SUPPORT")
        PrefRow(NativeIcons.Help, "Help & support") {
            openLink(context, "mailto:$SUPPORT_EMAIL?subject=${Uri.encode("Latent help")}", "No email app found.")
        }
        PrefRow(NativeIcons.ChatBubble, "Send feedback") {
            openLink(context, "mailto:$SUPPORT_EMAIL?subject=${Uri.encode("Latent feedback")}", "No email app found.")
        }
        PrefRow(NativeIcons.ChatBubble, "Join our Discord") {
            openLink(context, DISCORD_URL, "Couldn't open Discord.")
        }

        Spacer(Modifier.height(18.dp))
        AccountSection()
        Spacer(Modifier.height(28.dp))
        Text(
            "Latent ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · trylatent.co",
            style = LatentTypography.mono,
            color = LatentColors.Text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
    }

    if (showLanguage) {
        AlertDialog(
            onDismissRequest = { showLanguage = false },
            containerColor = LatentColors.Surface,
            title = { Text("Language", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Text(
                    "Latent is English-only for now. More languages are coming.",
                    style = LatentTypography.sans,
                    color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = { showLanguage = false }) { Text("OK", color = LatentColors.Accent) }
            },
        )
    }
    if (pickingWeekStart) {
        StreakWeekStartSheet(
            current = weekStart,
            anchorDay = null,
            lastChangedAtSec = weekStartChangedAt,
            onPick = { day ->
                scope.launch { Prefs.setStreakWeekStart(day) }
                pickingWeekStart = false
            },
            onDismiss = { pickingWeekStart = false },
        )
    }
}

@Composable
private fun ProfileAvatar(name: String, handle: String?, url: String?) {
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(LatentColors.Paper),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val letter = (name.trim().firstOrNull() ?: handle?.firstOrNull() ?: 'L')
                .uppercaseChar().toString()
            Text(
                letter,
                style = LatentTypography.sansSemibold.copy(fontSize = 24.sp),
                color = LatentColors.Ink,
            )
        }
    }
}

@Composable
private fun InviteTilesCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The share is counted when the chooser comes back with a share, not when it opens.
    val share = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            Analytics.capture("invite_shared", mapOf("surface" to "settings"))
            scope.launch { Prefs.bumpInvitesSent() }
        }
    }
    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    fun inviteLine(link: String) =
        "${context.getString(R.string.invite_sender)}: come lock in with me on Latent. " +
            "Prop your phone up, hit record, and watch the hours stack up. $link"

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Control)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text("INVITE FRIENDS", style = SectionLabelStyle, color = LatentColors.Text2)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            InviteTile("Messages", RoundChatBubble, accent = true) {
                scope.launch {
                    // A New Message draft with the real join link. No code means no
                    // invite: a bare homepage URL would look usable but join nothing.
                    val link = currentInviteLink()
                    if (link == null) {
                        toast("Couldn't load your invite code. Check your connection and try again.")
                        return@launch
                    }
                    val send = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                        .putExtra("sms_body", inviteLine(link))
                    runCatching { context.startActivity(send) }
                        .onFailure { toast("No messaging app found.") }
                }
            }
            InviteTile("Share", NativeIcons.Share) {
                scope.launch {
                    val link = currentInviteLink()
                    if (link == null) {
                        toast("Couldn't load your invite code. Check your connection and try again.")
                        return@launch
                    }
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, inviteLine(link))
                    runCatching { share.launch(Intent.createChooser(send, null)) }
                        .onFailure { toast("Couldn't open the share sheet.") }
                }
            }
            InviteTile("Copy link", NativeIcons.Link) {
                scope.launch {
                    val link = currentInviteLink()
                    if (link == null) {
                        toast("Couldn't load your invite code. Check your connection and try again.")
                        return@launch
                    }
                    val copied = runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Latent invite link", link))
                    }.isSuccess
                    toast(if (copied) "Link copied." else "Couldn't copy your link.")
                }
            }
        }
    }
}

/** The account's real join link, or null when the code could not be loaded. */
private suspend fun currentInviteLink(): String? {
    val state = InviteRepository.load() ?: return null
    val code = InviteRepository.ensureCode(state)?.code ?: return null
    return InviteRepository.linkFor(code)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.InviteTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (accent) InviteGreen else InviteTileColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon, null, Modifier.size(24.dp),
                tint = if (accent) androidx.compose.ui.graphics.Color.White else LatentColors.Paper,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Paper)
    }
}
