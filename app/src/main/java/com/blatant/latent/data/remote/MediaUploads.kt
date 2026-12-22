package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import com.blatant.latent.data.DraftRules
import com.blatant.latent.data.PostMedia
import com.blatant.latent.data.SessionPhotos
import com.blatant.latent.data.local.AppDatabase
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Sends a finished session's clip, poster and added photos to storage so friends
 * can see them.
 *
 * The clip pipeline (the same three steps the iPhone app takes):
 *  1. `POST functions/v1/media-upload-url {session_id}` → presigned R2 PUTs plus
 *     the `storage_key` / `thumbnail_key` the row must carry.
 *  2. PUT the mp4 and the jpg to those URLs (upload bucket `latent-media`).
 *  3. Insert the `media` row so `media-playback-url` can sign it for viewers.
 *
 * The session row itself must already be on the server (the function checks
 * ownership), so this runs after [com.blatant.latent.data.SessionRepository.pushDirty].
 *
 * Added photos reuse the same drop-in representation (`media` row with
 * `kind = 'image'` and a stable `position`). We only use the existing
 * `media-upload-url` request shape — no invented photo fields — and refuse to
 * overwrite a storage key already owned by another row. If the backend rejects
 * an image grant or media row, the upload returns false and the local photo
 * stays on the phone for a later launch's backfill; success is never assumed.
 */
object MediaUploads {

    // Short timeouts for the small JSON/API calls (default 10s read/write).
    private val client = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    // File PUTs share the connection pool but get much longer timeouts so a slow
    // LTE uplink does not trip the default 10s write/read timeout or a short call cap.
    private val uploadClient = client.newBuilder()
        .callTimeout(15, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .readTimeout(2, TimeUnit.MINUTES)
        .build()

    // Object-owned scope: uploads outlive the caller's (Compose) lifecycle. Callers
    // still await the Boolean result, but cancelling the caller does not cancel the work.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = "application/json".toMediaType()

    private data class MediaRow(
        val kind: String?,
        val storageKey: String?,
        val position: Int?,
    )

    private data class UploadGrant(
        val uploadUrl: String,
        val thumbUrl: String?,
        val storageKey: String,
        val thumbKey: String?,
    )

    private fun isImageKind(kind: String?): Boolean = when (kind?.lowercase()) {
        "image", "photo" -> true
        else -> false
    }

    /** Unknown/null kinds stay clip rows, preserving the pre-photo meaning of "any row". */
    private fun isClipKind(kind: String?): Boolean = !isImageKind(kind)

    /**
     * Session ids whose local media is all registered on the server, in one query
     * per chunk of 100 instead of one round trip per local session. The launch
     * backfill uses this to skip everything already uploaded without firing N
     * PostgREST queries at startup. A session with an uploaded clip but still
     * unuploaded added photos is deliberately not reported as done so the
     * backfill calls [upload], which skips the clip and retries only the photos.
     */
    suspend fun uploadedSessionIds(sessionIds: Collection<String>): Set<String> =
        withContext(Dispatchers.IO) {
            if (!Supabase.enabled) return@withContext emptySet()
            val ids = sessionIds.filter { it.isNotBlank() }.distinct()
            if (ids.isEmpty()) return@withContext emptySet()
            runCatching {
                val localRows = runCatching {
                    ids.chunked(500).flatMap { batch ->
                        AppDatabase.instance.sessionDao().byIds(batch)
                    }
                }.getOrDefault(emptyList()).associateBy { it.id }
                val remoteBySession = HashMap<String, MutableList<Pair<String?, Int?>>>()
                ids.chunked(100).forEach { chunk ->
                    val rows = Supabase.client.from("media")
                        .select(Columns.raw("session_id, kind, position")) {
                            filter { isIn("session_id", chunk) }
                            limit(1000)
                        }
                        .decodeList<JsonObject>()
                    for (row in rows) {
                        val sessionId = optString(row, "session_id") ?: continue
                        remoteBySession.getOrPut(sessionId) { mutableListOf() }
                            .add(optString(row, "kind") to optString(row, "position")?.toIntOrNull())
                    }
                }
                ids.filter { id ->
                    val rows = remoteBySession[id].orEmpty()
                    if (rows.isEmpty()) return@filter false
                    val localRow = localRows[id]
                    val localPhotos = SessionPhotos.decodeLocalPhotos(localRow?.photosJson).filter { photo ->
                        val file = SessionPhotos.localFile(photo)
                        file != null && file.exists() && file.length() > 0
                    }
                    // No extra local photos: any media row keeps the old fast-path behaviour.
                    if (localPhotos.isEmpty()) return@filter true
                    val clipNeeded = !localRow?.videoLocalPath.isNullOrBlank()
                    val clipPresent = !clipNeeded || rows.any { isClipKind(it.first) }
                    val imagePositions = rows.filter { isImageKind(it.first) }.mapNotNull { it.second }.toSet()
                    // Some older/iOS image rows may have no position; count those
                    // against local photos without a matching explicit position so
                    // an already-uploaded photo doesn't retry forever.
                    val missingPhotos = localPhotos.count { photo ->
                        photo.position == null || photo.position !in imagePositions
                    }
                    val unpositionedImages = rows.count { isImageKind(it.first) && it.second == null }
                    clipPresent && missingPhotos <= unpositionedImages
                }.toSet()
            }.getOrDefault(emptySet())
        }

    /**
     * Returns true when the clip (if present) and all locally attached photos are
     * up and registered. Best-effort; never throws. [skipAlreadyCheck] is for the
     * launch backfill, which already batch-checked [uploadedSessionIds] for every
     * session it is about to hand over.
     */
    private val uploadLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    suspend fun upload(
        sessionId: String,
        videoPath: String?,
        thumbPath: String?,
        durationSec: Long,
        skipAlreadyCheck: Boolean = false,
    ): Boolean =
        scope.async {
          uploadLocks.getOrPut(sessionId) { kotlinx.coroutines.sync.Mutex() }.withLock {
            runCatching {
                // Defense in depth: an unposted local draft must never reach
                // storage even if a caller forgets to filter it out.
                val localRow = runCatching {
                    AppDatabase.instance.sessionDao().byId(sessionId)
                }.getOrNull()
                if (!DraftRules.uploadAllowed(localRow?.draft)) return@async false
                val session = Supabase.client.auth.currentSessionOrNull() ?: return@async false
                val owner = Supabase.client.auth.currentUserOrNull()?.id ?: return@async false
                val video = videoPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
                val thumb = thumbPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
                val photos: List<Pair<PostMedia, File>> =
                    SessionPhotos.decodeLocalPhotos(localRow?.photosJson).mapNotNull { photo ->
                        val file = SessionPhotos.localFile(photo)?.takeIf { it.exists() && it.length() > 0 }
                        if (file == null) {
                            android.util.Log.w("MediaUploads", "local photo ${photo.id} missing for $sessionId")
                            null
                        } else {
                            photo to file
                        }
                    }
                if (video == null && photos.isEmpty()) return@async false
                if (videoPath != null && video == null) return@async false

                val base = BuildConfig.SUPABASE_URL.trimEnd('/')
                val accessToken = session.accessToken
                // The batch-checked backfill can omit this query for clip-only
                // sessions, matching the old fast path. Photos always need the
                // existing rows so retries never mint a duplicate image row.
                val existingRows = if (!skipAlreadyCheck || photos.isNotEmpty()) {
                    fetchMediaRows(sessionId)
                } else {
                    emptyList()
                }
                val usedKeys = existingRows.mapNotNull { it.storageKey }.toMutableSet()
                val clipAlready = existingRows.any { isClipKind(it.kind) }

                if (video != null && !clipAlready) {
                    val clipUploaded = uploadClip(
                        sessionId = sessionId,
                        owner = owner,
                        accessToken = accessToken,
                        base = base,
                        video = video,
                        thumb = thumb,
                        durationSec = durationSec,
                        usedKeys = usedKeys,
                    )
                    if (!clipUploaded) {
                        android.util.Log.w("MediaUploads", "upload failed for $sessionId")
                        return@async false
                    }
                }

                var ok = true
                if (photos.isNotEmpty()) {
                    val uploadedPositions = existingRows
                        .filter { isImageKind(it.kind) }
                        .mapNotNull { it.position }
                        .toMutableSet()
                    var unpositionedRemaining = existingRows.count {
                        isImageKind(it.kind) && it.position == null
                    }
                    for ((photo, file) in photos) {
                        val position = photo.position
                        if (position != null && position in uploadedPositions) continue
                        if (unpositionedRemaining > 0) {
                            unpositionedRemaining--
                            continue
                        }
                        val uploaded = runCatching {
                            uploadPhoto(
                                sessionId = sessionId,
                                owner = owner,
                                accessToken = accessToken,
                                base = base,
                                photo = photo,
                                file = file,
                                usedKeys = usedKeys,
                            )
                        }.onFailure { error ->
                            if (error is CancellationException) throw error
                            android.util.Log.w("MediaUploads", "photo ${photo.id} upload failed for $sessionId", error)
                        }.getOrDefault(false)
                        if (uploaded) {
                            if (position != null) uploadedPositions += position
                        } else {
                            ok = false
                        }
                    }
                }
                if (!ok) {
                    android.util.Log.w("MediaUploads", "media upload incomplete for session $sessionId")
                    return@async false
                }
                if (video != null) android.util.Log.i("MediaUploads", "uploaded clip for session $sessionId")
                if (photos.isNotEmpty()) {
                    android.util.Log.i("MediaUploads", "uploaded ${photos.size} photo(s) for session $sessionId")
                }
                true
            }.onFailure {
                if (it is CancellationException) throw it
                android.util.Log.w("MediaUploads", "upload failed for $sessionId", it)
            }.getOrDefault(false)
          }
        }.await()

    private suspend fun fetchMediaRows(sessionId: String): List<MediaRow> =
        runCatching {
            Supabase.client.from("media")
                .select(Columns.raw("kind, storage_key, position")) {
                    filter { eq("session_id", sessionId) }
                }
                .decodeList<JsonObject>()
                .map { row ->
                    MediaRow(
                        kind = optString(row, "kind"),
                        storageKey = optString(row, "storage_key"),
                        position = optString(row, "position")?.toIntOrNull(),
                    )
                }
        }.onFailure {
            android.util.Log.w("MediaUploads", "media rows query failed for $sessionId", it)
        }.getOrDefault(emptyList())

    private suspend fun requestGrant(
        sessionId: String,
        accessToken: String,
        base: String,
    ): UploadGrant? {
        var lastError: IOException? = null
        for (attempt in 0 until 3) {
            try {
                val ask = Request.Builder()
                    .url("$base/functions/v1/media-upload-url")
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer " + accessToken)
                    .post(buildJsonObject { put("session_id", sessionId) }.toString().toRequestBody(json))
                    .build()
                var code = 0
                var response: JsonObject? = null
                client.newCall(ask).execute().use { r ->
                    code = r.code
                    if (r.isSuccessful) {
                        response = runCatching {
                            Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
                        }.getOrNull()
                    }
                }
                val grant = response
                if (grant == null) {
                    val transient = code == 408 || code == 429 || code >= 500
                    if (transient && attempt < 2) {
                        android.util.Log.w("MediaUploads", "media-upload-url HTTP $code, retrying (${attempt + 1}/2)")
                        delay(1_000L * (attempt + 1))
                        continue
                    }
                    android.util.Log.w("MediaUploads", "media-upload-url failed: HTTP $code")
                    return null
                }
                // JSON null is a JsonPrimitive whose .content is the string "null" —
                // treat it as absent, and never hand "null" to Request.Builder.url().
                val uploadUrl = optString(grant, "upload_url")?.takeIf { it.startsWith("https://") } ?: return null
                val thumbUrl = optString(grant, "thumbnail_upload_url")?.takeIf { it.startsWith("https://") }
                val storageKey = optString(grant, "storage_key") ?: return null
                val thumbKey = optString(grant, "thumbnail_key")
                return UploadGrant(uploadUrl, thumbUrl, storageKey, thumbKey)
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) {
                    android.util.Log.w("MediaUploads", "media-upload-url IO error, retrying (${attempt + 1}/2)", e)
                    delay(1_000L * (attempt + 1))
                }
            }
        }
        val error = lastError
        if (error != null) throw error
        return null
    }

    private suspend fun uploadClip(
        sessionId: String,
        owner: String,
        accessToken: String,
        base: String,
        video: File,
        thumb: File?,
        durationSec: Long,
        usedKeys: MutableSet<String>,
    ): Boolean {
        val grant = requestGrant(sessionId, accessToken, base) ?: return false
        if (grant.storageKey in usedKeys) {
            android.util.Log.w("MediaUploads", "media-upload-url reused an existing storage key for clip $sessionId")
            return false
        }
        usedKeys += grant.storageKey

        if (!putFileWithRetry(grant.uploadUrl, video, "video/mp4".toMediaType())) return false
        if (thumb != null && grant.thumbUrl != null) {
            try {
                // best-effort poster
                putFileWithRetry(grant.thumbUrl, thumb, "image/jpeg".toMediaType())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                android.util.Log.w("MediaUploads", "poster upload failed for $sessionId", e)
            }
        }

        // Register the row. Only if we don't already have one for this clip.
        val existing = fetchMediaRows(sessionId)
            .mapNotNull { it.storageKey }
        if (grant.storageKey !in existing) {
            val (w, h) = videoSize(video)
            val dur = videoDurationSec(video) ?: durationSec.toDouble()
            val nativeId = runCatching {
                Supabase.client.postgrest.rpc("create_media", buildJsonObject {
                    put("p_session_id", sessionId)
                    put("p_kind", "timelapse")
                    put("p_storage_key", grant.storageKey)
                    put("p_thumbnail_key", grant.thumbKey)
                    put("p_bytes", video.length())
                    put("p_width", w)
                    put("p_height", h)
                    put("p_duration_secs", dur)
                    put("p_position", null as Int?)
                    put("p_focus_x", null as Double?)
                    put("p_focus_y", null as Double?)
                    put("p_focus_zoom", null as Double?)
                }).data.trim().trim('"').takeIf { it.length > 8 }
            }.onFailure { android.util.Log.w("MediaUploads", "create_media failed, inserting directly", it) }
                .getOrNull()
            if (nativeId == null) {
                Supabase.client.from("media").insert(buildJsonObject {
                    put("session_id", sessionId)
                    put("owner_id", owner)
                    put("kind", "timelapse")
                    put("storage_key", grant.storageKey)
                    put("thumbnail_key", grant.thumbKey)
                    put("duration_secs", durationSec)
                    put("bytes", video.length())
                    put("width", w)
                    put("height", h)
                    put("position", 0)
                })
            } else if (thumb != null && grant.thumbKey != null) {
                // iOS then stores a 19-byte colour preview (header + 6 RGB) for blur-up.
                palettePreview(thumb)?.let { preview ->
                    runCatching {
                        Supabase.client.from("media").update(buildJsonObject { put("preview", preview) }) {
                            filter { eq("id", nativeId); eq("thumbnail_key", grant.thumbKey) }
                        }
                    }
                }
            }
        }
        return true
    }

    /**
     * Uploads one locally attached photo as a `media` row with kind `image`.
     *
     * The existing upload function is asked only with `{session_id}`; if it hands
     * back a key already used by this session's clip/another photo we refuse to
     * PUT (which would overwrite that object) and return false. Every registration
     * is preceded/followed by an idempotency check at the photo's stable position.
     */
    private suspend fun uploadPhoto(
        sessionId: String,
        owner: String,
        accessToken: String,
        base: String,
        photo: PostMedia,
        file: File,
        usedKeys: MutableSet<String>,
    ): Boolean {
        val grant = requestGrant(sessionId, accessToken, base) ?: return false
        if (grant.storageKey in usedKeys) {
            android.util.Log.w(
                "MediaUploads",
                "media-upload-url returned an existing storage key for photo ${photo.id} on $sessionId; refusing to overwrite",
            )
            return false
        }
        usedKeys += grant.storageKey

        if (!putFileWithRetry(grant.uploadUrl, file, imageMediaType(file))) return false
        val (w, h) = imageSize(file, photo.width, photo.height)
        val position = photo.position
        val nativeId = runCatching {
            Supabase.client.postgrest.rpc("create_media", buildJsonObject {
                put("p_session_id", sessionId)
                put("p_kind", "image")
                put("p_storage_key", grant.storageKey)
                put("p_thumbnail_key", null as String?)
                put("p_bytes", file.length())
                put("p_width", w)
                put("p_height", h)
                put("p_duration_secs", null as Double?)
                put("p_position", position)
                put("p_focus_x", null as Double?)
                put("p_focus_y", null as Double?)
                put("p_focus_zoom", null as Double?)
            }).data.trim().trim('"').takeIf { it.length > 8 }
        }.onFailure {
            android.util.Log.w("MediaUploads", "create_media (image) failed, inserting directly", it)
        }.getOrNull()
        if (nativeId == null) {
            // A lost RPC response may still have created the row. Check before the
            // direct-insert fallback so a retry never adds the same photo twice.
            val already = if (position == null) {
                false
            } else {
                runCatching {
                    Supabase.client.from("media")
                        .select(Columns.raw("id, position")) {
                            filter { eq("session_id", sessionId); eq("kind", "image") }
                        }
                        .decodeList<JsonObject>()
                        .any { optString(it, "position")?.toIntOrNull() == position }
                }.getOrDefault(false)
            }
            if (already) {
                android.util.Log.i("MediaUploads", "photo ${photo.id} already registered for $sessionId")
                return true
            }
            Supabase.client.from("media").insert(buildJsonObject {
                put("session_id", sessionId)
                put("owner_id", owner)
                put("kind", "image")
                put("storage_key", grant.storageKey)
                put("thumbnail_key", null as String?)
                put("bytes", file.length())
                put("width", w)
                put("height", h)
                put("position", position)
            })
        }
        android.util.Log.i("MediaUploads", "uploaded photo ${photo.id} for session $sessionId")
        return true
    }

    /** PUTs a file with a couple of retries (1s, 2s backoff) on transient failures. */
    private suspend fun putFileWithRetry(url: String, file: File, mediaType: MediaType): Boolean {
        var lastError: IOException? = null
        for (attempt in 0 until 3) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .put(file.asRequestBody(mediaType))
                    .build()
                var retryableStatus = false
                uploadClient.newCall(request).execute().use { r ->
                    if (r.isSuccessful) return true
                    android.util.Log.w("MediaUploads", "media PUT failed: HTTP ${r.code}")
                    retryableStatus = r.code == 408 || r.code == 429 || r.code >= 500
                }
                if (!retryableStatus) return false
                if (attempt < 2) {
                    android.util.Log.w("MediaUploads", "media PUT transient HTTP error, retrying (${attempt + 1}/2)")
                    delay(1_000L * (attempt + 1))
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) {
                    android.util.Log.w("MediaUploads", "media PUT IO error, retrying (${attempt + 1}/2)", e)
                    delay(1_000L * (attempt + 1))
                }
            }
        }
        val error = lastError
        if (error != null) throw error
        return false
    }

    private fun imageMediaType(file: File): MediaType = when (file.extension.lowercase()) {
        "png" -> "image/png".toMediaType()
        "webp" -> "image/webp".toMediaType()
        "gif" -> "image/gif".toMediaType()
        "heic" -> "image/heic".toMediaType()
        "heif" -> "image/heif".toMediaType()
        else -> "image/jpeg".toMediaType()
    }

    private fun imageSize(file: File, fallbackWidth: Int?, fallbackHeight: Int?): Pair<Int, Int> {
        if (fallbackWidth != null && fallbackHeight != null && fallbackWidth > 0 && fallbackHeight > 0) {
            return fallbackWidth to fallbackHeight
        }
        return runCatching {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
            if (options.outWidth > 0 && options.outHeight > 0) {
                options.outWidth to options.outHeight
            } else {
                1080 to 1080
            }
        }.getOrDefault(1080 to 1080)
    }

    private fun videoSize(f: File): Pair<Int, Int> = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(f.absolutePath)
            var w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0
            var h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0
            val rot = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            if (w > 0 && h > 0) w to h else 1080 to 1920
        } finally { r.release() }
    }.getOrDefault(1080 to 1920)

    private fun videoDurationSec(f: File): Double? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(f.absolutePath)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()?.div(1000.0)
        } finally { r.release() }
    }.getOrNull()

    /**
     * `media.preview`: base64 of 1 header byte + 6 RGB triples (19 bytes) sampled from
     * the poster as a 3x2 grid — the format the feed already decodes into poster colours.
     */
    private fun palettePreview(jpg: File): String? = runCatching {
        val bmp = android.graphics.BitmapFactory.decodeFile(jpg.absolutePath) ?: return null
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, 3, 2, true)
        val out = ByteArray(19)
        out[0] = 0
        var i = 1
        for (y in 0 until 2) for (x in 0 until 3) {
            val c = small.getPixel(x, y)
            out[i++] = ((c shr 16) and 0xFF).toByte()
            out[i++] = ((c shr 8) and 0xFF).toByte()
            out[i++] = (c and 0xFF).toByte()
        }
        android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP)
    }.getOrNull()

    /** Null for a missing key, a JSON null, or a non-scalar value. */
    private fun optString(o: kotlinx.serialization.json.JsonObject, key: String): String? =
        (o[key] as? kotlinx.serialization.json.JsonPrimitive)
            ?.takeIf { it !is kotlinx.serialization.json.JsonNull }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()?.takeIf { it != "null" }
}
