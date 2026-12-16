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

@Composable
internal fun NotificationsPane() {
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
            Triple("kudos", NativeIcons.Heart, "Kudos"),
            Triple("comments", NativeIcons.ChatBubble, "Comments"),
            Triple("mentions", NativeIcons.At, "Mentions"),
            Triple("friends", NativeIcons.Group, "Friends"),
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
            NativeIcons.Videocam,
            "Live sessions",
            subtitle = "Who notifies you when they record",
        ) { liveSheet = true }
        ToggleRow(
            icon = NativeIcons.Send,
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
