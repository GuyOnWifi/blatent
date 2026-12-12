package com.blatant.latent.data

import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.SessionRow
import com.blatant.latent.data.remote.Supabase
import android.util.Log
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Sessions are written to Room first — the phone is the source of truth —
 * then pushed to Supabase when a key and a network are around. "Saved to the
 * cloud, not your camera roll."
 */
class SessionRepository(private val db: AppDatabase) {

    val sessions: Flow<List<Session>> =
        db.sessionDao().observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun save(session: Session) {
        db.sessionDao().upsert(session.toRow(dirty = true))
    }

    suspend fun get(id: String): Session? =
        db.sessionDao().byId(id)?.toDomain()

    suspend fun delete(id: String) = db.sessionDao().delete(id)

    /**
     * Push every dirty row to the shared backend. No-op when there is no key.
     * Signed out, rows simply stay dirty and go up after the next sign-in.
     */
    suspend fun pushDirty() {
        if (!Supabase.enabled) return
        val me = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull() ?: return
        for (row in db.sessionDao().dirtyRows()) {
            runCatching { push(me, row) }
                .onSuccess { db.sessionDao().upsert(row.copy(dirty = false)) }
                .onFailure { Log.w("SessionRepository", "push ${row.id} failed", it) }
        }
    }

    private suspend fun push(me: String, row: SessionRow) {
        val workTypeId = row.tag?.takeIf { it.isNotBlank() }?.let { workTypeId(me, it) }
        val endSec = row.startedAtSec + row.durationSec
        Supabase.client.from("sessions").upsert(buildJsonObject {
            put("id", row.id)
            put("owner_id", me)
            put("work_type_id", workTypeId)
            put("started_at", Instant.ofEpochSecond(row.startedAtSec).toString())
            put("ended_at", Instant.ofEpochSecond(endSec).toString())
            put("duration_secs", row.durationSec)
            put("visibility", row.privacy.wire)
            put("capture_mode", if (row.videoLocalPath != null) "timelapse" else null)
            put("time_zone", ZoneId.systemDefault().id)
            // private work stays a draft; anything shared lands in friends' feeds
            put("feed_published_at", if (row.privacy == Privacy.Private) null
                else Instant.ofEpochSecond(row.sharedAtSec ?: endSec).toString())
        })
        Supabase.client.from("session_tags").delete { filter { eq("session_id", row.id) } }
        row.tag?.takeIf { it.isNotBlank() }?.let { label ->
            Supabase.client.from("session_tags").insert(buildJsonObject {
                put("session_id", row.id)
                put("label", label)
                put("seconds", row.durationSec)
                put("sort_order", 0)
            })
        }
    }

    /** Your tag is a row in work_types; find it by label, or make it. */
    private suspend fun workTypeId(me: String, label: String): String {
        workTypes[label]?.let { return it }
        val table = Supabase.client.from("work_types")
        val id = table.select(Columns.raw("id")) {
            filter { eq("owner_id", me); eq("label", label) }
            limit(1)
        }.decodeList<JsonObject>().firstOrNull()?.get("id")?.jsonPrimitive?.content
            ?: table.insert(buildJsonObject {
                put("owner_id", me)
                put("label", label)
            }) { select(Columns.raw("id")) }.decodeSingle<JsonObject>()["id"]!!.jsonPrimitive.content
        workTypes[label] = id
        return id
    }

    private val workTypes = HashMap<String, String>()

    private fun SessionRow.toDomain() = Session(
        id = id,
        startedAtSec = startedAtSec,
        durationSec = durationSec,
        tag = tag,
        privacy = privacy,
        videoLocalPath = videoLocalPath,
        videoRemoteUrl = videoRemoteUrl,
        thumbnailLocalPath = thumbnailLocalPath,
        thumbnailRemoteUrl = thumbnailRemoteUrl,
        kudosCount = kudosCount,
        commentCount = commentCount,
        sharedAtSec = sharedAtSec,
    )

    private fun Session.toRow(dirty: Boolean) = SessionRow(
        id = id,
        startedAtSec = startedAtSec,
        durationSec = durationSec,
        tag = tag,
        privacy = privacy,
        videoLocalPath = videoLocalPath,
        videoRemoteUrl = videoRemoteUrl,
        thumbnailLocalPath = thumbnailLocalPath,
        thumbnailRemoteUrl = thumbnailRemoteUrl,
        kudosCount = kudosCount,
        commentCount = commentCount,
        sharedAtSec = sharedAtSec,
        dirty = dirty,
    )
}
