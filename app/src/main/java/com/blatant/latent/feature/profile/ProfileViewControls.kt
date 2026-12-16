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
internal fun ViewToggle(
    view: ProfileView,
    showTagged: Boolean,
    onChange: (ProfileView) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = PagePad)) {
        Row(Modifier.fillMaxWidth()) {
            listOfNotNull(
                Triple(ProfileView.Chart, Icons.AutoMirrored.Rounded.TrendingUp, "Stats"),
                Triple(ProfileView.Grid, Icons.Rounded.GridView, "Grid"),
                // The native profile only shows Tagged once something actually tags
                // this person; an empty third tab is just noise.
                if (showTagged) {
                    Triple(ProfileView.Tagged, Icons.Rounded.Person, "Tagged")
                } else {
                    null
                },
            ).forEach { (v, icon, label) ->
                val active = v == view
                Column(
                    Modifier
                        .weight(1f)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { onChange(v) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        icon, label,
                        Modifier.padding(vertical = 12.dp).size(20.dp),
                        tint = if (active) LatentColors.Paper else LatentColors.Text3,
                    )
                    Box(
                        Modifier.fillMaxWidth().height(2.dp)
                            .background(if (active) LatentColors.Paper else LatentColors.Border)
                    )
                }
            }
        }
        Spacer(Modifier.height(if (view == ProfileView.Chart) 16.dp else 2.dp))
    }
}

@Composable
internal fun TagChips(tags: List<String>, styles: TagStyles, selected: String?, onSelect: (String?) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PagePad),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Tag emoji are a device-local choice (Settings → Tags); friends' tags show plain.
        val emoji by com.blatant.latent.data.Prefs.tagEmoji.collectAsStateWithLifecycle(initialValue = emptyMap())
        Chip("All", selected == null) { onSelect(null) }
        tags.forEach { t ->
            val label = emoji[t]?.let { "$it  $t" } ?: t
            Chip(
                label = label,
                active = selected == t,
                dotColor = LatentTagPalette.colorFor(t, styles),
            ) { onSelect(if (selected == t) null else t) }
        }
    }
}

@Composable
private fun Chip(label: String, active: Boolean, dotColor: Color? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) LatentColors.Paper else LatentColors.Control)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dotColor != null) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            style = LatentTypography.sans.copy(fontSize = 14.sp),
            color = if (active) LatentColors.Ink else LatentColors.Paper,
            maxLines = 1,
        )
    }
}

/** Grid view's "N in this view" line and All / Public visibility dropdown. */
@Composable
internal fun GridHeader(
    count: Int,
    filter: VisibilityFilter? = null,
    onChange: (VisibilityFilter) -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = PagePad).padding(top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$count in this view",
            Modifier.weight(1f),
            style = LatentTypography.sans.copy(fontSize = 14.sp),
            color = LatentColors.Text2,
        )
        if (filter != null) {
            Box {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(LatentColors.Control)
                        .border(1.dp, LatentColors.Border, RoundedCornerShape(50))
                        .clickable(role = Role.Button) { open = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Tune, null, Modifier.size(14.dp), tint = LatentColors.Text2)
                    Spacer(Modifier.width(6.dp))
                    Text(filter.label, style = LatentTypography.sansSemibold.copy(fontSize = 13.sp), color = LatentColors.Paper)
                    Spacer(Modifier.width(2.dp))
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp), tint = LatentColors.Text2)
                }
                DropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    containerColor = LatentColors.Control,
                ) {
                    VisibilityFilter.entries.forEach { option ->
                        MenuRow(if (option == filter) "${option.label} ✓" else option.label) {
                            open = false
                            onChange(option)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EmptyNote(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = PagePad * 2, vertical = 28.dp),
        style = LatentTypography.sans,
        color = LatentColors.Text3,
        textAlign = TextAlign.Center,
    )
}
