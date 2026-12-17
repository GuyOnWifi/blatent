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

internal enum class ProfileView { Chart, Grid, Tagged }

/** Grid visibility filter, matching iOS's "All ⌄ / Public ⌄" dropdown. */
internal enum class VisibilityFilter(val label: String) { All("All"), Public("Public") }

internal val PagePad = 20.dp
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
    // A friend's page shows them live (red dot + running timer) off the same
    // presence rows as the Home live stack; it vanishes when they stop.
    val liveFlow = remember(handle) {
        if (handle == null) kotlinx.coroutines.flow.flowOf(com.blatant.latent.data.LiveNowState())
        else com.blatant.latent.data.SocialRepository.shared.liveNow()
    }
    val liveState by liveFlow.collectAsStateWithLifecycle(initialValue = com.blatant.latent.data.LiveNowState())
    val liveStartedAt = if (handle == null) null else {
        liveState.users.firstOrNull { it.handle.equals(handle, ignoreCase = true) }?.startedAtSec
    }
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
    var streakSheet by remember { mutableStateOf(false) }
    var pickingStreakStart by remember { mutableStateOf(false) }
    val streakStartChangedAt by com.blatant.latent.data.Prefs.streakWeekStartChangedAt
        .collectAsStateWithLifecycle(initialValue = null)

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
    val savedWeekStart by com.blatant.latent.data.Prefs.streakWeekStart
        .collectAsStateWithLifecycle(initialValue = null)
    // "The day my streak starts" anchors the week on the weekday the streak began.
    val streakAnchor = remember(ui.sessions) { stats.streakAnchorDay(ui.sessions) }
    val streakWeekStart = savedWeekStart ?: streakAnchor ?: java.time.DayOfWeek.SUNDAY
    val localStreak = remember(ui.sessions, streakWeekStart) {
        stats.streakWeeks(ui.sessions, weekStartDay = streakWeekStart)
    }
    val streak = if (ui.isMe) localStreak else ui.streakWeeks ?: localStreak
    val taggedSessions = ui.taggedSessions
    LaunchedEffect(taggedSessions.isEmpty()) {
        if (taggedSessions.isEmpty() && view == ProfileView.Tagged) view = ProfileView.Grid
    }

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
    val tagSplitsByDay = remember(monthSessions) {
        monthSessions.filter { it.durationSec > 0 }
            .groupBy { it.localDay().dayOfMonth }
            .mapValues { (_, list) ->
                list.groupBy { it.tag?.takeIf { t -> t.isNotBlank() } ?: "Untagged" }
                    .map { (tag, l) -> tag to l.sumOf { it.durationSec } }
                    .sortedByDescending { it.second }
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
                // The native app averages over the days that have happened in the
                // week, so a zero-minute today still counts; the Pixel divided by
                // days with sessions only and read high.
                val elapsed = stats.elapsedDays(start, end, today)
                val count = inPeriod.size
                val prevStart = start.minusWeeks(1)
                val prevTotal = sumRange(prevStart, prevStart.plusDays(6))
                StatsTotals(
                    totalSec = total,
                    dailyAvgSec = if (total > 0) total / elapsed else 0L,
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
                val elapsed = stats.elapsedDays(start, end, today)
                val count = inPeriod.size
                val prevMonth = month.minusMonths(1)
                val prevTotal = sumRange(prevMonth.atDay(1), prevMonth.atEndOfMonth())
                StatsTotals(
                    totalSec = total,
                    dailyAvgSec = if (total > 0) total / elapsed else 0L,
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

    val pillLabel = remember(period, selectedWeekStart, selectedMonth, currentWeekStart) {
        when (period) {
            StatsPeriod.Week -> {
                if (selectedWeekStart == currentWeekStart) {
                    "This week"
                } else {
                    val end = selectedWeekStart.plusDays(6)
                    "${selectedWeekStart.format(ProfileSpanDateFormat)} – ${end.format(ProfileSpanDateFormat)}"
                }
            }
            StatsPeriod.Month -> "${selectedMonth.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${selectedMonth.year}"
            StatsPeriod.AllTime -> "All time"
        }
    }
    // The stepper's floor: the week/month holding the account's created_at, or an
    // older imported/credited session. created_at is cached in Room, so the arrow
    // never briefly lets you past it while the profile refreshes.
    val oldestSessionSec = remember(ui.sessions) { ui.sessions.minOfOrNull { it.startedAtSec } }
    val floorDay = remember(ui.createdAtSec, oldestSessionSec, today) {
        statsFloorDay(ui.createdAtSec, oldestSessionSec, today)
    }
    val floorWeekStart = stats.weekStartOf(floorDay)
    val canGoPrevious = canStepBack(period, selectedWeekStart, selectedMonth, floorDay, floorWeekStart)
    val pageKey = StatsPageKey(
        period,
        when (period) {
            StatsPeriod.Week -> selectedWeekStart.toEpochDay()
            StatsPeriod.Month -> selectedMonth.atDay(1).toEpochDay()
            StatsPeriod.AllTime -> 0L
        },
    )
    val statsPage = StatsPage(
        key = pageKey,
        pillLabel = pillLabel,
        totals = periodTotals,
        weekChart = weekChart.takeIf { period == StatsPeriod.Week },
        month = selectedMonth.takeIf { period == StatsPeriod.Month },
        heatByDay = heat,
        dayDetails = dayDetails,
        tagSplitsByDay = tagSplitsByDay,
    )
    val canGoNext = when (period) {
        StatsPeriod.Week -> selectedWeekStart.isBefore(currentWeekStart)
        StatsPeriod.Month -> selectedMonth.isBefore(YearMonth.from(today))
        StatsPeriod.AllTime -> false
    }

    // Still fetching the first answer: the page must not paint @handle, zeros and
    // an empty calendar as if that were the person's whole record.
    val reading = ui.loading && ui.sessions.isEmpty() && ui.displayName.isBlank() && ui.emptyReason == null
    val showPage = ui.hasProfile && !reading

    CompositionLocalProvider(LocalTagStyles provides ui.tagStyles.mergedWith(LocalTagStyles.current)) {
    Column(Modifier.fillMaxSize().background(LatentColors.Ink)) {
        Header(
            handle = ui.handle,
            isMe = ui.isMe,
            onBack = {
                if (nav.previousBackStackEntry != null) nav.popBackStack()
                else nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
            },
            onEdit = { nav.navigate(Routes.EDIT_PROFILE) },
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
                Identity(ui, streak, mutualFriends, liveStartedAt = liveStartedAt, onFriends = {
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
                        com.blatant.latent.feature.nudge.NudgeGate.guard {
                            NudgeSheetPrompt.show(
                                NudgeTarget(ui.handle, ui.displayName.ifBlank { ui.handle }, ui.avatarUrl)
                            )
                        }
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
                    ActionButton(Modifier.weight(1f), onClick = { nav.navigate(Routes.EDIT_PROFILE) }) {
                        Text("Edit profile", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(LatentColors.Accent)
                            .clickable(onClick = { nav.navigate(Routes.FRIENDS) }),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Add friends", style = LatentTypography.sansSemibold, color = LatentColors.OnAccent)
                    }
                }
            }
        }

        // Native order: identity, actions, THEN the Stats / Grid (/ Tagged) tabs,
        // which stick under the top bar once scrolled to.
        if (showPage) {
            stickyHeader("tabs") {
                Box(Modifier.fillMaxWidth().background(LatentColors.Ink)) {
                    ViewToggle(view, showTagged = taggedSessions.isNotEmpty()) { view = it }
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
                                page = statsPage,
                                tagStyles = ui.tagStyles,
                                firstLogDay = firstLogDay,
                                allSessions = validSessions,
                                canGoPrevious = canGoPrevious,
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
                                    if (canGoPrevious) when (period) {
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
                                    pageKey = pageKey,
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
                            onOpen = { s ->
                                if (ui.isMe) nav.navigate(Routes.history(s.id))
                                else nav.navigate(Routes.session(s.id))
                            },
                            onPerson = { h -> nav.navigate(Routes.friend(h)) },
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
                            onPerson = { h -> nav.navigate(Routes.friend(h)) },
                        )
                    }
                }
            }
        }
        }
    }
    }

    if (streakSheet) {
        // Built here, not in the view model, so the saved week start and today's
        // local date drive the chips the same way they drive the streak count.
        val week = remember(ui.sessions, streakWeekStart) {
            StreakWeek.of(ui.sessions, weekStartDay = streakWeekStart)
        }
        StreakSheet(
            streakWeeks = streak,
            week = week,
            weekStartDay = streakWeekStart,
            startLabel = com.blatant.latent.feature.settings.streakStartLabel(streakWeekStart),
            onOpenStartPicker = {
                streakSheet = false
                pickingStreakStart = true
            },
            onDismiss = { streakSheet = false },
        )
    }
    if (pickingStreakStart) {
        com.blatant.latent.feature.settings.StreakWeekStartSheet(
            current = savedWeekStart,
            anchorDay = streakAnchor,
            lastChangedAtSec = streakStartChangedAt,
            onPick = { day ->
                pickingStreakStart = false
                scope.launch { com.blatant.latent.data.Prefs.setStreakWeekStart(day) }
            },
            onDismiss = { pickingStreakStart = false },
        )
    }
}

/** Three square tiles per row, matching the native profile wall. */
private fun LazyListScope.gridRows(
    sessions: List<Session>,
    onOpen: (Session) -> Unit,
    onPerson: (String) -> Unit,
) {
    items(sessions.chunked(3), key = { row -> "row-" + row.first().id }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            row.forEach { s ->
                Box(Modifier.weight(1f)) {
                    SessionTile(
                        session = s,
                        onClick = { onOpen(s) },
                        onPerson = onPerson,
                    )
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
