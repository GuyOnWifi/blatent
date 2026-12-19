package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import com.blatant.latent.data.DraftRules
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
 * Sends a finished session's clip and poster to storage so friends can play it.
 *
 * The pipeline (the same three steps the iPhone app takes):
 *  1. `POST functions/v1/media-upload-url {session_id}` → presigned R2 PUTs plus
 *     the `storage_key` / `thumbnail_key` the row must carry.
 *  2. PUT the mp4 and the jpg to those URLs (upload bucket `latent-media`).
 *  3. Insert the `media` row so `media-playback-url` can sign it for viewers.
 *
 * The session row itself must already be on the server (the function checks
 * ownership), so this runs after [SessionRepository.pushDirty].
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

    /**
     * Session ids that already have a media row, in one query per chunk of 100
     * instead of one round trip per local session. The launch backfill uses this
     * to skip everything already uploaded without firing N PostgREST queries at
     * startup.
     */
    suspend fun uploadedSessionIds(sessionIds: Collection<String>): Set<String> =
        withContext(Dispatchers.IO) {
            if (!Supabase.enabled) return@withContext emptySet()
            val ids = sessionIds.filter { it.isNotBlank() }.distinct()
            if (ids.isEmpty()) return@withContext emptySet()
            runCatching {
                ids.chunked(100).flatMap { chunk ->
                    Supabase.client.from("media")
                        .select(Columns.raw("session_id")) {
                            filter { isIn("session_id", chunk) }
                            limit(1000)
                        }
                        .decodeList<JsonObject>()
                        .mapNotNull { it["session_id"]?.jsonPrimitive?.contentOrNullSafe() }
                }.toSet()
            }.getOrDefault(emptySet())
        }

    /**
     * Returns true when the clip is up and registered. Best-effort; never throws.
     * [skipAlreadyCheck] is for the launch backfill, which already batch-checked
     * [uploadedSessionIds] for every session it is about to hand over.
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
                val localDraft = runCatching {
                    AppDatabase.instance.sessionDao().byId(sessionId)?.draft
                }.getOrNull()
                if (!DraftRules.uploadAllowed(localDraft)) return@async false
                val session = Supabase.client.auth.currentSessionOrNull() ?: return@async false
                val owner = Supabase.client.auth.currentUserOrNull()?.id ?: return@async false
                val video = videoPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
                    ?: return@async false
                val thumb = thumbPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }

                // Idempotent: if the backend already has a media row for this
                // session, the clip is up — don't mint another upload URL or PUT again.
                // This is what makes the launch backfill safe to run every time.
                if (!skipAlreadyCheck) {
                    val already = runCatching {
                        Supabase.client.from("media")
                            .select(Columns.raw("id")) {
                                filter { eq("session_id", sessionId) }
                            }
                            .decodeList<JsonObject>()
                    }.getOrDefault(emptyList())
                    if (already.isNotEmpty()) return@async true
                }

                val base = BuildConfig.SUPABASE_URL.trimEnd('/')
                val ask = Request.Builder()
                    .url("$base/functions/v1/media-upload-url")
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer " + session.accessToken)
                    .post(buildJsonObject { put("session_id", sessionId) }.toString().toRequestBody(json))
                    .build()
                val grant = client.newCall(ask).execute().use { r ->
                    if (!r.isSuccessful) return@async false
                    Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
                }
                // JSON null is a JsonPrimitive whose .content is the string "null" —
                // treat it as absent, and never hand "null" to Request.Builder.url().
                val uploadUrl = optString(grant, "upload_url")?.takeIf { it.startsWith("https://") } ?: return@async false
                val thumbUrl = optString(grant, "thumbnail_upload_url")?.takeIf { it.startsWith("https://") }
                val storageKey = optString(grant, "storage_key") ?: return@async false
                val thumbKey = optString(grant, "thumbnail_key")

                if (!putFileWithRetry(uploadUrl, video, "video/mp4".toMediaType())) return@async false
                if (thumb != null && thumbUrl != null) {
                    try {
                        // best-effort poster
                        putFileWithRetry(thumbUrl, thumb, "image/jpeg".toMediaType())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        android.util.Log.w("MediaUploads", "poster upload failed for $sessionId", e)
                    }
                }

                // 3) Register the row. Only if we don't already have one for this clip.
                val existing = runCatching {
                    Supabase.client.from("media")
                        .select(Columns.raw("id, storage_key")) {
                            filter { eq("session_id", sessionId) }
                        }
                        .decodeList<JsonObject>()
                }.getOrDefault(emptyList()).mapNotNull { it["storage_key"]?.jsonPrimitive?.contentOrNullSafe() }
                if (storageKey !in existing) {
                    val (w, h) = videoSize(video)
                    val dur = videoDurationSec(video) ?: durationSec.toDouble()
                    val nativeId = runCatching {
                        Supabase.client.postgrest.rpc("create_media", buildJsonObject {
                            put("p_session_id", sessionId)
                            put("p_kind", "timelapse")
                            put("p_storage_key", storageKey)
                            put("p_thumbnail_key", thumbKey)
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
                            put("storage_key", storageKey)
                            put("thumbnail_key", thumbKey)
                            put("duration_secs", durationSec)
                            put("bytes", video.length())
                            put("width", w)
                            put("height", h)
                            put("position", 0)
                        })
                    } else if (thumb != null && thumbKey != null) {
                        // iOS then stores a 19-byte colour preview (header + 6 RGB) for blur-up.
                        palettePreview(thumb)?.let { preview ->
                            runCatching {
                                Supabase.client.from("media").update(buildJsonObject { put("preview", preview) }) {
                                    filter { eq("id", nativeId); eq("thumbnail_key", thumbKey) }
                                }
                            }
                        }
                    }
                }
                android.util.Log.i("MediaUploads", "uploaded clip for session $sessionId")
                true
            }.onFailure {
                if (it is CancellationException) throw it
                android.util.Log.w("MediaUploads", "upload failed for $sessionId", it)
            }.getOrDefault(false)
          }
        }.await()

    /** PUTs a file with a couple of retries (1s, 2s backoff) on transient IO failures. */
    private suspend fun putFileWithRetry(url: String, file: File, mediaType: MediaType): Boolean {
        var lastError: IOException? = null
        for (attempt in 0 until 3) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .put(file.asRequestBody(mediaType))
                    .build()
                uploadClient.newCall(request).execute().use { r ->
                    if (r.isSuccessful) return true
                    android.util.Log.w("MediaUploads", "media PUT failed: HTTP ${r.code}")
                    return false
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) {
                    android.util.Log.w("MediaUploads", "media PUT IO error, retrying (${attempt + 1}/2)", e)
                    delay(1_000L * (attempt + 1))
                }
            }
        }
        throw lastError ?: IOException("media PUT failed")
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
