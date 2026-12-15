package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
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

    private val client = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    private val json = "application/json".toMediaType()

    /** Returns true when the clip is up and registered. Best-effort; never throws. */
    suspend fun upload(sessionId: String, videoPath: String?, thumbPath: String?, durationSec: Long): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val session = Supabase.client.auth.currentSessionOrNull() ?: return@withContext false
                val owner = Supabase.client.auth.currentUserOrNull()?.id ?: return@withContext false
                val video = videoPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
                    ?: return@withContext false
                val thumb = thumbPath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }

                // Idempotent: if the backend already has a media row for this
                // session, the clip is up — don't mint another upload URL or PUT again.
                // This is what makes the launch backfill safe to run every time.
                val already = runCatching {
                    Supabase.client.from("media")
                        .select(io.github.jan.supabase.postgrest.query.Columns.raw("id")) {
                            filter { eq("session_id", sessionId) }
                        }
                        .decodeList<kotlinx.serialization.json.JsonObject>()
                }.getOrDefault(emptyList())
                if (already.isNotEmpty()) return@withContext true

                val base = BuildConfig.SUPABASE_URL.trimEnd('/')
                val ask = Request.Builder()
                    .url("$base/functions/v1/media-upload-url")
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer " + session.accessToken)
                    .post(buildJsonObject { put("session_id", sessionId) }.toString().toRequestBody(json))
                    .build()
                val grant = client.newCall(ask).execute().use { r ->
                    if (!r.isSuccessful) return@withContext false
                    Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
                }
                val uploadUrl = grant["upload_url"]?.jsonPrimitive?.content ?: return@withContext false
                val thumbUrl = grant["thumbnail_upload_url"]?.jsonPrimitive?.content
                val storageKey = grant["storage_key"]?.jsonPrimitive?.content ?: return@withContext false
                val thumbKey = grant["thumbnail_key"]?.jsonPrimitive?.content

                val putVideo = Request.Builder().url(uploadUrl)
                    .put(video.asRequestBody("video/mp4".toMediaType())).build()
                client.newCall(putVideo).execute().use { r ->
                    if (!r.isSuccessful) return@withContext false
                }
                if (thumb != null && thumbUrl != null) {
                    val putThumb = Request.Builder().url(thumbUrl)
                        .put(thumb.asRequestBody("image/jpeg".toMediaType())).build()
                    client.newCall(putThumb).execute().use { /* best-effort poster */ }
                }

                // 3) Register the row. Only if we don't already have one for this clip.
                val existing = runCatching {
                    Supabase.client.from("media")
                        .select(io.github.jan.supabase.postgrest.query.Columns.raw("id, storage_key")) {
                            filter { eq("session_id", sessionId) }
                        }
                        .decodeList<kotlinx.serialization.json.JsonObject>()
                }.getOrDefault(emptyList()).mapNotNull { it["storage_key"]?.jsonPrimitive?.contentOrNullSafe() }
                if (storageKey !in existing) {
                    Supabase.client.from("media").insert(buildJsonObject {
                        put("session_id", sessionId)
                        put("owner_id", owner)
                        put("kind", "timelapse")
                        put("storage_key", storageKey)
                        put("thumbnail_key", thumbKey)
                        put("duration_secs", durationSec)
                        put("bytes", video.length())
                        put("width", 1080)
                        put("height", 1920)
                        put("position", 0)
                    })
                }
                android.util.Log.i("MediaUploads", "uploaded clip for session $sessionId")
                true
            }.onFailure { android.util.Log.w("MediaUploads", "upload failed for $sessionId", it) }.getOrDefault(false)
        }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()?.takeIf { it != "null" }
}
