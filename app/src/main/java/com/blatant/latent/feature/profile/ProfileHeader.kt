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
internal fun CircleButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    size: Int = 44,
    accent: Boolean = false,
) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (accent) LatentColors.Accent else LatentColors.Control)
            .then(if (accent) Modifier else Modifier.border(1.dp, LatentColors.Border, CircleShape))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            Modifier.size((size * 0.45f).dp),
            tint = if (accent) LatentColors.OnAccent else LatentColors.Paper,
        )
    }
}

/** A bare top-bar glyph, the way the native navigation bar draws back and more. */
@Composable
private fun BareIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(24.dp), tint = LatentColors.Paper)
    }
}

@Composable
internal fun Header(
    handle: String,
    isMe: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onSettings: () -> Unit,
    onSignOut: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .background(LatentColors.Ink)
            .padding(horizontal = PagePad, vertical = 8.dp),
    ) {
        // Your own profile is a root tab: nothing to go back to.
        if (!isMe) {
            BackChevron(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart).offset(x = BackChevronEdgeInset - PagePad),
            )
        }
        Text(
            if (isMe && handle.isBlank()) "your profile" else "@$handle",
            Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
            style = if (isMe && handle.isBlank()) {
                LatentTypography.mono.copy(fontSize = 13.sp)
            } else {
                LatentTypography.sansSemibold.copy(fontSize = 18.sp, lineHeight = 24.sp)
            },
            color = LatentColors.Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isMe) {
            // Native: a bare ☰ on your own profile opens Settings directly; sign out,
            // edit profile and account actions all live there.
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSettings)
                    .semantics { contentDescription = "Settings" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Menu, null, Modifier.size(26.dp), tint = LatentColors.Paper)
            }
        } else {
            Box(Modifier.align(Alignment.CenterEnd)) {
                BareIcon(Icons.Rounded.MoreHoriz, "More") { menu = true }
                DropdownMenu(
                    expanded = menu,
                    onDismissRequest = { menu = false },
                    containerColor = LatentColors.Control,
                ) {
                    // Signed out, there is no session to end. Offering it made the menu
                    // lie about what was possible.
                    val signedIn = rememberSignedIn()
                    MenuRow("Settings") { menu = false; onSettings() }
                    if (Supabase.enabled && signedIn == true) {
                        MenuRow("Sign out", destructive = true) { menu = false; onSignOut() }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MenuRow(label: String, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(label, style = LatentTypography.sans, color = if (destructive) LatentColors.Recording else LatentColors.Paper)
        },
        onClick = onClick,
    )
}
