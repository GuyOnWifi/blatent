package com.blatant.latent.feature.profile

import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.TagColors
import com.blatant.latent.data.TagStyles
import com.blatant.latent.data.remote.MediaUrls
import com.blatant.latent.data.remote.PostPeople
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime

/**
 * The profile's half of the shared backend. Every call assumes [Supabase.enabled];
 * the view model checks before it gets here.
 *
 * Live schema: profiles(id, username, display_name, avatar_url, bio); sessions
 * (owner_id, visibility, duration_secs, ...); friendships(requester_id,
 * addressee_id, status); rpc friend_counts(p_user_ids) and tag_styles_v3 (tag
 * colours and chip order). The profiles table has no stat columns, so totals
 * are counted from the sessions we can see.
 */
internal object ProfileRemote {

    private const val TAGGED_SESSION_COLUMNS = "session:sessions!session_with_session_id_fkey!inner(id,owner_id,started_at,ended_at,duration_secs,aim,note,visibility,audience_group_ids,capture_mode,feed_published_at,time_zone,post_card,work_type_id,work_types!sessions_work_type_id_fkey(label))"

    fun currentUserId(): String? =
        runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    /**
     * Direct `profiles` table lookup. RLS hides rows for people who aren't your
     * friend, so null means "not visible through this table", not necessarily
     * "does not exist". Callers with a known search/list result must fall back
     * to that identity rather than reporting the person missing.
     */
    suspend fun profileByHandle(handle: String): FriendProfile? = withNetworkTimeout {
        val clean = handle.trim().removePrefix("@")
        Supabase.client.from("profiles")
            .select {
                filter { eq("username", clean) }
                limit(1)
            }
            .decodeList<JsonObject>()
            .firstOrNull()
            ?.toProfile()
            ?.withFriendCount()
    }

    /** Same RLS caveat as [profileByHandle]: hidden rows decode as null, not an error. */
    suspend fun profileById(id: String): FriendProfile? = withNetworkTimeout {
        Supabase.client.from("profiles")
            .select {
                filter { eq("id", id) }
                limit(1)
            }
            .decodeList<JsonObject>()
            .firstOrNull()
            ?.toProfile()
            ?.withFriendCount()
    }

    /**
     * The profile's tag colours and ordering. The live RPC takes the profile's
     * user id under one of a few names (or defaults to the signed-in user), so
     * try those forms and degrade to an empty sheet if none answers; the UI
     * then keeps its local palette and weight order.
     */
    suspend fun tagStyles(userId: String?): TagStyles {
        if (!Supabase.enabled) return TagColors.forOwner(userId)
        return TagColors.refresh(userId ?: currentUserId(), force = true)
    }

    /**
     * A friend's per-subject colours from `rpc/friend_session_stats_v3`
     * (`work_type_color`, sometimes null). Recorded in [TagColors] for that
     * friend and returned as their merged sheet; never throws.
     */
    suspend fun friendStatsColors(userId: String): TagStyles {
        if (!Supabase.enabled) return TagColors.forOwner(userId)
        val sheet = runCatching {
            withNetworkTimeout {
                val candidates = listOf(
                    buildJsonObject { put("p_user_id", userId) },
                    buildJsonObject { put("p_friend_id", userId) },
                    buildJsonObject { put("p_owner_id", userId) },
                )
                for (args in candidates) {
                    val answer = runCatching {
                        Supabase.client.postgrest.rpc("friend_session_stats_v3", args).decodeAsOrNull<JsonElement>()
                    }.getOrNull()
                    if (answer != null && answer !is JsonNull) {
                        val parsed = TagColors.parseWorkTypeColors(answer)
                        if (!parsed.isEmpty) return@withNetworkTimeout parsed
                    }
                }
                TagStyles.Empty
            }
        }.getOrDefault(TagStyles.Empty)
        TagColors.observeAll(userId, sheet)
        return TagColors.forOwner(userId)
    }

    private suspend fun FriendProfile.withFriendCount(): FriendProfile {
        val n = runCatching {
            withNetworkTimeout {
                Supabase.client.postgrest.rpc("friend_counts", buildJsonObject {
                    put("p_user_ids", JsonArray(listOf(JsonPrimitive(id))))
                }).decodeList<JsonObject>().firstOrNull()?.long("friend_count")?.toInt()
            }
        }.getOrNull()
        return if (n != null) copy(friendsCount = n) else this
    }

    /**
     * The backend's streak number for one person, the same one the iPhone shows
     * next to the flame (`streak_states.state.displayed`). Null when unreachable,
     * so callers can fall back to counting locally.
     */
    suspend fun streakWeeks(userId: String): Int? = runCatching {
        withNetworkTimeout {
            Supabase.client.postgrest.rpc("streak_states", buildJsonObject {
                put("p_user_ids", JsonArray(listOf(JsonPrimitive(userId))))
            }).decodeList<JsonObject>().firstOrNull()?.let { row ->
                val state = row["state"] as? JsonObject ?: return@let null
                (state["displayed"] as? JsonPrimitive)?.intOrNull
                    ?: (state["current"] as? JsonPrimitive)?.intOrNull
                    ?: (state["displayed"] as? JsonPrimitive)?.content?.toIntOrNull()
            }
        }
    }.getOrNull()

    /** What a friend chose to share: everything except Private, newest first. */
    suspend fun sharedSessions(userId: String): List<Session> {
        val sessions = withNetworkTimeout {
            val rows = Supabase.client.from("sessions")
                .select(Columns.raw("id, owner_id, started_at, ended_at, duration_secs, visibility, feed_published_at, work_type:work_types(label, color), kudos(count), comments(count)")) {
                    filter {
                        eq("owner_id", userId)
                        neq("visibility", Privacy.Private.wire)
                    }
                    order("started_at", Order.DESCENDING)
                    limit(500)
                }
                .decodeList<JsonObject>()
                .mapNotNull { it.toSession() }
            withMedia(rows)
        }
        val tagged = PostPeople.forSessions(sessions.map { it.id })
        return sessions.map { it.copy(taggedPeople = tagged[it.id].orEmpty()) }
    }

    private suspend fun discoverTaggedSessions(userId: String): List<Session> = withNetworkTimeout {
        Supabase.client.from("session_with")
            .select(Columns.raw(TAGGED_SESSION_COLUMNS)) {
                filter {
                    eq("friend_id", userId)
                    eq("pending", false)
                }
                order("started_at", Order.DESCENDING, false, "session")
                order("session_id", Order.DESCENDING, false)
                limit(1000)
            }
            .decodeList<JsonObject>()
            .let { parseTaggedSessions(it) }
    }

    /**
     * Posts [userId] is tagged in, newest first, for the profile's tagged tab.
     *
     * The backend exposes tags through `list_session_with_v4`, which only accepts
     * session ids. We never probe for a tagging table or ask for "all sessions a
     * user is tagged in": candidates come from data the signed-in account can
     * already see (the authorized feed, the profile's shared sessions, and for
     * your own page your local sessions). Private and draft sessions are dropped
     * before anything is sent, then only known non-private ids go to the RPC.
     * If the RPC fails, tags already present on those authorized sessions still
     * count; an empty RPC answer means genuinely nobody is tagged.
     */
    suspend fun taggedSessions(
        userId: String,
        handle: String? = null,
        knownSessions: List<Session> = emptyList(),
    ): List<Session> {
        val targetId = userId.trim()
        if (targetId.isNotEmpty()) {
            val discovered = try {
                discoverTaggedSessions(targetId)
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (discovered != null) {
                if (discovered.isEmpty()) return emptyList()
                val hydrated = try {
                    withMedia(discovered)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    discovered
                }
                val people = PostPeople.forSessions(hydrated.map { it.id })
                return hydrated.map { it.copy(taggedPeople = people[it.id].orEmpty()) }
            }
        }
        val candidates = eligibleTaggedCandidates(knownSessions)
        if (candidates.isEmpty()) return emptyList()
        val ids = candidates.map { it.id }
        val people = PostPeople.forSessionsResult(ids).getOrNull()
            ?: candidates.mapNotNull { s ->
                s.taggedPeople.takeIf { it.isNotEmpty() }?.let { s.id to it }
            }.toMap()
        val tagged = selectTaggedSessions(candidates, people, userId, handle)
        if (tagged.isEmpty()) return emptyList()
        // Fill posters/clips from the existing media path; failure keeps the rows.
        return try {
            withMedia(tagged)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            tagged
        }
    }

    /**
     * Pure candidate preparation: keep only visible, non-draft sessions with an
     * id, de-duplicated by id in caller-preferred order (local/feed first wins).
     */
    internal fun eligibleTaggedCandidates(knownSessions: List<Session>): List<Session> {
        val byId = LinkedHashMap<String, Session>()
        for (s in knownSessions) {
            if (s.id.isBlank() || s.isDraft || s.privacy == Privacy.Private) continue
            if (s.id !in byId) byId[s.id] = s
        }
        return byId.values.toList()
    }

    /**
     * Pure selection: sessions from [knownSessions] whose RPC-resolved tagged
     * people include the target, newest first, carrying those people.
     */
    internal fun selectTaggedSessions(
        knownSessions: List<Session>,
        peopleBySession: Map<String, List<FriendProfile>>,
        userId: String?,
        handle: String?,
    ): List<Session> {
        val candidates = eligibleTaggedCandidates(knownSessions)
        val taggedIds = PostPeople.sessionIdsTagging(peopleBySession, userId, handle)
        return candidates
            .filter { it.id in taggedIds }
            .sortedWith(compareByDescending<Session> { it.startedAtSec }.thenByDescending { it.id })
            .map { it.copy(taggedPeople = peopleBySession[it.id].orEmpty()) }
    }

    internal fun parseTaggedSessions(rows: List<JsonObject>): List<Session> {
        val byId = LinkedHashMap<String, Session>()
        for (row in rows) {
            val embedded = row.embeddedObject("session")
                ?: row.takeIf { it["session"] == null && it.str("id") != null }
            val session = embedded?.toSession() ?: continue
            if (session.id !in byId) byId[session.id] = session
        }
        return byId.values
            .sortedWith(compareByDescending<Session> { it.startedAtSec }.thenByDescending { it.id })
    }

    /** Session id → signed poster URL, for small thumbnails (Activity rows). Missing ids are absent. */
    suspend fun posterUrls(sessionIds: Collection<String>): Map<String, String> {
        val ids = sessionIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return withMedia(ids.map { Session(id = it, startedAtSec = 0L, durationSec = 0L) })
            .mapNotNull { s -> s.thumbnailRemoteUrl?.let { s.id to it } }
            .toMap()
    }

    /**
     * Attaches signed poster/clip URLs from each session's `media` row, using the
     * same rules as the feed: the timelapse row is the clip, the first image is
     * the cover (falling back to the timelapse's own poster). Without this the
     * profile grid only had gradient placeholders for remote sessions.
     */
    private suspend fun withMedia(sessions: List<Session>): List<Session> {
        if (sessions.isEmpty()) return sessions
        val ids = sessions.map { it.id }
        val rows = runCatching {
            ids.distinct().chunked(100).flatMap { batch ->
                Supabase.client.from("media")
                    .select(Columns.raw("id, session_id, kind, storage_key, thumbnail_key, position")) {
                        filter { isIn("session_id", batch) }
                        limit(500)
                    }
                    .decodeList<JsonObject>()
            }
        }.onFailure { android.util.Log.w("ProfileMedia", "media query failed", it) }.getOrDefault(emptyList())
        val bySession = rows.groupBy { it.str("session_id").orEmpty() }
        val chosen = sessions.associate { s ->
            val media = bySession[s.id].orEmpty()
            val video = media.filter { it.str("kind") == "timelapse" }
                .minByOrNull { it.long("position") ?: Long.MAX_VALUE }
            val cover = media.filter { it.str("kind") == "image" }
                .minByOrNull { it.long("position") ?: Long.MAX_VALUE }
            s.id to (video to cover)
        }
        val signed = runCatching {
            MediaUrls.signed(chosen.values.flatMap { (video, cover) ->
                listOfNotNull(video?.str("id"), cover?.str("id"))
            })
        }.getOrDefault(emptyMap())
        val urls = coroutineScope {
            chosen.values.flatMap { (video, cover) ->
                listOfNotNull(video, cover).flatMap { row ->
                    listOfNotNull(row.str("storage_key"), row.str("thumbnail_key"))
                }
            }.filter { MediaUrls.remoteTarget(it) != null }.distinct()
                .map { key -> async { key to MediaUrls.resolve(key) } }.awaitAll().toMap()
        }
        return sessions.map { s ->
            val (video, cover) = chosen[s.id] ?: (null to null)
            if (video == null && cover == null) return@map s
            val videoSigned = video?.str("id")?.let { signed[it] }
            val coverSigned = cover?.str("id")?.let { signed[it] }
            val posterKey = cover?.str("thumbnail_key") ?: video?.str("thumbnail_key")
            s.copy(
                videoRemoteUrl = videoSigned?.playback ?: video?.str("storage_key")?.let { urls[it] },
                thumbnailRemoteUrl = coverSigned?.thumbnail
                    ?: videoSigned?.thumbnail
                    ?: posterKey?.let { urls[it] }
                    ?: cover?.str("storage_key")?.let { urls[it] },
            )
        }
    }

    suspend fun updateMe(id: String, displayName: String, handle: String, bio: String) {
        // the row already exists (signup creates it), so this is an update, not an upsert
        withNetworkTimeout {
            Supabase.client.from("profiles").update(buildJsonObject {
                put("display_name", displayName)
                if (handle.isNotBlank()) put("username", handle)
                put("bio", bio)
            }) { filter { eq("id", id) } }
        }
    }

    /** Settings › Privacy › Let people find you (profiles.contacts_discoverable). */
    suspend fun updateContactsDiscoverable(id: String, discoverable: Boolean) {
        withNetworkTimeout {
            Supabase.client.from("profiles").update(buildJsonObject {
                put("contacts_discoverable", discoverable)
            }) { filter { eq("id", id) } }
        }
    }

    private fun JsonObject.toProfile(): FriendProfile? {
        val id = str("id") ?: return null
        return FriendProfile(
            id = id,
            handle = str("username") ?: "",
            displayName = str("display_name") ?: str("username") ?: "",
            avatarUrl = str("avatar_url"),
            bio = str("bio"),
            createdAtSec = epochSec("created_at"),
        )
    }

    private fun JsonObject.toSession(): Session? {
        val id = str("id")?.takeIf { it.isNotBlank() } ?: return null
        val workType = embeddedObject("work_type") ?: embeddedObject("work_types")
        return Session(
            id = id,
            startedAtSec = epochSec("started_at") ?: return null,
            durationSec = long("duration_secs") ?: 0L,
            endedAtSec = epochSec("ended_at"),
            tag = workType?.str("label"),
            tagColor = workType?.let { wt ->
                TagStyles.colorArgb(wt["color"]).also { TagColors.observe(str("owner_id"), wt.str("label"), it) }
            },
            note = str("note"),
            privacy = Privacy.fromWire(str("visibility")),
            kudosCount = count("kudos"),
            commentCount = count("comments"),
            sharedAtSec = epochSec("feed_published_at"),
        )
    }

    private fun JsonObject.embeddedObject(key: String): JsonObject? = when (val value = get(key)) {
        is JsonObject -> value
        is JsonArray -> value.firstOrNull() as? JsonObject
        else -> null
    }

    /** PostgREST embeds counts as `[{"count": n}]`. */
    private fun JsonObject.count(key: String): Int =
        ((get(key) as? JsonArray)?.firstOrNull() as? JsonObject)?.long("count")?.toInt() ?: 0

    private fun JsonObject.prim(key: String): JsonPrimitive? =
        (get(key) as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive

    private fun JsonObject.str(key: String): String? = prim(key)?.content

    private fun JsonObject.long(key: String): Long? =
        prim(key)?.let { it.longOrNull ?: it.content.toDoubleOrNull()?.toLong() }

    /** Android writes epoch seconds; Postgres timestamptz comes back ISO. Take either. */
    private fun JsonObject.epochSec(key: String): Long? =
        long(key) ?: str(key)?.let { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() }
}
