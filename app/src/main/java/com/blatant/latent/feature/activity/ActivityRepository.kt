package com.blatant.latent.feature.activity

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
import com.blatant.latent.feature.profile.ProfileRemote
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/** Who did the thing. */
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

    /** Identity for de-duplication across rows. */
    internal val key: String get() = id ?: handle ?: displayName ?: label
}

enum class ActivityKind {
    Kudos,
    CommentLike,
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
    /** Session poster for the right-hand thumbnail, when the row carried one. */
    val thumbnailUrl: String? = null,
    /** Server row ids folded into this row (kudos grouped by session). */
    val memberIds: List<String> = listOf(id),
) {
    val primaryActor: ActivityActor? get() = actors.firstOrNull()
    val handle: String? get() = primaryActor?.handle
}

data class ActivitySnapshot(
    val items: List<ActivityItem> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
    val unread: Int = 0,
    /** Session id → signed poster URL for rows whose payload had none. */
    val thumbnails: Map<String, String> = emptyMap(),
)

/**
 * Activity, read the way the iPhone reads it: `rpc list_activity(p_kinds, p_limit)`
 * over the shared `notifications` table, asking only for activity kinds so
 * direct messages stay in Messages. If that call fails (older backend, a kind
 * the function rejects) we fall back to `list_notifications(p_limit)` and drop
 * message rows on device. Decoding is deliberately loose (see [ActivityLogic]).
 */
object ActivityRepository {

    private val _state = MutableStateFlow(ActivitySnapshot())
    val state: StateFlow<ActivitySnapshot> = _state.asStateFlow()

    private val lock = Mutex()
    private var owner: String? = null

    /** Rows read on this device, so a slow server write doesn't resurrect the dot. */
    private val locallyRead = mutableSetOf<String>()

    /** Signed poster URLs expire; re-sign after this long. */
    private const val THUMB_TTL_MS = 30 * 60 * 1000L
    private var thumbsFetchedAt = 0L

    private val myId: String?
        get() = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    /** Drops local state on sign-out. */
    fun clear() {
        _state.value = ActivitySnapshot()
        owner = null
        locallyRead.clear()
        thumbsFetchedAt = 0L
    }

    private fun ActivityItem.isUnread(): Boolean =
        readAt == null && memberIds.any { it !in locallyRead }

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
                thumbsFetchedAt = 0L
                _state.value = ActivitySnapshot()
            }
            val old = _state.value
            val rows = fetchRows()
            if (rows == null) {
                _state.value = old.copy(loaded = true, failed = true)
                return@withLock
            }
            val parsed = rows.mapNotNull { ActivityLogic.parseRow(it) }
                .filter { it.kind != ActivityKind.Message }
                .distinctBy { it.id }
            val items = ActivityLogic.groupKudosBySession(parsed)
            val now = System.currentTimeMillis()
            val keptThumbs = if (now - thumbsFetchedAt > THUMB_TTL_MS) emptyMap() else old.thumbnails
            _state.value = ActivitySnapshot(
                items = items,
                loaded = true,
                failed = false,
                unread = items.count { it.isUnread() },
                thumbnails = keptThumbs,
            )

            // Posters for session rows the payload didn't carry one for.
            val missing = items.asSequence()
                .filter { it.thumbnailUrl == null && it.sessionId != null && it.kind.showsSession() }
                .mapNotNull { it.sessionId }
                .filter { it !in keptThumbs }
                .distinct()
                .toList()
            if (missing.isNotEmpty()) {
                val fetched = try {
                    withNetworkTimeout { ProfileRemote.posterUrls(missing) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyMap()
                }
                if (keptThumbs.isEmpty()) thumbsFetchedAt = now
                _state.value = _state.value.copy(thumbnails = keptThumbs + fetched)
            }
        }
    }

    /** list_activity first; list_notifications when it fails or says nothing. Null when both fail. */
    private suspend fun fetchRows(): List<JsonObject>? {
        val activity = try {
            withNetworkTimeout {
                val body = Supabase.client.postgrest
                    .rpc(
                        "list_activity",
                        buildJsonObject {
                            put("p_kinds", JsonArray(ActivityLogic.ACTIVITY_KINDS.map { JsonPrimitive(it) }))
                            put("p_limit", 100)
                        },
                    )
                    .data
                ActivityLogic.rowsFromBody(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (!activity.isNullOrEmpty()) return activity
        val legacy = try {
            withNetworkTimeout {
                val body = Supabase.client.postgrest
                    .rpc("list_notifications", buildJsonObject { put("p_limit", 100) })
                    .data
                ActivityLogic.rowsFromBody(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return legacy ?: activity
    }

    /**
     * Marks everything read: optimistically on device, then best-effort on the
     * server (`notifications.read_at`). Failure is silent — the screen still shows
     * the activity, and the next open simply tries again.
     */
    suspend fun markAllRead() {
        val me = myId ?: return
        val current = _state.value
        val ids = current.items.filter { it.isUnread() }.flatMap { it.memberIds }
        if (ids.isEmpty() && current.unread == 0) return
        locallyRead += ids
        _state.value = current.copy(
            items = current.items.map { if (it.readAt == null && !it.isUnread()) it.copy(readAt = "local") else it },
            unread = current.items.count { it.isUnread() },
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
}

/** Rows about one of your sessions: these show its poster on the right and open it. */
internal fun ActivityKind.showsSession(): Boolean =
    this == ActivityKind.Kudos || this == ActivityKind.Comment ||
        this == ActivityKind.Mention || this == ActivityKind.CommentLike
