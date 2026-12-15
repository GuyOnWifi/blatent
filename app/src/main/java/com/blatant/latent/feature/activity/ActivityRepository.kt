package com.blatant.latent.feature.activity

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

/** Who did the thing. Mirrors what list_notifications returns for the actor. */
data class ActivityActor(
    val id: String? = null,
    val handle: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
) {
    /** What the sentence calls them: display name when set, otherwise @handle. */
    val label: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: handle?.takeIf { it.isNotBlank() }
            ?: "Someone"
}

enum class ActivityKind {
    Kudos,
    Comment,
    Mention,
    FriendRequest,
    FriendAccepted,
    Nudge,
    Streak,
    Message,
    Other,
}

data class ActivityItem(
    val id: String,
    val kind: ActivityKind,
    val actors: List<ActivityActor>,
    /** How many additional unnamed people are part of this row ("and 2 others"). */
    val others: Int = 0,
    val createdAt: Long,
    val readAt: String? = null,
    val sessionId: String? = null,
    val commentId: String? = null,
    val friendshipId: String? = null,
    val excerpt: String? = null,
    /** Server-supplied sentence, used as a last-resort fallback. */
    val fallbackText: String? = null,
) {
    val primaryActor: ActivityActor? get() = actors.firstOrNull()
    val handle: String? get() = primaryActor?.handle
}

data class ActivitySnapshot(
    val items: List<ActivityItem> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
    val unread: Int = 0,
)

/**
 * Activity = the shared `notifications` table via `rpc list_notifications(p_limit)`.
 *
 * Live schema probed: notifications(id, recipient_id, actor_id, kind, created_at,
 * read_at, payload). The RPC is the read path (it joins the actor profile and
 * respects RLS). The probe account had zero notifications, so decoding below is
 * deliberately loose: nested `actor` objects and flat `actor_username` style
 * columns both work, and payload fields are read from either `payload` or the
 * row's top level.
 */
object ActivityRepository {

    private val _state = MutableStateFlow(ActivitySnapshot())
    val state: StateFlow<ActivitySnapshot> = _state.asStateFlow()

    private val lock = Mutex()
    private var owner: String? = null

    /** Rows read on this device, so a slow server write doesn't resurrect the dot. */
    private val locallyRead = mutableSetOf<String>()

    private val myId: String?
        get() = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    /** Drops local state on sign-out. */
    fun clear() {
        _state.value = ActivitySnapshot()
        owner = null
        locallyRead.clear()
    }

    suspend fun refresh() {
        val me = myId
        if (!Supabase.enabled || me == null) {
            _state.value = ActivitySnapshot(loaded = true)
            return
        }
        lock.withLock {
            if (owner != me) {
                owner = me
                locallyRead.clear()
                _state.value = ActivitySnapshot()
            }
            val old = _state.value
            val rows = try {
                withNetworkTimeout {
                    Supabase.client.postgrest
                        .rpc(
                            "list_notifications",
                            buildJsonObject { put("p_limit", 100) },
                        )
                        .decodeList<JsonObject>()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (rows == null) {
                _state.value = old.copy(loaded = true, failed = true)
                return@withLock
            }
            val items = mergeKudos(rows.mapNotNull { it.toActivityItem() })
            val unread = items.count { it.readAt == null && it.id !in locallyRead }
            _state.value = ActivitySnapshot(
                items = items,
                loaded = true,
                failed = false,
                unread = unread,
            )
        }
    }

    /**
     * Marks everything read: optimistically on device, then best-effort on the
     * server (`notifications.read_at`). Failure is silent — the screen still shows
     * the activity, and the next open simply tries again.
     */
    suspend fun markAllRead() {
        val me = myId ?: return
        val current = _state.value
        val ids = current.items.filter { it.readAt == null && it.id !in locallyRead }.map { it.id }
        if (ids.isEmpty() && current.unread == 0) return
        locallyRead += ids
        _state.value = current.copy(
            items = current.items.map { if (it.id in locallyRead && it.readAt == null) it.copy(readAt = "local") else it },
            unread = current.items.count { it.readAt == null && it.id !in locallyRead },
        )
        if (!Supabase.enabled) return
        runCatching {
            val now = Instant.now().toString()
            withNetworkTimeout {
                Supabase.client.from("notifications").update({ set("read_at", now) }) {
                    filter {
                        eq("recipient_id", me)
                        filter("read_at", FilterOperator.IS, "null")
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------- decoding

    private fun JsonObject.toActivityItem(): ActivityItem? {
        val payload = obj("payload") ?: JsonObject(emptyMap())
        val kindRaw = (str("kind") ?: str("type") ?: payload.str("kind") ?: payload.str("type") ?: "").lowercase()
        val kind = kindFor(kindRaw)
        val id = str("id")
            ?: payload.str("id")
            ?: (str("created_at") ?: "") + ":" + (actorObj()?.str("id") ?: "") + ":" + kindRaw
        val createdAt = parseTime(str("created_at") ?: payload.str("created_at")
            ?: str("createdAt") ?: payload.str("createdAt")) ?: 0L
        val actors = mutableListOf<ActivityActor>()
        actorObj()?.toActor()?.let { actors += it }
        val payloadActors = payload.arr("actors") ?: arr("actors")
        payloadActors?.forEach { el ->
            when (el) {
                is JsonObject -> el.toActor()?.let { actors += it }
                is JsonPrimitive -> if (!el.isString || el.content.isNotBlank()) {
                    actors += ActivityActor(displayName = el.content.removePrefix("@"))
                }
                else -> Unit
            }
        }
        val extraNames = payload.arr("names") ?: arr("names")
        extraNames?.forEach { el ->
            (el as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let {
                actors += ActivityActor(displayName = it.removePrefix("@"))
            }
        }
        // De-duplicate by id/handle/name while keeping order.
        val distinctActors = actors.distinctBy {
            it.id ?: it.handle ?: it.displayName ?: it.label
        }
        val totalCount = payload.int("count") ?: int("count") ?: payload.int("total") ?: int("total")
        val explicitOthers = payload.int("others") ?: int("others")
        val others = when {
            explicitOthers != null -> explicitOthers.coerceAtLeast(0)
            totalCount != null && totalCount > distinctActors.size -> totalCount - distinctActors.size
            else -> 0
        }
        val excerpt = listOf(
            "comment", "comment_body", "body", "text", "message", "excerpt", "snippet", "preview",
            "session_title", "title", "nudge_message",
        ).firstNotNullOfOrNull { key ->
            (payload.str(key) ?: str(key))?.takeIf { it.isNotBlank() }
        }
        val fallback = (str("text") ?: payload.str("text") ?: payload.str("body") ?: payload.str("message"))
            ?.takeIf { it.isNotBlank() && excerpt == it }
        return ActivityItem(
            id = id,
            kind = kind,
            actors = distinctActors,
            others = others,
            createdAt = createdAt,
            readAt = str("read_at") ?: str("readAt") ?: payload.str("read_at"),
            sessionId = payload.str("session_id") ?: str("session_id") ?: payload.str("sessionId"),
            commentId = payload.str("comment_id") ?: str("comment_id") ?: payload.str("commentId"),
            friendshipId = payload.str("friendship_id") ?: str("friendship_id"),
            excerpt = excerpt,
            fallbackText = fallback,
        )
    }

    private fun JsonObject.actorObj(): JsonObject? {
        val nested = obj("actor") ?: obj("profile") ?: obj("profiles") ?: obj("user")
        if (nested != null) return nested
        // Flat joined columns, e.g. actor_username / actor_display_name / actor_avatar_url,
        // or the row itself carrying username/display_name.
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

    private fun kindFor(raw: String): ActivityKind = when {
        raw.startsWith("kudos") || raw == "like" || raw == "session_kudos" -> ActivityKind.Kudos
        raw.contains("mention") -> ActivityKind.Mention
        raw.contains("comment") || raw.contains("reply") -> ActivityKind.Comment
        raw.contains("accept") || raw == "friend_accepted" || raw == "friendship_accepted" -> ActivityKind.FriendAccepted
        raw.contains("friend") && raw.contains("request") -> ActivityKind.FriendRequest
        raw.contains("friend") -> ActivityKind.FriendRequest
        raw.contains("nudge") -> ActivityKind.Nudge
        raw.contains("streak") -> ActivityKind.Streak
        raw.contains("message") || raw.contains("dm") -> ActivityKind.Message
        else -> ActivityKind.Other
    }

    /**
     * The iPhone folds kudos on the same session into one row ("ace, Amy and 2
     * others gave your session kudos."). If the server returns individual rows
     * in the same burst, fold neighbours on the same session that are close in
     * time; an already-aggregated row (with its own actors/count) stays as is.
     */
    private fun mergeKudos(items: List<ActivityItem>): List<ActivityItem> {
        if (items.size < 2) return items
        val sorted = items.sortedByDescending { it.createdAt }
        val out = mutableListOf<ActivityItem>()
        for (item in sorted) {
            val last = out.lastOrNull()
            val canMerge = last != null &&
                item.kind == ActivityKind.Kudos &&
                last.kind == ActivityKind.Kudos &&
                item.sessionId != null &&
                item.sessionId == last.sessionId &&
                last.others == 0 && item.others == 0 &&
                kotlin.math.abs(last.createdAt - item.createdAt) <= 30 * 60L
            if (canMerge && last != null) {
                val mergedActors = (last.actors + item.actors)
                    .distinctBy { it.id ?: it.handle ?: it.displayName ?: it.label }
                // Keep the first two names visible; the rest become "and N others".
                val visible = mergedActors.take(2)
                val extra = mergedActors.size - visible.size
                out[out.lastIndex] = last.copy(
                    id = last.id,
                    actors = visible,
                    others = last.others + item.others + extra,
                    readAt = last.readAt?.takeIf { it != "local" } ?: item.readAt,
                )
            } else {
                out += item
            }
        }
        return out
    }

    private fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { n -> return if (n > 10_000_000_000L) n / 1000 else n }
        runCatching { return Instant.parse(raw).epochSecond }
        runCatching { return OffsetDateTime.parse(raw).toInstant().epochSecond }
        runCatching { return Instant.parse(raw.replace(" ", "T")).epochSecond }
        return null
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonElement)?.let { el ->
            when (el) {
                is JsonNull -> null
                is JsonPrimitive -> el.content.takeIf { it.isNotBlank() }
                else -> null
            }
        }

    private fun JsonObject.int(key: String): Int? = str(key)?.toIntOrNull()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
}
