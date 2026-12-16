package com.blatant.latent.feature.profile

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Person
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.BackChevronEdgeInset
import com.blatant.latent.core.LocalTagStyles
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.formatHoursMinutes
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.TagSlice
import com.blatant.latent.data.TagStyles
import com.blatant.latent.feature.auth.SignOutPrompt
import com.blatant.latent.feature.auth.rememberSignedIn
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.friends.Person
import com.blatant.latent.feature.friends.Standing
import com.blatant.latent.feature.nudge.NudgeSheetPrompt
import com.blatant.latent.feature.nudge.NudgeTarget
import com.blatant.latent.ui.Routes
import com.blatant.latent.ui.tabBarClearance
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun Identity(
    ui: ProfileUi,
    streakWeeks: Int,
    mutual: List<Person>,
    liveStartedAt: Long? = null,
    onFriends: () -> Unit,
    onStreak: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = PagePad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Avatar(ui.avatarUrl, ui.displayName.ifBlank { ui.handle })
                    if (liveStartedAt != null) {
                        // Native: red live dot on the avatar's bottom-right, ringed in ink.
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = (-1).dp, y = (-1).dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(LatentColors.Recording)
                                .border(2.5.dp, LatentColors.Ink, CircleShape)
                                .semantics { contentDescription = "Studying now" },
                        )
                    }
                }
                if (liveStartedAt != null) {
                    Spacer(Modifier.height(4.dp))
                    com.blatant.latent.feature.home.LiveTimerText(
                        liveStartedAt,
                        style = LatentTypography.mono.copy(fontSize = 13.sp),
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ui.displayName.ifBlank { "@${ui.handle}" },
                        style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                        color = LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    // Your own streak is a tappable pill (week streak | days out of 3 ›)
                    // that opens the streak-week sheet; friends keep the quiet flame + count.
                    val week = ui.streakWeek
                    if (onStreak != null && week != null) {
                        StreakPill(streakWeeks, week, onStreak)
                    } else {
                        val streakLabel = if (streakWeeks == 1) "1-week streak" else "$streakWeeks-week streak"
                        Row(
                            Modifier.semantics(mergeDescendants = true) { contentDescription = streakLabel },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.LocalFireDepartment, null, Modifier.size(13.dp),
                                tint = if (streakWeeks > 0) LatentColors.Accent else LatentColors.Text3,
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                streakWeeks.toString(),
                                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                                color = if (streakWeeks > 0) LatentColors.Accent else LatentColors.Text3,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatTrio(ui.friendsCount?.toString() ?: "–", "Friends", onClick = onFriends)
                    StatTrio(formatHoursMinutes(ui.allTimeSec), "All time")
                    StatTrio(formatDuration(ui.longestSec), "Longest")
                }
            }
        }
        if (mutual.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            MutualFriendsRow(mutual)
        }
        ui.bio?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = LatentTypography.sans, color = LatentColors.Text2)
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun MutualFriendsRow(mutual: List<Person>) {
    val shown = mutual.take(3)
    val names = mutual.map { p -> p.displayName.trim().substringBefore(' ').ifBlank { p.handle } }
    val label = when (names.size) {
        1 -> "Friends with ${names[0]}"
        2 -> "Friends with ${names[0]} and ${names[1]}"
        else -> {
            val others = names.size - 2
            "Friends with ${names[0]}, ${names[1]} and $others ${if (others == 1) "other" else "others"}"
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(26.dp).width((26 + 18 * (shown.size - 1)).dp)) {
            shown.forEachIndexed { i, p ->
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = (18 * i).dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, LatentColors.Ink, CircleShape),
                ) {
                    com.blatant.latent.feature.home.Avatar(
                        p.avatarUrl,
                        p.displayName.ifBlank { p.handle },
                        26.dp,
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = LatentTypography.sans.copy(fontSize = 14.sp),
            color = LatentColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Avatar(url: String?, name: String) {
    val initial = name.trim().removePrefix("@").firstOrNull()?.uppercaseChar()
    Box(
        Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(if (url == null && initial != null) LatentColors.Paper else LatentColors.Control),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            // decorative: the display name right beside it carries the identity
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            // No photo: the name's initial, like the native profile ("B").
            if (initial != null) {
                Text(
                    initial.toString(),
                    style = LatentTypography.sansSemibold.copy(fontSize = 30.sp, lineHeight = 34.sp),
                    color = LatentColors.Ink,
                )
            } else {
                Icon(Icons.Rounded.Person, null, Modifier.size(34.dp), tint = LatentColors.Text3)
            }
        }
    }
}

@Composable
private fun StatTrio(value: String, caption: String, onClick: (() -> Unit)? = null) {
    Column(
        (if (onClick != null) {
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = caption, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        } else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = LatentTypography.sansSemibold.copy(fontSize = 17.sp, lineHeight = 22.sp), color = LatentColors.Paper)
        Text(caption, style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp), color = LatentColors.Text2)
    }
}

@Composable
internal fun FriendActions(
    standing: Standing,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
    onRespond: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onMessage: () -> Unit,
    onNudge: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = PagePad).padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (standing == Standing.None) {
                Row(
                    Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(LatentColors.Accent).clickable(onClick = onAdd),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { Text("Add friend", style = LatentTypography.sansSemibold, color = LatentColors.OnAccent) }
            } else {
                ActionButton(Modifier.fillMaxWidth(), onClick = { open = true }) {
                    Text(
                        when (standing) {
                            // iOS labels the relationship, singular: "Friend ⌄".
                            Standing.Friends -> "Friend"
                            Standing.Requested -> "Requested"
                            else -> "Wants you"
                        },
                        style = LatentTypography.sansSemibold, color = LatentColors.Paper,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp), tint = LatentColors.Text2)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = LatentColors.Control) {
                    when (standing) {
                        Standing.Friends -> MenuRow("Remove friend", destructive = true) { open = false; confirmRemove = true }
                        Standing.Requested -> MenuRow("Cancel request") { open = false; onCancel() }
                        else -> {
                            MenuRow("Accept") { open = false; onRespond(true) }
                            MenuRow("Decline") { open = false; onRespond(false) }
                        }
                    }
                }
            }
        }
        ActionButton(Modifier.weight(1f), onClick = onMessage) {
            Text("Message", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
        }
        // Native's third button is a butter circle with a bell; tapping it opens
        // the nudge composer instead of sending a fixed message straight away.
        CircleButton(Icons.Rounded.Notifications, "Nudge", onNudge, size = 40, accent = true)
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = LatentColors.Surface,
            title = { Text("Remove friend?", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
            text = { Text("You'll stop seeing each other's sessions. You can send a new request later.", style = LatentTypography.sans, color = LatentColors.Text2) },
            confirmButton = { TextButton(onClick = { confirmRemove = false; onRemove() }) { Text("Remove", color = LatentColors.Recording) } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel", color = LatentColors.Text2) } },
        )
    }
}

@Composable
internal fun ActionButton(modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(LatentColors.Control)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
internal fun ClaimNote(count: Int, onClaim: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = PagePad)
            .padding(top = 14.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(LatentColors.Control)
            .padding(16.dp),
    ) {
        Text(
            if (count == 1) "1 session on this phone isn't linked to an account."
            else "$count sessions on this phone aren't linked to an account.",
            style = LatentTypography.sansSemibold,
            color = LatentColors.Paper,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "They were recorded while you were signed out, so they stay on the device and aren't in this account's grid or totals.",
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text2,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Add to this account",
            Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(LatentColors.Accent)
                .clickable(onClick = onClaim)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            style = LatentTypography.sansSemibold,
            color = LatentColors.OnAccent,
        )
    }
}
