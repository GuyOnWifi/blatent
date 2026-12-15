package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Per-session kudos counts and the first few people who gave them.
 *
 * The feed used to ask PostgREST for `kudos(count)` and for the newest 300
 * kudos across all 50 sessions. Both scanned/sorted 35k+ kudos rows and took
 * ~1.4 s each. One bounded, ordered slice per session (with `Prefer: count=exact`)
 * runs in parallel in a few hundred ms and returns the exact count plus up to
 * five names.
 */
object KudosCounts {

    data class Summary(
        val counts: Map<String, Int>,
        val names: Map<String, List<String>>,
        val mine: Set<String>,
    )

    private const val MAX_NAMES = 5
    private const val CONCURRENCY = 12

    suspend fun fetch(sessionIds: List<String>): Summary = coroutineScope {
        val ids = sessionIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty() || !Supabase.enabled) {
            return@coroutineScope Summary(emptyMap(), emptyMap(), emptySet())
        }
        val token = runCatching { Supabase.client.auth.currentSessionOrNull()?.accessToken }.getOrNull()
        if (token == null) {
            android.util.Log.w("KudosCounts", "fetch(): no access token")
            return@coroutineScope Summary(emptyMap(), emptyMap(), emptySet())
        }
        val me = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()
        val permits = Semaphore(CONCURRENCY)
        val mineJob = async(Dispatchers.IO) {
            if (me == null) emptySet() else runCatching { myKudos(token, me, ids) }.getOrDefault(emptySet())
        }
        val results = ids.map { id ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    try {
                        query(token, id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }
            }
        }.awaitAll()
        val counts = HashMap<String, Int>(ids.size)
        val names = HashMap<String, List<String>>(ids.size)
        results.forEachIndexed { index, result ->
            if (result != null) {
                counts[ids[index]] = result.first
                if (result.second.isNotEmpty()) names[ids[index]] = result.second
            }
        }
        Summary(counts, names, mineJob.await())
    }

    private fun query(token: String, sessionId: String): Pair<Int, List<String>>? {
        val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
            .addPathSegments("rest/v1/kudos")
            .addQueryParameter("select", "actor_id,actor:profiles!actor_id(username,display_name)")
            .addQueryParameter("session_id", "eq.$sessionId")
            .addQueryParameter("order", "created_at.desc")
            .addQueryParameter("limit", MAX_NAMES.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .header("Authorization", "Bearer $token")
            .header("Prefer", "count=exact")
            .build()
        ApiHttp.client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string().orEmpty()
            val headerCount = resp.header("Content-Range")
                ?.substringAfterLast('/')
                ?.trim()
                ?.toIntOrNull()
            val arr = runCatching { Json.parseToJsonElement(text) as? JsonArray }
                .getOrNull().orEmpty()
            val rows = arr.mapNotNull { it as? JsonObject }
            val givers = rows.mapNotNull { row ->
                val actor = when (val a = row["actor"]) {
                    is JsonObject -> a
                    is JsonArray -> a.firstOrNull() as? JsonObject
                    else -> null
                }
                val display = (actor?.get("display_name") as? JsonPrimitive)?.contentOrNull
                    ?.substringBefore(' ')?.takeIf(String::isNotBlank)
                display ?: (actor?.get("username") as? JsonPrimitive)?.contentOrNull
            }.distinct()
            return (headerCount ?: rows.size) to givers
        }
    }

    private fun myKudos(token: String, me: String, sessionIds: List<String>): Set<String> {
        val out = HashSet<String>()
        for (chunk in sessionIds.chunked(100)) {
            val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegments("rest/v1/kudos")
                .addQueryParameter("select", "session_id")
                .addQueryParameter("actor_id", "eq.$me")
                .addQueryParameter("session_id", "in.(${chunk.joinToString(",")})")
                .addQueryParameter("limit", "1000")
                .build()
            val request = Request.Builder()
                .url(url)
                .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $token")
                .build()
            ApiHttp.client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val arr = runCatching {
                    Json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                }.getOrNull().orEmpty()
                arr.forEach { el ->
                    val id = ((el as? JsonObject)?.get("session_id") as? JsonPrimitive)?.contentOrNull
                    if (id != null) out += id
                }
            }
        }
        return out
    }
}
