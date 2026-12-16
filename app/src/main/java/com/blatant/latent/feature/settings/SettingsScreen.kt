package com.blatant.latent.feature.settings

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
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WavingHand
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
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
import androidx.compose.material.icons.rounded.AddReaction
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

/** Settings has drill-ins; they live here as panes rather than routes. */
private enum class Pane(val title: String, val depth: Int) {
    Main("Settings", 0),
    EditProfile("Edit profile", 1),
    Notifications("Notifications", 1),
    Privacy("Privacy", 1),
    BlockedAccounts("Blocked accounts", 1),
    BlockedApps("App blocking", 1),
    Tags("Tags", 2),
    Deleted("Recently deleted", 1),
}

private const val PaneSlideMs = 320

/** Push slides the new pane in from the right over the old one; pop slides it back out to the right. */
private fun AnimatedContentTransitionScope<Pane>.paneTransform(): ContentTransform {
    val spec = tween<IntOffset>(PaneSlideMs, easing = FastOutSlowInEasing)
    val fade = tween<Float>(PaneSlideMs, easing = FastOutSlowInEasing)
    return if (targetState.depth >= initialState.depth) {
        (slideInHorizontally(spec) { it } togetherWith
            (slideOutHorizontally(spec) { -it / 4 } + fadeOut(fade, targetAlpha = 0.6f)))
            .apply { targetContentZIndex = 1f }
    } else {
        ((slideInHorizontally(spec) { -it / 4 } + fadeIn(fade, initialAlpha = 0.6f)) togetherWith
            slideOutHorizontally(spec) { it })
            .apply { targetContentZIndex = -1f }
    }
}

/** Opens Settings straight on the Edit profile page (the profile tab's Edit profile button). */
const val SETTINGS_PANE_EDIT_PROFILE = "edit"

@Composable
fun SettingsScreen(nav: NavHostController, startPane: String? = null) {
    // Back stack of panes (Privacy -> Tags is two deep). The seekable transition lets the
    // predictive back gesture scrub the pop animation before it commits. Opened from the
    // profile's Edit profile button, the page is the root and back leaves Settings.
    val root = if (startPane == SETTINGS_PANE_EDIT_PROFILE) Pane.EditProfile else Pane.Main
    var stack by remember { mutableStateOf(listOf(root)) }
    val pane = stack.last()
    val transitionState = remember { SeekableTransitionState(root) }
    val edit = remember { EditProfileState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(pane) {
        if (transitionState.currentState != pane || transitionState.targetState != pane) {
            transitionState.animateTo(pane)
        }
    }
    val open: (Pane) -> Unit = {
        if (it == Pane.EditProfile) edit.reset()
        stack = stack + it
    }
    val leave: () -> Unit = {
        if (stack.size > 1) stack = stack.dropLast(1) else nav.popBackStack()
    }

    PredictiveBackHandler(enabled = stack.size > 1) { progress ->
        val from = stack.last()
        val to = stack[stack.size - 2]
        try {
            progress.collect { event -> transitionState.seekTo(event.progress, targetState = to) }
            stack = stack.dropLast(1)
        } catch (e: CancellationException) {
            scope.launch { transitionState.animateTo(from) }
            throw e
        }
    }

    val transition = rememberTransition(transitionState, label = "settingsPane")

    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding(),
    ) {
        // One header for every pane: the back chevron never moves; only the title cross-fades.
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = BackChevronEdgeInset, end = 12.dp, top = 0.dp, bottom = 6.dp),
        ) {
            transition.AnimatedContent(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 52.dp),
                transitionSpec = {
                    fadeIn(tween(PaneSlideMs / 2, delayMillis = PaneSlideMs / 4)) togetherWith
                        fadeOut(tween(PaneSlideMs / 2))
                },
                contentAlignment = Alignment.Center,
            ) { p ->
                if (p == Pane.Main) {
                    // "Settings" ends in the mini record button, like every root header.
                    AccentPeriodText(
                        p.title,
                        style = LatentTypography.serif,
                        color = LatentColors.Paper,
                    )
                } else {
                    Text(
                        p.title,
                        style = LatentTypography.serif.copy(fontSize = 30.sp, lineHeight = 36.sp),
                        color = LatentColors.Paper,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            BackChevron(onClick = leave, modifier = Modifier.align(Alignment.CenterStart))
            // Edit profile's Save sits opposite the chevron; disabled until something changed.
            transition.AnimatedContent(
                modifier = Modifier.align(Alignment.CenterEnd),
                transitionSpec = { fadeIn(tween(PaneSlideMs / 2)) togetherWith fadeOut(tween(PaneSlideMs / 2)) },
                contentAlignment = Alignment.CenterEnd,
            ) { p ->
                if (p == Pane.EditProfile) {
                    val canSave = edit.canSave
                    Box(
                        Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = canSave, role = Role.Button) {
                                edit.saving = true
                                scope.launch {
                                    saveMyProfile(edit.name, edit.handle, edit.bio)
                                    edit.markSaved()
                                    Toast.makeText(context, "Profile saved.", Toast.LENGTH_SHORT).show()
                                    leave()
                                }
                            }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Save",
                            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                            color = if (canSave) LatentColors.Accent else LatentColors.Text3,
                        )
                    }
                } else {
                    Spacer(Modifier.size(44.dp))
                }
            }
        }
        transition.AnimatedContent(
            modifier = Modifier.fillMaxWidth().weight(1f),
            transitionSpec = { paneTransform() },
            contentAlignment = Alignment.TopStart,
        ) { p ->
            Column(
                Modifier
                    .fillMaxSize()
                    .background(LatentColors.Ink),
            ) {
                when (p) {
                    Pane.Main -> MainPane(nav, onOpen = open)
                    Pane.EditProfile -> EditProfilePane(edit)
                    Pane.Notifications -> NotificationsPane()
                    Pane.Privacy -> PrivacyPane(onOpen = open)
                    Pane.BlockedAccounts -> BlockedAccountsPane()
                    Pane.BlockedApps -> BlockedAppsPane()
                    Pane.Tags -> TagsPane()
                    Pane.Deleted -> DeletedPane()
                }
            }
        }
    }
}

// ─────────────────────────────── main ───────────────────────────────

private const val SUPPORT_EMAIL = "support@trylatent.co"
private const val DISCORD_URL = "https://discord.gg/NQBfWz6Zdr"
private val InviteGreen = androidx.compose.ui.graphics.Color(0xFF62C66F)
private val InviteTileColor = androidx.compose.ui.graphics.Color(0xFF2C2926)

@Composable
private fun MainPane(nav: NavHostController, onOpen: (Pane) -> Unit) {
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
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LatentColors.Text3)
        }
        Spacer(Modifier.height(10.dp))

        InviteTilesCard()
        Spacer(Modifier.height(18.dp))

        SectionLabel("PREFERENCES")
        PrefRow(Icons.Outlined.Notifications, "Notifications") { onOpen(Pane.Notifications) }
        PrefRow(Icons.Outlined.VerifiedUser, "Privacy") { onOpen(Pane.Privacy) }
        PrefRow(Icons.Outlined.Block, "Blocked accounts") { onOpen(Pane.BlockedAccounts) }
        PrefRow(Icons.Outlined.Delete, "Recently deleted") { onOpen(Pane.Deleted) }
        PrefRow(Icons.Outlined.Lock, "App blocking") { onOpen(Pane.BlockedApps) }
        PrefRow(null, "Language", subtitle = "English", glyph = "Aa") { showLanguage = true }
        PrefRow(
            Icons.Outlined.LocalFireDepartment,
            "Streak week starts on",
            subtitle = streakStartLabel(weekStart),
        ) { pickingWeekStart = true }
        ToggleRow(Icons.Outlined.Public, "Sync over cellular", sync) { on ->
            scope.launch { Prefs.setSyncOverCellular(on) }
        }
        ToggleRow(Icons.Outlined.AutoAwesome, "Haptics", haptics) { on ->
            scope.launch { Prefs.setHaptics(on) }
        }
        ToggleRow(Icons.Outlined.WavingHand, "Nudge reveals", nudge) { on ->
            scope.launch { Prefs.setNudgeReveals(on) }
        }

        Spacer(Modifier.height(18.dp))
        SectionLabel("SUPPORT")
        PrefRow(Icons.AutoMirrored.Outlined.HelpOutline, "Help & support") {
            openLink(context, "mailto:$SUPPORT_EMAIL?subject=${Uri.encode("Latent help")}", "No email app found.")
        }
        PrefRow(Icons.Outlined.Feedback, "Send feedback") {
            openLink(context, "mailto:$SUPPORT_EMAIL?subject=${Uri.encode("Latent feedback")}", "No email app found.")
        }
        PrefRow(Icons.Outlined.Forum, "Join our Discord") {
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
            InviteTile("Share", Icons.Outlined.IosShare) {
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
            InviteTile("Copy link", Icons.Outlined.Link) {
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

@Composable
private fun PrefRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    glyph: String? = null,
    titleColor: androidx.compose.ui.graphics.Color = LatentColors.Paper,
    iconTint: androidx.compose.ui.graphics.Color = LatentColors.Paper,
    iconBg: androidx.compose.ui.graphics.Color = LatentColors.Control,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, tint = iconTint, background = iconBg, glyph = glyph)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold.copy(fontSize = 16.sp), color = titleColor)
            if (subtitle != null) {
                Text(subtitle, style = SubtitleStyle, color = LatentColors.Text2)
            }
        }
        if (value != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                value,
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                color = LatentColors.Text2,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(2.dp))
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            null,
            tint = LatentColors.Text3,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold.copy(fontSize = 16.sp), color = LatentColors.Paper)
            if (subtitle != null) {
                Text(subtitle, style = SubtitleStyle, color = LatentColors.Text2)
            }
        }
        Spacer(Modifier.width(12.dp))
        LatentSwitch(checked, null)
    }
}

@Composable
private fun IconTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    tint: androidx.compose.ui.graphics.Color = LatentColors.Paper,
    background: androidx.compose.ui.graphics.Color = LatentColors.Control,
    glyph: String? = null,
) {
    Box(
        Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        when {
            icon != null -> Icon(icon, null, Modifier.size(20.dp), tint = tint)
            // A text glyph stands in where no icon fits (Language's "Aa").
            glyph != null -> Text(
                glyph,
                style = LatentTypography.sans.copy(fontSize = 16.sp, lineHeight = 18.sp),
                color = tint,
            )
        }
    }
}

@Composable
private fun NotificationsPane() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val categoriesOff by Prefs.notifCategoriesOff.collectAsState(initial = emptySet())
    val askedBefore by Prefs.notifPromptAsked.collectAsState(initial = false)
    val friends by FriendsRepository.state.collectAsState()
    var granted by remember { mutableStateOf(notificationsAllowed(context)) }
    var prompting by remember { mutableStateOf(false) }
    var liveSheet by remember { mutableStateOf(false) }

    val request = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        granted = notificationsAllowed(context)
        prompting = false
    }

    // Permission can change while this pane is down (system settings, a reinstall).
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            granted = notificationsAllowed(context)
        }
    }

    fun ask() {
        val activity = context.findActivity()
        val runtimeMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        val canPrompt = runtimeMissing && activity != null &&
            (!askedBefore ||
                androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
                    activity, Manifest.permission.POST_NOTIFICATIONS,
                ))
        if (canPrompt) {
            prompting = true
            scope.launch { Prefs.setNotifPromptAsked() }
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            // Android will not show the prompt again, or the whole app is muted:
            // send them to the app's notification settings instead.
            openNotificationSettings(context)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
    ) {
        if (!granted) {
            NotificationsOptIn(
                samples = friends.friends.take(3).map { it.displayName.ifBlank { it.handle } },
                blockedAtSystem = askedBefore,
                onTurnOn = { ask() },
            )
            Spacer(Modifier.height(24.dp))
        }

        SectionLabel("WHAT YOU'RE NOTIFIED ABOUT")
        val categories = listOf(
            Triple("nudges", Icons.Rounded.WavingHand, "Nudges"),
            Triple("kudos", Icons.Rounded.Favorite, "Kudos"),
            Triple("comments", Icons.Rounded.ChatBubbleOutline, "Comments"),
            Triple("mentions", Icons.Rounded.AlternateEmail, "Mentions"),
            Triple("friends", Icons.Rounded.Group, "Friends"),
        )
        categories.forEach { (key, icon, title) ->
            ToggleRow(
                icon = icon,
                title = title,
                checked = key !in categoriesOff,
                subtitle = when (key) {
                    "kudos" -> "Also likes on your comments"
                    "comments" -> "Also replies to you"
                    "friends" -> "Requests and accepts"
                    else -> null
                },
                enabled = granted,
                onChange = { on ->
                    if (granted) scope.launch { Prefs.setNotifCategory(key, on) }
                },
            )
        }
        // Live sessions stay reachable even while notifications are off: they are
        // a per-friend choice, not one of the category switches above.
        PrefRow(
            Icons.Rounded.Videocam,
            "Live sessions",
            subtitle = "Who notifies you when they record",
        ) { liveSheet = true }
        ToggleRow(
            icon = Icons.AutoMirrored.Rounded.Send,
            title = "Messages",
            checked = "messages" !in categoriesOff,
            enabled = granted,
            onChange = { on ->
                if (granted) scope.launch { Prefs.setNotifCategory("messages", on) }
            },
        )
        Spacer(Modifier.height(24.dp))
    }

    if (liveSheet) LiveAlertsSheet(onDismiss = { liveSheet = false })
}

private fun notificationsAllowed(context: Context): Boolean =
    Reminders.canPost(context) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

/** The opt-in card: what notifications look like, then one turn-on button. */
@Composable
private fun NotificationsOptIn(
    samples: List<String>,
    blockedAtSystem: Boolean,
    onTurnOn: () -> Unit,
) {
    fun name(i: Int) = samples.getOrNull(i) ?: "A friend"
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Control)
            .padding(16.dp),
    ) {
        Text(
            "Know when your friends lock in.",
            style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
            color = LatentColors.Paper,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Nudges, friends going live, and kudos, the moment they happen. These are examples.",
            style = SubtitleStyle,
            color = LatentColors.Text2,
        )
        Spacer(Modifier.height(14.dp))
        SampleNotice("${name(0)} nudged you \uD83D\uDC4B", "now")
        Spacer(Modifier.height(8.dp))
        SampleNotice("${name(1)} is studying now.", "4m ago", title = "Latent")
        Spacer(Modifier.height(8.dp))
        SampleNotice("${name(2)} gave your session kudos.", "12m ago")
        Spacer(Modifier.height(16.dp))
        Text(
            if (blockedAtSystem) "Open notification settings" else "Turn on notifications",
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(LatentColors.Paper)
                .clickable(role = Role.Button, onClick = onTurnOn)
                .padding(vertical = 14.dp),
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.Ink,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SampleNotice(action: String, time: String, title: String = "") {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(LatentColors.Surface)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(LatentColors.Accent.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "L.",
                style = LatentTypography.serif.copy(fontSize = 24.sp, lineHeight = 26.sp),
                color = LatentColors.Ink,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title.ifBlank { action.substringBefore(" ") },
                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                color = LatentColors.Paper,
            )
            Text(
                action,
                style = SubtitleStyle,
                color = LatentColors.Text2,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(time, style = SubtitleStyle, color = LatentColors.Text3)
    }
}

/** Per-friend live-session alerts. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun LiveAlertsSheet(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val friends by FriendsRepository.state.collectAsState()
    val off by Prefs.liveAlertsOff.collectAsState(initial = emptySet())
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(
                "Live sessions",
                style = LatentTypography.serif.copy(fontSize = 26.sp),
                color = LatentColors.Paper,
            )
            Text(
                "Who notifies you when they record.",
                style = SubtitleStyle,
                color = LatentColors.Text2,
            )
            Spacer(Modifier.height(12.dp))
            if (friends.friends.isEmpty()) {
                Text(
                    "Add friends and their live sessions show up here.",
                    style = SubtitleStyle,
                    color = LatentColors.Text3,
                )
            }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(friends.friends, key = { it.id }) { person ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(
                                value = person.handle !in off,
                                role = Role.Switch,
                                onValueChange = { on ->
                                    scope.launch { Prefs.setLiveAlert(person.handle, on) }
                                },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(LatentColors.Control),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                person.displayName.ifBlank { person.handle }
                                    .take(1).uppercase(Locale.US),
                                style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                                color = LatentColors.Paper,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                person.displayName.ifBlank { "@" + person.handle },
                                style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                                color = LatentColors.Paper,
                            )
                            Text("@" + person.handle, style = SubtitleStyle, color = LatentColors.Text3)
                        }
                        LatentSwitch(person.handle !in off, null)
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyPane(onOpen: (Pane) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val privacy by Prefs.defaultPrivacy.collectAsState(initial = Privacy.Private)
    val usageSharing by Prefs.usageSharing.collectAsState(initial = true)
    val findable by Prefs.contactsDiscoverable.collectAsState(initial = true)
    val cameraOn by Prefs.cameraOn.collectAsState(initial = true)
    val autoDim by Prefs.autoDim.collectAsState(initial = true)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
    ) {
        // Short cards first, in the order the native app shows them. Copy is
        // written for what Android actually does.
        PrivacyInfo(
            Icons.Rounded.Lock,
            "Sessions are yours by default",
            "You choose whether each session is shared when you save it. " +
                "Private sessions never reach a friend's feed.",
        )
        Spacer(Modifier.height(10.dp))
        PrivacyInfo(
            Icons.Rounded.Collections,
            "Collections stay private",
            "Nothing you keep in a collection is public. Only you can see it.",
        )
        Spacer(Modifier.height(10.dp))
        PrivacyInfo(
            Icons.Rounded.Group,
            "Only friends see your feed",
            "Shared sessions go to people you've added as friends. Nothing is public.",
        )
        Spacer(Modifier.height(10.dp))
        PrivacyInfo(
            Icons.Rounded.Videocam,
            "Camera is masked in diagnostics",
            "Crash and analytics tooling never captures the camera view, " +
                "so a bug report can't carry your recordings.",
        )

        Spacer(Modifier.height(18.dp))
        ToggleRow(
            Icons.Rounded.Group,
            "Let people find you",
            findable,
            subtitle = "By your email, number or mutual friends",
        ) { on ->
            scope.launch {
                Prefs.setContactsDiscoverable(on)
                // Offline fails silently; the local choice stands and the next toggle retries.
                val id = ProfileRemote.currentUserId() ?: return@launch
                runCatching { ProfileRemote.updateContactsDiscoverable(id, on) }
            }
        }
        ToggleRow(
            Icons.Rounded.AutoAwesome,
            "Share usage data",
            usageSharing,
            subtitle = "Anonymous product events. Crash reports stay on.",
        ) { on ->
            // Gate immediately, then persist; Analytics.init follows the Prefs flow.
            Analytics.setUsageSharingEnabled(on)
            scope.launch { Prefs.setUsageSharing(on) }
        }

        Spacer(Modifier.height(12.dp))
        ExternalRow(Icons.Rounded.Description, "Privacy policy") {
            openLink(context, "https://trylatent.co/privacy", "Couldn't open the browser.")
        }
        ExternalRow(Icons.Rounded.Description, "Terms of service") {
            openLink(context, "https://trylatent.co/terms", "Couldn't open the browser.")
        }
        ExternalRow(Icons.Rounded.VerifiedUser, "Request content removal") {
            openLink(
                context,
                "mailto:$SUPPORT_EMAIL?subject=${Uri.encode("Content removal request")}",
                "No email app found.",
            )
        }

        Spacer(Modifier.height(8.dp))
        SectionLabel("DEFAULT PRIVACY")
        Card {
            Text("Who sees a new session", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(
                "You can still change it per session.",
                style = SubtitleStyle,
                color = LatentColors.Text3,
            )
            Spacer(Modifier.height(6.dp))
            Privacy.entries.forEach { p ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .selectable(
                            selected = privacy == p,
                            role = Role.RadioButton,
                            onClick = { scope.launch { Prefs.setDefaultPrivacy(p) } },
                        )
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = privacy == p,
                        // the row owns the action; a second live target would make
                        // TalkBack read this option twice
                        onClick = null,
                        colors = RadioButtonDefaults.colors(
                            selectedColor = LatentColors.Accent,
                            unselectedColor = LatentColors.Text3,
                        ),
                    )
                    Text(p.name, style = LatentTypography.sans, color = LatentColors.Paper)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SectionLabel("TAGS")
        PrefRow(
            Icons.Rounded.Tag,
            "Tags",
            subtitle = "Rename, nest, archive or delete your tags",
        ) { onOpen(Pane.Tags) }
        Spacer(Modifier.height(8.dp))
        SectionLabel("RECORDING")
        ToggleRow(
            Icons.Rounded.Videocam,
            "Camera",
            cameraOn,
            subtitle = "Off = a pure focus timer. No camera, just the clock.",
        ) { on -> scope.launch { Prefs.setCameraOn(on) } }
        ToggleRow(
            Icons.Rounded.BrightnessLow,
            "Auto-dim while recording",
            autoDim,
            subtitle = "Saves about half the battery.",
        ) { on -> scope.launch { Prefs.setAutoDim(on) } }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PrivacyInfo(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                color = LatentColors.Paper,
            )
            Spacer(Modifier.height(3.dp))
            Text(body, style = SubtitleStyle, color = LatentColors.Text2)
        }
    }
}

/** A row that leaves the app: the arrow-out-of-a-square, never an in-app chevron. */
@Composable
private fun ExternalRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Text(
            title,
            Modifier.weight(1f),
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.Paper,
        )
        Icon(
            Icons.Rounded.OpenInNew,
            contentDescription = "Opens outside Latent",
            tint = LatentColors.Text3,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun BlockedAccountsPane() {
    val scope = rememberCoroutineScope()
    val blocked by Prefs.blockedAccounts.collectAsState(initial = emptySet())
    var draft by remember { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Blocking is saved on this device. Latent's shared backend has no block endpoint yet, " +
                "so blocked accounts aren't synced and their posts can still appear in feeds.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.removePrefix("@").trim().take(32) },
                singleLine = true,
                placeholder = { Text("@handle", style = LatentTypography.sans, color = LatentColors.Text3) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LatentColors.Accent,
                    unfocusedBorderColor = LatentColors.Border,
                    cursorColor = LatentColors.Accent,
                ),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                enabled = draft.isNotBlank() && draft.lowercase() !in blocked,
                onClick = {
                    val handle = draft.trim().removePrefix("@").lowercase()
                    if (handle.isNotEmpty()) {
                        scope.launch { Prefs.setBlockedAccounts(blocked + handle) }
                    }
                    draft = ""
                },
            ) { Text("Block", color = LatentColors.Accent) }
        }
        if (blocked.isEmpty()) {
            Text("No blocked accounts.", style = LatentTypography.sans, color = LatentColors.Text2)
        } else {
            blocked.sorted().forEach { handle ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(LatentColors.Control)
                        .padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("@$handle", Modifier.weight(1f), style = LatentTypography.sans, color = LatentColors.Paper)
                    TextButton(onClick = {
                        scope.launch { Prefs.setBlockedAccounts(blocked - handle) }
                    }) { Text("Unblock", color = LatentColors.Accent) }
                }
            }
        }
    }
}

private fun openLink(context: Context, uri: String, failure: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Notifications, with the Android 13 grant attached. Flipping the preference
 * alone would be a lie: without POST_NOTIFICATIONS the reminder can never post.
 * So the switch asks first (with the rationale), and a denial explains how to
 * undo it in system settings instead of silently doing nothing.
 */
private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** Sign out with the account email; delete-account degrades honestly with no backend endpoint. */
@Composable
private fun AccountSection() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (!Supabase.enabled) {
        Text(
            "On-device only · Sessions are saved on this phone.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
        return
    }
    val status by remember { Supabase.client.auth.sessionStatus }.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    when (val s = status) {
        is SessionStatus.Authenticated -> {
            val email = s.session.user?.email ?: "Signed in"
            PrefRow(
                Icons.AutoMirrored.Rounded.Logout,
                "Sign out",
                subtitle = email,
                titleColor = LatentColors.Recording,
                iconTint = LatentColors.Recording,
                iconBg = LatentColors.Recording.copy(alpha = 0.14f),
            ) {
                SignOutPrompt.show()
            }
            PrefRow(
                Icons.Rounded.DeleteOutline,
                "Delete account",
                titleColor = LatentColors.Text2,
                iconTint = LatentColors.Text3,
            ) { confirmDelete = true }
            if (confirmDelete) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    containerColor = LatentColors.Surface,
                    title = { Text("Delete account", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
                    text = {
                        Text(
                            "Deleting an account needs Latent's backend, and this build has no delete endpoint. " +
                                "Email $SUPPORT_EMAIL from $email and we'll remove your account and data.",
                            style = LatentTypography.sans,
                            color = LatentColors.Text2,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDelete = false
                            openLink(
                                context,
                                "mailto:$SUPPORT_EMAIL?subject=${Uri.encode("Delete my Latent account")}",
                                "No email app found.",
                            )
                        }) { Text("Email support", color = LatentColors.Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDelete = false }) {
                            Text("Cancel", color = LatentColors.Text2)
                        }
                    },
                )
            }
        }
        is SessionStatus.Initializing -> {
            Text(
                "Checking…",
                style = LatentTypography.sans,
                color = LatentColors.Text2,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
        else -> {
            PrefRow(
                Icons.Rounded.Person,
                "Sign in",
                subtitle = "Sign in to share sessions and join a study group.",
            ) { AuthPrompt.show() }
        }
    }
}

// ─────────────────────────────── blocked apps ───────────────────────────────

private class LauncherApp(val pkg: String, val label: String, val icon: ImageBitmap?)

@Composable
private fun BlockedAppsPane() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blocked by Prefs.blockedApps.collectAsState(initial = emptySet())
    val apps by produceState<List<LauncherApp>?>(null) { value = loadLauncherApps(context) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "Switch an app on and its notifications stay off while you record.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = LatentColors.Accent)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) {
                items(list, key = { it.pkg }) { app ->
                    val on = app.pkg in blocked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(LatentColors.Control)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app.icon != null) {
                            Image(app.icon, null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
                        } else {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(LatentColors.Surface))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(app.label, Modifier.weight(1f), style = LatentTypography.sans, color = LatentColors.Paper)
                        LatentSwitch(on) { v ->
                            scope.launch { Prefs.setBlockedApps(if (v) blocked + app.pkg else blocked - app.pkg) }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun loadLauncherApps(context: Context): List<LauncherApp> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(intent, 0)
        .asSequence()
        .filter { it.activityInfo.packageName != context.packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { ri ->
            LauncherApp(
                pkg = ri.activityInfo.packageName,
                label = ri.loadLabel(pm).toString(),
                icon = runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
            )
        }
        .sortedBy { it.label.lowercase() }
        .toList()
}

// ─────────────────────────────── tags ───────────────────────────────

/** posts + time for one tag, counting posts in its subtags too ("count in the tag you pick too"). */
private data class TagTotals(val posts: Int, val seconds: Long)

private fun totalsFor(tag: String, sessions: List<Session>, rules: TagRules): TagTotals {
    val mine = sessions.filter { rules.isIn(it.tag, tag) }
    return TagTotals(mine.size, mine.sumOf { it.durationSec })
}

private fun postsLabel(n: Int) = if (n == 1) "1 post" else "$n posts"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsPane() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tags by Prefs.tags.collectAsState(initial = emptyList())
    val emoji by Prefs.tagEmoji.collectAsState(initial = emptyMap())
    val rules by Prefs.tagRules.collectAsState(initial = TagRules())
    val archived by Prefs.tagsArchived.collectAsState(initial = emptyMap())
    val repo = remember { SessionRepository(AppDatabase.instance) }
    // null until the first Room emission: a row must not claim "0 posts · 0s"
    // before it knows (that flash reads as data loss).
    val sessions by produceState<List<Session>?>(null) {
        repo.sessions.collect { value = it }
    }
    val rows = sessions.orEmpty()

    var editing by remember { mutableStateOf<String?>(null) } // null = closed, "" = new tag
    var draft by remember { mutableStateOf("") }
    var draftEmoji by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<String?>(null) }        // tag being moved: choosing the parent
    var moveInto by remember { mutableStateOf<Pair<String, String>?>(null) } // (tag, parent): confirming
    var deleting by remember { mutableStateOf<String?>(null) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    fun archive(tag: String) {
        val t = totalsFor(tag, rows, rules)
        val family = listOf(tag) + rules.parents.filterValues { it == tag }.keys
        scope.launch {
            val now = System.currentTimeMillis() / 1000
            // one transaction: the list and the stamps can't disagree mid-tap
            Prefs.editTags { st ->
                st.copy(
                    archived = st.archived + family.associateWith { now },
                    tags = st.tags - family.toSet(),
                )
            }
        }
        toast(context.getString(R.string.tags_archived_toast, tag, postsLabel(t.posts), formatDuration(t.seconds)))
    }

    fun unarchive(tag: String) = scope.launch {
        Prefs.editTags { st ->
            val parent = st.parents[tag]
            st.copy(
                archived = st.archived - tag,
                tags = if (tag in st.tags) st.tags else st.tags + tag,
                // restored without its parent: it comes back as a top-level tag
                parents = if (parent != null && parent !in st.tags) st.parents - tag else st.parents,
            )
        }
    }

    fun delete(tag: String) = scope.launch {
        val ids = rows.filter { it.tag == tag }.map { it.id }
        if (ids.isNotEmpty()) repo.moveToRecentlyDeleted(ids)
        Prefs.editTags { st ->
            st.copy(
                tags = st.tags - tag,
                emoji = st.emoji - tag,
                // its subtags step up to the top level; the flag only matters while a tag is top-level
                parents = st.parents.filterKeys { it != tag }.filterValues { it != tag },
                outsideAllTime = st.outsideAllTime - tag,
            )
        }
    }

    fun setCounts(tag: String, counts: Boolean) = scope.launch {
        Prefs.editTags { st ->
            st.copy(outsideAllTime = if (counts) st.outsideAllTime - tag else st.outsideAllTime + tag)
        }
    }

    fun move(tag: String, parent: String) {
        val before = rules.countsTowardAllTime(tag)
        val after = (parent !in rules.outsideAllTime)
        scope.launch { Prefs.editTags { st -> st.copy(parents = st.parents + (tag to parent)) } }
        toast(
            context.getString(
                when {
                    before == after -> R.string.tags_inside_same
                    after -> R.string.tags_inside_counts
                    else -> R.string.tags_inside_not_counts
                },
                tag, parent,
            ),
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Every session carries a tag. Tap one to rename it.",
            style = SubtitleStyle,
            color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        val topLevel = tags.filter { it !in rules.parents }
        topLevel.forEach { tag ->
            TagRow(
                tag = tag, emoji = emoji[tag], totals = sessions?.let { totalsFor(tag, rows, rules) },
                subtag = false, counts = tag !in rules.outsideAllTime,
                canMove = rules.parents.none { it.value == tag } && topLevel.any { it != tag },
                onRename = { editing = tag; draft = tag; draftEmoji = emoji[tag] },
                onCounts = { setCounts(tag, it) },
                onMove = { moving = tag },
                onUnnest = null,
                onArchive = { archive(tag) },
                onDelete = {
                    // Any post this tag speaks for — its own or a subtag's —
                    // deserves the dialog; only a truly empty tag disappears at once.
                    val speaksFor = rows.any {
                        it.tag == tag || (it.tag != null && it.tag != tag && rules.isIn(it.tag, tag))
                    }
                    if (sessions != null && !speaksFor) delete(tag) else deleting = tag
                },
            )
            tags.filter { rules.parents[it] == tag }.forEach { sub ->
                TagRow(
                    tag = sub, emoji = emoji[sub], totals = sessions?.let { totalsFor(sub, rows, rules) },
                    subtag = true, counts = tag !in rules.outsideAllTime,
                    canMove = false,
                    onRename = { editing = sub; draft = sub; draftEmoji = emoji[sub] },
                    onCounts = {},
                    onMove = {},
                    onUnnest = { scope.launch { Prefs.editTags { st -> st.copy(parents = st.parents - sub) } } },
                    onArchive = { archive(sub) },
                    onDelete = {
                        val speaksFor = rows.any {
                            it.tag == sub || (it.tag != null && it.tag != sub && rules.isIn(it.tag, sub))
                        }
                        if (sessions != null && !speaksFor) delete(sub) else deleting = sub
                    },
                )
            }
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(LatentColors.Accent)
                .clickable { editing = ""; draft = ""; draftEmoji = null }
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, null, tint = LatentColors.OnAccent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add tag", style = LatentTypography.sansSemibold, color = LatentColors.OnAccent)
        }

        if (archived.isNotEmpty()) {
            SectionLabel(stringResource(R.string.tags_archived_section))
            val fmt = remember { DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()) }
            archived.entries.sortedByDescending { it.value }.forEach { (tag, at) ->
                val t = sessions?.let { totalsFor(tag, rows, rules) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(LatentColors.Control)
                        .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                R.string.tags_archived_row,
                                tag,
                                Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).format(fmt),
                            ),
                            style = LatentTypography.sansSemibold, color = LatentColors.Paper,
                        )
                        if (t == null) {
                            Text("Reading…", style = LatentTypography.mono, color = LatentColors.Text3)
                        } else {
                            Text("${postsLabel(t.posts)} · ${formatDuration(t.seconds)}", style = SubtitleStyle, color = LatentColors.Text3)
                        }
                    }
                    TextButton(onClick = { unarchive(tag) }) { Text("Restore", color = LatentColors.Accent) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    // ---- rename / new
    val original = editing
    if (original != null) {
        // Commas are the storage delimiter in Prefs, so they can't live inside a tag.
        val clean = draft.replace(",", " ").trim()
        val clash = clean.isNotEmpty() && clean != original &&
            (tags + archived.keys).any { it.equals(clean, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = LatentColors.Surface,
            title = {
                Text(if (original.isEmpty()) "New tag" else "Rename tag", style = LatentTypography.serif.copy(fontSize = 24.sp))
            },
            text = {
              Row(verticalAlignment = Alignment.Top) {
                // Emoji well: tap to open the CLDR grid, same as the iPhone tag editor.
                Box(
                    Modifier
                        .padding(top = 4.dp)
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(LatentColors.Control)
                        .clickable { picking = true },
                    contentAlignment = Alignment.Center,
                ) {
                    val e = draftEmoji
                    if (e != null) {
                        Text(e, fontSize = 26.sp)
                    } else {
                        Icon(Icons.Rounded.AddReaction, "Add emoji", tint = LatentColors.Text2, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(32) },
                    singleLine = true,
                    isError = clash,
                    supportingText = if (clash) {{ Text("You already have that tag") }} else null,
                    shape = RoundedCornerShape(14.dp),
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
                    enabled = clean.isNotEmpty() && !clash,
                    onClick = {
                        val chosen = draftEmoji
                        scope.launch {
                            // read the live tag state inside the transaction: a rename
                            // can't resurrect a tag another tap just deleted
                            Prefs.editTags { st ->
                                val nextEmoji = (st.emoji - original).toMutableMap()
                                if (chosen != null) nextEmoji[clean] = chosen else nextEmoji.remove(clean)
                                st.copy(
                                    tags = if (original.isEmpty()) st.tags + clean
                                        else st.tags.map { if (it == original) clean else it },
                                    emoji = nextEmoji,
                                    // keep the tag's relations and its All-time flag through a rename
                                    parents = if (original.isEmpty()) st.parents
                                        else st.parents.entries.associate { (k, v) ->
                                            (if (k == original) clean else k) to (if (v == original) clean else v)
                                        },
                                    outsideAllTime = if (original in st.outsideAllTime) {
                                        st.outsideAllTime - original + clean
                                    } else st.outsideAllTime,
                                )
                            }
                        }
                        editing = null
                    },
                ) { Text("Save", color = LatentColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("Cancel", color = LatentColors.Text2) }
            },
        )
        if (picking) {
            EmojiPickerDialog(
                onPick = { draftEmoji = it; picking = false },
                onDismiss = { picking = false },
            )
        }
    }

    // ---- move into: pick the parent
    moving?.let { tag ->
        val candidates = tags.filter { it != tag && it !in rules.parents }
        AlertDialog(
            onDismissRequest = { moving = null },
            containerColor = LatentColors.Surface,
            title = { Text("Move", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    candidates.forEach { c ->
                        Text(
                            (emoji[c]?.let { "$it  " } ?: "") + c,
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { moveInto = tag to c; moving = null }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            style = LatentTypography.sans, color = LatentColors.Paper,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { moving = null }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }

    // ---- move into: confirm
    moveInto?.let { (tag, parent) ->
        val t = totalsFor(tag, rows, rules)
        AlertDialog(
            onDismissRequest = { moveInto = null },
            containerColor = LatentColors.Surface,
            // iOS: "Move %lld into %@" — the %lld is the posts travelling with the tag.
            title = { Text(stringResource(R.string.tags_move_title, t.posts, parent), style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Text(
                    stringResource(R.string.tags_move_body, postsLabel(t.posts), formatDuration(t.seconds)),
                    style = LatentTypography.sans, color = LatentColors.Text2,
                )
            },
            confirmButton = {
                TextButton(onClick = { move(tag, parent); moveInto = null }) { Text("Move", color = LatentColors.Accent) }
            },
            dismissButton = { TextButton(onClick = { moveInto = null }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }

    // ---- delete
    deleting?.let { tag ->
        val own = rows.filter { it.tag == tag }
        // Posts that count in this tag through a subtag are shared with it:
        // deleting the parent hides the tag, not their time, so say so.
        val shared = rows.filter { it.tag != null && it.tag != tag && rules.isIn(it.tag, tag) }
            .groupBy { it.tag!! }
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = LatentColors.Surface,
            title = { Text("Delete $tag?", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (own.isNotEmpty()) {
                        val total = formatDuration(own.sumOf { it.durationSec })
                        Text(
                            if (own.size == 1) stringResource(R.string.tags_delete_body_one, total)
                            else stringResource(R.string.tags_delete_body, own.size, total),
                            style = LatentTypography.sans, color = LatentColors.Text2,
                        )
                    }
                    shared.forEach { (other, list) ->
                        val moved = formatDuration(list.sumOf { it.durationSec })
                        Text(
                            if (list.size == 1) stringResource(R.string.tags_delete_shared_one, moved, other)
                            else stringResource(R.string.tags_delete_shared_other, list.size, moved, other),
                            style = LatentTypography.sans, color = LatentColors.Text2,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { delete(tag); deleting = null }) { Text("Delete", color = LatentColors.Recording) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }
}

/** One tag: emoji or colour dot, name, how much is in it, and a menu for everything you can do to it. */
@Composable
private fun TagRow(
    tag: String,
    emoji: String?,
    totals: TagTotals?,
    subtag: Boolean,
    counts: Boolean,
    canMove: Boolean,
    onRename: () -> Unit,
    onCounts: (Boolean) -> Unit,
    onMove: () -> Unit,
    onUnnest: (() -> Unit)?,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .padding(start = if (subtag) 28.dp else 0.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .clickable(onClick = onRename)
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (emoji != null) {
            Text(emoji, fontSize = 18.sp)
        } else {
            Box(Modifier.size(10.dp).clip(CircleShape).background(com.blatant.latent.core.tagColor(tag)))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(tag, style = LatentTypography.sansSemibold, color = LatentColors.Paper, maxLines = 1)
            if (totals == null) {
                Text("Reading…", style = LatentTypography.mono, color = LatentColors.Text3, maxLines = 1)
            } else {
                Text(
                    "${postsLabel(totals.posts)} · ${formatDuration(totals.seconds)}",
                    style = SubtitleStyle, color = LatentColors.Text3, maxLines = 1,
                )
            }
        }
        Box {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.MoreHoriz, "More for $tag", tint = LatentColors.Text2, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = LatentColors.Control) {
                DropdownMenuItem(
                    text = { Text("Counts toward All time", style = LatentTypography.sans, color = if (subtag) LatentColors.Text3 else LatentColors.Paper) },
                    trailingIcon = { LatentSwitch(counts) { if (!subtag) onCounts(it) } },
                    onClick = { if (!subtag) onCounts(!counts) },
                )
                if (canMove) MenuItem("Move into…") { menu = false; onMove() }
                onUnnest?.let { MenuItem("Make top-level") { menu = false; it() } }
                MenuItem("Archive") { menu = false; onArchive() }
                MenuItem("Delete", destructive = true) { menu = false; onDelete() }
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, style = LatentTypography.sans, color = if (destructive) LatentColors.Recording else LatentColors.Paper) },
        onClick = onClick,
    )
}

// ─────────────────────────── recently deleted ───────────────────────────

@Composable
private fun DeletedPane() {
    val scope = rememberCoroutineScope()
    val repo = remember { SessionRepository(AppDatabase.instance) }
    // null until the first emission: no "Nothing here." flash while it reads.
    val deleted by produceState<List<Pair<Session, Long>>?>(null) {
        repo.recentlyDeleted.collect { value = it }
    }
    val fmt = remember { DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()) }
    LaunchedEffect(Unit) { repo.purgeExpired() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Posts from a deleted tag stay here for 30 days.",
            style = SubtitleStyle, color = LatentColors.Text3,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        val list = deleted
        if (list == null) {
            Text("Reading…", style = LatentTypography.mono, color = LatentColors.Text3)
        } else if (list.isEmpty()) {
            Text("Nothing here.", style = LatentTypography.sans, color = LatentColors.Text2)
        }
        val now = System.currentTimeMillis() / 1000
        list.orEmpty().forEach { (s, at) ->
            val daysLeft = (SessionRepository.DELETED_KEEP_DAYS - (now - at) / 86_400).coerceAtLeast(1).toInt()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(LatentColors.Control)
                    .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.tag ?: "Untagged", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                    val daysLeftLabel =
                        if (daysLeft == 1) stringResource(R.string.tags_days_one)
                        else stringResource(R.string.tags_days, daysLeft)
                    Text(
                        "${formatDuration(s.durationSec)} · ${Instant.ofEpochSecond(s.startedAtSec).atZone(ZoneId.systemDefault()).format(fmt)} · $daysLeftLabel",
                        style = SubtitleStyle, color = LatentColors.Text3,
                    )
                }
                TextButton(onClick = {
                    scope.launch {
                        repo.restore(s.id)
                        // Restoring the post used to leave its tag missing from the
                        // picker, so the profile filtered by a tag it couldn't show.
                        val t = s.tag?.takeIf { it.isNotBlank() }
                        if (t != null) {
                            val current = Prefs.tags.first()
                            if (t !in current) Prefs.setTags(current + t)
                        }
                    }
                }) { Text("Restore", color = LatentColors.Accent) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ─────────────────────────────── bits ───────────────────────────────

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = SectionLabelStyle, color = LatentColors.Text3, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
}

/** Section headers (INVITE FRIENDS, PREFERENCES): bold, widely spaced sans, like native. */
private val SectionLabelStyle = LatentTypography.sansSemibold.copy(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 1.4.sp,
)

/** Messages invite tile: a round, outlined speech bubble with a small tail at the bottom left. */
private val RoundChatBubble: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "RoundChatBubble",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
            // Circle-ish bubble centred at (12, 11.5), r = 8.5, tail sweeping out bottom-left.
            "M12 3 C16.7 3 20.5 6.6 20.5 11.25 C20.5 15.9 16.7 19.5 12 19.5 " +
                "C10.8 19.5 9.7 19.27 8.7 18.86 L4.5 20.5 L5.6 16.6 " +
                "C4.2 15.1 3.5 13.25 3.5 11.25 C3.5 6.6 7.3 3 12 3 Z",
        ).toNodes(),
        stroke = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
        strokeLineWidth = 1.6f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
        strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
    ).build()
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) { content() }
}

@Composable
private fun SwitchCard(title: String, caption: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            // One focus node: the row is the switch. A live Switch beside a
            // toggleable row gives TalkBack two targets for one setting.
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(caption, style = SubtitleStyle, color = LatentColors.Text3)
        }
        Spacer(Modifier.width(12.dp))
        LatentSwitch(checked, null)
    }
}

@Composable
private fun NavCard(title: String, caption: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = LatentTypography.sansSemibold, color = LatentColors.Paper)
            Text(caption, style = SubtitleStyle, color = LatentColors.Text3, maxLines = 2)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LatentColors.Text3)
    }
}

@Composable
private fun LatentSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            // Warm white thumb in both states, like the native toggle.
            checkedThumbColor = LatentColors.Paper,
            checkedTrackColor = LatentColors.Accent,
            checkedBorderColor = LatentColors.Accent,
            uncheckedThumbColor = LatentColors.Paper,
            uncheckedTrackColor = LatentColors.Surface,
            uncheckedBorderColor = LatentColors.Border,
        ),
    )
}

@Composable
private fun PillButton(label: String, busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(LatentColors.Paper)
            .clickable(enabled = !busy, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = LatentColors.Ink, strokeWidth = 2.dp)
        } else {
            Text(label, style = LatentTypography.sansSemibold, color = LatentColors.Ink)
        }
    }
}

/** 13sp captions under settings titles: their own tight leading, not the 21sp body line. */
private val SubtitleStyle = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp)
