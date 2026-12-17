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

/** Settings has drill-ins; they live here as panes rather than routes. */
internal enum class Pane(val title: String, val depth: Int) {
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
                    Pane.Tags -> com.blatant.latent.feature.tags.TagsSettingsPane()
                    Pane.Deleted -> DeletedPane()
                }
            }
        }
    }
}

// ─────────────────────────────── main ───────────────────────────────
