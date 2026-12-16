package com.blatant.latent.feature.activity

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Pure activity logic: decoding server rows, folding kudos per session, and
 * the Today / Yesterday / This week / … sections. Kept free of Android and
 * network types so it runs in plain JVM unit tests.
 */
internal object ActivityLogic {

    /**
     * What we ask `list_activity` for. Messages are deliberately absent: they live
     * in Messages, never in Activity. Several spellings per kind because the
     * function filters on the raw `notifications.kind` text; an unknown spelling
     * simply matches nothing.
     */
    val ACTIVITY_KINDS: List<String> = listOf(
        "kudos", "session_kudos", "comment_kudos", "comment_like",
        "comment", "comment_reply", "reply",
        "mention", "comment_mention",
        "friend_request", "friend_accepted", "friend_accept", "friendship_accepted",
        "nudge", "streak",
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * The RPC body as rows, whatever shape it came back in: a plain array (a
     * `setof` function), a `{items|activity|rows|data: [...]}` envelope (a jsonb
     * function), or PostgREST's single-column wrap `[{"list_activity": [...]}]`.
     */
    fun rowsFromBody(body: String): List<JsonObject> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        return unwrap(root, depth = 0)
    }

    private fun unwrap(el: JsonElement, depth: Int): List<JsonObject> {
        if (depth > 3) return emptyList()
        return when (el) {
            is JsonArray -> {
                val objs = el.filterIsInstance<JsonObject>()
                // [{"list_activity": [...]}]: one row with one column holding everything.
                if (objs.size == 1 && objs[0].size == 1) {
                    val only = objs[0].values.first()
                    if (only is JsonArray || (only is JsonObject && only.looksLikeEnvelope())) {
                        return unwrap(only, depth + 1)
                    }
                }
                objs
            }
            is JsonObject -> {
                val key = ENVELOPE_KEYS.firstOrNull { el[it] is JsonArray }
                when {
                    key != null -> unwrap(el[key]!!, depth + 1)
                    el.size == 1 && el.values.first() is JsonArray -> unwrap(el.values.first(), depth + 1)
                    el.containsKey("kind") || el.containsKey("type") || el.containsKey("id") -> listOf(el)
                    else -> emptyList()
                }
            }
            else -> emptyList()
        }
    }

    private val ENVELOPE_KEYS = listOf("items", "activity", "activities", "rows", "data", "notifications", "results")

    private fun JsonObject.looksLikeEnvelope(): Boolean = ENVELOPE_KEYS.any { this[it] is JsonArray }

    // ------------------------------------------------------------- decoding

    fun parseRow(row: JsonObject): ActivityItem? {
        val payload = row.obj("payload") ?: row.obj("data") ?: row.obj("meta") ?: JsonObject(emptyMap())
        val kindRaw = (row.str("kind") ?: row.str("type") ?: row.str("activity_kind")
            ?: payload.str("kind") ?: payload.str("type") ?: "").lowercase()
        val kind = kindFor(kindRaw)
        val primary = row.actorObj()?.toActor()
        val id = row.str("id") ?: row.str("notification_id") ?: payload.str("id")
            ?: ((row.str("created_at") ?: "") + ":" + (primary?.id ?: "") + ":" + kindRaw)
        val createdAt = parseTime(
            row.str("created_at") ?: payload.str("created_at") ?: row.str("createdAt")
                ?: row.str("last_at") ?: row.str("latest_at") ?: row.str("updated_at"),
        ) ?: 0L

        val actors = mutableListOf<ActivityActor>()
        primary?.let { actors += it }
        (row.arr("actors") ?: payload.arr("actors"))?.forEach { el ->
            when (el) {
                is JsonObject -> el.toActor()?.let { actors += it }
                is JsonPrimitive -> if (el.content.isNotBlank()) {
                    actors += ActivityActor(displayName = el.content.removePrefix("@"))
                }
                else -> Unit
            }
        }
        (row.arr("names") ?: payload.arr("names"))?.forEach { el ->
            (el as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let {
                actors += ActivityActor(displayName = it.removePrefix("@"))
            }
        }
        val distinctActors = actors.distinctBy { it.key }

        val totalCount = listOf("actor_count", "actors_count", "count", "total", "total_count")
            .firstNotNullOfOrNull { payload.int(it) ?: row.int(it) }
        val explicitOthers = payload.int("others") ?: row.int("others") ?: row.int("others_count")
        val others = when {
            explicitOthers != null -> explicitOthers.coerceAtLeast(0)
            totalCount != null && totalCount > distinctActors.size -> totalCount - distinctActors.size
            else -> 0
        }

        val excerpt = listOf(
            "comment", "comment_body", "body", "text", "message", "excerpt", "snippet", "preview",
            "nudge_message", "session_title", "title",
        ).firstNotNullOfOrNull { key -> (payload.str(key) ?: row.str(key))?.takeIf { it.isNotBlank() } }

        val sessionObj = row.obj("session") ?: payload.obj("session")
        val targetType = (row.str("target_type") ?: payload.str("target_type") ?: row.str("subject_type") ?: "").lowercase()
        val sessionId = payload.str("session_id") ?: row.str("session_id") ?: payload.str("sessionId")
            ?: sessionObj?.str("id")
            ?: (row.str("target_id") ?: payload.str("target_id") ?: row.str("subject_id"))
                ?.takeIf { targetType.contains("session") }
        val thumb = THUMB_KEYS.firstNotNullOfOrNull { k ->
            payload.str(k) ?: row.str(k) ?: sessionObj?.str(k)
        }?.takeIf { it.startsWith("http") }

        val readFlag = (row["is_read"] ?: row["read"] ?: row["seen"]) as? JsonPrimitive
        val readAt = row.str("read_at") ?: row.str("readAt") ?: payload.str("read_at") ?: row.str("seen_at")
            ?: if (readFlag?.booleanOrNull == true) "server" else null

        return ActivityItem(
            id = id,
            kind = kind,
            actors = distinctActors,
            others = others,
            createdAt = createdAt,
            readAt = readAt,
            sessionId = sessionId,
            commentId = payload.str("comment_id") ?: row.str("comment_id") ?: payload.str("commentId"),
            friendshipId = payload.str("friendship_id") ?: row.str("friendship_id"),
            excerpt = excerpt,
            fallbackText = (row.str("text") ?: payload.str("text") ?: payload.str("body") ?: payload.str("message"))
                ?.takeIf { it.isNotBlank() },
            thumbnailUrl = thumb,
            memberIds = listOf(id),
        )
    }

    private val THUMB_KEYS = listOf(
        "session_thumbnail_url", "thumbnail_url", "poster_url", "session_poster_url", "thumb_url", "cover_url",
    )

    private fun JsonObject.actorObj(): JsonObject? {
        val nested = obj("actor") ?: obj("profile") ?: obj("profiles") ?: obj("user") ?: obj("from")
        if (nested != null) return nested
        val username = str("actor_username") ?: str("actor_handle") ?: str("username")
        val display = str("actor_display_name") ?: str("actor_name") ?: str("display_name")
        val avatar = str("actor_avatar_url") ?: str("actor_avatar") ?: str("avatar_url")
        val actorId = str("actor_id")
        if (username == null && display == null && avatar == null && actorId == null) return null
        return buildJsonObject {
            actorId?.let { put("id", it) }
            username?.let { put("username", it) }
            display?.let { put("display_name", it) }
            avatar?.let { put("avatar_url", it) }
        }
    }

    private fun JsonObject.toActor(): ActivityActor? {
        val handle = str("username") ?: str("handle")
        val display = str("display_name") ?: str("name") ?: str("displayName")
        val id = str("id") ?: str("user_id") ?: str("actor_id")
        val avatar = str("avatar_url") ?: str("avatarUrl") ?: str("avatar")
        if (handle == null && display == null && avatar == null && id == null) return null
        return ActivityActor(id = id, handle = handle, displayName = display, avatarUrl = avatar)
    }

    fun kindFor(raw: String): ActivityKind = when {
        raw.contains("message") || raw == "dm" || raw.startsWith("dm_") || raw == "chat" -> ActivityKind.Message
        raw.contains("comment") && (raw.contains("kudos") || raw.contains("like")) -> ActivityKind.CommentLike
        raw.startsWith("kudos") || raw == "like" || raw.endsWith("_kudos") -> ActivityKind.Kudos
        raw.contains("mention") -> ActivityKind.Mention
        raw.contains("comment") || raw.contains("reply") -> ActivityKind.Comment
        raw.contains("friend") && raw.contains("accept") -> ActivityKind.FriendAccepted
        raw.contains("accept") -> ActivityKind.FriendAccepted
        raw.contains("friend") -> ActivityKind.FriendRequest
        raw.contains("nudge") -> ActivityKind.Nudge
        raw.contains("streak") -> ActivityKind.Streak
        else -> ActivityKind.Other
    }

    // ------------------------------------------------------------- grouping

    /**
     * Folds every kudos on the same session into one row, however far apart they
     * arrived: "A, B and N others gave your session kudos." The row sits at the
     * newest kudos's time and is unread while any member is unread. Rows without
     * a session id are left alone.
     */
    fun groupKudosBySession(items: List<ActivityItem>): List<ActivityItem> {
        val sorted = items.sortedByDescending { it.createdAt }
        val groups = LinkedHashMap<String, MutableList<ActivityItem>>()
        val out = mutableListOf<Any>() // ActivityItem or group key, in newest-first order
        for (item in sorted) {
            val sid = item.sessionId
            if (item.kind == ActivityKind.Kudos && sid != null) {
                val list = groups[sid]
                if (list == null) {
                    groups[sid] = mutableListOf(item)
                    out += GroupKey(sid)
                } else {
                    list += item
                }
            } else {
                out += item
            }
        }
        return out.map { entry ->
            if (entry is GroupKey) mergeGroup(groups.getValue(entry.sessionId)) else entry as ActivityItem
        }
    }

    private data class GroupKey(val sessionId: String)

    private fun mergeGroup(members: List<ActivityItem>): ActivityItem {
        val newest = members.first()
        if (members.size == 1) return newest
        val actors = members.flatMap { it.actors }.distinctBy { it.key }
        // People the server already counted but didn't name. A pre-aggregated row
        // can overlap with single rows; we can't tell, so keep the biggest figure.
        val unnamed = members.maxOf { it.others }
        val visible = actors.take(2)
        return newest.copy(
            actors = visible,
            others = (actors.size - visible.size) + unnamed,
            readAt = if (members.any { it.readAt == null }) null else newest.readAt,
            thumbnailUrl = members.firstNotNullOfOrNull { it.thumbnailUrl },
            memberIds = members.flatMap { it.memberIds }.distinct(),
        )
    }

    // ------------------------------------------------------------- sections

    const val TODAY = "Today"
    const val YESTERDAY = "Yesterday"
    const val THIS_WEEK = "This week"
    const val THIS_MONTH = "This month"
    const val EARLIER = "Earlier"

    fun sectionFor(epochSec: Long, today: LocalDate, zone: ZoneId): String {
        val date = Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate()
        return when {
            !date.isBefore(today) -> TODAY
            date == today.minusDays(1) -> YESTERDAY
            date.isAfter(today.minusDays(7)) -> THIS_WEEK
            date.isAfter(today.minusDays(30)) -> THIS_MONTH
            else -> EARLIER
        }
    }

    /** Newest first, split into the fixed sections in their fixed order. */
    fun sections(
        items: List<ActivityItem>,
        today: LocalDate,
        zone: ZoneId,
    ): List<Pair<String, List<ActivityItem>>> {
        val grouped = LinkedHashMap<String, MutableList<ActivityItem>>()
        listOf(TODAY, YESTERDAY, THIS_WEEK, THIS_MONTH, EARLIER).forEach { grouped[it] = mutableListOf() }
        items.sortedByDescending { it.createdAt }.forEach { grouped.getValue(sectionFor(it.createdAt, today, zone)) += it }
        return grouped.filterValues { it.isNotEmpty() }.map { it.key to it.value }
    }

    // ------------------------------------------------------------- names

    /** The sentence's subject, split so the UI can bold names and not the glue. */
    sealed interface NamePart {
        data class Name(val text: String) : NamePart
        data class Glue(val text: String) : NamePart
    }

    fun nameParts(names: List<String>, others: Int): List<NamePart> {
        val clean = names.map { it.trim() }.filter { it.isNotBlank() }
        val othersText = if (others == 1) "1 other" else "$others others"
        return when {
            clean.isEmpty() && others > 0 ->
                listOf(NamePart.Name(if (others == 1) "1 person" else "$others people"))
            clean.isEmpty() -> listOf(NamePart.Name("Someone"))
            others > 0 && clean.size >= 2 -> listOf(
                NamePart.Name(clean[0]), NamePart.Glue(", "), NamePart.Name(clean[1]),
                NamePart.Glue(" and "), NamePart.Name(othersText),
            )
            others > 0 -> listOf(NamePart.Name(clean[0]), NamePart.Glue(" and "), NamePart.Name(othersText))
            clean.size == 1 -> listOf(NamePart.Name(clean[0]))
            else -> buildList {
                clean.dropLast(1).forEachIndexed { i, n ->
                    if (i > 0) add(NamePart.Glue(", "))
                    add(NamePart.Name(n))
                }
                add(NamePart.Glue(" and "))
                add(NamePart.Name(clean.last()))
            }
        }
    }

    fun namesPhrase(names: List<String>, others: Int): String =
        nameParts(names, others).joinToString("") {
            when (it) {
                is NamePart.Name -> it.text
                is NamePart.Glue -> it.text
            }
        }

    // ------------------------------------------------------------- json bits

    fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { n -> return if (n > 10_000_000_000L) n / 1000 else n }
        runCatching { return Instant.parse(raw).epochSecond }
        runCatching { return OffsetDateTime.parse(raw).toInstant().epochSecond }
        runCatching { return OffsetDateTime.parse(raw.replace(" ", "T")).toInstant().epochSecond }
        runCatching { return Instant.parse(raw.replace(" ", "T")).epochSecond }
        // Postgres short offsets: "2026-12-16 10:00:00+00"
        runCatching { return OffsetDateTime.parse(raw.replace(" ", "T") + ":00").toInstant().epochSecond }
        return null
    }

    private fun JsonObject.str(key: String): String? =
        when (val el = this[key]) {
            null, is JsonNull -> null
            is JsonPrimitive -> el.content.takeIf { it.isNotBlank() }
            else -> null
        }

    private fun JsonObject.int(key: String): Int? = str(key)?.toDoubleOrNull()?.toInt()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
}
