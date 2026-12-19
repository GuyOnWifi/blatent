package com.blatant.latent.feature.edit

import com.blatant.latent.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** A catalog track: the song payload plus the explicit flag shown as the small "E" badge. */
internal data class PickerTrack(
    val song: Song,
    val explicit: Boolean = false,
) {
    /** Stable identity for lists, bookmarks and selected state. */
    val key: String get() = song.id.ifBlank { song.preview.orEmpty() }
}

private val catalogClient = OkHttpClient.Builder()
    .callTimeout(10, TimeUnit.SECONDS)
    .connectTimeout(6, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()

private suspend fun fetchJson(url: String): JsonObject = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .build()
    catalogClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) error("HTTP ${response.code}")
        val body = response.body?.string()?.takeIf { it.isNotBlank() } ?: error("Empty response")
        Json.parseToJsonElement(body).jsonObject
    }
}

private fun JsonObject.string(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content.takeIf { it.isNotBlank() }
}

private fun hiResArtwork(url: String?): String? =
    url?.replace("100x100bb", "300x300bb")

private fun parseTrack(obj: JsonObject): PickerTrack? {
    val preview = obj.string("previewUrl")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        ?: return null
    val title = obj.string("trackName") ?: return null
    val explicit = obj.string("trackExplicit")?.equals("explicit", ignoreCase = true) == true ||
        obj.string("contentAdvisoryRating")?.equals("explicit", ignoreCase = true) == true
    val song = Song(
        id = obj.string("trackId").orEmpty(),
        title = title,
        artist = obj.string("artistName").orEmpty(),
        preview = preview,
        artwork = hiResArtwork(obj.string("artworkUrl100")),
        link = obj.string("trackViewUrl"),
        startSec = DEFAULT_CLIP_START_SEC,
        lengthSec = DEFAULT_CLIP_LENGTH_SEC,
    )
    return PickerTrack(song = song, explicit = explicit)
}

/**
 * Public iTunes Search API (the same catalog the iOS picker reads); no auth.
 */
internal object SongSearch {
    suspend fun search(query: String): List<PickerTrack> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val root = fetchJson("https://itunes.apple.com/search?term=$q&entity=song&limit=25")
        val results = root["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { element -> (element as? JsonObject)?.let(::parseTrack) }
    }
}

/**
 * Chart feeds for the picker's Recommended and Trending tabs. Apple's public
 * marketing/RSS endpoints carry chart metadata without preview URLs; a batched
 * iTunes lookup fills in previewUrl, artwork and the explicit flag.
 */
internal object AppleMusicCharts {
    private const val RECOMMENDED_URL =
        "https://rss.applemarketingtools.com/api/v2/us/music/most-played/25/songs.json"
    private const val TRENDING_URL =
        "https://itunes.apple.com/us/rss/topsongs/limit=25/json"
    private const val LOOKUP_URL = "https://itunes.apple.com/lookup"

    suspend fun recommended(): List<PickerTrack> =
        loadChart(RECOMMENDED_URL) { marketingChartIds(it) }

    suspend fun trending(): List<PickerTrack> =
        loadChart(TRENDING_URL) { rssChartIds(it) }

    private suspend fun loadChart(
        url: String,
        extractIds: (JsonObject) -> List<String>,
    ): List<PickerTrack> {
        val chart = fetchJson(url)
        val ids = extractIds(chart).distinct()
        if (ids.isEmpty()) return emptyList()
        return lookup(ids)
    }

    /** rss.applemarketingtools.com: feed.results[] with string ids. */
    private fun marketingChartIds(root: JsonObject): List<String> {
        val feed = root["feed"] as? JsonObject ?: return emptyList()
        val results = feed["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            obj.string("id")
        }
    }

    /** Legacy iTunes top-songs RSS: feed.entry (array or single object). */
    private fun rssChartIds(root: JsonObject): List<String> {
        val feed = root["feed"] as? JsonObject ?: return emptyList()
        val entries: List<JsonElement> = when (val entry = feed["entry"]) {
            is JsonArray -> entry
            is JsonObject -> listOf(entry)
            else -> emptyList()
        }
        return entries.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"] as? JsonObject ?: return@mapNotNull null
            val attributes = id["attributes"] as? JsonObject ?: return@mapNotNull null
            attributes.string("im:id")
        }
    }

    /** Batched iTunes lookup, preserving chart order and keeping only playable tracks. */
    private suspend fun lookup(ids: List<String>): List<PickerTrack> {
        val tracksById = HashMap<String, PickerTrack>()
        for (chunk in ids.chunked(100)) {
            val query = URLEncoder.encode(chunk.joinToString(","), "UTF-8")
            val root = fetchJson(
                "$LOOKUP_URL?id=$query&entity=song&country=us&limit=${chunk.size}",
            )
            val results = root["results"] as? JsonArray ?: continue
            for (element in results) {
                val obj = element as? JsonObject ?: continue
                val track = parseTrack(obj) ?: continue
                val id = obj.string("trackId") ?: continue
                tracksById.putIfAbsent(id, track)
            }
        }
        return ids.mapNotNull { tracksById[it] }
    }
}
