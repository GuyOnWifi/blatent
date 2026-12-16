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
internal fun BlockedAccountsPane() {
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
