package com.blatant.latent.feature.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private enum class PickerTab(val label: String) {
    Recommended("Recommended"),
    Trending("Trending"),
    Saved("Saved"),
}

private sealed interface LoadState {
    data object Loading : LoadState
    data class Ready(val tracks: List<PickerTrack>) : LoadState
    data class Failed(val message: String) : LoadState
}

private enum class DragTarget { None, Start, End, Move }

private fun Song?.hasPlayablePreview(): Boolean {
    val p = this?.preview?.trim() ?: return false
    return p.startsWith("http://") || p.startsWith("https://")
}

/**
 * Bottom sheet song picker, matching the iOS app: step 1 browses the Apple
 * Music charts / search and saves bookmarks; step 2 trims a 15 s (or dragged)
 * window of the track's public preview and returns it with startSec/lengthSec.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongPickerSheet(
    current: Song?,
    onPick: (Song?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(PickerTab.Recommended) }
    var searchResults by remember { mutableStateOf<List<PickerTrack>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchFailed by remember { mutableStateOf(false) }
    var searchRetry by remember { mutableStateOf(0) }
    var chartRetry by remember { mutableStateOf(0) }
    val chartStates = remember { mutableStateMapOf<PickerTab, LoadState>() }

    var localSaved by remember { mutableStateOf<List<PickerTrack>>(emptyList()) }
    var remoteSaved by remember { mutableStateOf<List<PickerTrack>>(emptyList()) }
    var savedLoaded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<PickerTrack?>(null) }
    val savedTracks = remember(localSaved, remoteSaved) { mergeSavedTracks(remoteSaved, localSaved) }

    LaunchedEffect(Unit) {
        localSaved = withContext(Dispatchers.IO) { SongBookmarksStore.load(context) }
        savedLoaded = true
        // Account saves are read-only: merge them into the Saved tab without
        // ever writing back to song_saves.
        remoteSaved = runCatching {
            withContext(Dispatchers.IO) { SongSavesRemote.load() }
        }.getOrDefault(emptyList())
    }

    LaunchedEffect(tab, chartRetry) {
        if (tab == PickerTab.Saved) return@LaunchedEffect
        if (chartStates[tab] is LoadState.Ready) return@LaunchedEffect
        chartStates[tab] = LoadState.Loading
        try {
            val tracks = when (tab) {
                PickerTab.Recommended -> AppleMusicCharts.recommended()
                PickerTab.Trending -> AppleMusicCharts.trending()
                PickerTab.Saved -> emptyList()
            }
            chartStates[tab] = LoadState.Ready(tracks)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            chartStates[tab] = LoadState.Failed("Couldn't load the music chart.")
        }
    }

    LaunchedEffect(query, searchRetry) {
        val q = query.trim()
        if (q.isBlank()) {
            searchResults = emptyList()
            searchLoading = false
            searchFailed = false
            return@LaunchedEffect
        }
        delay(320)
        searchLoading = true
        searchFailed = false
        searchResults = emptyList()
        try {
            searchResults = SongSearch.search(q)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            searchFailed = true
        }
        searchLoading = false
    }

    val remoteKeys = remember(remoteSaved) { remoteSaved.map { it.key }.toSet() }
    val savedKeys = remember(savedTracks) { savedTracks.map { it.key }.toSet() }

    fun toggleSaved(track: PickerTrack) {
        // Synced account saves are read-only here; only local bookmarks change.
        if (track.key in remoteKeys) {
            android.widget.Toast.makeText(context, "Saved on your Latent account", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val exists = localSaved.any { it.key == track.key }
        val next = if (exists) {
            localSaved.filterNot { it.key == track.key }
        } else {
            listOf(track) + localSaved
        }
        localSaved = next
        scope.launch(Dispatchers.IO) { SongBookmarksStore.save(context, next) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 8.dp)
                    .size(width = 42.dp, height = 5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LatentColors.Text3.copy(alpha = 0.55f)),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .imePadding(),
        ) {
            val chosen = selected
            if (chosen != null) {
                PickerStepTwo(
                    track = chosen,
                    current = current,
                    saved = chosen.key in savedKeys,
                    onToggleSaved = { toggleSaved(chosen) },
                    onBack = { selected = null },
                    onConfirm = { window -> onPick(window.applyTo(chosen.song)) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                PickerStepOne(
                    query = query,
                    onQueryChange = { query = it },
                    tab = tab,
                    onTabChange = {
                        if (query.isNotEmpty()) query = ""
                        tab = it
                    },
                    searching = query.isNotBlank(),
                    searchLoading = searchLoading,
                    searchFailed = searchFailed,
                    searchResults = searchResults,
                    onRetrySearch = { searchRetry++ },
                    chartState = chartStates[tab] ?: LoadState.Loading,
                    onRetryChart = {
                        chartStates[tab] = LoadState.Loading
                        chartRetry++
                    },
                    savedTracks = savedTracks,
                    savedLoaded = savedLoaded,
                    savedKeys = savedKeys,
                    onOpen = { selected = it },
                    onToggleSave = ::toggleSaved,
                    current = current,
                    onRemoveCurrent = { onPick(null) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun PickerStepOne(
    query: String,
    onQueryChange: (String) -> Unit,
    tab: PickerTab,
    onTabChange: (PickerTab) -> Unit,
    searching: Boolean,
    searchLoading: Boolean,
    searchFailed: Boolean,
    searchResults: List<PickerTrack>,
    onRetrySearch: () -> Unit,
    chartState: LoadState,
    onRetryChart: () -> Unit,
    savedTracks: List<PickerTrack>,
    savedLoaded: Boolean,
    savedKeys: Set<String>,
    onOpen: (PickerTrack) -> Unit,
    onToggleSave: (PickerTrack) -> Unit,
    current: Song?,
    onRemoveCurrent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        SearchField(query = query, onQueryChange = onQueryChange)
        Spacer(Modifier.height(12.dp))
        TabChips(tab = tab, onTabChange = onTabChange)
        Spacer(Modifier.height(10.dp))

        val contentModifier = Modifier
            .fillMaxWidth()
            .weight(1f)

        when {
            searching -> when {
                searchLoading -> LoadingState(showFeatured = false, modifier = contentModifier)
                searchFailed -> ErrorState(
                    title = "Couldn't reach the music catalog.",
                    subtitle = "Check your connection and try again.",
                    onRetry = onRetrySearch,
                    modifier = contentModifier,
                )
                searchResults.isEmpty() -> EmptyState(
                    title = "No songs found.",
                    subtitle = "Try a different title or artist.",
                    modifier = contentModifier,
                )
                else -> TrackList(
                    tracks = searchResults,
                    showFeatured = false,
                    savedKeys = savedKeys,
                    onOpen = onOpen,
                    onToggleSave = onToggleSave,
                    contentPadding = PaddingValues(bottom = 12.dp),
                    modifier = contentModifier,
                )
            }
            tab == PickerTab.Saved -> when {
                !savedLoaded -> LoadingState(showFeatured = false, modifier = contentModifier)
                savedTracks.isEmpty() -> EmptyState(
                    title = "No saved songs yet.",
                    subtitle = "Tap the bookmark on any song to keep it here.",
                    modifier = contentModifier,
                )
                else -> TrackList(
                    tracks = savedTracks,
                    showFeatured = false,
                    savedKeys = savedKeys,
                    onOpen = onOpen,
                    onToggleSave = onToggleSave,
                    contentPadding = PaddingValues(bottom = 12.dp),
                    modifier = contentModifier,
                )
            }
            chartState is LoadState.Loading -> LoadingState(showFeatured = true, modifier = contentModifier)
            chartState is LoadState.Failed -> ErrorState(
                title = chartState.message,
                subtitle = "Check your connection and try again.",
                onRetry = onRetryChart,
                modifier = contentModifier,
            )
            chartState is LoadState.Ready && chartState.tracks.isEmpty() -> EmptyState(
                title = "Nothing here yet.",
                subtitle = "Check back soon or search for a song above.",
                modifier = contentModifier,
            )
            chartState is LoadState.Ready -> TrackList(
                tracks = chartState.tracks,
                showFeatured = true,
                savedKeys = savedKeys,
                onOpen = onOpen,
                onToggleSave = onToggleSave,
                contentPadding = PaddingValues(bottom = 12.dp),
                modifier = contentModifier,
            )
        }

        if (current != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(role = Role.Button, onClickLabel = "Remove song", onClick = onRemoveCurrent)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Remove “${current.title}”",
                    style = LatentTypography.sansSemibold.copy(fontSize = 12.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(LatentColors.Control)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(15.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = NativeIcons.Search,
            contentDescription = null,
            tint = LatentColors.Text3,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    "Search music",
                    style = LatentTypography.sans.copy(fontSize = 15.sp),
                    color = LatentColors.Text3,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = LatentTypography.sans.copy(fontSize = 15.sp, color = LatentColors.Paper),
                cursorBrush = SolidColor(LatentColors.Accent),
                keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "Clear search") { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NativeIcons.Close,
                    contentDescription = "Clear search",
                    tint = LatentColors.Text2,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun TabChips(tab: PickerTab, onTabChange: (PickerTab) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PickerTab.entries.forEach { item ->
            val selected = item == tab
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) LatentColors.Paper else LatentColors.Control)
                    .clickable(role = Role.Tab, onClickLabel = item.label) { onTabChange(item) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    item.label,
                    style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                    color = if (selected) LatentColors.Ink else LatentColors.Text2,
                )
            }
        }
    }
}

@Composable
private fun TrackList(
    tracks: List<PickerTrack>,
    showFeatured: Boolean,
    savedKeys: Set<String>,
    onOpen: (PickerTrack) -> Unit,
    onToggleSave: (PickerTrack) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val featured = remember(tracks) { if (showFeatured) tracks.take(4) else emptyList() }
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (featured.isNotEmpty()) {
            item(key = "featured-carousel") {
                key(featured.joinToString("|") { it.key }) {
                    FeaturedCarousel(
                        tracks = featured,
                        savedKeys = savedKeys,
                        onOpen = onOpen,
                        onToggleSave = onToggleSave,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        itemsIndexed(
            tracks,
            key = { index, track -> "row-$index-${track.key}" },
        ) { _, track ->
            TrackRow(
                track = track,
                saved = track.key in savedKeys,
                onOpen = { onOpen(track) },
                onToggleSave = { onToggleSave(track) },
            )
        }
    }
}

@Composable
private fun FeaturedCarousel(
    tracks: List<PickerTrack>,
    savedKeys: Set<String>,
    onOpen: (PickerTrack) -> Unit,
    onToggleSave: (PickerTrack) -> Unit,
) {
    val pagerState = rememberPagerState { tracks.size }
    Column(Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            pageSpacing = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val track = tracks[page]
            FeaturedCard(
                track = track,
                saved = track.key in savedKeys,
                onOpen = { onOpen(track) },
                onToggleSave = { onToggleSave(track) },
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dotCount = if (tracks.size >= 4) 4 else tracks.size
            repeat(dotCount) { index ->
                val active = (pagerState.currentPage % dotCount) == index
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(width = if (active) 16.dp else 6.dp, height = 6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) LatentColors.Paper else LatentColors.Text3.copy(alpha = 0.45f)),
                )
            }
        }
    }
}

@Composable
private fun FeaturedCard(
    track: PickerTrack,
    saved: Boolean,
    onOpen: () -> Unit,
    onToggleSave: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LatentColors.Control)
            .clickable(role = Role.Button, onClickLabel = "Choose ${track.song.title}", onClick = onOpen)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = track.song.artwork,
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(14.dp)),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "FEATURED",
                style = LatentTypography.mono.copy(fontSize = 10.sp, letterSpacing = 1.1.sp),
                color = LatentColors.Text3,
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    track.song.title,
                    style = LatentTypography.sansSemibold.copy(fontSize = 16.sp, lineHeight = 20.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    Spacer(Modifier.width(6.dp))
                    ExplicitBadge()
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                track.song.artist,
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        BookmarkButton(saved = saved, onClick = onToggleSave, size = 34.dp)
    }
}

@Composable
private fun TrackRow(
    track: PickerTrack,
    saved: Boolean,
    onOpen: () -> Unit,
    onToggleSave: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "Choose ${track.song.title}", onClick = onOpen)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = track.song.artwork,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    track.song.title,
                    style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                    color = LatentColors.Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    Spacer(Modifier.width(6.dp))
                    ExplicitBadge()
                }
            }
            Spacer(Modifier.height(1.dp))
            Text(
                track.song.artist,
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        BookmarkButton(saved = saved, onClick = onToggleSave, size = 40.dp)
    }
}

@Composable
private fun Artwork(url: String?, modifier: Modifier = Modifier) {
    Box(
        modifier.background(LatentColors.Control),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "♫",
            style = LatentTypography.sansSemibold.copy(fontSize = 18.sp),
            color = LatentColors.Text3.copy(alpha = 0.7f),
        )
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun ExplicitBadge() {
    Box(
        Modifier
            .size(15.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(LatentColors.Text3.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "E",
            style = LatentTypography.sansSemibold.copy(fontSize = 9.sp, lineHeight = 10.sp),
            color = LatentColors.Paper,
        )
    }
}

@Composable
private fun BookmarkButton(
    saved: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val label = if (saved) "Remove from Saved" else "Save song"
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        BookmarkGlyph(
            saved = saved,
            tint = if (saved) LatentColors.Paper else LatentColors.Text2,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun BookmarkGlyph(saved: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.2f, h * 0.13f)
            lineTo(w * 0.8f, h * 0.13f)
            lineTo(w * 0.8f, h * 0.88f)
            lineTo(w * 0.5f, h * 0.67f)
            lineTo(w * 0.2f, h * 0.88f)
            close()
        }
        if (saved) {
            drawPath(path, color = tint)
        } else {
            drawPath(
                path,
                color = tint,
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
private fun RoundIconButton(
    onClick: () -> Unit,
    background: Color,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun LoadingState(showFeatured: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.padding(top = 4.dp)) {
        if (showFeatured) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(LatentColors.Control),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = LatentColors.Paper,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
        }
        repeat(if (showFeatured) 5 else 6) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LatentColors.Control),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Box(
                        Modifier
                            .fillMaxWidth(0.62f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(50))
                            .background(LatentColors.Control),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth(0.42f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(LatentColors.Control.copy(alpha = 0.7f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorState(
    title: String,
    subtitle: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.padding(horizontal = 12.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            title,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(LatentColors.Paper)
                .clickable(role = Role.Button, onClick = onRetry)
                .padding(horizontal = 20.dp, vertical = 9.dp),
        ) {
            Text(
                "Try again",
                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                color = LatentColors.Ink,
            )
        }
    }
}

@Composable
private fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.padding(horizontal = 12.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            title,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = LatentTypography.sans.copy(fontSize = 13.sp),
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PickerStepTwo(
    track: PickerTrack,
    current: Song?,
    saved: Boolean,
    onToggleSaved: () -> Unit,
    onBack: () -> Unit,
    onConfirm: (ClipWindow) -> Unit,
    modifier: Modifier = Modifier,
) {
    var window by remember(track.key) {
        mutableStateOf(initialClipWindow(track.song, current))
    }
    var lengthChoiceSec by remember(track.key) { mutableStateOf(window.lengthSec) }
    var previewRestartToken by remember(track.key) { mutableStateOf(0) }
    val canPlay = track.song.hasPlayablePreview()
    var playing by remember(track.key) { mutableStateOf(canPlay) }
    var progress by remember(track.key) { mutableStateOf(0f) }
    val waveformId = track.song.id.ifBlank { track.song.preview.orEmpty() }
    val waveform = remember(waveformId) { waveformFor(waveformId) }
    val restartPreview = {
        if (canPlay) playing = true
        previewRestartToken++
    }

    SongWindowPreview(
        song = track.song,
        window = window,
        playing = playing && canPlay,
        restartToken = previewRestartToken,
        onDurationKnown = { duration ->
            if (duration.isFinite() && duration > 0.5 && abs(duration - window.durationSec) > 0.05) {
                window = window.withDuration(duration)
            }
        },
        onProgress = { progress = it },
    )

    Column(
        modifier.padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(
                onClick = onBack,
                background = LatentColors.Control,
                label = "Back to song list",
                size = 40.dp,
            ) {
                Icon(
                    imageVector = NativeIcons.ChevronRight,
                    contentDescription = null,
                    tint = LatentColors.Paper,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(180f),
                )
            }
            Spacer(Modifier.weight(1f))
            RoundIconButton(
                onClick = { onConfirm(window) },
                background = LatentColors.Paper,
                label = "Use this song",
                size = 40.dp,
            ) {
                Icon(
                    imageVector = NativeIcons.Check,
                    contentDescription = null,
                    tint = LatentColors.Ink,
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Artwork(
            url = track.song.artwork,
            modifier = Modifier
                .size(168.dp)
                .clip(RoundedCornerShape(22.dp)),
        )
        Spacer(Modifier.height(14.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                track.song.title,
                style = LatentTypography.sansSemibold.copy(fontSize = 18.sp, lineHeight = 23.sp),
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(4.dp))
            BookmarkButton(saved = saved, onClick = onToggleSaved, size = 32.dp)
        }
        Text(
            track.song.artist,
            style = LatentTypography.sans.copy(fontSize = 14.sp),
            color = LatentColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Cycle clip length",
                    ) {
                        val nextLength = nextClipLength(lengthChoiceSec)
                        lengthChoiceSec = nextLength
                        window = window.withLength(nextLength)
                        restartPreview()
                    }
                    .semantics { contentDescription = "Clip length ${window.lengthRoundedSec} seconds" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${window.lengthRoundedSec}",
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = LatentColors.Paper,
                )
            }
            Spacer(Modifier.width(12.dp))
            Canvas(
                Modifier
                    .weight(1f)
                    .height(4.dp),
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = LatentColors.Control, cornerRadius = radius)
                val filled = size.width * progress.coerceIn(0f, 1f)
                if (filled > 0f) {
                    drawRoundRect(
                        color = LatentColors.Paper,
                        size = Size(filled, size.height),
                        cornerRadius = radius,
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            RoundIconButton(
                onClick = { if (canPlay) playing = !playing },
                background = LatentColors.Paper,
                label = if (playing) "Pause preview" else "Play preview",
                size = 44.dp,
                modifier = Modifier.alpha(if (canPlay) 1f else 0.4f),
            ) {
                Icon(
                    imageVector = if (playing) NativeIcons.Pause else NativeIcons.Play,
                    contentDescription = null,
                    tint = LatentColors.Ink,
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        WaveformSelector(
            window = window,
            progress = if (canPlay) progress else 0f,
            waveform = waveform,
            onWindowChange = { updated ->
                window = updated
                lengthChoiceSec = updated.lengthSec
            },
            onScrubEnd = { restartPreview() },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Only Apple Music’s 30-second preview plays here, not the full song.",
            style = LatentTypography.sans.copy(fontSize = 12.sp, lineHeight = 17.sp),
            color = LatentColors.Text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun WaveformSelector(
    window: ClipWindow,
    progress: Float,
    waveform: List<Float>,
    onWindowChange: (ClipWindow) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val handleTouchPx = with(density) { 26.dp.toPx() }
    val latestWindow by rememberUpdatedState(window)
    val latestOnWindowChange by rememberUpdatedState(onWindowChange)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)

    BoxWithConstraints(
        modifier
            .height(88.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(LatentColors.Control)
            .semantics {
                contentDescription =
                    "Preview selection from ${"%.1f".format(window.startSec)} to ${"%.1f".format(window.endSec)} seconds"
            },
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val currentWindow = window
        val duration = currentWindow.durationSec.coerceAtLeast(0.001)
        val startPx = (currentWindow.startSec / duration).toFloat() * widthPx
        val endPx = ((currentWindow.startSec + currentWindow.lengthSec) / duration).toFloat() * widthPx
        val selectionWidth = (endPx - startPx).coerceAtLeast(1f)

        Canvas(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .pointerInput(widthPx) {
                    if (widthPx <= 0f) return@pointerInput
                    detectTapGestures { offset ->
                        val base = latestWindow
                        val duration = base.durationSec.coerceAtLeast(0.001)
                        val tappedSec = (offset.x / widthPx).toDouble() * duration
                        val updated = clampClipWindow(tappedSec, base.lengthSec, base.durationSec)
                        if (updated != base) latestOnWindowChange(updated)
                        latestOnScrubEnd()
                    }
                }
                .pointerInput(widthPx) {
                    if (widthPx <= 0f) return@pointerInput
                    var target = DragTarget.None
                    var dragWindow: ClipWindow? = null

                    fun pxPerSec(base: ClipWindow): Float =
                        widthPx / base.durationSec.coerceAtLeast(0.001).toFloat()

                    detectDragGestures(
                        onDragStart = { offset ->
                            val base = latestWindow
                            val scale = pxPerSec(base)
                            val handleStartX = base.startSec.toFloat() * scale
                            val handleEndX = base.endSec.toFloat() * scale
                            val distStart = abs(offset.x - handleStartX)
                            val distEnd = abs(offset.x - handleEndX)
                            val inside = offset.x in handleStartX..handleEndX
                            target = when {
                                distStart <= handleTouchPx && distStart <= distEnd -> DragTarget.Start
                                distEnd <= handleTouchPx -> DragTarget.End
                                inside -> DragTarget.Move
                                distStart <= distEnd -> DragTarget.Start
                                else -> DragTarget.End
                            }
                            dragWindow = base
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val base = dragWindow ?: latestWindow
                            val scale = pxPerSec(base)
                            if (scale > 0f) {
                                val deltaSec = (dragAmount.x / scale).toDouble()
                                val updated = when (target) {
                                    DragTarget.Start -> base.resizeStart(base.startSec + deltaSec)
                                    DragTarget.End -> base.resizeEnd(base.endSec + deltaSec)
                                    DragTarget.Move -> base.shiftedBy(deltaSec)
                                    DragTarget.None -> base
                                }
                                if (updated != base) {
                                    dragWindow = updated
                                    latestOnWindowChange(updated)
                                }
                            }
                        },
                        onDragEnd = {
                            target = DragTarget.None
                            dragWindow = null
                            latestOnScrubEnd()
                        },
                        onDragCancel = {
                            target = DragTarget.None
                            dragWindow = null
                            latestOnScrubEnd()
                        },
                    )
                },
        ) {
            val bars = waveform
            if (bars.isEmpty()) return@Canvas
            val slot = size.width / bars.size
            val barWidth = (slot * 0.55f).coerceAtLeast(1.2f)
            val verticalPad = 15.dp.toPx()
            val maxBarHeight = (size.height - verticalPad * 2f).coerceAtLeast(4.dp.toPx())
            val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

            fun drawBars(color: Color) {
                bars.forEachIndexed { index, amplitude ->
                    val barHeight = (maxBarHeight * amplitude).coerceAtLeast(3.dp.toPx())
                    val left = slot * index + (slot - barWidth) / 2f
                    val top = (size.height - barHeight) / 2f
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(barWidth, barHeight),
                        cornerRadius = corner,
                    )
                }
            }

            drawBars(LatentColors.Text3.copy(alpha = 0.55f))
            clipRect(left = startPx, top = 0f, right = endPx, bottom = size.height) {
                drawRect(
                    color = Color.White.copy(alpha = 0.045f),
                    topLeft = Offset(startPx, 0f),
                    size = Size(selectionWidth, size.height),
                )
                drawBars(LatentColors.Paper)
            }

            val playX = startPx + selectionWidth * progress.coerceIn(0f, 1f)
            drawLine(
                color = LatentColors.Accent,
                start = Offset(playX, 6.dp.toPx()),
                end = Offset(playX, size.height - 6.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )

            val borderWidth = 2.dp.toPx()
            val inset = borderWidth / 2f
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(startPx + inset, inset),
                size = Size((selectionWidth - borderWidth).coerceAtLeast(0f), size.height - borderWidth),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                style = Stroke(width = borderWidth),
            )

            val handleWidth = 5.dp.toPx()
            val handleHeight = 32.dp.toPx()
            val handleTop = (size.height - handleHeight) / 2f
            val handleCorner = CornerRadius(handleWidth / 2f, handleWidth / 2f)
            val handleInset = 5.dp.toPx()
            val maxLeft = (endPx - handleInset - handleWidth).coerceAtLeast(startPx)
            val leftHandleX = (startPx + handleInset).coerceIn(startPx, maxLeft)
            val rightHandleX = (endPx - handleInset - handleWidth).coerceAtLeast(leftHandleX)
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(leftHandleX, handleTop),
                size = Size(handleWidth, handleHeight),
                cornerRadius = handleCorner,
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(rightHandleX, handleTop),
                size = Size(handleWidth, handleHeight),
                cornerRadius = handleCorner,
            )
        }
    }
}
