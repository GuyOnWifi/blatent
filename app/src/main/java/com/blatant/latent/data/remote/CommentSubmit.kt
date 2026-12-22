package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

/**
 * Creates a comment through the same PostgREST write the iPhone app uses:
 *
 *   POST /rest/v1/comments
 *   Prefer: return=representation
 *   {"author_id":"…","body":"…","id":"<client uuid>",
 *    "parent_comment_id":null|"<parent id>","session_id":"…"}
 *
 * The server answers with a representation array carrying the created row's
 * `id`. A reply keeps its parent's id in `parent_comment_id`; the client id is
 * sent on every insert and the write only counts as done when that same id
 * comes back in the representation.
 */
object CommentSubmit {

    /** PostgREST preference the native client sends so the created row is returned. */
    const val PREFER = "return=representation"

    /** Exact field set observed on the native POST body. */
    fun insertPayload(
        id: String,
        sessionId: String,
        authorId: String,
        body: String,
        parentCommentId: String?,
    ): JsonObject {
        val parent = parentCommentId?.trim()?.takeIf { it.isNotBlank() }
        return buildJsonObject {
            put("author_id", authorId)
            put("body", body.trim())
            put("id", id)
            put("parent_comment_id", if (parent == null) JsonNull else JsonPrimitive(parent))
            put("session_id", sessionId)
        }
    }

    /**
     * Reads the `id` out of the representation array and checks it matches the
     * id generated for this insert. Anything else (empty array, missing id,
     * different id, non-array, malformed JSON) is not a confirmed write.
     */
    fun insertedId(responseBody: String?, expectedId: String): String? {
        if (expectedId.isBlank()) return null
        val element = responseBody?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        val rows = element as? JsonArray ?: return null
        val row = rows.firstOrNull() as? JsonObject ?: return null
        val returnedId = (row["id"] as? JsonPrimitive)
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return returnedId.takeIf { it == expectedId }
    }

    /**
     * Performs the POST. Returns the confirmed comment id when PostgREST
     * accepted the insert and echoed that id in the representation array;
     * returns null on any network, HTTP or shape failure.
     */
    suspend fun create(
        token: String,
        authorId: String,
        sessionId: String,
        body: String,
        parentCommentId: String?,
    ): String? = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        try {
            val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegments("rest/v1/comments")
                .build()
            val payload = insertPayload(
                id = id,
                sessionId = sessionId,
                authorId = authorId,
                body = body,
                parentCommentId = parentCommentId,
            )
            val request = Request.Builder()
                .url(url)
                .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Prefer", PREFER)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            ApiHttp.client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                insertedId(resp.body?.string(), id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
