package com.blatant.latent.feature.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.Song
import com.blatant.latent.feature.session.SongAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Public iTunes Search API (the same catalog the iOS picker reads); no auth. */
internal object SongSearch {
    private val client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    suspend fun search(query: String): List<Song> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val req = Request.Builder()
            .url("https://itunes.apple.com/search?term=$q&entity=song&limit=20")
            .build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("search ${r.code}")
            val results = Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["results"] as? JsonArray
            results.orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                val preview = str("previewUrl") ?: return@mapNotNull null
                Song(
                    id = str("trackId").orEmpty(),
                    title = str("trackName") ?: return@mapNotNull null,
                    artist = str("artistName").orEmpty(),
                    preview = preview,
                    artwork = str("artworkUrl100"),
                    link = str("trackViewUrl"),
                    // previews are ~30 s; native defaults to a 15 s window from 1 s in
                    startSec = 1.0,
                    lengthSec = 15.0,
                )
            }
        }
    }
}

/** Bottom sheet: search the catalog, tap a row to hear its window, "Use" to attach it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongPickerSheet(
    current: Song?,
    onPick: (Song?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf<Song?>(null) }

    LaunchedEffect(query) {
        if (query.isBlank()) { results = emptyList(); failed = false; return@LaunchedEffect }
        delay(350) // debounce typing
        loading = true; failed = false
        runCatching { SongSearch.search(query) }
            .onSuccess { results = it }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; failed = true }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        // audio for whichever row is being previewed; released when it changes or the sheet closes
        SongAudio(previewing)
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text("Add a song", style = LatentTypography.serif.copy(fontSize = 26.sp))
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search songs", style = LatentTypography.sans.copy(fontSize = 14.sp), color = LatentColors.Text3) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LatentColors.Accent,
                    unfocusedBorderColor = LatentColors.Border,
                    focusedContainerColor = LatentColors.Control,
                    unfocusedContainerColor = LatentColors.Control,
                    cursorColor = LatentColors.Accent,
                    focusedTextColor = LatentColors.Paper,
                    unfocusedTextColor = LatentColors.Paper,
                ),
                textStyle = LatentTypography.sans.copy(fontSize = 14.sp),
            )
            if (current != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Remove “${current.title}”",
                    Modifier.clip(RoundedCornerShape(50)).background(LatentColors.Control)
                        .clickable { onPick(null) }.padding(horizontal = 12.dp, vertical = 7.dp),
                    style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                    color = LatentColors.Text2,
                )
            }
            Spacer(Modifier.height(8.dp))
            when {
                loading && results.isEmpty() -> Hint("Searching…")
                failed -> Hint("Couldn't reach the music catalog. Check your connection.")
                query.isNotBlank() && results.isEmpty() -> Hint("No songs found.")
                else -> LazyColumn(Modifier.fillMaxWidth().height(380.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(results, key = { it.id + it.preview }) { song ->
                        val on = previewing?.id == song.id
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (on) LatentColors.Control else LatentColors.Surface)
                                .clickable { previewing = if (on) null else song }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                song.artwork, contentDescription = null,
                                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(LatentColors.Control),
                                contentScale = ContentScale.Crop,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(song.title, style = LatentTypography.sansSemibold.copy(fontSize = 14.sp), color = LatentColors.Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artist, style = LatentTypography.sans.copy(fontSize = 12.sp), color = LatentColors.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Use",
                                Modifier.clip(RoundedCornerShape(50)).background(LatentColors.Accent)
                                    .clickable { onPick(song) }.padding(horizontal = 14.dp, vertical = 7.dp),
                                style = LatentTypography.sansSemibold.copy(fontSize = 13.sp),
                                color = LatentColors.OnAccent,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
        Text(text, style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Text3)
    }
}
