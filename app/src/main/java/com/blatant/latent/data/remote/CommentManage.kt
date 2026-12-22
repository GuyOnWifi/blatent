package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Edits and deletes a comment through the same PostgREST writes the iPhone app uses:
 *
 *   PATCH  /rest/v1/comments?id=eq.<id>   {"body":"…"}
 *   DELETE /rest/v1/comments?id=eq.<id>
 *
 * Both send `Prefer: return=representation`. The server answers with an array
 * holding the written row, so an empty or mismatched representation (including
 * an RLS refusal, which PostgREST reports as `[]`) is not a confirmed write.
 * Ownership is enforced by backend RLS; the URL filters only by comment id.
 */
object CommentManage {

    /** PostgREST preference the native client sends so the written row is returned. */
    const val PREFER = "return=representation"

    /** The exact id filter the native PATCH/DELETE uses. */
    fun idFilter(commentId: String): String = "eq.${commentId.trim()}"

    /** Exact field set observed on the native PATCH body. */
    fun updatePayload(body: String): JsonObject = buildJsonObject {
        put("body", body.trim())
    }

    /**
     * Reads the edited row out of the representation array and checks both its
     * `id` and its new `body`. Anything else is not a confirmed edit.
     */
    fun updatedBody(responseBody: String?, expectedId: String, expectedBody: String): String? {
        val wantedId = expectedId.trim()
        val wantedBody = expectedBody.trim()
        if (wantedId.isEmpty() || wantedBody.isEmpty()) return null
        val rows = representationRows(responseBody) ?: return null
        val confirmed = rows.any { row ->
            val id = (row["id"] as? JsonPrimitive)?.contentOrNull
            val body = (row["body"] as? JsonPrimitive)?.contentOrNull
            id == wantedId && body == wantedBody
        }
        return if (confirmed) wantedBody else null
    }

    /**
     * Reads the deleted row out of the representation array and checks its `id`.
     * Anything else is not a confirmed delete.
     */
    fun deletedId(responseBody: String?, expectedId: String): String? {
        val wantedId = expectedId.trim()
        if (wantedId.isEmpty()) return null
        val rows = representationRows(responseBody) ?: return null
        val confirmed = rows.any { row ->
            (row["id"] as? JsonPrimitive)?.contentOrNull == wantedId
        }
        return if (confirmed) wantedId else null
    }

    private fun representationRows(responseBody: String?): List<JsonObject>? {
        val element = responseBody?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: return null
        val array = element as? JsonArray ?: return null
        val rows = ArrayList<JsonObject>(array.size)
        for (entry in array) rows += entry as? JsonObject ?: return null
        return rows
    }

    /** PATCHes a comment's body. Returns true only when the representation confirms it. */
    suspend fun update(token: String, commentId: String, body: String): Boolean =
        withContext(Dispatchers.IO) {
            val id = commentId.trim()
            val text = body.trim()
            if (id.isEmpty() || text.isEmpty()) return@withContext false
            try {
                val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                    .addPathSegments("rest/v1/comments")
                    .addQueryParameter("id", idFilter(id))
                    .build()
                val payload = updatePayload(text)
                val request = Request.Builder()
                    .url(url)
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .header("Prefer", PREFER)
                    .patch(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                ApiHttp.client.newCall(request).execute().use { resp ->
                    resp.isSuccessful && updatedBody(resp.body?.string(), id, text) != null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }

    /** DELETEs a comment by id. Returns true only when the representation confirms it. */
    suspend fun delete(token: String, commentId: String): Boolean =
        withContext(Dispatchers.IO) {
            val id = commentId.trim()
            if (id.isEmpty()) return@withContext false
            try {
                val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                    .addPathSegments("rest/v1/comments")
                    .addQueryParameter("id", idFilter(id))
                    .build()
                val request = Request.Builder()
                    .url(url)
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .header("Prefer", PREFER)
                    .delete()
                    .build()
                ApiHttp.client.newCall(request).execute().use { resp ->
                    resp.isSuccessful && deletedId(resp.body?.string(), id) != null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }
}
