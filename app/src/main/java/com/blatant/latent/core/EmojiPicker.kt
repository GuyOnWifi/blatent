package com.blatant.latent.core

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The iPhone's CLDR emoji list (assets/EmojiCatalog.json): parallel arrays of
 * emoji, group index, English names and keywords. Skin-tone variants (those
 * with a parent) are dropped, and so is anything this device's font can't draw.
 */
object EmojiCatalog {
    class Entry(val emoji: String, val group: Int, val search: String)
    class Catalog(val groups: List<String>, val entries: List<Entry>)

    private val lock = Mutex()
    @Volatile private var cached: Catalog? = null

    suspend fun load(context: Context): Catalog = cached ?: lock.withLock {
        cached ?: withContext(Dispatchers.IO) {
            val json = JSONObject(context.assets.open("EmojiCatalog.json").bufferedReader().use { it.readText() })
            val emoji = json.getJSONArray("emoji")
            val group = json.getJSONArray("group")
            val parent = json.getJSONArray("parent")
            val names = json.getJSONObject("names").getJSONArray("en")
            val keywords = json.getJSONObject("keywords").getJSONArray("en")
            val groupsJson = json.getJSONArray("groups")
            val paint = Paint()
            val entries = ArrayList<Entry>(emoji.length())
            for (i in 0 until emoji.length()) {
                if (parent.optInt(i, -1) != -1) continue
                val e = emoji.getString(i)
                if (!paint.hasGlyph(e)) continue
                val search = (names.optString(i) + "|" + keywords.optString(i)).lowercase()
                entries += Entry(e, group.getInt(i), search)
            }
            Catalog(List(groupsJson.length()) { groupsJson.getString(it) }, entries)
        }.also { cached = it }
    }
}

/**
 * Emoji grid in a dialog: search on top, CLDR group tabs, then the grid.
 * [onPick] gets the emoji, or null for "no emoji".
 */
@Composable
fun EmojiPickerDialog(onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // A missing or corrupt asset must not take the dialog (and the tag screen
    // behind it) down: show a line and let the user close it.
    var failed by remember { mutableStateOf(false) }
    val catalog by produceState<EmojiCatalog.Catalog?>(null) {
        value = runCatching { EmojiCatalog.load(context) }
            .onFailure { failed = true }
            .getOrNull()
    }
    var query by remember { mutableStateOf("") }
    var group by remember { mutableIntStateOf(0) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(LatentColors.Surface)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pick an emoji", style = LatentTypography.serif.copy(fontSize = 24.sp), color = LatentColors.Paper, modifier = Modifier.weight(1f))
                Text(
                    "None",
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Text2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onPick(null) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search", color = LatentColors.Text3) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LatentColors.Accent,
                    unfocusedBorderColor = LatentColors.Border,
                    cursorColor = LatentColors.Accent,
                    focusedTextColor = LatentColors.Paper,
                    unfocusedTextColor = LatentColors.Paper,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (failed) {
                Text(
                    "Emoji aren't available on this build.",
                    style = LatentTypography.sans,
                    color = LatentColors.Text2,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
                return@Column
            }
            val c = catalog
            if (c == null) {
                Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = LatentColors.Accent)
                }
                return@Column
            }
            val q = query.trim().lowercase()
            if (q.isEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    c.groups.forEachIndexed { i, name ->
                        val on = i == group
                        Text(
                            name,
                            style = LatentTypography.sans.copy(fontSize = 13.sp),
                            color = if (on) LatentColors.Ink else LatentColors.Paper,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (on) LatentColors.Paper else LatentColors.Control)
                                .clickable { group = i }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val shown = remember(c, q, group) {
                if (q.isEmpty()) c.entries.filter { it.group == group } else c.entries.filter { q in it.search }
            }
            if (shown.isEmpty()) {
                Text(
                    if (q.isEmpty()) "No emoji in this category."
                    else "No emoji match \"${query.trim()}\".",
                    style = LatentTypography.sans,
                    color = LatentColors.Text2,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                // Cap the grid to the viewport too: a fixed 340dp spills off a
                // landscape phone or a half-opened foldable and clips the picker.
                val viewportCap = (LocalConfiguration.current.screenHeightDp * 0.45f).toInt()
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(44.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = minOf(340, viewportCap).dp),
                ) {
                    items(shown, key = { it.emoji }) { e ->
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPick(e.emoji) },
                            contentAlignment = Alignment.Center,
                        ) { Text(e.emoji, fontSize = 26.sp) }
                    }
                }
            }
        }
    }
}
