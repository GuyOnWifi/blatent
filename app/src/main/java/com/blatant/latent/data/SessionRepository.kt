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
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest

/**
 * Sessions are written to Room first — the phone is the source of truth —
 * then pushed to Supabase when a key, an account and a network are around.
 * "Saved to the cloud, not your camera roll."
 *
 * Rows are scoped to the account that recorded them ([SessionRow.ownerId]), so
 * signing out hides that account's work and signing in as someone else never
 * shows it. A session recorded with nobody signed in has no owner and is only
 * ever uploaded after the person explicitly claims it on the profile page.
 */
class SessionRepository(private val db: AppDatabase) {

    private val dao = db.sessionDao()

    /** Everything you recorded on this account, except posts in Recently deleted. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sessions: Flow<List<Session>> =
        combine(
            Supabase.userId.flatMapLatest { owner -> dao.observeFor(owner) },
            Prefs.deletedSessions,
        ) { rows, gone ->
            rows.filter { it.id !in gone }.map { it.toDomain() }
        }

    /** Posts in Recently deleted, newest deletion first, with when they were deleted. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val recentlyDeleted: Flow<List<Pair<Session, Long>>> =
        combine(
            Supabase.userId.flatMapLatest { owner -> dao.observeFor(owner) },
            Prefs.deletedSessions,
        ) { rows, gone ->
            rows.mapNotNull { r -> gone[r.id]?.let { r.toDomain() to it } }.sortedByDescending { it.second }
        }

    /** Sessions recorded signed out and not yet claimed by an account. */
    val unownedCount: Flow<Int> = dao.observeUnownedCount()

    /** Deleting a tag's posts parks them here for [DELETED_KEEP_DAYS] days. */
    suspend fun moveToRecentlyDeleted(ids: Collection<String>) {
        val now = System.currentTimeMillis() / 1000
        Prefs.editDeletedSessions { cur -> cur + ids.associateWith { now } }
    }

    suspend fun restore(id: String) = Prefs.editDeletedSessions { it - id }

    /** Anything older than 30 days in Recently deleted is gone for good, video included. */
    suspend fun purgeExpired() {
        val cutoff = System.currentTimeMillis() / 1000 - DELETED_KEEP_DAYS * 86_400
        val expired = Prefs.deletedSessions.first().filterValues { it < cutoff }.keys
        if (expired.isEmpty()) return
        dao.byIds(expired.toList()).forEach { deleteLocalMedia(it) }
        expired.forEach { dao.delete(it) }
        Prefs.editDeletedSessions { it - expired }
    }

    /**
     * Writes the row with the account that is signed in right now. Signed out,
     * [SessionRow.ownerId] stays null: the session lives on this device and is
     * never uploaded until someone claims it.
     */
    suspend fun save(session: Session) {
        dao.upsert(session.toRow(ownerId = Supabase.currentOwnerId(), dirty = true))
        // The daily reminder measures its gap from here; a new session also
        // un-stops the "we'll stop these for now" reminders.
        Prefs.bumpLastSessionSec(session.startedAtSec)
    }

    /** Only this account's sessions open; another account's id reads as missing. */
    suspend fun get(id: String): Session? =
        dao.byIdFor(id, Supabase.currentOwnerId())?.toDomain()

    /** Deletes one session for good, local files included. */
    suspend fun delete(id: String) {
        dao.byId(id)?.let { deleteLocalMedia(it) }
        dao.delete(id)
        Prefs.editDeletedSessions { it - id }
    }

    /**
     * Hands the sessions recorded while signed out to the signed-in account and
     * queues them for upload. Returns how many moved (0 while signed out).
     */
    suspend fun claimUnowned(): Int {
        val me = Supabase.currentOwnerId() ?: return 0
        return dao.adoptUnowned(me)
    }

    /**
     * Push every dirty row that belongs to the signed-in account. No-op when
     * there is no key or nobody is signed in. Account-less rows are skipped on
     * purpose: the next person to sign in must not inherit them.
     */
    private val pushMutex = kotlinx.coroutines.sync.Mutex()

    suspend fun pushDirty() {
        if (!Supabase.enabled) return
        // One push at a time: finishAndSave, the launch catch-up and the editor's
        // debounced save all call this, and overlapping pushes could each mark a
        // stale snapshot clean and lose a newer caption/privacy edit.
        pushMutex.withLock {
            val me = Supabase.currentOwnerId() ?: return
            if (me != pushOwner) {
                // work_type ids are per account; never reuse another account's
                workTypes.clear()
                pushOwner = me
            }
            for (row in dao.dirtyRowsFor(me)) {
                try {
                    push(me, row)
                    // Clear only the flag: never upsert the old snapshot over newer edits.
                    dao.markClean(row.id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w("SessionRepository", "push ${row.id} failed", e)
                }
            }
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
            // The caption the iPhone shows under a session. Null when you never wrote one.
            put("note", row.note?.takeIf { it.isNotBlank() })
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
            }) { select(Columns.raw("id")) }.decodeSingle<JsonObject>()["id"]?.jsonPrimitive?.content ?: error("work_type id missing")
        workTypes[label] = id
        return id
    }

    private val workTypes = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Whose id [workTypes] was filled for, so it is never reused across accounts. */
    private var pushOwner: String? = null

    /**
     * Removes the timelapse and poster this row kept on disk. Without this the
     * "deleted for good" promise only shrinks the database and the videos sit
     * in internal storage forever.
     */
    private fun deleteLocalMedia(row: SessionRow) {
        listOfNotNull(row.videoLocalPath, row.thumbnailLocalPath).forEach { path ->
            runCatching { File(path).delete() }
        }
    }

    private fun SessionRow.toDomain() = Session(
        id = id,
        startedAtSec = startedAtSec,
        durationSec = durationSec,
        tag = tag,
        note = note,
        privacy = privacy,
        videoLocalPath = videoLocalPath,
        videoRemoteUrl = videoRemoteUrl,
        thumbnailLocalPath = thumbnailLocalPath,
        thumbnailRemoteUrl = thumbnailRemoteUrl,
        kudosCount = kudosCount,
        commentCount = commentCount,
        sharedAtSec = sharedAtSec,
    )

    private fun Session.toRow(ownerId: String?, dirty: Boolean) = SessionRow(
        id = id,
        ownerId = ownerId,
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

    companion object {
        const val DELETED_KEEP_DAYS = 30L
    }
}
