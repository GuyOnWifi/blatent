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
import androidx.compose.foundation.lazy.stickyHeader
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
import com.blatant.latent.core.LocalTagStyles
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.formatHours
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.TaggedPerson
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

private enum class ProfileView { Chart, Grid, Tagged }

/** Grid visibility filter, matching iOS's "All ⌄ / Public ⌄" dropdown. */
private enum class VisibilityFilter(val label: String) { All("All"), Public("Public") }

private val PagePad = 20.dp
private val ProfileSpanDateFormat = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

private fun Long.localDay(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochSecond(this).atZone(zone).toLocalDate()

private fun Session.localDay(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    startedAtSec.localDay(zone)

/**
 * A person's page: who they are, how much they've put in, and every session behind it.
 * handle == null is your own page. The top bar stays put and the tab row sticks under
 * it while the stats/grid/tagged content scrolls, like the iPhone.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ProfileScreen(nav: NavHostController, handle: String?) {
    val vm: ProfileViewModel = viewModel(key = "profile:${handle ?: "me"}") { ProfileViewModel(handle) }
    val ui by vm.state.collectAsStateWithLifecycle()
    val friends by com.blatant.latent.feature.friends.FriendsRepository.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A friend's page needs to know where you stand with them (add / requested / friends),
    // plus their own friend list so we can show mutual friends.
    var theirFriends by remember(handle) { mutableStateOf<List<Person>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(handle) {
        if (handle != null) {
            FriendsRepository.cachedFriendsOf(handle)?.let { theirFriends = it }
            FriendsRepository.refresh()
            FriendsRepository.friendsOf(handle).getOrNull()?.let { theirFriends = it }
        }
    }
    val mutualFriends = remember(theirFriends, friends.friends, ui.isMe) {
        if (ui.isMe) emptyList()
        else {
            val mine = friends.friends.map { it.id }.toSet()
            theirFriends.filter { it.id in mine }
        }
    }

    var view by rememberSaveable { mutableStateOf(ProfileView.Chart) }
    var tagFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var visibility by rememberSaveable { mutableStateOf(VisibilityFilter.All) }
    var period by rememberSaveable { mutableStateOf(StatsPeriod.Week) }
    // Any day inside the selected week/month; reset to today when the period changes.
    var anchorEpochDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    var editing by remember { mutableStateOf(false) }
    var nudgeOpen by remember { mutableStateOf(false) }
    var inPost by remember { mutableStateOf<Session?>(null) }
    var streakSheet by remember { mutableStateOf(false) }

    val stats = vm.stats
    val weightedTags = remember(ui.sessions) { stats.tagsByWeight(ui.sessions) }
    val tags = remember(weightedTags, ui.tagStyles) { ui.tagStyles.orderTags(weightedTags) }
    // Subtags count in the tag they sit inside; the nesting is yours alone, so friends' pages ignore it.
    val rules by com.blatant.latent.data.Prefs.tagRules.collectAsStateWithLifecycle(initialValue = com.blatant.latent.data.TagRules())
    val filtered = remember(ui.sessions, tagFilter, rules, ui.isMe) {
        tagFilter?.let { t ->
            ui.sessions.filter { if (ui.isMe) rules.isIn(it.tag, t) else it.tag == t }
        } ?: ui.sessions
    }
    val firstLogDay = remember(ui.sessions) {
        ui.sessions.minOfOrNull { it.startedAtSec }?.let {
            java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        }
    }
    val gridSessions = remember(filtered, visibility) {
        when (visibility) {
            VisibilityFilter.All -> filtered
            // "Public" means visible to others; Private is the only hidden setting.
            VisibilityFilter.Public -> filtered.filter { it.privacy != Privacy.Private }
        }
    }
    val streakWeekStart by com.blatant.latent.data.Prefs.streakWeekStart
        .collectAsStateWithLifecycle(initialValue = java.time.DayOfWeek.SUNDAY)
    val localStreak = remember(ui.sessions, streakWeekStart) {
        stats.streakWeeks(ui.sessions, weekStartDay = streakWeekStart)
    }
    val streak = if (ui.isMe) localStreak else ui.streakWeeks ?: localStreak

    val today = LocalDate.now()
    val anchorDay = LocalDate.ofEpochDay(anchorEpochDay)
    val selectedWeekStart = stats.weekStartOf(anchorDay)
    val selectedMonth = YearMonth.from(anchorDay)
    val currentWeekStart = stats.weekStartOf(today)

    val validSessions = remember(filtered) { filtered.filter { it.durationSec > 0 } }
    val weekChart = remember(filtered, selectedWeekStart) {
        buildWeekChart(filtered, selectedWeekStart)
    }
    val monthSessions = remember(filtered, period, selectedMonth) {
        if (period != StatsPeriod.Month) emptyList()
        else filtered.filter { YearMonth.from(it.localDay()) == selectedMonth }
    }
    val heat = remember(monthSessions, selectedMonth) {
        stats.heatmapFor(monthSessions, selectedMonth)
    }
    val dayDetails = remember(period, monthSessions) {
        if (period != StatsPeriod.Month) null else {
            monthSessions.groupBy { it.localDay().dayOfMonth }.mapValues { (_, list) ->
                CalendarDayDetail(
                    sessionCount = list.size,
                    totalSec = list.sumOf { it.durationSec },
                    tags = list.filter { it.durationSec > 0 }
                        .groupBy { it.tag?.takeIf { t -> t.isNotBlank() } }
                        .map { (tag, l) -> TagSlice(tag, l.sumOf { it.durationSec }) }
                        .sortedByDescending { it.seconds },
                )
            }
        }
    }

    // Header numbers and donut slices for whichever period the pill is showing.
    val (periodTotals, periodTagTotals) = remember(filtered, period, anchorEpochDay, today) {
        fun sumRange(start: LocalDate, end: LocalDate): Long =
            validSessions.sumOf { s ->
                val d = s.localDay()
                if (!d.isBefore(start) && !d.isAfter(end)) s.durationSec else 0L
            }
        val totals = when (period) {
            StatsPeriod.Week -> {
                val start = stats.weekStartOf(anchorDay)
                val end = start.plusDays(6)
                val inPeriod = validSessions.filter {
                    val d = it.localDay()
                    !d.isBefore(start) && !d.isAfter(end)
                }
                val total = inPeriod.sumOf { it.durationSec }
                val activeDays = inPeriod.map { it.localDay() }.distinct().size
                val count = inPeriod.size
                val prevStart = start.minusWeeks(1)
                val prevTotal = sumRange(prevStart, prevStart.plusDays(6))
                StatsTotals(
                    totalSec = total,
                    dailyAvgSec = if (activeDays > 0) total / activeDays else 0L,
                    sessionAvgSec = if (count > 0) total / count else 0L,
                    deltaSec = if (prevTotal > 0L) total - prevTotal else null,
                    comparison = "vs last week",
                )
            }
            StatsPeriod.Month -> {
                val month = YearMonth.from(anchorDay)
                val start = month.atDay(1)
                val end = month.atEndOfMonth()
                val inPeriod = validSessions.filter {
                    val d = it.localDay()
                    !d.isBefore(start) && !d.isAfter(end)
                }
                val total = inPeriod.sumOf { it.durationSec }
                val activeDays = inPeriod.map { it.localDay() }.distinct().size
                val count = inPeriod.size
                val prevMonth = month.minusMonths(1)
                val prevTotal = sumRange(prevMonth.atDay(1), prevMonth.atEndOfMonth())
                StatsTotals(
                    totalSec = total,
                    dailyAvgSec = if (activeDays > 0) total / activeDays else 0L,
                    sessionAvgSec = if (count > 0) total / count else 0L,
                    deltaSec = if (prevTotal > 0L) total - prevTotal else null,
                    comparison = "vs previous month",
                )
            }
            StatsPeriod.AllTime -> {
                val total = validSessions.sumOf { it.durationSec }
                StatsTotals(
                    totalSec = total,
                    dailyAvgSec = stats.dailyAverage(validSessions),
                    sessionAvgSec = stats.sessionAverage(validSessions),
                )
            }
        }
        val periodSessions = when (period) {
            StatsPeriod.Week -> {
                val start = stats.weekStartOf(anchorDay)
                val end = start.plusDays(6)
                validSessions.filter {
                    val d = it.localDay()
                    !d.isBefore(start) && !d.isAfter(end)
                }
            }
            StatsPeriod.Month -> {
                val month = YearMonth.from(anchorDay)
                validSessions.filter { YearMonth.from(it.localDay()) == month }
            }
            StatsPeriod.AllTime -> validSessions
        }
        totals to stats.tagTotals(periodSessions)
    }

    val pillLabel = remember(period, selectedWeekStart, selectedMonth) {
        when (period) {
            StatsPeriod.Week -> {
                val end = selectedWeekStart.plusDays(6)
                "${selectedWeekStart.format(ProfileSpanDateFormat)} – ${end.format(ProfileSpanDateFormat)}"
            }
            StatsPeriod.Month -> "${selectedMonth.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${selectedMonth.year}"
            StatsPeriod.AllTime -> "All time"
        }
    }
    val canGoNext = when (period) {
        StatsPeriod.Week -> selectedWeekStart.isBefore(currentWeekStart)
        StatsPeriod.Month -> selectedMonth.isBefore(YearMonth.from(today))
        StatsPeriod.AllTime -> false
    }

    // Still fetching the first answer: the page must not paint @handle, zeros and
    // an empty calendar as if that were the person's whole record.
    val reading = ui.loading && ui.sessions.isEmpty() && ui.displayName.isBlank() && ui.emptyReason == null
    val showPage = ui.hasProfile && !reading

    CompositionLocalProvider(LocalTagStyles provides ui.tagStyles) {
    Column(Modifier.fillMaxSize().background(LatentColors.Ink)) {
        Header(
            handle = ui.handle,
            isMe = ui.isMe,
            onBack = {
                if (nav.previousBackStackEntry != null) nav.popBackStack()
                else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
            },
            onEdit = { editing = true },
            onSettings = { nav.navigate(Routes.SETTINGS) },
            onSignOut = { SignOutPrompt.show() },
        )
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = tabBarClearance()),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
        item("identity") {
            if (showPage) {
                Identity(ui, streak, mutualFriends, onFriends = {
                    if (ui.isMe) nav.navigate(Routes.FRIENDS) else nav.navigate(Routes.friendsOf(ui.handle))
                }, onStreak = if (ui.isMe) {
                    { streakSheet = true }
                } else null)
            }
        }
        if (!ui.isMe && showPage) {
            item("actions") {
                val standing = friends.standing(ui.handle)
                val person = (friends.friends + friends.sent + friends.incoming).firstOrNull { it.handle == ui.handle }
                fun say(msg: String?, ok: String) =
                    Toast.makeText(context, msg ?: ok, Toast.LENGTH_SHORT).show()
                FriendActions(
                    standing = standing,
                    onAdd = { scope.launch { say(FriendsRepository.send(ui.handle), "Request sent to @${ui.handle}.") } },
                    onCancel = {
                        person?.friendshipId?.let { id ->
                            scope.launch { say(FriendsRepository.cancel(id), "Request cancelled.") }
                        }
                    },
                    onRespond = { accept ->
                        person?.friendshipId?.let { id ->
                            scope.launch {
                                say(FriendsRepository.respond(id, accept), if (accept) "You and @${ui.handle} are friends." else "Declined.")
                            }
                        }
                    },
                    onRemove = {
                        person?.id?.let { id -> scope.launch { say(FriendsRepository.remove(id), "Removed @${ui.handle}.") } }
                    },
                    onMessage = {
                        Toast.makeText(context, "Messages are coming soon.", Toast.LENGTH_SHORT).show()
                    },
                    onNudge = {
                        NudgeSheetPrompt.show(
                            NudgeTarget(ui.handle, ui.displayName.ifBlank { ui.handle }, ui.avatarUrl)
                        )
                    },
                )
            }
        }
        if (ui.isMe && showPage) {
            item("own-actions") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = PagePad).padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionButton(Modifier.weight(1f), onClick = { editing = true }) {
                        Text("Edit profile", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                    }
                    ActionButton(Modifier.weight(1f), onClick = { nav.navigate(Routes.FRIENDS) }) {
                        Text("Add friends", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                    }
                }
            }
        }
        if (showPage) {
            stickyHeader("toggle") {
                Box(Modifier.fillMaxWidth().background(LatentColors.Ink)) {
                    ViewToggle(view) { view = it }
                }
            }
        }

        // Sessions recorded signed out live on this phone only. Offer to link
        // them here rather than showing them (or uploading them) unasked.
        if (ui.isMe && ui.unownedCount > 0) {
            item("unowned") { ClaimNote(ui.unownedCount) { vm.claimUnowned() } }
        }

        ui.emptyReason?.let { reason -> item("reason") { EmptyNote(reason) } }

        if (reading) {
            item("reading") {
                Text(
                    "Reading @${ui.handle}'s page…",
                    Modifier.fillMaxWidth().padding(horizontal = PagePad * 2, vertical = 28.dp),
                    style = LatentTypography.mono.copy(fontSize = 13.sp),
                    color = LatentColors.Text3,
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (showPage) {
            val nothingYet = !ui.isMe && !ui.loading && ui.sessions.isEmpty() && ui.emptyReason == null
            if (nothingYet) {
                item("chart-empty") { EmptyNote("@${ui.handle} hasn't shared a session yet.") }
            } else {
                if (view != ProfileView.Tagged) {
                    item("tags") { TagChips(tags, ui.tagStyles, tagFilter) { tagFilter = it } }
                }
                when (view) {
                    ProfileView.Chart -> {
                        val showDonut = periodTotals.totalSec > 0L && periodTagTotals.isNotEmpty()
                        item("stats") {
                            ProfileStatsCard(
                                period = period,
                                pillLabel = pillLabel,
                                totals = periodTotals,
                                weekChart = weekChart,
                                month = selectedMonth.takeIf { period == StatsPeriod.Month },
                                heatByDay = heat,
                                dayDetails = dayDetails,
                                firstLogDay = firstLogDay,
                                allSessions = validSessions,
                                canGoNext = canGoNext,
                                onCyclePeriod = {
                                    period = when (period) {
                                        StatsPeriod.Week -> StatsPeriod.Month
                                        StatsPeriod.Month -> StatsPeriod.AllTime
                                        StatsPeriod.AllTime -> StatsPeriod.Week
                                    }
                                    anchorEpochDay = LocalDate.now().toEpochDay()
                                },
                                onPrevious = {
                                    when (period) {
                                        StatsPeriod.Week -> anchorEpochDay -= 7
                                        StatsPeriod.Month -> {
                                            anchorEpochDay = YearMonth.from(anchorDay)
                                                .minusMonths(1).atDay(1).toEpochDay()
                                        }
                                        StatsPeriod.AllTime -> Unit
                                    }
                                },
                                onNext = {
                                    when (period) {
                                        StatsPeriod.Week -> {
                                            if (selectedWeekStart.isBefore(currentWeekStart)) {
                                                anchorEpochDay += 7
                                            }
                                        }
                                        StatsPeriod.Month -> {
                                            val next = YearMonth.from(anchorDay).plusMonths(1)
                                            if (!next.isAfter(YearMonth.from(today))) {
                                                anchorEpochDay = next.atDay(1).toEpochDay()
                                            }
                                        }
                                        StatsPeriod.AllTime -> Unit
                                    }
                                },
                                modifier = Modifier
                                    .padding(horizontal = PagePad)
                                    .padding(top = 16.dp, bottom = if (showDonut) 0.dp else 24.dp),
                            )
                        }
                        if (showDonut) {
                            item("donut") {
                                TagDonutCard(
                                    slices = periodTagTotals,
                                    totalSec = periodTotals.totalSec,
                                    periodLabel = pillLabel,
                                    modifier = Modifier
                                        .padding(horizontal = PagePad)
                                        .padding(top = 12.dp, bottom = 24.dp),
                                )
                            }
                        }
                    }
                    ProfileView.Grid -> {
                        item("grid-header") {
                            GridHeader(
                                count = gridSessions.size,
                                filter = visibility,
                                onChange = { visibility = it },
                            )
                        }
                        if (gridSessions.isEmpty()) {
                            item("grid-empty") {
                                EmptyNote(
                                    if (ui.isMe) {
                                        when {
                                            ui.sessions.isEmpty() -> "No sessions yet. Record one and it lands here."
                                            filtered.isEmpty() -> "No sessions with this tag."
                                            else -> "No public sessions with this filter."
                                        }
                                    } else "@${ui.handle} hasn't shared a session yet."
                                )
                            }
                        }
                        gridRows(
                            sessions = gridSessions,
                            onOpen = { nav.navigate(Routes.session(it.id)) },
                            onTag = { inPost = it },
                        )
                    }
                    ProfileView.Tagged -> {
                        item("tagged-header") { GridHeader(count = taggedSessions.size) }
                        if (taggedSessions.isEmpty()) {
                            item("tagged-empty") {
                                EmptyNote(
                                    if (ui.isMe) "No posts tag you yet."
                                    else "@${ui.handle} isn't tagged in any posts yet."
                                )
                            }
                        }
                        gridRows(
                            sessions = taggedSessions,
                            onOpen = { nav.navigate(Routes.session(it.id)) },
                            onTag = { inPost = it },
                        )
                    }
                }
            }
        }
        }
    }
    }

    if (editing) {
        EditProfileDialog(
            initialName = ui.displayName,
            initialHandle = ui.handle,
            initialBio = ui.bio.orEmpty(),
            onDismiss = { editing = false },
            onSave = { name, h, bio ->
                vm.saveMe(name, h, bio)
                editing = false
            },
        )
    }
    if (nudgeOpen) {
        NudgeSheet(
            name = ui.displayName.ifBlank { "@${ui.handle}" },
            onDismiss = { nudgeOpen = false },
            onSend = { msg ->
                scope.launch {
                    val why = vm.nudge(msg)
                    Toast.makeText(context, why ?: "Nudged @${ui.handle} to lock in", Toast.LENGTH_SHORT).show()
                    if (why == null) nudgeOpen = false
                }
            },
            onNudgeMany = {
                nudgeOpen = false
                nav.navigate(Routes.FRIENDS)
            },
        )
    }
    inPost?.let { s ->
        InThisPostSheet(
            people = s.taggedPeople,
            onDismiss = { inPost = null },
            onPerson = { p ->
                inPost = null
                if (p.handle.isNotBlank() && !p.handle.equals(ui.handle, ignoreCase = true)) {
                    nav.navigate(Routes.friend(p.handle))
                }
            },
        )
    }
    if (streakSheet) {
        val week = ui.streakWeek ?: StreakWeek.of(ui.sessions)
        StreakSheet(
            streakWeeks = ui.streakWeeks,
            week = week,
            onDismiss = { streakSheet = false },
        )
    }
}

/** Three square tiles per row, matching the native profile wall. */
private fun LazyListScope.gridRows(
    sessions: List<Session>,
    onOpen: (Session) -> Unit,
    onTag: (Session) -> Unit,
) {
    items(sessions.chunked(3), key = { row -> "row-" + row.first().id }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            row.forEach { s ->
                Box(Modifier.weight(1f)) {
                    SessionTile(
                        session = s,
                        onClick = { onOpen(s) },
                        onTagClick = if (s.taggedPeople.isNotEmpty()) ({ onTag(s) }) else null,
                    )
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun CircleButton(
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
private fun Header(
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
            Box(Modifier.align(Alignment.CenterStart)) {
                BareIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
            }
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
private fun MenuRow(label: String, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(label, style = LatentTypography.sans, color = if (destructive) LatentColors.Recording else LatentColors.Paper)
        },
        onClick = onClick,
    )
}

@Composable
private fun Identity(ui: ProfileUi, streakWeeks: Int, mutual: List<Person>, onFriends: () -> Unit, onStreak: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = PagePad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(ui.avatarUrl)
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
                    StatTrio(formatHours(ui.allTimeSec), "All time")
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
private fun Avatar(url: String?) {
    Box(
        Modifier.size(72.dp).clip(CircleShape).background(LatentColors.Control),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            // decorative: the display name right beside it carries the identity
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Rounded.Person, null, Modifier.size(34.dp), tint = LatentColors.Text3)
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
private fun FriendActions(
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
private fun ActionButton(modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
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
private fun ClaimNote(count: Int, onClaim: () -> Unit) {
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

@Composable
private fun ViewToggle(view: ProfileView, onChange: (ProfileView) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = PagePad)) {
        Row(Modifier.fillMaxWidth()) {
            listOf(
                Triple(ProfileView.Chart, Icons.AutoMirrored.Rounded.TrendingUp, "Stats"),
                Triple(ProfileView.Grid, Icons.Rounded.GridView, "Grid"),
                Triple(ProfileView.Tagged, Icons.Rounded.Person, "Tagged"),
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
private fun TagChips(tags: List<String>, styles: TagStyles, selected: String?, onSelect: (String?) -> Unit) {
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
private fun GridHeader(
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
private fun EmptyNote(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = PagePad * 2, vertical = 28.dp),
        style = LatentTypography.sans,
        color = LatentColors.Text3,
        textAlign = TextAlign.Center,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NudgeSheet(
    name: String,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
    onNudgeMany: () -> Unit,
) {
    var message by remember { mutableStateOf("") }
    val quick = listOf("Lock in", "You've got this", "Let's go")
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = PagePad).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Help $name lock in",
                    Modifier.weight(1f),
                    style = LatentTypography.serif.copy(fontSize = 26.sp),
                    color = LatentColors.Paper,
                )
                BareIcon(Icons.Rounded.Close, "Close", onDismiss)
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "MESSAGE",
                    Modifier.weight(1f),
                    style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                    color = LatentColors.Text3,
                )
                Text(
                    "${message.length}/100",
                    style = LatentTypography.mono.copy(fontSize = 11.sp),
                    color = LatentColors.Text3,
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                message,
                { if (it.length <= 100) message = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Write a message", color = LatentColors.Text3) },
                minLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LatentColors.Accent,
                    unfocusedBorderColor = LatentColors.Border,
                    cursorColor = LatentColors.Accent,
                    focusedTextColor = LatentColors.Paper,
                    unfocusedTextColor = LatentColors.Paper,
                    focusedContainerColor = LatentColors.Control,
                    unfocusedContainerColor = LatentColors.Control,
                ),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "QUICK STARTS",
                style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = LatentColors.Text3,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quick.forEach { q ->
                    Chip(q, active = message == q) { message = q }
                }
            }
            Spacer(Modifier.height(18.dp))
            val enabled = message.isNotBlank()
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (enabled) LatentColors.Accent else LatentColors.Control)
                    .clickable(enabled = enabled) { onSend(message.trim()) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Send,
                    null,
                    Modifier.size(18.dp),
                    tint = if (enabled) LatentColors.OnAccent else LatentColors.Text3,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Send nudge",
                    style = LatentTypography.sansSemibold,
                    color = if (enabled) LatentColors.OnAccent else LatentColors.Text3,
                )
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onNudgeMany, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Nudge many", color = LatentColors.Text2)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InThisPostSheet(
    people: List<TaggedPerson>,
    onDismiss: () -> Unit,
    onPerson: (TaggedPerson) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = PagePad).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "In this post",
                    Modifier.weight(1f),
                    style = LatentTypography.serif.copy(fontSize = 26.sp),
                    color = LatentColors.Paper,
                )
                BareIcon(Icons.Rounded.Close, "Close", onDismiss)
            }
            Spacer(Modifier.height(12.dp))
            if (people.isEmpty()) {
                Text(
                    "No one is tagged in this post.",
                    style = LatentTypography.sans,
                    color = LatentColors.Text3,
                )
            } else {
                people.forEach { p ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onPerson(p) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        com.blatant.latent.feature.home.Avatar(
                            p.avatarUrl,
                            p.displayName.ifBlank { p.handle },
                            40.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                p.displayName.ifBlank { "@${p.handle}" },
                                style = LatentTypography.sansSemibold,
                                color = LatentColors.Paper,
                            )
                            if (p.handle.isNotBlank()) {
                                Text(
                                    "@${p.handle}",
                                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                                    color = LatentColors.Text2,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Your name, handle and bio. Saved to the local "me" row; pushed up when signed in. */
@Composable
private fun EditProfileDialog(
    initialName: String,
    initialHandle: String,
    initialBio: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var handle by remember { mutableStateOf(initialHandle) }
    var bio by remember { mutableStateOf(initialBio) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = LatentColors.Accent,
        unfocusedBorderColor = LatentColors.Border,
        cursorColor = LatentColors.Accent,
        focusedLabelColor = LatentColors.Accent,
        unfocusedLabelColor = LatentColors.Text3,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LatentColors.Surface,
        title = { Text("Edit profile", style = LatentTypography.serif.copy(fontSize = 24.sp)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    name, { name = it }, label = { Text("Name") }, singleLine = true, colors = fieldColors,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
                OutlinedTextField(
                    handle, { handle = it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '.' }.lowercase() },
                    label = { Text("Handle") }, prefix = { Text("@") }, singleLine = true, colors = fieldColors,
                )
                OutlinedTextField(
                    bio, { bio = it.take(120) }, label = { Text("Bio") }, colors = fieldColors,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, handle, bio) }, enabled = handle.isNotBlank()) {
                Text("Save", color = LatentColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = LatentColors.Text2) }
        },
    )
}
