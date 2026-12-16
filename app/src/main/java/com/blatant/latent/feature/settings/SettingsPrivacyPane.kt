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
internal fun PrivacyPane(onOpen: (Pane) -> Unit) {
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
            NativeIcons.Lock,
            "Sessions are yours by default",
            "You choose whether each session is shared when you save it. " +
                "Private sessions never reach a friend's feed.",
        )
        Spacer(Modifier.height(10.dp))
        PrivacyInfo(
            NativeIcons.Drafts,
            "Collections stay private",
            "Nothing you keep in a collection is public. Only you can see it.",
        )
        Spacer(Modifier.height(10.dp))
        PrivacyInfo(
            NativeIcons.Group,
            "Only friends see your feed",
            "Shared sessions go to people you've added as friends. Nothing is public.",
        )
        Spacer(Modifier.height(10.dp))
        PrivacyInfo(
            NativeIcons.Videocam,
            "Camera is masked in diagnostics",
            "Crash and analytics tooling never captures the camera view, " +
                "so a bug report can't carry your recordings.",
        )

        Spacer(Modifier.height(18.dp))
        ToggleRow(
            NativeIcons.Group,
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
            NativeIcons.Sparkle,
            "Share usage data",
            usageSharing,
            subtitle = "Anonymous product events. Crash reports stay on.",
        ) { on ->
            // Gate immediately, then persist; Analytics.init follows the Prefs flow.
            Analytics.setUsageSharingEnabled(on)
            scope.launch { Prefs.setUsageSharing(on) }
        }

        Spacer(Modifier.height(12.dp))
        ExternalRow(NativeIcons.Document, "Privacy policy") {
            openLink(context, "https://trylatent.co/privacy", "Couldn't open the browser.")
        }
        ExternalRow(NativeIcons.Document, "Terms of service") {
            openLink(context, "https://trylatent.co/terms", "Couldn't open the browser.")
        }
        ExternalRow(NativeIcons.Shield, "Request content removal") {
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
            NativeIcons.Hash,
            "Tags",
            subtitle = "Rename, nest, archive or delete your tags",
        ) { onOpen(Pane.Tags) }
        Spacer(Modifier.height(8.dp))
        SectionLabel("RECORDING")
        ToggleRow(
            NativeIcons.Videocam,
            "Camera",
            cameraOn,
            subtitle = "Off = a pure focus timer. No camera, just the clock.",
        ) { on -> scope.launch { Prefs.setCameraOn(on) } }
        ToggleRow(
            NativeIcons.Sun,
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
            NativeIcons.OpenInNew,
            contentDescription = "Opens outside Latent",
            tint = LatentColors.Text3,
            modifier = Modifier.size(18.dp),
        )
    }
}
