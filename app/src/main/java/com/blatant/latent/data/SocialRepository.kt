package com.blatant.latent.data

import com.blatant.latent.data.remote.runCatchingCancellable

import com.blatant.latent.analytics.Analytics
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.CommentKudos
import com.blatant.latent.data.remote.CommentManage
import com.blatant.latent.data.remote.CommentSubmit
import com.blatant.latent.data.remote.Engagement
import com.blatant.latent.data.remote.KudosCounts
import com.blatant.latent.data.remote.MediaUrls
import com.blatant.latent.data.remote.PostPeople
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
    /** False until the first answer lands, so the board can say "loading" instead of "nobody". */
    val loaded: Boolean = false,
    /** True when the last try got no answer at all (offline, a server refusal, a timeout). */
    val failed: Boolean = false,
)

/** Everyone's non-private time for one calendar month, summed per day, for "The group's time". */
data class GroupMonth(val secondsByDay: Map<Int, Long>, val firstLogDay: java.time.LocalDate?)

/** The feed's answer, with enough state to tell "still loading" and "didn't answer" from "nothing yet". */
data class FeedState(
    val items: List<FeedItem> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/** One session's answer for the detail page. */
data class FeedItemState(
    val item: FeedItem? = null,
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/** A session's comments, with the same loading/failed distinction. */
data class CommentsState(
    val items: List<FeedComment> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/** Who's recording right now. */
data class LiveNowState(
    val users: List<LiveNowUser> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/**
 * The sender's newest session that has a clip: the nudge sheet shows its poster,
 * tag and duration, and attaches [mediaId] to the nudge DM.
 */
data class NudgeClip(
    val mediaId: String?,
    val sessionId: String? = null,
    val tag: String? = null,
    val durationSec: Long = 0L,
    val startedAtSec: Long? = null,
    val endedAtSec: Long? = null,
    val thumbnailUrl: String? = null,
    val thumbnailPath: String? = null,
    val playbackUrl: String? = null,
    val posterColors: List<Int> = emptyList(),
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
 *  - rpc send_message(p_kind='nudge', p_body, p_media_id, p_recipient_id) and
 *    list_inbox_rows(p_conversation_ids), start_presence(p_session_id),
 *    heartbeat_presence(), clear_presence()
 * Timestamps are timestamptz (ISO-8601); epoch seconds are still understood.
 */
class SocialRepository(private val db: AppDatabase) {

    private val _myKudos = MutableStateFlow<Set<String>>(emptySet())

    /** Session ids you've given kudos to. Updated optimistically on tap. */
    val myKudos: StateFlow<Set<String>> = _myKudos.asStateFlow()

    private val _myCommentKudos = MutableStateFlow<Set<String>>(emptySet())

    /** Comment ids you've liked in `comment_kudos`. Updated optimistically on tap. */
    val myCommentKudos: StateFlow<Set<String>> = _myCommentKudos.asStateFlow()

    /**
     * Forget this account's optimistic local state. Sign-out calls it, so the next
     * account's first paint doesn't inherit the last one's filled hearts.
     */
    fun clearLocal() {
        _myKudos.value = emptySet()
        _myCommentKudos.value = emptySet()
    }

    /** The last feed that loaded, so Home paints before the network answers. */
    @Volatile
    private var cachedFeed: FeedState? = null

    /** The last live list that loaded, so Home's rings paint before the network answers. */
    @Volatile
    private var cachedLive: LiveNowState? = null

    /** Last feed answer, for Home's first frame (null when nothing is cached). */
    fun peekFeed(): FeedState? = cachedFeed

    /** Last live answer, for Home's first frame (null when nothing is cached). */
    fun peekLive(): LiveNowState? = cachedLive

    /**
     * Fills the feed and live caches in the background (launch prewarm), so the
     * first visit to Home paints real cards and rings instead of "Loading".
     * Media URLs are signed here too; posters are prefetched by the caller.
     */
    suspend fun prewarm(owner: String) {
        if (!Supabase.enabled || myId != owner) return
        if (owner != cacheOwner) {
            cachedFeed = null
            cachedLive = null
            cacheOwner = owner
        }
        kotlinx.coroutines.coroutineScope {
            launch {
                val items = fetchFeed(withMedia = false) ?: return@launch
                if (cacheOwner != owner) return@launch
                if (cachedFeed == null) cachedFeed = FeedState(items, loaded = true)
                val full = withMedia(items)
                if (cacheOwner == owner) cachedFeed = FeedState(full, loaded = true)
            }
            launch {
                val live = fetchLive() ?: return@launch
                if (cacheOwner == owner) cachedLive = LiveNowState(live, loaded = true)
            }
        }
    }

    /** Is this card yours? Decides whether a menu may offer to delete it. */
    fun isMine(item: FeedItem): Boolean =
        item.author.id == "me" || (myId != null && item.author.id == myId)

    /**
     * Takes a post off the shared backend too, not just off this phone: private
     * visibility plus no publish time means it disappears from feeds for everyone.
     * "Delete post" used to only hide it locally, leaving it live on the server.
     */
    suspend fun hideRemote(sessionId: String) {
        if (!Supabase.enabled || myId == null) return
        runCatchingCancellable {
            Supabase.client.from("sessions").update({
                set("visibility", "private")
                set("feed_published_at", kotlinx.serialization.json.JsonNull)
            }) { filter { eq("id", sessionId) } }
        }
        poke()
    }

    /** Pokes every open flow to refetch, after we write something ourselves. */
    fun poke() {
        localChanges.tryEmit(Unit)
    }

    /** Pokes every open flow to refetch, after we write something ourselves. */
    private val localChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    private val myId: String?
        get() = runCatchingCancellable { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    // ---------------------------------------------------------------- feed

    /** Friends' shared sessions, newest first. Refetches on realtime changes. */
    fun feed(): Flow<FeedState> = whenSignedIn(FeedState(loaded = true)) {
        flow {
            // Paint the last answer immediately, then refresh underneath it. Without
            // this every launch (and every return to Home) stared at "Loading your
            // friends…" until PostgREST answered.
            val cached = cachedFeed
            if (cached != null) emit(cached)
            // First paint waits only on the PostgREST round trip. The media bucket
            // probes (up to 15 round trips per uncached key) resolve afterwards and
            // patch the URLs in a second emit, so the feed never blocks on them.
            var last: List<FeedItem> = cached?.items ?: emptyList()
            val first = fetchFeed(withMedia = false)
            if (first == null) {
                // Keep what we had on screen when a refresh fails; only claim an
                // empty failure when there is nothing cached.
                emit(FeedState(last, loaded = true, failed = true))
            } else {
                last = first
                emit(FeedState(last, loaded = true).also { cachedFeed = it })
                emit(FeedState(withMedia(last), loaded = true).also { cachedFeed = it })
            }
            changes("feed", listOf("sessions", "kudos", "comments")).collect {
                val next = fetchFeed(withMedia = false)
                if (next == null) {
                    // keep whatever we had; say the refresh didn't land
                    emit(FeedState(last, loaded = true, failed = true))
                } else {
                    last = next
                    emit(FeedState(withMedia(last), loaded = true).also { cachedFeed = it })
                }
            }
        }.distinctUntilChanged()
    }

    /**
     * One card by id. Tries the shared backend first, then your own phone, so
     * your own sessions open even when you're signed out.
     */
    fun feedItem(sessionId: String): Flow<FeedItemState> = flow {
        var last: FeedItem? = null
        var lastFailed = false

        // Your own session is on this phone: show it before asking the network,
        // or opening a just-recorded clip sits on "Finding this session…" for a
        // whole round trip. Remote-only sessions still load right after.
        localItem(sessionId)?.let { mine ->
            last = mine
            emit(FeedItemState(mine, loaded = true))
        }

        suspend fun load(): FeedItemState {
            val remote = if (Supabase.enabled && myId != null) {
                runCatchingCancellable { withNetworkTimeout { fetchOne(sessionId) } }
            } else {
                Result.success(null)
            }
            val local = localItem(sessionId)
            val remoteItem = remote.getOrNull()?.let { remoteFeed ->
                // A just-posted photo may still be uploading locally; keep it in the
                // carousel until its remote media row lands, without duplicating
                // photos the cloud already returned.
                val localPhotos = local?.session?.localPhotos.orEmpty()
                if (localPhotos.isEmpty()) {
                    remoteFeed
                } else {
                    remoteFeed.copy(
                        session = remoteFeed.session.copy(
                            media = SessionPhotos.mergeLocalPhotos(remoteFeed.session, localPhotos),
                        ),
                    )
                }
            }
            val item = remoteItem ?: local ?: last
            lastFailed = remote.isFailure && item == null
            if (item != null) last = item
            return FeedItemState(item, loaded = true, failed = lastFailed)
        }

        emit(load())
        if (myId == null) return@flow
        changes("session-$sessionId", listOf("kudos", "comments")).collect {
            emit(load())
        }
    }.distinctUntilChanged()

    /** Re-runs [block] whenever the signed-in user changes; signed out is just [empty]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> whenSignedIn(empty: T, block: () -> Flow<T>): Flow<T> =
        Supabase.userId.flatMapLatest { owner ->
            // A different account must never see the previous one's cached feed.
            if (owner != cacheOwner) {
                cachedFeed = null
                cachedLive = null
                cacheOwner = owner
            }
            if (owner == null) flowOf(empty) else block()
        }

    @Volatile
    private var cacheOwner: String? = null

    /** Null when the server didn't answer, so the feed can say that instead of "no sessions". */
    private suspend fun fetchFeed(withMedia: Boolean = true): List<FeedItem>? = runCatchingCancellable {
        val items = withNetworkTimeout {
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
        }
        // Authors' full tag_styles_v3 sheets, for focus chips the row didn't colour.
        TagColors.refreshAll(items.map { it.author.id })
        if (withMedia) withMedia(items) else items
    }.getOrNull()

    /** Throws when the server refuses or doesn't answer; null means it answered "no such session". */
    private suspend fun fetchOne(sessionId: String): FeedItem? {
        if (!Supabase.enabled || myId == null) return null
        return Supabase.client.from("sessions")
            .select(Columns.raw(FEED_COLUMNS)) {
                filter { eq("id", sessionId) }
                limit(1)
            }
            .decodeList<JsonObject>()
            .firstOrNull()
            ?.let { row -> withMedia(listOf(toFeedItem(row))).first() }
    }

    /**
     * Fills each item's clip and poster URLs from its `media` row. The bucket
     * name is a secret the backend never tells us, so [MediaUrls] tries the
     * plausible homes and memoises the winner; until one answers, remote media
     * stays null and the card shows its poster gradient.
     *
     * Every distinct key is probed in parallel: probing them one after another
     * made a cold first feed render wait on a chain of round trips per card.
     */
    private suspend fun withMedia(items: List<FeedItem>): List<FeedItem> {
        if (items.isEmpty()) return items
        // Filter by the sessions on screen. An unfiltered media?limit=500 times out
        // on the backend (statement timeout 57014) and the swallowed failure left the
        // feed with no media rows at all — hence no signed URLs and gradient posters.
        // With session_id=in.(…) it answers in ~70 ms.
        val pageIds = items.map { it.session.id }
        return coroutineScope {
            // Kudos counts/names only need the session ids, so they run in parallel
            // with the media lookup + signed URL mint instead of after them. The
            // native engagement RPC names the top givers even when they aren't your
            // friends (profiles RLS hid them from the per-post kudos join, so the
            // "Kudos from …" line never drew); the old per-post query stays as the
            // fallback when the RPC is unavailable.
            val kudosJob = async {
                runCatchingCancellable { Engagement.fetch(pageIds) }
                    .onFailure { android.util.Log.w("FeedKudos", "list_session_engagement_v2 failed", it) }
                    .getOrNull()
                    ?.takeIf { it.counts.isNotEmpty() || it.kudosers.isNotEmpty() }
                    ?: runCatchingCancellable { KudosCounts.fetch(pageIds) }.getOrNull()?.let { k ->
                        Engagement.Summary(
                            counts = k.counts,
                            kudosers = k.names.mapValues { (_, n) -> n.map { FriendProfile(id = "", handle = it, displayName = it) } },
                            mine = k.mine,
                        )
                    }
            }
            // People tagged in these posts, for the "In this post" sheet. Best-effort
            // and outside the main query so an unavailable tagging table never blocks
            // the feed or drops media.
            val peopleJob = async { PostPeople.forSessions(pageIds) }
            suspend fun mediaRows(columns: String) = Supabase.client.from("media")
                .select(Columns.raw(columns)) {
                    filter { isIn("session_id", pageIds) }
                    limit(500)
                }
                .decodeList<JsonObject>()
            // width/height are best-effort; never lose the media over them.
            val rows = runCatchingCancellable { mediaRows(MEDIA_COLUMNS) }
                .onFailure { android.util.Log.w("FeedMedia", "media query with size failed, retrying without", it) }
                .getOrNull()
                ?: runCatchingCancellable { mediaRows(MEDIA_COLUMNS_BASIC) }
                    .onFailure { android.util.Log.w("FeedMedia", "media query failed", it) }
                    .getOrDefault(emptyList())
            // Your own just-posted local photos stay visible even if the upload is
            // still in flight; mergeLocalPhotos skips any already in the media rows.
            val localPhotosBySession: Map<String, List<PostMedia>> = runCatchingCancellable {
                val owner = myId
                if (owner == null) {
                    emptyMap()
                } else {
                    db.sessionDao().byIds(pageIds)
                        .filter { it.ownerId == owner }
                        .mapNotNull { row ->
                            val photos = SessionPhotos.decodeLocalPhotos(row.photosJson)
                            if (photos.isEmpty()) null else row.id to photos
                        }
                        .toMap()
                }
            }.getOrDefault(emptyMap())
            // A session can hold a timelapse plus image slides ordered by `position`:
            // every row is a carousel slide. The clip is still the first timelapse and
            // the cover the first slide's poster, for the callers that only want one.
            val bySession: Map<String, List<JsonObject>> = rows
                .filter { PostMedia.kindOf(it.str("kind")) != null }
                .groupBy { it.str("session_id").orEmpty() }
                .mapValues { (_, list) ->
                    val byId = list.associateBy { it.str("id").orEmpty() }
                    PostMedia.ordered(list.map { it.toBareMedia() }).mapNotNull { byId[it.id] }
                }
            // Ask the backend for signed R2 URLs for every media row on screen (one
            // batched call per 50 ids). This is the only way clips load: the bucket is
            // private and the link is minted per media id, 15 minutes at a time.
            val signed = runCatchingCancellable {
                MediaUrls.signed(bySession.values.flatten().mapNotNull { it.str("id") })
            }.getOrDefault(emptyMap())
            android.util.Log.i("FeedMedia", "rows=${rows.size} sessions=${bySession.size} signed=${signed.size}")
            // Fallback for objects uploaded somewhere else by older builds (a
            // "remote" pointer key) — resolved from the key itself, no probing needed.
            val urls = coroutineScope {
                bySession.values.flatten().flatMap { row ->
                    listOfNotNull(row.str("storage_key"), row.str("thumbnail_key"))
                }.filter { MediaUrls.remoteTarget(it) != null }
                    .distinct().map { key -> async { key to MediaUrls.resolve(key) } }.awaitAll().toMap()
            }
            val kudos = kudosJob.await()
            val people = peopleJob.await()
            if (kudos != null && myId != null) {
                _myKudos.update { mine -> mine - pageIds.toSet() + kudos.mine }
            }
            items.map { item ->
                val mediaRows = bySession[item.session.id].orEmpty()
                var out = item
                if (mediaRows.isNotEmpty()) {
                    val slides = mediaRows.map { row ->
                        val sig = row.str("id")?.let { signed[it] }
                        val stored = row.str("storage_key")?.let { urls[it] }
                        val thumb = sig?.thumbnail ?: row.str("thumbnail_key")?.let { urls[it] }
                        val bare = row.toBareMedia()
                        bare.copy(
                            url = sig?.playback ?: stored,
                            // An image is its own poster when the row has no separate thumb.
                            thumbnailUrl = thumb ?: if (!bare.isVideo) (sig?.playback ?: stored) else null,
                        )
                    }
                    val video = slides.firstOrNull { it.isVideo }
                    val cover = slides.first()
                    val coverRow = mediaRows.firstOrNull { it.str("id") == cover.id }
                    out = item.copy(
                        session = item.session.copy(
                            videoRemoteUrl = video?.url,
                            thumbnailRemoteUrl = cover.thumbnailUrl
                                ?: slides.firstNotNullOfOrNull { it.thumbnailUrl },
                            media = slides,
                        ),
                        posterColors = previewPalette(coverRow?.str("preview")),
                    )
                }
                val localPhotos = localPhotosBySession[item.session.id].orEmpty()
                if (localPhotos.isNotEmpty()) {
                    val merged = SessionPhotos.mergeLocalPhotos(out.session, localPhotos)
                    if (merged != out.session.media) {
                        out = out.copy(session = out.session.copy(media = merged))
                    }
                }
                val info = kudos
                if (info != null) {
                    val count = info.counts[item.session.id]
                    val top = info.kudosers[item.session.id]
                    if (count != null || top != null) {
                        out = out.copy(
                            session = if (count != null) out.session.copy(kudosCount = count) else out.session,
                            // first names, the way the card says "Kudos from Shlok and 7 others"
                            kudosUsers = info.names[item.session.id].orEmpty(),
                            kudosers = top.orEmpty(),
                        )
                    }
                }
                val tagged = people[item.session.id].orEmpty()
                if (tagged.isNotEmpty()) out = out.copy(session = out.session.copy(taggedPeople = tagged))
                out
            }
        }
    }

    /** Your own row, only if it belongs to whoever is signed in (or is device-local). */
    private suspend fun localItem(sessionId: String): FeedItem? {
        val owner = Supabase.currentOwnerId()
        val row = runCatchingCancellable { db.sessionDao().byIdFor(sessionId, owner) }.getOrNull() ?: return null
        return FeedItem(
            session = Session(
                id = row.id,
                startedAtSec = row.startedAtSec,
                durationSec = row.durationSec,
                endedAtSec = row.endedAtSec,
                tag = row.tag,
                privacy = row.privacy,
                videoLocalPath = row.videoLocalPath,
                videoRemoteUrl = row.videoRemoteUrl,
                thumbnailLocalPath = row.thumbnailLocalPath,
                thumbnailRemoteUrl = row.thumbnailRemoteUrl,
                kudosCount = row.kudosCount,
                commentCount = row.commentCount,
                sharedAtSec = row.sharedAtSec,
                isDraft = row.draft,
                song = Song.parse(row.songJson),
                media = SessionPhotos.localMediaSlides(
                    sessionId = row.id,
                    videoLocalPath = row.videoLocalPath,
                    videoRemoteUrl = row.videoRemoteUrl,
                    thumbnailRemoteUrl = row.thumbnailRemoteUrl,
                    photos = SessionPhotos.decodeLocalPhotos(row.photosJson),
                ),
            ),
            // Your own post wears your real name when we have the profile cached;
            // "You / @you" was a placeholder leaking into the detail header.
            author = runCatchingCancellable {
                val rows = withContext(Dispatchers.IO) { db.profileDao().observeAll().first() }
                rows.firstOrNull { it.id == "me" }
            }.getOrNull()?.let { me ->
                FriendProfile(
                    id = me.id,
                    handle = me.handle,
                    displayName = me.displayName.ifBlank { "You" },
                    avatarUrl = me.avatarUrl,
                )
            } ?: FriendProfile(id = "me", handle = "you", displayName = "You"),
            kudosUsers = emptyList(),
        )
    }

    private fun toFeedItem(row: JsonObject): FeedItem {
        val sessionId = row.str("id") ?: ""
        val tag = row.biggestTagLabel() ?: row.obj("work_type")?.str("label")
        return FeedItem(
            session = Session(
                id = sessionId,
                startedAtSec = row.epochSec("started_at") ?: 0,
                durationSec = row.long("duration_secs") ?: 0,
                endedAtSec = row.epochSec("ended_at"),
                // A session's tags live in session_tags (one row per tag with the
                // seconds spent on it); work_types is the single legacy label.
                // Prefer the real tag list, largest first, and fall back to the
                // legacy label so older rows still read.
                tag = tag,
                tagColor = row.workTypeColor(tag),
                note = row.str("note"),
                privacy = Privacy.fromWire(row.str("visibility")),
                // clips live in a private object store behind a presign service we
                // can't reach, so remote media stays null until that is wired
                videoRemoteUrl = null,
                thumbnailRemoteUrl = null,
                // Filled in by [withMedia] from the bounded per-session kudos query.
                // Embedding `kudos(count)` here made PostgREST scan 35k+ kudos rows
                // and took ~1.5 s before the feed could even paint.
                kudosCount = 0,
                commentCount = row.count("comments") ?: 0,
                sharedAtSec = row.epochSec("feed_published_at"),
                focuses = row.focuses(),
                postCard = row.postCard(),
            ),
            author = row.obj("owner").toProfile(fallbackId = row.str("owner_id")),
            // Filled by [withMedia] from a separate bounded query; the first paint
            // shows the counts and adds the names a moment later.
            kudosUsers = emptyList(),
            song = Song.fromJson(row.obj("song")),
        )
    }

    // --------------------------------------------------------------- kudos

    /**
     * One lock per session, so two rapid taps can't interleave their writes
     * (tap 1's insert landing after tap 2's delete used to leave a stray row).
     */
    private val kudosLocks = mutableMapOf<String, Mutex>()
    private val kudosLocksGuard = Mutex()

    private suspend fun kudosLock(sessionId: String): Mutex =
        kudosLocksGuard.withLock { kudosLocks.getOrPut(sessionId) { Mutex() } }

    /**
     * Flips the heart. The optimistic flag is toggled atomically from the
     * current value, so a double tap resolves to on-then-off even when the
     * composition hasn't recomposed in between.
     */
    suspend fun toggleKudos(sessionId: String) {
        _myKudos.update { if (sessionId in it) it - sessionId else it + sessionId }
        pushKudos(sessionId)
    }

    /** Sets the heart to [on]; the optimistic flag moves immediately. */
    suspend fun setKudos(sessionId: String, on: Boolean) {
        _myKudos.update { if (on) it + sessionId else it - sessionId }
        pushKudos(sessionId)
    }

    /**
     * Writes whatever the heart currently believes, then reads the row back and
     * corrects local state if the server disagrees (failed insert, network
     * drop). Serialised per session so a later tap's intent can't be undone by
     * an earlier tap's reconcile.
     */
    private suspend fun pushKudos(sessionId: String) {
        if (!Supabase.enabled) return
        val me = myId ?: return
        kudosLock(sessionId).withLock {
            val intent = sessionId in _myKudos.value
            runCatchingCancellable {
                if (intent) {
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
            val has = runCatchingCancellable {
                Supabase.client.from("kudos")
                    .select(Columns.raw("id")) {
                        filter {
                            eq("session_id", sessionId)
                            eq("actor_id", me)
                        }
                        limit(1)
                    }
                    .decodeList<JsonObject>()
                    .isNotEmpty()
            }.getOrNull()
            // Only reconcile our own intent: a tap that arrived while the read
            // was in flight owns the state now and will write it itself.
            if (has != null && has != intent && (sessionId in _myKudos.value) == intent) {
                _myKudos.update { if (has) it + sessionId else it - sessionId }
            }
        }
        localChanges.tryEmit(Unit)
    }

    // ------------------------------------------------------------ comments

    fun comments(sessionId: String): Flow<CommentsState> = whenSignedIn(CommentsState(loaded = true)) {
        flow {
            var last: List<FeedComment> = emptyList()
            val first = fetchComments(sessionId)
            if (first == null) {
                emit(CommentsState(loaded = true, failed = true))
            } else {
                last = first
                emit(CommentsState(last, loaded = true))
            }
            changes("comments-$sessionId", listOf("comments", "comment_kudos")).collect {
                val next = fetchComments(sessionId)
                if (next == null) {
                    emit(CommentsState(last, loaded = true, failed = true))
                } else {
                    last = next
                    emit(CommentsState(last, loaded = true))
                }
            }
        }.distinctUntilChanged()
    }

    /**
     * Loads a thread through `list_session_comments_v2`, which resolves author
     * names/avatars server side (the old profiles embed is hidden by RLS for
     * non-friends, causing "Someone"). Falls back to the table query only when
     * the RPC itself fails.
     */
    private suspend fun fetchComments(sessionId: String): List<FeedComment>? {
        val rpc = Engagement.fetchComments(sessionId)
        if (rpc != null) {
            val me = myId
            val ids = rpc.mapNotNull { it.id.takeIf(String::isNotBlank) }.distinct()
            if (me != null && ids.isNotEmpty()) {
                _myCommentKudos.update { mine ->
                    mine - ids.toSet() + rpc.filter { it.likedByMe }.map { it.id }.toSet()
                }
            }
            return rpc
        }
        return fetchCommentsFromTable(sessionId)
    }

    /** Null when the server didn't answer; an empty list is a real "no comments yet". */
    private suspend fun fetchCommentsFromTable(sessionId: String): List<FeedComment>? = runCatchingCancellable {
        withNetworkTimeout {
            val rows = Supabase.client.from("comments")
                // `*` keeps optional columns (a GIF attachment, if the row has one)
                // without naming columns this client doesn't know about yet.
                .select(Columns.raw("*, author:profiles!author_id(username, display_name, avatar_url)")) {
                    filter { eq("session_id", sessionId) }
                    order("created_at", Order.ASCENDING)
                }
                .decodeList<JsonObject>()
            val ids = rows.mapNotNull { it.str("id")?.takeIf(String::isNotBlank) }.distinct()
            val kudos = if (ids.isNotEmpty()) CommentKudos.fetch(ids) else CommentKudos.Summary()
            val me = myId
            if (me != null && ids.isNotEmpty()) {
                _myCommentKudos.update { mine -> mine - ids.toSet() + kudos.mine }
            }
            rows.map { row ->
                val id = row.str("id")?.takeIf(String::isNotBlank) ?: UUID.randomUUID().toString()
                val author = row.obj("author")
                val handle = author?.str("username")
                    ?: row.str("author_username")
                    ?: ""
                val display = author?.str("display_name")?.takeIf(String::isNotBlank)
                    ?: row.str("author_display_name")?.takeIf(String::isNotBlank)
                    ?: row.str("author_name")?.takeIf(String::isNotBlank)
                    ?: handle
                val gif = row.str("gif_url")?.takeIf(String::isNotBlank)
                    ?: row.str("media_url")?.takeIf(String::isNotBlank)
                    ?: row.str("image_url")?.takeIf(String::isNotBlank)
                    ?: row.str("attachment_url")?.takeIf(String::isNotBlank)
                FeedComment(
                    id = id,
                    authorHandle = handle,
                    authorDisplayName = display,
                    authorAvatarUrl = author?.str("avatar_url"),
                    authorId = row.str("author_id") ?: author?.str("id") ?: "",
                    body = row.str("body") ?: "",
                    createdAtSec = row.epochSec("created_at") ?: 0,
                    parentCommentId = row.str("parent_comment_id")?.takeIf(String::isNotBlank),
                    likeCount = kudos.counts[id] ?: 0,
                    likedByMe = id in kudos.mine,
                    gifUrl = gif,
                )
            }
        }
    }.getOrNull()

    private val commentKudosLocks = mutableMapOf<String, Mutex>()
    private val commentKudosLocksGuard = Mutex()

    private suspend fun commentKudosLock(commentId: String): Mutex =
        commentKudosLocksGuard.withLock { commentKudosLocks.getOrPut(commentId) { Mutex() } }

    /**
     * Flips a comment's heart in `comment_kudos`. The flag moves immediately;
     * the REST write follows, serialised per comment, and the flag is put back
     * if the backend refuses the write so a missing table can't look liked.
     */
    suspend fun toggleCommentKudos(commentId: String) {
        if (commentId.isBlank() || !Supabase.enabled) return
        val me = myId ?: return
        val token = runCatchingCancellable {
            Supabase.client.auth.currentSessionOrNull()?.accessToken
        }.getOrNull() ?: return
        _myCommentKudos.update { if (commentId in it) it - commentId else it + commentId }
        var wrote = false
        commentKudosLock(commentId).withLock {
            val intent = commentId in _myCommentKudos.value
            wrote = CommentKudos.setLiked(token, me, commentId, intent)
            if (!wrote && (commentId in _myCommentKudos.value) == intent) {
                _myCommentKudos.update { if (intent) it - commentId else it + commentId }
            }
        }
        if (wrote) localChanges.tryEmit(Unit)
    }

    /**
     * Creates a top-level comment or a reply with the same PostgREST contract
     * the iPhone uses: a client-generated `id`, `parent_comment_id` when
     * replying, and `Prefer: return=representation`. Returns true only when the
     * response array carries back the inserted id, so a silent refusal keeps
     * the composer's draft and reply target instead of clearing them.
     */
    suspend fun addComment(sessionId: String, body: String, parentId: String? = null): Boolean {
        if (!Supabase.enabled || sessionId.isBlank() || body.isBlank()) return false
        val me = myId ?: return false
        val token = runCatchingCancellable {
            Supabase.client.auth.currentSessionOrNull()?.accessToken
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        val insertedId = runCatchingCancellable {
            withNetworkTimeout {
                CommentSubmit.create(
                    token = token,
                    authorId = me,
                    sessionId = sessionId,
                    body = body,
                    parentCommentId = parentId,
                )
            }
        }.getOrNull() ?: return false
        localChanges.tryEmit(Unit)
        return insertedId.isNotBlank()
    }

    /**
     * Edits one of your comments with the native PATCH contract: only the `body`
     * field is sent, filtered by comment id, with `Prefer: return=representation`.
     * Backend RLS decides ownership. Returns true only when the representation
     * confirms the new body; on success every open comments flow refetches.
     */
    suspend fun updateComment(commentId: String, body: String): Boolean {
        val id = commentId.trim()
        val text = body.trim()
        if (!Supabase.enabled || id.isBlank() || text.isBlank()) return false
        if (myId == null) return false
        val token = runCatchingCancellable {
            Supabase.client.auth.currentSessionOrNull()?.accessToken
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        val confirmed = runCatchingCancellable {
            withNetworkTimeout { CommentManage.update(token, id, text) }
        }.getOrNull() ?: return false
        if (!confirmed) return false
        localChanges.tryEmit(Unit)
        return true
    }

    /**
     * Deletes one of your comments with the native DELETE contract, filtered by
     * comment id, with `Prefer: return=representation`. Backend RLS decides
     * ownership. Returns true only when the representation confirms the deleted
     * row; on success every open comments flow refetches.
     */
    suspend fun deleteComment(commentId: String): Boolean {
        val id = commentId.trim()
        if (!Supabase.enabled || id.isBlank()) return false
        if (myId == null) return false
        val token = runCatchingCancellable {
            Supabase.client.auth.currentSessionOrNull()?.accessToken
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        val confirmed = runCatchingCancellable {
            withNetworkTimeout { CommentManage.delete(token, id) }
        }.getOrNull() ?: return false
        if (!confirmed) return false
        localChanges.tryEmit(Unit)
        return true
    }

    // ------------------------------------------------------------ live now

    /** Friends locked in right now, newest start first, each with its presence.started_at. */
    fun liveNow(): Flow<LiveNowState> = whenSignedIn(LiveNowState(loaded = true)) {
        flow {
            // Same idea as the feed: paint the last answer, then refresh it.
            val cached = cachedLive
            if (cached != null) emit(cached)
            var last: List<LiveNowUser> = cached?.users ?: emptyList()
            val first = fetchLive()
            if (first == null) {
                emit(LiveNowState(last, loaded = true, failed = true))
            } else {
                last = first
                emit(LiveNowState(last, loaded = true).also { cachedLive = it })
            }
            changes("live", listOf("presence"), pollMs = LIVE_POLL_MS).collect {
                val next = fetchLive()
                if (next == null) {
                    emit(LiveNowState(last, loaded = true, failed = true))
                } else {
                    last = next
                    emit(LiveNowState(last, loaded = true).also { cachedLive = it })
                }
            }
        }.distinctUntilChanged()
    }

    /**
     * Live is the presence table: one row per person, flipped on by start_presence
     * and kept warm by heartbeats. A row whose heartbeat went quiet is a phone
     * that died mid-session, so only fresh ones count.
     */
    private suspend fun fetchLive(): List<LiveNowUser>? = runCatchingCancellable {
        withNetworkTimeout {
            val now = System.currentTimeMillis() / 1000
            val me = myId
            Supabase.client.from("presence")
                .select(Columns.raw("user_id, started_at, last_heartbeat, profile:profiles!user_id(username, display_name, avatar_url)")) {
                    filter { eq("is_active", true) }
                }
                .decodeList<JsonObject>()
                // Live Now is friends only: never show the signed-in user's own
                // presence row in the Home Live stack or the Record locked-in pill.
                .filter { me == null || it.str("user_id") != me }
                .filter { now - (it.epochSec("last_heartbeat") ?: 0) < PRESENCE_FRESH_SEC }
                .map { row ->
                    val u = row.obj("profile")
                    LiveNowUser(
                        handle = u?.str("username") ?: "",
                        displayName = u?.str("display_name") ?: u?.str("username") ?: "",
                        avatarUrl = u?.str("avatar_url"),
                        // Clamp a clock-skewed future start to now so it reads 0:00.
                        startedAtSec = (row.epochSec("started_at") ?: now).coerceAtMost(now),
                    )
                }
                .filter { it.handle.isNotBlank() }
                // Native order: most recently started first (shortest timer first).
                .sortedByDescending { it.startedAtSec }
        }
    }.getOrNull()

    /**
     * Native `list_nudge_statuses` RPC (no arguments): one {recipient_id, status}
     * row per friend. "logged_today" -> done stack, "available" -> waving-hand
     * (nudgeable) stack; other statuses are ignored gracefully.
     */
    suspend fun nudgeStatuses(): Map<String, String>? = runCatchingCancellable {
        withNetworkTimeout {
            val body = Supabase.client.postgrest.rpc("list_nudge_statuses", buildJsonObject {})
                .decodeAs<JsonElement>()
            // A set-returning function answers with an array; a jsonb function may
            // answer with a single object, a wrapped list or null. Accept all.
            val rows: List<JsonObject> = when (body) {
                is JsonArray -> body.mapNotNull { it as? JsonObject }
                is JsonObject -> (body["statuses"] as? JsonArray)?.mapNotNull { it as? JsonObject }
                    ?: listOf(body)
                else -> emptyList()
            }
            rows.mapNotNull { row ->
                val id = row.str("recipient_id")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val status = row.str("status")?.trim()?.lowercase() ?: return@mapNotNull null
                id to status
            }.toMap()
        }
    }.getOrNull()

    /** Tells friends you're locked in. Call when a session starts. */
    suspend fun startPresence(sessionId: String) {
        if (myId == null) return
        runCatchingCancellable { Supabase.client.postgrest.rpc("start_presence", buildJsonObject { put("p_session_id", sessionId) }) }
        localChanges.tryEmit(Unit)
    }

    /** Keeps the live row fresh; call every ~30 seconds while recording. */
    suspend fun heartbeatPresence() {
        if (myId == null) return
        runCatchingCancellable { Supabase.client.postgrest.rpc("heartbeat_presence") }
    }

    /** Takes you off the live strip. Call when a session ends or is thrown away. */
    suspend fun clearPresence() {
        if (myId == null) return
        runCatchingCancellable { Supabase.client.postgrest.rpc("clear_presence") }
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
        return whenSignedIn(empty.copy(loaded = true)) {
            flow {
                var last: GroupBoard? = null
                val first = fetchBoard(weekStartSec)
                if (first == null) {
                    emit(empty.copy(loaded = true, failed = true))
                } else {
                    last = first.copy(loaded = true)
                    emit(last!!)
                }
                changes("group", listOf("sessions", "presence")).collect {
                    val next = fetchBoard(weekStartSec)
                    if (next == null) {
                        last?.let { emit(it.copy(failed = true)) }
                    } else {
                        last = next.copy(loaded = true)
                        emit(last!!)
                    }
                }
            }.distinctUntilChanged()
        }
    }

    private suspend fun fetchBoard(weekStartSec: Long): GroupBoard? = runCatchingCancellable {
        val me = myId
        val rows = withNetworkTimeout {
            Supabase.client.from("sessions")
                .select(Columns.raw("owner_id, started_at, duration_secs, work_type:work_types(label, color), owner:profiles!owner_id(id, username, display_name, avatar_url)")) {
                    filter {
                        gte("started_at", Instant.ofEpochSecond(weekStartSec).toString())
                        neq("visibility", Privacy.Private.wire)
                    }
                    limit(1000)
                }
                .decodeList<JsonObject>()
        }
        val live = fetchLive().orEmpty().associateBy { it.handle }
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
            row.workTypeColor(tag)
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
                liveStartedAtSec = l?.startedAtSec,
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

    /** null when it couldn't be fetched (offline, signed out, a server refusal, a timeout). */
    suspend fun groupMonth(month: java.time.YearMonth): GroupMonth? {
        if (myId == null) return null
        return runCatchingCancellable {
            withNetworkTimeout {
                val zone = ZoneId.systemDefault()
                val from = month.atDay(1).atStartOfDay(zone).toInstant()
                val to = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
                val rows = Supabase.client.from("sessions")
                    .select(Columns.raw("started_at, duration_secs")) {
                        filter {
                            gte("started_at", from.toString())
                            lt("started_at", to.toString())
                            neq("visibility", Privacy.Private.wire)
                        }
                        limit(5000)
                    }
                    .decodeList<JsonObject>()
                val byDay = HashMap<Int, Long>()
                for (r in rows) {
                    val day = Instant.ofEpochSecond(r.epochSec("started_at") ?: continue).atZone(zone).dayOfMonth
                    byDay[day] = (byDay[day] ?: 0) + (r.long("duration_secs") ?: 0)
                }
                val first = Supabase.client.from("sessions")
                    .select(Columns.raw("started_at")) {
                        filter { neq("visibility", Privacy.Private.wire) }
                        order("started_at", Order.ASCENDING)
                        limit(1)
                    }
                    .decodeList<JsonObject>().firstOrNull()?.epochSec("started_at")
                    ?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }
                GroupMonth(byDay, first)
            }
        }.getOrNull()
    }

    // --------------------------------------------------------------- nudge

    /**
     * Your newest session that has a timelapse clip. Falls back to a local row
     * when the network doesn't answer, so the sheet still shows something real.
     */
    suspend fun latestNudgeClip(): NudgeClip? {
        val me = myId
        val remote = if (Supabase.enabled && me != null) {
            runCatchingCancellable { fetchLatestClip(me) }.getOrNull()
        } else null
        if (remote != null) {
            val local = remote.sessionId?.let { id ->
                runCatchingCancellable { db.sessionDao().byIdFor(id, me) }.getOrNull()
            }
            return remote.copy(
                thumbnailPath = local?.thumbnailLocalPath,
                thumbnailUrl = remote.thumbnailUrl ?: local?.thumbnailRemoteUrl,
            )
        }
        return localLatestClip(me ?: Supabase.currentOwnerId())
    }

    private suspend fun fetchLatestClip(me: String): NudgeClip? = withNetworkTimeout {
        val sessions = Supabase.client.from("sessions")
            .select(Columns.raw("id, started_at, ended_at, duration_secs, work_type:work_types(label, color), session_tags(label, seconds, sort_order)")) {
                filter { eq("owner_id", me) }
                order("started_at", Order.DESCENDING)
                limit(20)
            }
            .decodeList<JsonObject>()
        if (sessions.isEmpty()) return@withNetworkTimeout null
        val ids = sessions.mapNotNull { it.str("id") }
        val rows = Supabase.client.from("media")
            .select(Columns.raw("id, session_id, kind, storage_key, thumbnail_key, position, preview")) {
                filter {
                    isIn("session_id", ids)
                    eq("kind", "timelapse")
                }
                limit(200)
            }
            .decodeList<JsonObject>()
        val bySession = rows.groupBy { it.str("session_id").orEmpty() }
        val pair = sessions.firstNotNullOfOrNull { row ->
            val id = row.str("id") ?: return@firstNotNullOfOrNull null
            val clip = bySession[id].orEmpty().minByOrNull { it.long("position") ?: Long.MAX_VALUE }
                ?: return@firstNotNullOfOrNull null
            row to clip
        } ?: return@withNetworkTimeout null
        val (sessionRow, mediaRow) = pair
        val mediaId = mediaRow.str("id") ?: return@withNetworkTimeout null
        val signed = runCatchingCancellable { MediaUrls.signed(listOf(mediaId)) }.getOrNull()?.get(mediaId)
        NudgeClip(
            mediaId = mediaId,
            sessionId = sessionRow.str("id"),
            tag = (sessionRow.biggestTagLabel() ?: sessionRow.obj("work_type")?.str("label"))
                .also { sessionRow.workTypeColor(it, ownerId = me) },
            durationSec = sessionRow.long("duration_secs") ?: 0L,
            startedAtSec = sessionRow.epochSec("started_at"),
            endedAtSec = sessionRow.epochSec("ended_at"),
            thumbnailUrl = signed?.thumbnail,
            playbackUrl = signed?.playback,
            posterColors = previewPalette(mediaRow.str("preview")),
        )
    }

    private suspend fun localLatestClip(owner: String?): NudgeClip? {
        val rows = runCatchingCancellable { db.sessionDao().observeFor(owner).first() }
            .getOrNull().orEmpty()
        val row = rows.firstOrNull {
            !it.draft && (it.videoLocalPath != null || it.thumbnailLocalPath != null ||
                it.videoRemoteUrl != null || it.thumbnailRemoteUrl != null)
        } ?: return null
        return NudgeClip(
            mediaId = null,
            sessionId = row.id,
            tag = row.tag,
            durationSec = row.durationSec,
            startedAtSec = row.startedAtSec,
            endedAtSec = row.endedAtSec,
            thumbnailUrl = row.thumbnailRemoteUrl,
            thumbnailPath = row.thumbnailLocalPath,
            playbackUrl = row.videoRemoteUrl,
        )
    }

    /**
     * "malcolm nudged you to lock in": a hand on someone's shoulder. Friends only.
     * Kept for nudge-many and existing callers; single nudges from the sheet use
     * [sendNudge] with the composer's message. Returns null when it went out,
     * otherwise plain words for the refusal.
     */
    suspend fun nudge(handle: String, message: String = NUDGE_DEFAULT_MESSAGE): String? {
        val clip = latestNudgeClip()
        return sendNudge(handle, message.ifBlank { NUDGE_DEFAULT_MESSAGE }, clip?.mediaId)
    }

    /**
     * Sends a nudge the way the iPhone does: `send_message` with kind nudge so
     * it lands in the DM thread with the sender's clip attached, then
     * `list_inbox_rows` for that conversation. Returns null on success, otherwise
     * the server's answer in plain words.
     */
    suspend fun sendNudge(handle: String, message: String, mediaId: String?): String? {
        if (!Supabase.enabled) return "This build has no backend key."
        if (myId == null) return "Sign in to nudge friends."
        val text = message.trim().take(NUDGE_MAX_LENGTH)
        if (text.isEmpty()) return "Write a message first."
        val failure = runCatchingCancellable {
            val id = Supabase.client.from("profiles")
                .select(Columns.raw("id")) { filter { eq("username", handle) }; limit(1) }
                .decodeList<JsonObject>().firstOrNull()?.str("id")
                ?: return "Couldn't find @$handle."
            val result = withNetworkTimeout {
                Supabase.client.postgrest.rpc("send_message", buildJsonObject {
                    put("p_kind", "nudge")
                    put("p_body", text)
                    if (mediaId.isNullOrBlank()) put("p_media_id", JsonNull)
                    else put("p_media_id", mediaId)
                    put("p_recipient_id", id)
                })
            }
            val sent = runCatchingCancellable { result.decodeAsOrNull<JsonElement>() }.getOrNull()
            var conversationId = sent.nudgeConversationId()
            if (conversationId == null) {
                conversationId = runCatchingCancellable {
                    withNetworkTimeout {
                        Supabase.client.postgrest.rpc("list_conversations", buildJsonObject {})
                            .decodeList<JsonObject>()
                            .firstOrNull { row ->
                                row.str("other_id") == id || row.obj("other")?.str("id") == id
                            }
                            ?.let { it.str("conversation_id") ?: it.str("id") }
                    }
                }.getOrNull()
            }
            if (conversationId != null) {
                runCatchingCancellable {
                    withNetworkTimeout {
                        Supabase.client.postgrest.rpc("list_inbox_rows", buildJsonObject {
                            put(
                                "p_conversation_ids",
                                JsonArray(listOf(JsonPrimitive(conversationId))),
                            )
                        })
                    }
                }
            }
            runCatchingCancellable {
                com.blatant.latent.feature.messages.MessagesRepository.refresh()
            }
            Unit
        }.exceptionOrNull()
        if (failure == null) {
            Analytics.capture("nudge_sent", mapOf("recipient" to handle))
            localChanges.tryEmit(Unit)
            return null
        }
        val m = failure.message.orEmpty()
        return when {
            m.contains("sender_has_not_logged_today") -> "Log a session today before you nudge someone."
            m.contains("only nudge friends") -> "You can only nudge friends."
            m.contains("rate", true) || m.contains("too many", true) -> "You've nudged them a lot already. Try later."
            m.isBlank() -> "Couldn't reach Latent. Try again."
            else -> "Couldn't nudge @$handle: " + m.lineSequence().first().take(80)
        }
    }

    // ------------------------------------------------------------ realtime

    /**
     * A ping whenever something on [tables] changes. Listens on a Supabase realtime
     * channel AND always polls every [pollMs] (30 seconds by default): a channel can
     * join cleanly while its postgres_changes subscription is refused, so realtime
     * alone can silently go quiet. Polling runs only while this flow is collected, so
     * screens that stop it with collectAsStateWithLifecycle stop polling too. Our own
     * writes ping immediately, so a kudos shows up without waiting.
     *
     * Conflated: every ping means the same thing ("refetch"), so a burst that lands
     * during a slow fetch costs one more fetch afterwards, not one per ping.
     */
    private fun changes(
        name: String,
        tables: List<String>,
        pollMs: Long = POLL_MS,
    ): Flow<Unit> = channelFlow {
        launch { localChanges.collect { send(Unit) } }

        // Start polling alongside the subscription attempt, not after it: a slow
        // realtime handshake must not delay the first refresh.
        launch {
            while (true) {
                delay(pollMs)
                send(Unit)
            }
        }

        var channel: RealtimeChannel? = null
        // try/catch rather than runCatching: runCatching also swallows the
        // CancellationException raised when the screen goes away mid-subscribe.
        try {
            val ch = Supabase.client.channel("$name-${UUID.randomUUID()}")
            channel = ch
            for (t in tables) {
                val f = ch.postgresChangeFlow<PostgresAction>(schema = "public") { table = t }
                launch { f.collect { send(Unit) } }
            }
            withTimeoutOrNull(REALTIME_TIMEOUT_MS) { ch.subscribe(blockUntilSubscribed = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Realtime is best-effort; the poll loop above keeps updates coming.
        }
        try {
            awaitCancellation()
        } finally {
            channel?.let { ch ->
                withContext(NonCancellable) {
                    runCatchingCancellable { Supabase.client.realtime.removeChannel(ch) }
                }
            }
        }
    }.conflate()

    companion object {
        private const val POLL_MS = 30_000L
        private const val LIVE_POLL_MS = 10_000L
        private const val PRESENCE_FRESH_SEC = 120L
        private const val REALTIME_TIMEOUT_MS = 8_000L
        const val NUDGE_DEFAULT_MESSAGE = "Time to lock in."
        const val NUDGE_MAX_LENGTH = 100

        /** Embeds the author, tag, kudos-givers and counts alongside each session. */
        private const val FEED_COLUMNS =
            "id, owner_id, started_at, ended_at, duration_secs, visibility, feed_published_at, note, " +
                // Only the song out of the (large) post_card blob: title/artist/preview/start/length/link/artwork.
                "song:post_card->song, " +
                // The stamp layout flags, likewise lifted out instead of shipping the whole blob
                // (mediaCards carries the ink stroke data for the card render).
                "card_show_focus:post_card->>showFocus, " +
                "card_show_duration:post_card->>showDuration, " +
                "card_show_time:post_card->>showTime, " +
                "card_hides_stamp:post_card->>hidesStamp, " +
                "card_sticker_x:post_card->>stickerCenterX, " +
                "card_sticker_y:post_card->>stickerCenterY, " +
                "card_sticker_width:post_card->>stickerWidthFraction, " +
                "card_overlays:post_card->mediaCards->clip->overlays, " +
                "owner:profiles!owner_id(id, username, display_name, avatar_url, bio), " +
                "work_type:work_types(label, color), " +
                "session_tags(label, seconds, sort_order), " +
                // No `kudos(count)` aggregate here: on a busy feed it scans 35k+ rows
                // and adds ~1.4 s to this query. Counts and first few names come from
                // bounded parallel per-session queries in [withMedia].
                "comments(count)"

        private const val MEDIA_COLUMNS_BASIC =
            "id, session_id, kind, storage_key, thumbnail_key, preview, position"

        /** Plus the recorded frame size, so a sideways clip can be letterboxed up front. */
        private const val MEDIA_COLUMNS = "$MEDIA_COLUMNS_BASIC, width, height"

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

/** `send_message` can answer with the inbox row, a message object or a one-row list. */
private fun JsonElement?.nudgeConversationId(): String? = when (this) {
    is JsonObject -> str("conversation_id")?.takeIf { it.isNotBlank() }
        ?: obj("conversation")?.str("id")
        ?: obj("message")?.str("conversation_id")
        ?: obj("row")?.let { it.str("conversation_id") ?: it.obj("conversation")?.str("id") }
    is JsonArray -> firstOrNull()?.nudgeConversationId()
    else -> null
}

private fun JsonObject.arr(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

/** Every tag row, in the order the poster worked them. */
private fun JsonObject.focuses(): List<com.blatant.latent.data.SessionFocus> =
    arr("session_tags").mapIndexedNotNull { i, t ->
        val label = t.str("label")?.takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
        com.blatant.latent.data.SessionFocus(
            label = label,
            seconds = t.long("seconds") ?: 0L,
            order = t.long("sort_order")?.toInt() ?: i,
        )
    }.sortedBy { it.order }

/** `post_card`'s stamp layout, or null on posts that never wrote one. */
private fun JsonObject.postCard(): com.blatant.latent.data.PostCard? {
    fun flag(key: String): Boolean? = str(key)?.let { it == "true" || it == "1" }
    fun num(key: String): Float? = str(key)?.toFloatOrNull()
    val kinds = arr("card_overlays").mapNotNull { it.str("kind") }
    val card = com.blatant.latent.data.PostCard(
        showFocus = flag("card_show_focus"),
        showDuration = flag("card_show_duration"),
        showTime = flag("card_show_time"),
        hidesStamp = flag("card_hides_stamp"),
        embeddedKinds = kinds,
        stickerCenterX = num("card_sticker_x"),
        stickerCenterY = num("card_sticker_y"),
        stickerWidthFraction = num("card_sticker_width"),
    )
    return card.takeIf { it.described || it.embeddedKinds.isNotEmpty() }
}

/**
 * The tag this session spent the most time on, out of its `session_tags` rows.
 * Ties fall back to sort_order, then to the label so the choice is stable.
 */
/**
 * The row's `work_types.color`, recorded in [TagColors] under its owner, and
 * returned when [tag] is that work type (the colour belongs to its label only).
 */
private fun JsonObject.workTypeColor(tag: String?, ownerId: String? = str("owner_id")): Int? {
    val wt = obj("work_type") ?: return null
    val label = wt.str("label")
    val argb = TagStyles.colorArgb(wt["color"])
    TagColors.observe(ownerId, label, argb)
    return argb?.takeIf { tag != null && label != null && tag.equals(label, ignoreCase = true) }
}

private fun JsonObject.biggestTagLabel(): String? =
    arr("session_tags")
        .mapNotNull { t -> t.str("label")?.takeIf(String::isNotBlank)?.let { it to (t.long("seconds") ?: 0L) } }
        .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
        .firstOrNull()?.first

/**
 * The backend's tiny poster: a fixed-size blob whose last 18 bytes are six RGB
 * triplets sampled from the clip (the video file itself sits in storage only the
 * iPhone app can address, but these colours travel with the row). Anything that
 * doesn't decode is treated as "no palette", so the tag-hashed gradient stands in.
 */
private fun previewPalette(preview: String?): List<Int> {
    if (preview.isNullOrBlank()) return emptyList()
    val bytes = runCatchingCancellable {
        android.util.Base64.decode(preview, android.util.Base64.DEFAULT)
    }.getOrNull() ?: return emptyList()
    if (bytes.size < 18) return emptyList()
    val tail = bytes.copyOfRange(bytes.size - 18, bytes.size)
    return (0 until 6).map { i ->
        val r = tail[i * 3].toInt() and 0xFF
        val g = tail[i * 3 + 1].toInt() and 0xFF
        val b = tail[i * 3 + 2].toInt() and 0xFF
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/** A `media` row as a slide, before its signed URLs are known. */
private fun JsonObject.toBareMedia(): PostMedia = PostMedia(
    id = str("id").orEmpty(),
    kind = PostMedia.kindOf(str("kind")) ?: PostMedia.Kind.Image,
    position = long("position")?.toInt(),
    width = long("width")?.toInt(),
    height = long("height")?.toInt(),
)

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
    return runCatchingCancellable { OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()
        ?: runCatchingCancellable { Instant.parse(s).epochSecond }.getOrNull()
        ?: runCatchingCancellable { OffsetDateTime.parse(s.replace(' ', 'T')).toEpochSecond() }.getOrNull()
}
