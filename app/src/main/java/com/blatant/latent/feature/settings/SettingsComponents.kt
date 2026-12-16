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
internal fun PrefRow(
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
            NativeIcons.ChevronRight,
            null,
            tint = LatentColors.Text3,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
internal fun ToggleRow(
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
internal fun IconTile(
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

internal fun openLink(context: Context, uri: String, failure: String) {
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
internal fun openNotificationSettings(context: Context) {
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

@Composable
internal fun MenuItem(label: String, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, style = LatentTypography.sans, color = if (destructive) LatentColors.Recording else LatentColors.Paper) },
        onClick = onClick,
    )
}

// ─────────────────────────── recently deleted ───────────────────────────

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = SectionLabelStyle, color = LatentColors.Text3, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
}

/** Section headers (INVITE FRIENDS, PREFERENCES): bold, widely spaced sans, like native. */
internal val SectionLabelStyle = LatentTypography.sansSemibold.copy(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 1.4.sp,
)

/** Messages invite tile: a round, outlined speech bubble with a small tail at the bottom left. */
internal val RoundChatBubble: androidx.compose.ui.graphics.vector.ImageVector by lazy {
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
internal fun Card(content: @Composable () -> Unit) {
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
internal fun LatentSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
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
internal val SubtitleStyle = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp)
