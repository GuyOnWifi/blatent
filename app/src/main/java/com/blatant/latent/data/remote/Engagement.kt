package com.blatant.latent.data.remote

import com.blatant.latent.data.FeedComment
import com.blatant.latent.data.FriendProfile
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Kudos for a page of posts through the native `list_session_engagement_v2(p_session_ids)`
 * RPC: one row per session with `kudos_count`, `liked_by_me` and `top_kudosers`.
 *
 * Why not the `kudos` table: its rows embed the giver's profile, and profiles RLS
 * hides anyone who isn't your friend, so a post with 13 kudos from mostly
 * strangers came back with no names and the "Kudos from …" line never drew. The
 * RPC resolves the top givers server side, the way the iPhone shows them.
 */
object Engagement {

    data class Summary(
        val counts: Map<String, Int>,
        val kudosers: Map<String, List<FriendProfile>>,
        val mine: Set<String>,
    ) {
        /** First names, as the card writes them ("Kudos from Shlok and 7 others"). */
        val names: Map<String, List<String>>
            get() = kudosers.mapValues { (_, people) -> people.map(::firstName).filter(String::isNotBlank) }
    }

    suspend fun fetch(sessionIds: List<String>): Summary {
        val ids = sessionIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty() || !Supabase.enabled) return Summary(emptyMap(), emptyMap(), emptySet())
        val body = Supabase.client.postgrest.rpc(
            "list_session_engagement_v2",
            buildJsonObject { putJsonArray("p_session_ids") { ids.forEach { add(JsonPrimitive(it)) } } },
        ).decodeAs<JsonElement>()
        return parse(body)
    }

    /**
     * A session's comments through `list_session_comments_v2(p_session_id)`.
     * The RPC resolves each author's username/display name/avatar server side,
     * so non-friends keep their names instead of collapsing to "Someone".
     * Returns null when the call fails, letting the caller fall back to the old
     * table query.
     */
    suspend fun fetchComments(sessionId: String): List<FeedComment>? {
        if (sessionId.isBlank() || !Supabase.enabled) return null
        return runCatchingCancellable {
            withNetworkTimeout {
                val body = Supabase.client.postgrest.rpc(
                    "list_session_comments_v2",
                    buildJsonObject { put("p_session_id", sessionId) },
                ).decodeAs<JsonElement>()
                parseComments(body)
            }
        }.getOrNull()
    }

    /**
     * Everyone who gave kudos to a session through
     * `list_session_kudosers(p_session_id)`. Includes non-friends. Returns null
     * when the call fails so the sheet can show an honest empty state.
     */
    suspend fun fetchKudosers(sessionId: String): List<FriendProfile>? {
        if (sessionId.isBlank() || !Supabase.enabled) return null
        return runCatchingCancellable {
            withNetworkTimeout {
                val body = Supabase.client.postgrest.rpc(
                    "list_session_kudosers",
                    buildJsonObject { put("p_session_id", sessionId) },
                ).decodeAs<JsonElement>()
                parseKudosers(body)
            }
        }.getOrNull()
    }

    /** Maps `list_session_comments_v2` rows, including reply threading and author fields. */
    fun parseComments(body: JsonElement?): List<FeedComment> {
        val rows: List<JsonObject> = when (body) {
            is JsonArray -> body.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf("rows", "comments", "items")
                .firstNotNullOfOrNull { (body[it] as? JsonArray)?.mapNotNull { e -> e as? JsonObject } }
                ?: if (body.str("id") != null) listOf(body) else emptyList()
            else -> emptyList()
        }
        return rows.map { row ->
            val handle = row.str("username") ?: row.str("handle") ?: ""
            val display = row.str("display_name")?.takeIf(String::isNotBlank) ?: handle
            val gif = mediaUrl(row["gif"])
                ?: mediaUrl(row["photo"])
                ?: row.str("gif_url")
                ?: row.str("media_url")
                ?: row.str("image_url")
            FeedComment(
                id = row.str("id") ?: UUID.randomUUID().toString(),
                authorHandle = handle,
                authorDisplayName = display,
                authorAvatarUrl = row.str("avatar_url"),
                authorId = row.str("author_id") ?: "",
                body = row.str("body") ?: "",
                createdAtSec = row.epochSec("created_at") ?: 0L,
                parentCommentId = row.str("parent_comment_id")?.takeIf(String::isNotBlank),
                likeCount = row.num("kudos_count")?.toInt()?.coerceAtLeast(0) ?: 0,
                likedByMe = row.bool("liked_by_me") == true,
                gifUrl = gif,
            )
        }
    }

    /** Maps `list_session_kudosers` rows, keeping non-friends and their avatars. */
    fun parseKudosers(body: JsonElement?): List<FriendProfile> {
        val rows: List<JsonObject> = when (body) {
            is JsonArray -> body.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf("rows", "kudosers", "items")
                .firstNotNullOfOrNull { (body[it] as? JsonArray)?.mapNotNull { e -> e as? JsonObject } }
                ?: if (body.str("actor_id") != null || body.str("username") != null) listOf(body) else emptyList()
            else -> emptyList()
        }
        return rows.mapNotNull { row ->
            val handle = row.str("username") ?: row.str("handle") ?: ""
            val display = row.str("display_name")?.takeIf(String::isNotBlank) ?: handle
            val id = row.str("actor_id") ?: row.str("user_id") ?: row.str("id") ?: ""
            if (id.isBlank() && handle.isBlank() && display.isBlank()) return@mapNotNull null
            FriendProfile(
                id = id,
                handle = handle,
                displayName = display,
                avatarUrl = row.str("avatar_url"),
            )
        }.distinctBy { it.id.ifBlank { it.handle } }
    }

    /** First word of the display name, else the handle. */
    fun firstName(p: FriendProfile): String =
        p.displayName.trim().substringBefore(' ').ifBlank { p.handle }

    /**
     * Reads the RPC answer loosely: a set-returning function gives an array of rows;
     * a jsonb function may give `{rows|sessions|items: [...]}` or a map keyed by id.
     * `top_kudosers` may be objects (`user_id|id|actor_id`, `username`,
     * `display_name`, `avatar_url`), a JSON string of those, or plain names.
     */
    fun parse(body: JsonElement?): Summary {
        val rows: List<JsonObject> = when (body) {
            is JsonArray -> body.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf("rows", "sessions", "items", "engagement")
                .firstNotNullOfOrNull { (body[it] as? JsonArray)?.mapNotNull { e -> e as? JsonObject } }
                ?: if (body.str("session_id") != null) listOf(body)
                else body.mapNotNull { (k, v) ->
                    (v as? JsonObject)?.let { o -> JsonObject(o + ("session_id" to JsonPrimitive(k))) }
                }
            else -> emptyList()
        }
        val counts = HashMap<String, Int>()
        val people = HashMap<String, List<FriendProfile>>()
        val mine = HashSet<String>()
        for (row in rows) {
            val id = (row.str("session_id") ?: row.str("id"))?.takeIf(String::isNotBlank) ?: continue
            row.num("kudos_count")?.let { counts[id] = it.toInt().coerceAtLeast(0) }
            if (row.bool("liked_by_me") == true) mine += id
            val top = kudosers(row["top_kudosers"])
            if (top.isNotEmpty()) people[id] = top
        }
        return Summary(counts, people, mine)
    }

    private fun kudosers(el: JsonElement?): List<FriendProfile> {
        val arr: JsonArray = when (el) {
            is JsonArray -> el
            is JsonPrimitive -> el.contentOrNull?.takeIf { it.trimStart().startsWith("[") }?.let {
                runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonArray }.getOrNull()
            } ?: return emptyList()
            else -> return emptyList()
        }
        return arr.mapNotNull { e ->
            when (e) {
                is JsonObject -> {
                    val o = (e["profile"] as? JsonObject) ?: e
                    val handle = o.str("username") ?: o.str("handle") ?: ""
                    val display = o.str("display_name") ?: o.str("name") ?: ""
                    if (handle.isBlank() && display.isBlank()) return@mapNotNull null
                    FriendProfile(
                        id = o.str("user_id") ?: o.str("actor_id") ?: o.str("id") ?: "",
                        handle = handle,
                        displayName = display.ifBlank { handle },
                        avatarUrl = o.str("avatar_url"),
                    )
                }
                is JsonPrimitive -> e.contentOrNull?.takeIf(String::isNotBlank)
                    ?.let { FriendProfile(id = "", handle = it, displayName = it) }
                else -> null
            }
        }.distinctBy { it.id.ifBlank { it.handle } }
    }

    private fun mediaUrl(el: JsonElement?): String? = when (el) {
        is JsonNull -> null
        is JsonPrimitive -> el.contentOrNull?.takeIf(String::isNotBlank)
        is JsonObject -> el.str("url") ?: el.str("gif_url") ?: el.str("photo_url") ?: el.str("media_url")
        is JsonArray -> el.firstNotNullOfOrNull(::mediaUrl)
        else -> null
    }

    /** Reads a timestamp that may be epoch seconds, epoch millis, or ISO-8601. */
    private fun JsonObject.epochSec(key: String): Long? {
        val p = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull } ?: return null
        p.longOrNull?.let { return if (it > 100_000_000_000L) it / 1000 else it }
        val s = p.contentOrNull ?: return null
        s.toDoubleOrNull()?.let { return it.toLong() }
        return runCatching { OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()
            ?: runCatching { Instant.parse(s).epochSecond }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(s.replace(' ', 'T')).toEpochSecond() }.getOrNull()
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.num(key: String): Long? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.booleanOrNull ?: it.contentOrNull?.let { c -> c == "t" || c == "1" } }
}
