package com.blatant.latent.data.remote

// Resolves people tagged in a session for the profile/grid and "In this post"
// sheet, keeping the tagging lookup isolated from the main feed query.

import com.blatant.latent.data.FriendProfile
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.putJsonArray

/**
 * People tagged in a post ("In this post" on the iPhone).
 *
 * Resolved through the native `list_session_with_v4(p_session_ids)` RPC: one row
 * per (session, tagged person), grouped by session id. The feed's optional
 * lookup degrades to an empty answer rather than breaking the feed; callers
 * that show a tagged list use [forSessionsResult] so a network failure is not
 * mistaken for "nobody is tagged".
 */
object PostPeople {

    private const val RPC = "list_session_with_v4"

    /** session id -> people tagged in that session. Missing sessions are simply absent. */
    suspend fun forSessions(sessionIds: List<String>): Map<String, List<FriendProfile>> =
        forSessionsResult(sessionIds).getOrDefault(emptyMap())

    /**
     * Same lookup as [forSessions], but a failure (offline, timeout, RPC refusal,
     * malformed response) is a failed [Result] instead of an empty map. Empty
     * success means the RPC answered and nobody matched.
     */
    suspend fun forSessionsResult(sessionIds: List<String>): Result<Map<String, List<FriendProfile>>> {
        if (!Supabase.enabled) return Result.failure(IllegalStateException("Supabase is not configured"))
        val ids = sessionIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return Result.success(emptyMap())
        return try {
            // withTimeoutOrNull (not withTimeout): the timeout is an ordinary
            // failure for the caller, while cancellation of the calling scope
            // still propagates out of this function.
            val out = withTimeoutOrNull(10_000L) {
                val grouped = LinkedHashMap<String, MutableList<FriendProfile>>()
                ids.chunked(100).forEach { batch ->
                    val body = Supabase.client.postgrest.rpc(
                        RPC,
                        buildJsonObject {
                            putJsonArray("p_session_ids") { batch.forEach { add(JsonPrimitive(it)) } }
                        },
                    ).decodeAs<JsonElement>()
                    parse(body).forEach { (sessionId, people) ->
                        grouped.getOrPut(sessionId) { mutableListOf() }.addAll(people)
                    }
                }
                grouped.mapValues { (_, list) ->
                    list.distinctBy { it.id.ifBlank { it.handle } }
                }
            }
            if (out == null) {
                Result.failure(java.util.concurrent.TimeoutException("Timed out loading tagged people"))
            } else {
                Result.success(out)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    /**
     * Session ids from an already-resolved `list_session_with_v4` answer whose
     * tagged people include the target user (matched by stable user id first,
     * then by normalized handle when the RPC omitted an id). Blank targets match
     * nobody, and hidden rows never reach here because [parse] drops them.
     */
    fun sessionIdsTagging(
        peopleBySession: Map<String, List<FriendProfile>>,
        userId: String?,
        handle: String?,
    ): Set<String> {
        val targetId = userId?.trim().orEmpty()
        val targetHandle = normalizeHandle(handle)
        if (targetId.isEmpty() && targetHandle.isEmpty()) return emptySet()
        return peopleBySession.filterValues { people ->
            people.any { person ->
                (targetId.isNotEmpty() && person.id.trim() == targetId) ||
                    (targetHandle.isNotEmpty() && normalizeHandle(person.handle) == targetHandle)
            }
        }.keys
    }

    /**
     * Pure mapping of `list_session_with_v4` rows (or a `{rows: [...]}` wrapper)
     * into session id -> tagged people. Hidden rows are skipped; pending rows are
     * kept, matching the native app.
     */
    fun parse(body: JsonElement?): Map<String, List<FriendProfile>> {
        val rows: List<JsonObject> = when (body) {
            is JsonArray -> body.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf("rows", "items", "people", "data", "sessions")
                .firstNotNullOfOrNull { (body[it] as? JsonArray)?.mapNotNull { e -> e as? JsonObject } }
                ?: if (body.str("session_id") != null) listOf(body) else emptyList()
            else -> emptyList()
        }
        val bySession = LinkedHashMap<String, MutableList<FriendProfile>>()
        for (row in rows) {
            if (row.bool("hidden") == true) continue
            val sessionId = row.str("session_id") ?: row.str("post_id") ?: continue
            val handle = row.str("username") ?: row.str("handle") ?: ""
            val display = row.str("display_name") ?: handle
            val id = row.str("friend_id") ?: row.str("user_id") ?: ""
            if (id.isBlank() && handle.isBlank() && display.isBlank()) continue
            val person = FriendProfile(
                id = id,
                handle = handle,
                displayName = display,
                avatarUrl = row.str("avatar_url"),
            )
            val people = bySession.getOrPut(sessionId) { mutableListOf() }
            val key = person.id.ifBlank { person.handle }
            if (people.none { it.id.ifBlank { it.handle } == key }) people.add(person)
        }
        return bySession.mapValues { (_, list) -> list.toList() }
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? =
        (this[key] as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive

    private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.bool(key: String): Boolean? =
        prim(key)?.let { it.booleanOrNull ?: it.contentOrNull?.let { c -> c.equals("true", true) || c == "t" || c == "1" } }

    private fun normalizeHandle(handle: String?): String =
        handle?.trim()?.removePrefix("@")?.lowercase().orEmpty()
}
