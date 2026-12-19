package com.blatant.latent.feature.edit

import android.content.Context
import com.blatant.latent.data.Song
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.runCatchingCancellable
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Local bookmark persistence for the song picker's Saved tab. Kept in its own
 * SharedPreferences file so the picker stays self-contained and saved songs are
 * available offline across launches.
 */
internal object SongBookmarksStore {
    private const val PREFS_NAME = "latent_song_picker_bookmarks"
    private const val KEY = "saved_songs_v1"

    fun load(context: Context): List<PickerTrack> = runCatching {
        val raw = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?: return emptyList()
        val array = Json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
        array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val song = Song.fromJson(obj["song"] as? JsonObject) ?: return@mapNotNull null
            val explicit = (obj["explicit"] as? JsonPrimitive)?.booleanOrNull ?: false
            PickerTrack(song = song, explicit = explicit)
        }
    }.getOrDefault(emptyList())

    fun save(context: Context, tracks: List<PickerTrack>) {
        runCatching {
            val array = JsonArray(tracks.map { track ->
                buildJsonObject {
                    put("song", track.song.toJson())
                    put("explicit", track.explicit)
                }
            })
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, array.toString())
                .apply()
        }
    }
}

/**
 * The account's saved songs from `song_saves`, read-only. Android never writes
 * this table: saving/removing a bookmark here only updates local storage.
 */
internal object SongSavesRemote {
    suspend fun load(): List<PickerTrack> {
        if (!Supabase.enabled) return emptyList()
        return runCatchingCancellable {
            withNetworkTimeout {
                Supabase.client.from("song_saves")
                    .select(Columns.raw("song_id, song, saved_at")) {
                        order("saved_at", Order.DESCENDING)
                    }
                    .decodeList<JsonObject>()
                    .mapNotNull { row -> row.toPickerTrack() }
                    .distinctBy { it.key }
            }
        }.getOrDefault(emptyList())
    }

    private fun JsonObject.toPickerTrack(): PickerTrack? {
        val songObject: JsonObject? = when (val raw = this["song"]) {
            is JsonObject -> raw
            is JsonPrimitive -> raw.contentOrNull?.let { text ->
                runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            }
            else -> null
        }
        val parsed = Song.fromJson(songObject) ?: return null
        val rowId = (this["song_id"] as? JsonPrimitive)
            ?.takeIf { it !is kotlinx.serialization.json.JsonNull }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        val song = if (parsed.id.isBlank() && rowId != null) parsed.copy(id = rowId) else parsed
        return PickerTrack(song = song)
    }
}

/** Remote account saves first (already newest first), then local-only bookmarks, no duplicates. */
internal fun mergeSavedTracks(remote: List<PickerTrack>, local: List<PickerTrack>): List<PickerTrack> {
    val seen = HashSet<String>()
    return (remote + local).filter { seen.add(it.key) }
}
