package com.blatant.latent.data

import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.SessionRow
import com.blatant.latent.data.remote.Supabase
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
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
import kotlinx.coroutines.flow.map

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

    /** Posted sessions on this account, except posts in Recently deleted. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sessions: Flow<List<Session>> =
        combine(
            Supabase.userId.flatMapLatest { owner -> dao.observeFor(owner) },
            Prefs.deletedSessions,
        ) { rows, gone ->
            DraftRules.posted(rows.filter { it.id !in gone }.map { it.toDomain() })
        }

    /** Unposted local drafts for this phone, newest first. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val drafts: Flow<List<Session>> =
        combine(
            Supabase.userId.flatMapLatest { owner -> dao.observeDrafts(owner) },
            Prefs.deletedSessions,
        ) { rows, gone ->
            DraftRules.visibleDrafts(rows.filter { it.id !in gone }.map { it.toDomain() })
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
        // Drafts stay off the push queue until posting flips isDraft to false.
        // Added photos are mutated only through addPhoto/removePhoto; an ordinary
        // detail save preserves the row's latest photo list even if the caller's
        // Session snapshot is slightly stale (debounced caption edits, posting).
        localMediaWriteMutex.withLock {
            db.withTransaction {
                val existing = dao.byId(session.id)
                val row = session.toRow(ownerId = Supabase.currentOwnerId(), dirty = !session.isDraft)
                dao.upsert(
                    if (existing != null) row.copy(photosJson = existing.photosJson) else row,
                )
            }
        }
        // The daily reminder measures its gap from here; a new session also
        // un-stops the "we'll stop these for now" reminders.
        Prefs.bumpLastSessionSec(session.startedAtSec)
    }

    private suspend fun editableRow(sessionId: String): SessionRow? {
        val owner = Supabase.currentOwnerId()
        return dao.byIdFor(sessionId, owner)
            ?: dao.byId(sessionId)?.takeIf { it.ownerId == null && it.draft }
    }

    /**
     * Copies [source] into app-private storage and attaches it to the session's
     * local photo list. Persists immediately so drafts survive process death,
     * and returns the refreshed [Session] (its [Session.media] carries the new
     * local slide for the editor/preview carousel).
     */
    suspend fun addPhoto(context: Context, sessionId: String, source: Uri): Result<Session> =
        runCatching {
            editableRow(sessionId) ?: error("This session isn't on this phone.")
            val imported = SessionPhotos.importFromUri(context, sessionId, source).getOrThrow()
            addImportedPhoto(sessionId, imported)
        }

    /** File-URI convenience for a camera capture staged with SessionPhotos.cameraCaptureFile. */
    suspend fun addPhoto(context: Context, sessionId: String, source: java.io.File): Result<Session> =
        addPhoto(context, sessionId, Uri.fromFile(source))

    /** Bitmap convenience for preview-style camera launchers. */
    suspend fun addPhotoBitmap(context: Context, sessionId: String, bitmap: Bitmap): Result<Session> =
        runCatching {
            editableRow(sessionId) ?: error("This session isn't on this phone.")
            val imported = SessionPhotos.importBitmap(context, sessionId, bitmap).getOrThrow()
            addImportedPhoto(sessionId, imported)
        }

    private suspend fun addImportedPhoto(sessionId: String, imported: PostMedia): Session {
        val updatedRow = try {
            localMediaWriteMutex.withLock {
                db.withTransaction {
                    val row = dao.byId(sessionId) ?: error("This session isn't on this phone.")
                    val current = SessionPhotos.decodeLocalPhotos(row.photosJson)
                    val positioned = imported.copy(position = SessionPhotos.nextPosition(current))
                    val json = SessionPhotos.encodeLocalPhotos(current + positioned)
                    dao.updatePhotosJson(sessionId, json)
                    row.copy(photosJson = json)
                }
            }
        } catch (t: Throwable) {
            SessionPhotos.deleteLocalFile(imported)
            throw t
        }
        return updatedRow.toDomain()
    }

    /**
     * Removes one added photo from the session and deletes its private file.
     * Idempotent: an unknown/already-removed id returns the current session.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun removePhoto(context: Context, sessionId: String, photoId: String): Result<Session> =
        removePhoto(sessionId, photoId)

    suspend fun removePhoto(sessionId: String, photoId: String): Result<Session> =
        runCatching {
            editableRow(sessionId) ?: error("This session isn't on this phone.")
            var removed: PostMedia? = null
            val updatedRow = localMediaWriteMutex.withLock {
                db.withTransaction {
                    val row = dao.byId(sessionId) ?: error("This session isn't on this phone.")
                    val current = SessionPhotos.decodeLocalPhotos(row.photosJson)
                    val target = current.firstOrNull { it.id == photoId }
                    if (target == null) {
                        row
                    } else {
                        removed = target
                        val remaining = current.filterNot { it.id == photoId }
                        val json = SessionPhotos.encodeLocalPhotos(remaining)
                        dao.updatePhotosJson(sessionId, json)
                        row.copy(photosJson = json)
                    }
                }
            }
            removed?.let(SessionPhotos::deleteLocalFile)
            updatedRow.toDomain()
        }

    /** Only this account's sessions open; another account's id reads as missing. */
    suspend fun get(id: String): Session? =
        (dao.byIdFor(id, Supabase.currentOwnerId())
            ?: dao.byId(id)?.takeIf { it.ownerId == null && it.draft })?.toDomain()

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
     * Cloud -> device history. Fetches the signed-in account's own sessions
     * (private and unpublished included) and inserts the ones this device has
     * no row for. Existing rows — including local drafts — are never touched,
     * so local media paths, unsynced edits and unposted drafts survive. New rows
     * get signed poster URLs, and rows that only exist in the cloud are
     * re-signed on every call because the links expire after 15 minutes. Returns
     * how many rows were inserted.
     */
    suspend fun syncOwnHistory(): Int {
        if (!Supabase.enabled) return 0
        val me = Supabase.currentOwnerId() ?: return 0
        return syncMutex.withLock {
            var inserted = 0
            var from = 0L
            while (true) {
                val page = Supabase.client.from("sessions")
                    .select(Columns.raw(HISTORY_COLUMNS)) {
                        filter { eq("owner_id", me) }
                        order("started_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                        order("id", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                        range(from, from + HISTORY_PAGE - 1)
                    }.decodeList<JsonObject>()
                if (page.isEmpty()) break
                val have = page.map { it.string("id").orEmpty() }.chunked(500)
                    .flatMap { dao.existingIds(it) }.toSet()
                for (o in page) {
                    val id = o.string("id") ?: continue
                    // Local rows (drafts included) are protected from being overwritten.
                    if (!DraftRules.shouldInsertHistoryRow(have, id)) continue
                    val started = o.epochSec("started_at") ?: continue
                    val tag = o.arrayOf("session_tags")
                        .mapNotNull { t -> t.string("label")?.takeIf(String::isNotBlank)?.let { it to (t.long("seconds") ?: 0L) } }
                        .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
                        .firstOrNull()?.first
                        ?: ((o["work_type"] as? JsonObject)
                            ?: (o["work_type"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull() as? JsonObject)
                            ?.string("label")
                    ((o["work_type"] as? JsonObject)
                        ?: (o["work_type"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull() as? JsonObject)
                        ?.let { wt -> TagColors.observe(me, wt.string("label"), TagStyles.colorArgb(wt["color"])) }
                    dao.upsert(SessionRow(
                        id = id, ownerId = me, startedAtSec = started,
                        durationSec = o.long("duration_secs") ?: 0L,
                        endedAtSec = o.epochSec("ended_at"),
                        tag = tag, note = o.string("note"),
                        privacy = Privacy.fromWire(o.string("visibility")),
                        videoLocalPath = null, videoRemoteUrl = null,
                        thumbnailLocalPath = null, thumbnailRemoteUrl = null,
                        kudosCount = 0, commentCount = 0,
                        sharedAtSec = o.epochSec("feed_published_at"),
                        songJson = (o["song"] as? JsonObject)?.toString(),
                        dirty = false,
                    ))
                    inserted++
                }
                if (page.size < HISTORY_PAGE) break
                from += HISTORY_PAGE
            }
            runCatching { signCloudOnly(me) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it
                    Log.w("SessionRepository", "poster signing failed", it) }
            inserted
        }
    }

    /** Fills (and refreshes) the signed poster/clip URLs of rows that have no local media. */
    private suspend fun signCloudOnly(me: String) {
        val rows = dao.cloudOnlyFor(me, 300)
        for (batch in rows.chunked(100)) {
            val media = Supabase.client.from("media")
                .select(Columns.raw("id, session_id, kind, position")) {
                    filter { isIn("session_id", batch.map { it.id }) }
                    limit(500)
                }.decodeList<JsonObject>()
            val bySession = media.groupBy { it.string("session_id").orEmpty() }
            fun JsonObject.pos() = long("position") ?: Long.MAX_VALUE
            val chosen = batch.associate { r ->
                val m = bySession[r.id].orEmpty()
                r.id to (m.filter { it.string("kind") == "timelapse" }.minByOrNull { it.pos() }
                    to m.filter { it.string("kind") == "image" }.minByOrNull { it.pos() })
            }
            val signed = com.blatant.latent.data.remote.MediaUrls.signed(
                chosen.values.flatMap { (v, c) -> listOfNotNull(v?.string("id"), c?.string("id")) })
            for (r in batch) {
                val (v, c) = chosen[r.id] ?: continue
                val vs = v?.string("id")?.let { signed[it] }
                val cs = c?.string("id")?.let { signed[it] }
                val thumb = cs?.thumbnail ?: vs?.thumbnail
                if (vs?.playback == null && thumb == null) continue
                dao.setRemoteUrls(r.id, vs?.playback, thumb)
            }
        }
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
            pushDirtyRows(
                rows = dao.dirtyRowsFor(me),
                isPushable = { DraftRules.pushable(it.draft) },
                push = { row -> push(me, row) },
                markClean = { row ->
                    // Only clear the flag if this exact snapshot is still current:
                    // an edit saved while the network call ran must stay dirty.
                    db.withTransaction {
                        if (dao.byId(row.id) == row) dao.markClean(row.id)
                    }
                },
                onFailure = { row, e ->
                    Log.w("SessionRepository", "push ${row.id} failed", e)
                },
            )
        }
    }

    private suspend fun push(me: String, row: SessionRow) {
        val workTypeId = row.tag?.takeIf { it.isNotBlank() }?.let { workTypeId(me, it) }
        val endSec = row.endedAtSec ?: (row.startedAtSec + row.durationSec)
        val endIso = Instant.ofEpochSecond(endSec).toString()
        val shared = row.privacy != Privacy.Private
        val publishedIso = Instant.ofEpochSecond(row.sharedAtSec ?: endSec).toString()
        // Native order (issue #5): save private first, attach post_card, then publish
        // with set_session_audience_v3. If the RPCs refuse, fall back to the old upsert
        // so a post is never lost; both paths sync post_card.song via [SessionPushFlow].
        // A null song is skipped there: local null may be legacy/incomplete data,
        // not an explicit removal, so an existing server song is preserved.
        val savePayload = buildJsonObject {
            put("p_session_id", row.id)
            put("p_started_at", Instant.ofEpochSecond(row.startedAtSec).toString())
            put("p_ended_at", endIso)
            put("p_duration_secs", row.durationSec)
            put("p_note", row.note?.takeIf { it.isNotBlank() })
            put("p_aim", null as String?)
            put("p_work_type_id", workTypeId)
            put("p_capture_mode", if (row.videoLocalPath != null) "timelapse" else null)
            put("p_time_zone", ZoneId.systemDefault().id)
            put("p_visibility", "private")
            put("p_friend_ids", kotlinx.serialization.json.JsonArray(emptyList()))
            put("p_audience_group_ids", kotlinx.serialization.json.JsonArray(emptyList()))
            put("p_tag_shares", kotlinx.serialization.json.JsonArray(emptyList()))
            put("p_feed_published_at", null as String?)
        }
        val publishPayload = buildJsonObject {
            put("p_session_id", row.id)
            put("p_visibility", row.privacy.wire)
            put("p_friend_ids", kotlinx.serialization.json.JsonArray(emptyList()))
            put("p_audience_group_ids", kotlinx.serialization.json.JsonArray(emptyList()))
            put("p_feed_published_at", publishedIso)
            put("p_touch_feed_published_at", true)
        }
        val fallbackPayload = buildJsonObject {
            put("id", row.id)
            put("owner_id", me)
            put("work_type_id", workTypeId)
            put("started_at", Instant.ofEpochSecond(row.startedAtSec).toString())
            put("ended_at", endIso)
            put("duration_secs", row.durationSec)
            put("visibility", row.privacy.wire)
            put("note", row.note?.takeIf { it.isNotBlank() })
            put("capture_mode", if (row.videoLocalPath != null) "timelapse" else null)
            put("time_zone", ZoneId.systemDefault().id)
            put("feed_published_at", if (shared) publishedIso else null)
        }
        SessionPushFlow.push(
            remote = SupabaseSessionPushRemote(
                postCardSongSync = PostCardSongSync(SupabasePostCardStore),
            ),
            sessionId = row.id,
            ownerId = me,
            savePayload = savePayload,
            publishPayload = publishPayload,
            fallbackPayload = fallbackPayload,
            shared = shared,
            song = Song.parse(row.songJson),
            tag = row.tag,
            durationSec = row.durationSec,
            onRpcFailure = { e ->
                Log.w("SessionRepository", "native save RPCs failed for ${row.id}, falling back", e)
            },
        )
    }

    /** Your tag is a row in work_types; find it by label, or make it. */
    private suspend fun workTypeId(me: String, label: String): String {
        syncWorkTypeCache()
        workTypes[label]?.let { return it }
        val table = Supabase.client.from("work_types")
        val found = table.select(Columns.raw("id, color")) {
            filter { eq("owner_id", me); eq("label", label) }
            limit(1)
        }.decodeList<JsonObject>().firstOrNull()
        found?.let { TagColors.observe(me, label, TagStyles.colorArgb(it["color"])) }
        val id = found?.get("id")?.jsonPrimitive?.content
            ?: table.insert(buildJsonObject {
                put("owner_id", me)
                put("label", label)
            }) { select(Columns.raw("id")) }.decodeSingle<JsonObject>()["id"]?.jsonPrimitive?.content ?: error("work_type id missing")
        workTypes[label] = id
        return id
    }

    private val workTypes = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var workTypesGeneration = -1L

    /** Whose id [workTypes] was filled for, so it is never reused across accounts. */
    private var pushOwner: String? = null

    private fun syncWorkTypeCache() {
        val generation = workTypeGeneration.get()
        if (generation != workTypesGeneration) {
            workTypes.clear()
            workTypesGeneration = generation
        }
    }

    /**
     * Removes the timelapse and poster this row kept on disk. Without this the
     * "deleted for good" promise only shrinks the database and the videos sit
     * in internal storage forever.
     */
    private fun deleteLocalMedia(row: SessionRow) {
        listOfNotNull(row.videoLocalPath, row.thumbnailLocalPath).forEach { path ->
            runCatching { File(path).delete() }
        }
        SessionPhotos.decodeLocalPhotos(row.photosJson).forEach(SessionPhotos::deleteLocalFile)
    }

    private fun SessionRow.toDomain() = Session(
        id = id,
        startedAtSec = startedAtSec,
        durationSec = durationSec,
        endedAtSec = endedAtSec,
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
        isDraft = draft,
        song = Song.parse(songJson),
        media = SessionPhotos.localMediaSlides(
            sessionId = id,
            videoLocalPath = videoLocalPath,
            videoRemoteUrl = videoRemoteUrl,
            thumbnailRemoteUrl = thumbnailRemoteUrl,
            photos = SessionPhotos.decodeLocalPhotos(photosJson),
        ),
    )

    private fun Session.toRow(ownerId: String?, dirty: Boolean) = SessionRow(
        id = id,
        ownerId = ownerId,
        startedAtSec = startedAtSec,
        durationSec = durationSec,
        endedAtSec = endedAtSec,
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
        draft = isDraft,
        songJson = song?.toJson()?.toString(),
        photosJson = SessionPhotos.encodeLocalPhotos(media),
        dirty = dirty,
    )

    companion object {
        const val DELETED_KEEP_DAYS = 30L
        /** Serialises local photo row writes with ordinary saves inside this process. */
        private val localMediaWriteMutex = kotlinx.coroutines.sync.Mutex()
        private const val HISTORY_PAGE = 500L
        private const val HISTORY_COLUMNS =
            "id, owner_id, started_at, ended_at, duration_secs, visibility, feed_published_at, note, " +
                "song:post_card->song, work_type:work_types(label, color), session_tags(label, seconds, sort_order)"
        /** Launch, sign-in and the profile all call syncOwnHistory; one at a time. */
        private val syncMutex = kotlinx.coroutines.sync.Mutex()
        private val workTypeGeneration = java.util.concurrent.atomic.AtomicLong(0L)

        /** Drops every cached label -> work_type id after tags are renamed or deleted. */
        fun invalidateWorkTypeCache() {
            workTypeGeneration.incrementAndGet()
        }
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

private fun JsonObject.long(key: String): Long? = string(key)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

private fun JsonObject.arrayOf(key: String): List<JsonObject> =
    (this[key] as? kotlinx.serialization.json.JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

/** ISO-8601 (or epoch) timestamp to epoch seconds. */
private fun JsonObject.epochSec(key: String): Long? {
    val s = string(key) ?: return null
    s.toLongOrNull()?.let { return if (it > 100_000_000_000L) it / 1000 else it }
    return runCatching { java.time.OffsetDateTime.parse(s.replace(' ', 'T')).toEpochSecond() }.getOrNull()
        ?: runCatching { Instant.parse(s).epochSecond }.getOrNull()
}

/**
 * `sessions.post_card` behind the CAS in [PostCardSongSync]. The read returns
 * the blob as stored; the write filters on that exact blob (or SQL NULL), so a
 * concurrent layout edit makes the write match nothing and forces a re-merge.
 *
 * PostgREST compares `post_card` (jsonb) by parsed value, so the compact JSON
 * string from [JsonObject.toString] matches the stored object regardless of
 * key order/whitespace; NULL uses the same PostgREST `IS` filter used elsewhere.
 */
private object SupabasePostCardStore : PostCardStore {
    override suspend fun read(sessionId: String, ownerId: String): PostCardSnapshot? {
        val rows = Supabase.client.from("sessions")
            .select(Columns.raw("post_card")) {
                filter { eq("id", sessionId); eq("owner_id", ownerId) }
                limit(1)
            }
            .decodeList<JsonObject>()
        val row = rows.firstOrNull() ?: return null
        return PostCardSnapshot(row["post_card"] as? JsonObject)
    }

    override suspend fun compareAndSet(
        sessionId: String,
        ownerId: String,
        expected: JsonObject?,
        replacement: JsonObject,
    ): Boolean {
        val updated = Supabase.client.from("sessions").update(buildJsonObject {
            put("post_card", replacement)
        }) {
            select(Columns.raw("id"))
            filter {
                eq("id", sessionId)
                eq("owner_id", ownerId)
                if (expected == null) filter("post_card", FilterOperator.IS, "null")
                else eq("post_card", expected.toString())
            }
        }.decodeList<JsonObject>()
        return updated.isNotEmpty()
    }
}

private class SupabaseSessionPushRemote(
    private val postCardSongSync: PostCardSongSync,
) : SessionPushRemote {
    override suspend fun saveSessionV5(payload: JsonObject) {
        Supabase.client.postgrest.rpc("save_session_v5", payload)
    }

    override suspend fun publish(payload: JsonObject) {
        Supabase.client.postgrest.rpc("set_session_audience_v3", payload)
    }

    override suspend fun upsertFallback(payload: JsonObject) {
        Supabase.client.from("sessions").upsert(payload)
    }

    override suspend fun syncSong(sessionId: String, ownerId: String, song: Song?) {
        if (song == null) return
        postCardSongSync.sync(sessionId, ownerId, song)
    }

    override suspend fun replaceTags(sessionId: String, tag: String?, durationSec: Long) {
        Supabase.client.from("session_tags").delete { filter { eq("session_id", sessionId) } }
        tag?.takeIf { it.isNotBlank() }?.let { label ->
            Supabase.client.from("session_tags").insert(buildJsonObject {
                put("session_id", sessionId)
                put("label", label)
                put("seconds", durationSec)
                put("sort_order", 0)
            })
        }
    }
}
