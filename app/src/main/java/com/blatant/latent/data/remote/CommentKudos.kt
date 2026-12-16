package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import io.github.jan.supabase.auth.auth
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
 * Per-comment likes (`comment_kudos`).
 *
 * Native writes the like straight to PostgREST:
 *   POST /rest/v1/comment_kudos?on_conflict=comment_id,actor_id
 *   {"comment_id": "...", "actor_id": "..."}
 * with `Prefer: resolution=merge-duplicates`, so a repeated tap can't leave a
 * duplicate row. Unlike deletes the same pair. Every failure is reported as a
 * plain false/empty answer so the sheet can degrade to "not available" without
 * inventing likes or crashing the thread.
 */
object CommentKudos {

    data class Summary(
        val counts: Map<String, Int> = emptyMap(),
        val mine: Set<String> = emptySet(),
    )

    private data class Row(val commentId: String, val actorId: String)

    suspend fun fetch(commentIds: List<String>): Summary {
        val ids = commentIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty() || !Supabase.enabled) return Summary()
        val token = runCatching { Supabase.client.auth.currentSessionOrNull()?.accessToken }.getOrNull()
            ?: return Summary()
        val me = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()
        val rows = ArrayList<Row>()
        withContext(Dispatchers.IO) {
            for (chunk in ids.chunked(100)) {
                val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                    .addPathSegments("rest/v1/comment_kudos")
                    .addQueryParameter("select", "comment_id,actor_id")
                    .addQueryParameter("comment_id", "in.(${chunk.joinToString(",")})")
                    .addQueryParameter("limit", "5000")
                    .build()
                val request = Request.Builder()
                    .url(url)
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer $token")
                    .build()
                try {
                    ApiHttp.client.newCall(request).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val arr = runCatching {
                            Json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                        }.getOrNull().orEmpty()
                        arr.forEach { el ->
                            val obj = el as? JsonObject ?: return@forEach
                            val cid = (obj["comment_id"] as? JsonPrimitive)?.contentOrNull
                            val aid = (obj["actor_id"] as? JsonPrimitive)?.contentOrNull
                            if (cid != null && aid != null) rows += Row(cid, aid)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // comment_kudos unavailable/RLS refused: leave likes at zero.
                }
            }
        }
        val counts = HashMap<String, Int>()
        val mine = HashSet<String>()
        for (row in rows) {
            counts[row.commentId] = (counts[row.commentId] ?: 0) + 1
            if (me != null && row.actorId == me) mine += row.commentId
        }
        return Summary(counts, mine)
    }

    /** Upsert (like) or delete (unlike). Returns true when PostgREST accepted the write. */
    suspend fun setLiked(token: String, actorId: String, commentId: String, liked: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                    .addPathSegments("rest/v1/comment_kudos")
                if (liked) {
                    url.addQueryParameter("on_conflict", "comment_id,actor_id")
                } else {
                    url.addQueryParameter("comment_id", "eq.$commentId")
                    url.addQueryParameter("actor_id", "eq.$actorId")
                }
                val builder = Request.Builder()
                    .url(url.build())
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer $token")
                if (liked) {
                    val body = buildJsonObject {
                        put("comment_id", commentId)
                        put("actor_id", actorId)
                    }.toString().toRequestBody("application/json".toMediaType())
                    builder
                        .header("Content-Type", "application/json")
                        .header("Prefer", "resolution=merge-duplicates,return=minimal")
                        .post(body)
                } else {
                    builder.delete()
                }
                ApiHttp.client.newCall(builder.build()).execute().use { it.isSuccessful }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }
}
