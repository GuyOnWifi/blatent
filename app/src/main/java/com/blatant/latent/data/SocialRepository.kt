package com.blatant.latent.data

import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.Supabase
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * The study-group board for one week. The standings are the leaderboard rows;
 * [daily] holds each person's running total at the end of every day (Sunday
 * first), which is what the race chart draws. [meHandle] tells the chart which
 * line to paint butter.
 */
data class GroupBoard(
    val standings: List<GroupStanding>,
    val daily: Map<String, LongArray>,
    val meHandle: String?,
    val weekStartSec: Long,
)

/**
 * The social half: friends' feeds, kudos, comments, nudges, live-now and the
 * study-group board. Everything here talks to the same Supabase the iPhone
 * writes to. Without a configured key these surfaces stay honest but local:
 * empty states that say so.
 *
 * Rows are decoded as plain [JsonObject]s rather than @Serializable classes.
 * The schema below is our best reading of the iOS app, and loose decoding
 * means one renamed column degrades a field instead of the whole feed.
 *
 * The live schema (probed against api.trylatent.co with a real user token):
 *  - profiles(id, username, display_name, avatar_url, bio, settings, ...)
 *  - sessions(id, owner_id, work_type_id, started_at, ended_at, duration_secs,
 *    visibility private|friends|group, feed_published_at, capture_mode, time_zone, ...)
 *  - work_types(id, owner_id, label, color, ...): a session's "tag"
 *  - session_tags(session_id, label, seconds, sort_order)
 *  - media(session_id, owner_id, kind, storage_key, thumbnail_key, ...)
 *  - kudos(id, session_id, actor_id, created_at)
 *  - comments(id, session_id, author_id, body, created_at, parent_comment_id, ...)
 *  - presence(user_id, active_session_id, is_active, started_at, last_heartbeat)
 *  - friendships(requester_id, addressee_id, status)
 *  - rpc send_nudge(p_recipient_id, p_message), start_presence(p_session_id),
 *    heartbeat_presence(), clear_presence()
 * Timestamps are timestamptz (ISO-8601); epoch seconds are still understood.
 */
class SocialRepository(private val db: AppDatabase) {

    private val _myKudos = MutableStateFlow<Set<String>>(emptySet())

    /** Session ids you've given kudos to. Updated optimistically on tap. */
    val myKudos: StateFlow<Set<String>> = _myKudos.asStateFlow()

    /** Pokes every open flow to refetch, after we write something ourselves. */
    private val localChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    private val myId: String?
        get() = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    // ---------------------------------------------------------------- feed

    /** Friends' shared sessions, newest first. Refetches on realtime changes. */
    fun feed(): Flow<List<FeedItem>> = whenSignedIn(emptyList()) {
        flow {
            emit(fetchFeed())
            changes("feed", listOf("sessions", "kudos", "comments")).collect { emit(fetchFeed()) }
        }
    }

    /**
     * One card by id. Tries the shared backend first, then your own phone, so
     * your own sessions open even when you're signed out.
     */
    fun feedItem(sessionId: String): Flow<FeedItem?> = flow {
        emit(fetchOne(sessionId) ?: localItem(sessionId))
        if (myId == null) return@flow
        changes("session-$sessionId", listOf("kudos", "comments")).collect {
            emit(fetchOne(sessionId) ?: localItem(sessionId))
        }
    }

    /** Re-runs [block] whenever the signed-in user changes; signed out is just [empty]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> whenSignedIn(empty: T, block: () -> Flow<T>): Flow<T> =
        Supabase.userId.flatMapLatest { if (it == null) flowOf(empty) else block() }

    private suspend fun fetchFeed(): List<FeedItem> = runCatching {
        Supabase.client.from("sessions")
            .select(Columns.raw(FEED_COLUMNS)) {
                filter {
                    neq("visibility", Privacy.Private.wire)
                    // drafts that were never posted don't belong in a feed
                    filterNot("feed_published_at", FilterOperator.IS, "null")
                }
                order("started_at", Order.DESCENDING)
                limit(50)
            }
            .decodeList<JsonObject>()
            .map(::toFeedItem)
    }.getOrDefault(emptyList())

    private suspend fun fetchOne(sessionId: String): FeedItem? {
        if (!Supabase.enabled || myId == null) return null
        return runCatching {
            Supabase.client.from("sessions")
                .select(Columns.raw(FEED_COLUMNS)) {
                    filter { eq("id", sessionId) }
                    limit(1)
                }
                .decodeList<JsonObject>()
                .firstOrNull()
                ?.let(::toFeedItem)
        }.getOrNull()
    }

    private suspend fun localItem(sessionId: String): FeedItem? {
        val row = runCatching { db.sessionDao().byId(sessionId) }.getOrNull() ?: return null
        return FeedItem(
            session = Session(
                id = row.id,
                startedAtSec = row.startedAtSec,
                durationSec = row.durationSec,
                tag = row.tag,
                privacy = row.privacy,
                videoLocalPath = row.videoLocalPath,
                videoRemoteUrl = row.videoRemoteUrl,
                thumbnailLocalPath = row.thumbnailLocalPath,
                thumbnailRemoteUrl = row.thumbnailRemoteUrl,
                kudosCount = row.kudosCount,
                commentCount = row.commentCount,
                sharedAtSec = row.sharedAtSec,
            ),
            author = FriendProfile(id = "me", handle = "you", displayName = "You"),
            kudosUsers = emptyList(),
        )
    }

    private fun toFeedItem(row: JsonObject): FeedItem {
        val me = myId
        val kudos = row.arr("kudos")
        val sessionId = row.str("id") ?: ""
        if (me != null) {
            val mine = kudos.any { it.str("actor_id") == me }
            _myKudos.update { if (mine) it + sessionId else it - sessionId }
        }
        return FeedItem(
            session = Session(
                id = sessionId,
                startedAtSec = row.epochSec("started_at") ?: 0,
                durationSec = row.long("duration_secs") ?: 0,
                tag = row.obj("work_type")?.str("label"),
                privacy = Privacy.fromWire(row.str("visibility")),
                // clips live in a private object store behind a presign service we
                // can't reach, so remote media stays null until that is wired
                videoRemoteUrl = null,
                thumbnailRemoteUrl = null,
                kudosCount = row.count("kudos") ?: kudos.size,
                commentCount = row.count("comments") ?: 0,
                sharedAtSec = row.epochSec("feed_published_at"),
            ),
            author = row.obj("owner").toProfile(fallbackId = row.str("owner_id")),
            // first names, the way the card says "Kudos from Shlok and 7 others"
            // (a non-friend's profile is hidden by RLS, so they're simply not named)
            kudosUsers = kudos.mapNotNull { k ->
                val u = k.obj("actor")
                u?.str("display_name")?.substringBefore(' ')?.takeIf(String::isNotBlank)
                    ?: u?.str("username")
            },
        )
    }

    // --------------------------------------------------------------- kudos

    /** Kudos: the heart. One tap, counted on everyone's side. */
    suspend fun setKudos(sessionId: String, on: Boolean) {
        _myKudos.update { if (on) it + sessionId else it - sessionId }
        if (!Supabase.enabled) return
        val me = myId ?: return
        runCatching {
            if (on) {
                Supabase.client.from("kudos").insert(buildJsonObject {
                    put("session_id", sessionId)
                    put("actor_id", me)
                })
            } else {
                Supabase.client.from("kudos").delete {
                    filter {
                        eq("session_id", sessionId)
                        eq("actor_id", me)
                    }
                }
            }
        }
        localChanges.tryEmit(Unit)
    }

    // ------------------------------------------------------------ comments

    fun comments(sessionId: String): Flow<List<FeedComment>> = whenSignedIn(emptyList()) {
        flow {
            emit(fetchComments(sessionId))
            changes("comments-$sessionId", listOf("comments")).collect {
                emit(fetchComments(sessionId))
            }
        }
    }

    private suspend fun fetchComments(sessionId: String): List<FeedComment> = runCatching {
        Supabase.client.from("comments")
            .select(Columns.raw("id, body, created_at, author_id, author:profiles!author_id(username, avatar_url)")) {
                filter { eq("session_id", sessionId) }
                order("created_at", Order.ASCENDING)
            }
            .decodeList<JsonObject>()
            .map { row ->
                FeedComment(
                    id = row.str("id") ?: UUID.randomUUID().toString(),
                    authorHandle = row.obj("author")?.str("username") ?: "",
                    authorAvatarUrl = row.obj("author")?.str("avatar_url"),
                    body = row.str("body") ?: "",
                    createdAtSec = row.epochSec("created_at") ?: 0,
                )
            }
    }.getOrDefault(emptyList())

    /** Returns true when the comment made it to the server. */
    suspend fun addComment(sessionId: String, body: String): Boolean {
        if (!Supabase.enabled || body.isBlank()) return false
        val me = myId ?: return false
        val ok = runCatching {
            Supabase.client.from("comments").insert(buildJsonObject {
                put("session_id", sessionId)
                put("author_id", me)
                put("body", body.trim())
            })
        }.isSuccess
        localChanges.tryEmit(Unit)
        return ok
    }

    // ------------------------------------------------------------ live now

    /** Friends (and you) locked in right now, with their clocks as of the fetch. */
    fun liveNow(): Flow<List<LiveNowUser>> = whenSignedIn(emptyList()) {
        flow {
            emit(fetchLive())
            changes("live", listOf("presence")).collect { emit(fetchLive()) }
        }
    }

    /**
     * Live is the presence table: one row per person, flipped on by start_presence
     * and kept warm by heartbeats. A row whose heartbeat went quiet is a phone
     * that died mid-session, so only fresh ones count.
     */
    private suspend fun fetchLive(): List<LiveNowUser> = runCatching {
        val now = System.currentTimeMillis() / 1000
        Supabase.client.from("presence")
            .select(Columns.raw("user_id, started_at, last_heartbeat, profile:profiles!user_id(username, display_name, avatar_url)")) {
                filter { eq("is_active", true) }
            }
            .decodeList<JsonObject>()
            .filter { now - (it.epochSec("last_heartbeat") ?: 0) < PRESENCE_FRESH_SEC }
            .map { row ->
                val u = row.obj("profile")
                LiveNowUser(
                    handle = u?.str("username") ?: "",
                    displayName = u?.str("display_name") ?: u?.str("username") ?: "",
                    avatarUrl = u?.str("avatar_url"),
                    elapsedSec = (now - (row.epochSec("started_at") ?: now)).coerceAtLeast(0),
                )
            }
            .filter { it.handle.isNotBlank() }
            .sortedByDescending { it.elapsedSec }
    }.getOrDefault(emptyList())

    /** Tells friends you're locked in. Call when a session starts. */
    suspend fun startPresence(sessionId: String) {
        if (myId == null) return
        runCatching { Supabase.client.postgrest.rpc("start_presence", buildJsonObject { put("p_session_id", sessionId) }) }
        localChanges.tryEmit(Unit)
    }

    /** Keeps the live row fresh; call every ~30 seconds while recording. */
    suspend fun heartbeatPresence() {
        if (myId == null) return
        runCatching { Supabase.client.postgrest.rpc("heartbeat_presence") }
    }

    /** Takes you off the live strip. Call when a session ends or is thrown away. */
    suspend fun clearPresence() {
        if (myId == null) return
        runCatching { Supabase.client.postgrest.rpc("clear_presence") }
        localChanges.tryEmit(Unit)
    }

    // --------------------------------------------------------- study group

    /** The plain leaderboard rows, for callers that don't need the chart. */
    fun groupStandings(weekStartSec: Long): Flow<List<GroupStanding>> = flow {
        groupBoard(weekStartSec).collect { emit(it.standings) }
    }

    /**
     * The study-group board for one week: hours per friend, split by tag, plus
     * the day-by-day running totals the race chart draws. Built client-side
     * from the week's visible sessions, so it needs no server view.
     */
    fun groupBoard(weekStartSec: Long): Flow<GroupBoard> {
        val empty = GroupBoard(emptyList(), emptyMap(), null, weekStartSec)
        return whenSignedIn(empty) {
            flow {
                emit(fetchBoard(weekStartSec) ?: empty)
                changes("group", listOf("sessions", "presence")).collect {
                    fetchBoard(weekStartSec)?.let { emit(it) }
                }
            }
        }
    }

    private suspend fun fetchBoard(weekStartSec: Long): GroupBoard? = runCatching {
        val me = myId
        val rows = Supabase.client.from("sessions")
            .select(Columns.raw("owner_id, started_at, duration_secs, work_type:work_types(label), owner:profiles!owner_id(id, username, display_name, avatar_url)")) {
                filter {
                    gte("started_at", Instant.ofEpochSecond(weekStartSec).toString())
                    neq("visibility", Privacy.Private.wire)
                }
                limit(1000)
            }
            .decodeList<JsonObject>()
        val live = fetchLive().associateBy { it.handle }
        val zone = ZoneId.systemDefault()
        val weekStartDay = Instant.ofEpochSecond(weekStartSec).atZone(zone).toLocalDate()

        data class Acc(
            val profile: FriendProfile,
            val tags: LinkedHashMap<String, Long> = LinkedHashMap(),
            val perDay: LongArray = LongArray(7),
        )
        val byUser = LinkedHashMap<String, Acc>()
        var meHandle: String? = null
        for (row in rows) {
            val profile = row.obj("owner").toProfile(fallbackId = row.str("owner_id"))
            if (profile.handle.isBlank()) continue
            if (row.str("owner_id") == me) meHandle = profile.handle
            val acc = byUser.getOrPut(profile.handle) { Acc(profile) }
            val dur = row.long("duration_secs") ?: 0
            val tag = row.obj("work_type")?.str("label") ?: "Untagged"
            acc.tags[tag] = (acc.tags[tag] ?: 0) + dur
            val day = Instant.ofEpochSecond(row.epochSec("started_at") ?: weekStartSec)
                .atZone(zone).toLocalDate()
            val idx = (day.toEpochDay() - weekStartDay.toEpochDay()).toInt().coerceIn(0, 6)
            acc.perDay[idx] += dur
        }
        val standings = byUser.values.map { acc ->
            val l = live[acc.profile.handle]
            GroupStanding(
                handle = acc.profile.handle,
                displayName = acc.profile.displayName,
                avatarUrl = acc.profile.avatarUrl,
                totalSec = acc.tags.values.sum(),
                tagSplits = acc.tags.entries.sortedByDescending { it.value }.map { it.key to it.value },
                lockedInNow = l != null,
                elapsedSec = l?.elapsedSec,
            )
        }.sortedByDescending { it.totalSec }
        val daily = byUser.mapValues { (_, acc) ->
            val out = LongArray(7)
            var run = 0L
            for (i in 0 until 7) { run += acc.perDay[i]; out[i] = run }
            out
        }
        GroupBoard(standings, daily, meHandle, weekStartSec)
    }.getOrNull()

    // --------------------------------------------------------------- nudge

    /** "malcolm nudged you to lock in": a hand on someone's shoulder. Friends only. */
    suspend fun nudge(handle: String): Boolean {
        if (myId == null) return false
        return runCatching {
            val id = Supabase.client.from("profiles")
                .select(Columns.raw("id")) { filter { eq("username", handle) }; limit(1) }
                .decodeList<JsonObject>().firstOrNull()?.str("id") ?: return false
            // the server also fires the push notification
            Supabase.client.postgrest.rpc("send_nudge", buildJsonObject {
                put("p_recipient_id", id)
                put("p_message", "Time to lock in.")
            })
        }.isSuccess
    }

    // ------------------------------------------------------------ realtime

    /**
     * A ping whenever something on [tables] changes. Prefers a Supabase realtime
     * channel; if that can't subscribe within a few seconds (offline, realtime
     * disabled on the project, RLS says no) it quietly falls back to a 30 second
     * poll. Our own writes ping too, so a kudos shows up without waiting.
     */
    private fun changes(name: String, tables: List<String>): Flow<Unit> = channelFlow {
        launch { localChanges.collect { send(Unit) } }

        var channel: RealtimeChannel? = null
        val live = runCatching {
            val ch = Supabase.client.channel("$name-${UUID.randomUUID()}")
            channel = ch
            for (t in tables) {
                val f = ch.postgresChangeFlow<PostgresAction>(schema = "public") { table = t }
                launch { f.collect { send(Unit) } }
            }
            withTimeoutOrNull(REALTIME_TIMEOUT_MS) { ch.subscribe(blockUntilSubscribed = true) } != null
        }.getOrDefault(false)

        if (!live) {
            launch {
                while (true) {
                    delay(POLL_MS)
                    send(Unit)
                }
            }
        }
        try {
            awaitCancellation()
        } finally {
            channel?.let { ch ->
                withContext(NonCancellable) {
                    runCatching { Supabase.client.realtime.removeChannel(ch) }
                }
            }
        }
    }

    companion object {
        private const val POLL_MS = 30_000L
        private const val PRESENCE_FRESH_SEC = 120L
        private const val REALTIME_TIMEOUT_MS = 8_000L

        /** Embeds the author, tag, kudos-givers and counts alongside each session. */
        private const val FEED_COLUMNS =
            "id, owner_id, started_at, duration_secs, visibility, feed_published_at, " +
                "owner:profiles!owner_id(id, username, display_name, avatar_url, bio), " +
                "work_type:work_types(label), " +
                "kudos(actor_id, actor:profiles!actor_id(username, display_name)), " +
                "comments(count)"

        /** One shared instance, so kudos taps are seen by every screen. */
        val shared: SocialRepository by lazy { SocialRepository(AppDatabase.instance) }
    }
}

// ----------------------------------------------------------- json helpers

private fun JsonObject?.toProfile(fallbackId: String?) = FriendProfile(
    id = this?.str("id") ?: fallbackId ?: "",
    handle = this?.str("username") ?: "",
    displayName = this?.str("display_name") ?: this?.str("username") ?: "",
    avatarUrl = this?.str("avatar_url"),
    bio = this?.str("bio"),
)

private fun JsonObject.prim(key: String): JsonPrimitive? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }

private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull

private fun JsonObject.long(key: String): Long? =
    prim(key)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

private fun JsonObject.obj(key: String): JsonObject? = when (val v = this[key]) {
    is JsonObject -> v
    is JsonArray -> v.firstOrNull() as? JsonObject
    else -> null
}

private fun JsonObject.arr(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

/** PostgREST returns embedded counts as `[{"count": n}]`. */
private fun JsonObject.count(key: String): Int? {
    val first = (this[key] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
    if (first.keys != setOf("count")) return null
    return first.long("count")?.toInt()
}

/** Reads a timestamp that may be epoch seconds, epoch millis, or ISO-8601. */
private fun JsonObject.epochSec(key: String): Long? {
    val p = prim(key) ?: return null
    p.longOrNull?.let { return if (it > 100_000_000_000L) it / 1000 else it }
    val s = p.contentOrNull ?: return null
    s.toDoubleOrNull()?.let { return it.toLong() }
    return runCatching { OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()
        ?: runCatching { Instant.parse(s).epochSecond }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(s.replace(' ', 'T')).toEpochSecond() }.getOrNull()
}
