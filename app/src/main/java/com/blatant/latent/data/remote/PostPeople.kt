package com.blatant.latent.data.remote

// Resolves people tagged in a session for the profile/grid and "In this post"
// sheet, keeping the fallback chain isolated from the main feed query.

import com.blatant.latent.data.FriendProfile
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * People tagged in a post ("In this post" on the iPhone).
 *
 * The shared schema has no documented join table for tagged people, and guessing
 * a relation inside the feed's embed would let one missing table take down the
 * whole feed. So this lives outside the critical feed query: it probes a few
 * plausible table names once per process and degrades to an empty answer when
 * none is reachable, rather than faking tags or leaving dead buttons.
 */
object PostPeople {

    private data class Schema(val table: String, val sessionColumn: String, val personColumn: String)

    private val CANDIDATES = listOf(
        "session_people",
        "session_tagged_users",
        "session_tagged_people",
        "session_mentions",
        "post_people",
        "post_tags",
    )
    private val SESSION_COLUMNS = listOf("session_id", "post_id", "session")
    private val PERSON_COLUMNS = listOf(
        "user_id", "tagged_user_id", "tagged_profile_id", "profile_id",
        "person_id", "tagged_id", "mentioned_user_id", "actor_id",
    )

    @Volatile private var schema: Schema? = null
    @Volatile private var probed = false
    private val probeLock = Mutex()

    /** session id -> people tagged in that session. Missing sessions are simply absent. */
    suspend fun forSessions(sessionIds: List<String>): Map<String, List<FriendProfile>> {
        if (!Supabase.enabled) return emptyMap()
        val ids = sessionIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val s = findSchema() ?: return emptyMap()
        val rows = try {
            withTimeoutOrNull(8_000L) {
                ids.chunked(100).flatMap { batch ->
                    Supabase.client.from(s.table)
                        .select(Columns.raw("*")) {
                            filter { isIn(s.sessionColumn, batch) }
                            limit(1000)
                        }
                        .decodeList<JsonObject>()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return emptyMap()
        return mapRows(rows, s)
    }

    /** The ids of sessions [userId] is tagged in, newest session order is left to the caller. */
    suspend fun taggedSessionIds(userId: String): Set<String> {
        if (!Supabase.enabled || userId.isBlank()) return emptySet()
        val s = findSchema() ?: return emptySet()
        val rows = try {
            withTimeoutOrNull(8_000L) {
                Supabase.client.from(s.table)
                    .select(Columns.raw(s.sessionColumn)) {
                        filter { eq(s.personColumn, userId) }
                        limit(500)
                    }
                    .decodeList<JsonObject>()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return emptySet()
        return rows.mapNotNull { it.str(s.sessionColumn)?.takeIf(String::isNotBlank) }.toSet()
    }

    private suspend fun findSchema(): Schema? {
        schema?.let { return it }
        if (probed) return null
        return probeLock.withLock {
            schema?.let { return@withLock it }
            if (probed) return@withLock null
            val found = coroutineScope {
                CANDIDATES.map { candidate ->
                    async {
                        val rows = try {
                            withTimeoutOrNull(3_000L) {
                                Supabase.client.from(candidate)
                                    .select(Columns.raw("*")) { limit(1) }
                                    .decodeList<JsonObject>()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        candidate to rows
                    }
                }.awaitAll().firstOrNull { it.second != null }
            }
            probed = true
            val hit = found?.first
            val keys = found?.second?.firstOrNull()?.keys.orEmpty()
            if (hit != null) {
                val sessionCol = SESSION_COLUMNS.firstOrNull { it in keys } ?: "session_id"
                val personCol = PERSON_COLUMNS.firstOrNull { it in keys } ?: "user_id"
                Schema(hit, sessionCol, personCol).also { schema = it }
            } else null
        }
    }

    private suspend fun mapRows(rows: List<JsonObject>, s: Schema): Map<String, List<FriendProfile>> {
        data class TagRow(
            val sessionId: String,
            val personId: String?,
            val inline: FriendProfile?,
            val order: Long,
            val index: Int,
        )
        val parsed = rows.mapIndexedNotNull { index, row ->
            val sessionId = row.str(s.sessionColumn) ?: return@mapIndexedNotNull null
            val nested = row.obj("profile") ?: row.obj("user") ?: row.obj("tagged") ?: row.obj("person")
            val personId = row.str(s.personColumn)
                ?: row.str("user_id")
                ?: row.str("tagged_user_id")
                ?: row.str("profile_id")
                ?: row.str("person_id")
                ?: nested?.str("id")
            val inline = nested?.toProfile(fallbackId = personId)
            if (personId == null && inline == null) return@mapIndexedNotNull null
            TagRow(
                sessionId = sessionId,
                personId = personId,
                inline = inline,
                order = row.long("position") ?: row.long("sort_order") ?: 0L,
                index = index,
            )
        }
        val missingIds = parsed.filter { it.inline == null }
            .mapNotNull { it.personId }
            .distinct()
        val profiles = fetchProfiles(missingIds)
        val bySession = LinkedHashMap<String, MutableList<TagRow>>()
        for (row in parsed) bySession.getOrPut(row.sessionId) { mutableListOf() }.add(row)
        return bySession.mapValues { (_, list) ->
            list.sortedWith(compareBy<TagRow> { it.order }.thenBy { it.index })
                .mapNotNull { row ->
                    row.inline
                        ?: row.personId?.let { id ->
                            profiles[id] ?: FriendProfile(id = id, handle = "", displayName = "", avatarUrl = null)
                        }
                }
                .distinctBy { it.id.ifBlank { it.handle } }
        }
    }

    private suspend fun fetchProfiles(ids: List<String>): Map<String, FriendProfile> {
        if (ids.isEmpty()) return emptyMap()
        val rows = try {
            withTimeoutOrNull(8_000L) {
                ids.chunked(100).flatMap { batch ->
                    Supabase.client.from("profiles")
                        .select(Columns.raw("id, username, display_name, avatar_url")) {
                            filter { isIn("id", batch) }
                            limit(500)
                        }
                        .decodeList<JsonObject>()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return emptyMap()
        return rows.mapNotNull { row -> row.toProfile(row.str("id")) }.associateBy { it.id }
    }

    private fun JsonObject.toProfile(fallbackId: String?): FriendProfile? {
        val id = str("id") ?: fallbackId
        val handle = str("username") ?: str("handle") ?: ""
        val name = str("display_name") ?: str("name") ?: handle
        if (id == null && handle.isBlank() && name.isBlank()) return null
        return FriendProfile(
            id = id ?: handle,
            handle = handle,
            displayName = name,
            avatarUrl = str("avatar_url") ?: str("avatar"),
        )
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? =
        (this[key] as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive

    private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.long(key: String): Long? =
        prim(key)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

    private fun JsonObject.obj(key: String): JsonObject? = when (val v = this[key]) {
        is JsonObject -> v
        is JsonArray -> v.firstOrNull() as? JsonObject
        else -> null
    }
}
