package com.blatant.latent.feature.profile

import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.remote.Supabase
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime

/**
 * The profile's half of the shared backend. Every call assumes [Supabase.enabled];
 * the view model checks before it gets here.
 *
 * Live schema: profiles(id, username, display_name, avatar_url, bio); sessions
 * (owner_id, visibility, duration_secs, ...); friendships(requester_id,
 * addressee_id, status); rpc friend_counts(p_user_ids). The profiles table has
 * no stat columns, so totals are counted from the sessions we can see.
 */
internal object ProfileRemote {

    fun currentUserId(): String? =
        runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    suspend fun profileByHandle(handle: String): FriendProfile? =
        Supabase.client.from("profiles")
            .select {
                filter { eq("username", handle) }
                limit(1)
            }
            .decodeList<JsonObject>()
            .firstOrNull()
            ?.toProfile()
            ?.withFriendCount()

    suspend fun profileById(id: String): FriendProfile? =
        Supabase.client.from("profiles")
            .select {
                filter { eq("id", id) }
                limit(1)
            }
            .decodeList<JsonObject>()
            .firstOrNull()
            ?.toProfile()
            ?.withFriendCount()

    private suspend fun FriendProfile.withFriendCount(): FriendProfile {
        val n = runCatching {
            Supabase.client.postgrest.rpc("friend_counts", buildJsonObject {
                put("p_user_ids", JsonArray(listOf(JsonPrimitive(id))))
            }).decodeList<JsonObject>().firstOrNull()?.long("friend_count")?.toInt()
        }.getOrNull()
        return if (n != null) copy(friendsCount = n) else this
    }

    /** What a friend chose to share: everything except Private, newest first. */
    suspend fun sharedSessions(userId: String): List<Session> =
        Supabase.client.from("sessions")
            .select(Columns.raw("id, started_at, duration_secs, visibility, feed_published_at, work_type:work_types(label), kudos(count), comments(count)")) {
                filter {
                    eq("owner_id", userId)
                    neq("visibility", Privacy.Private.wire)
                }
                order("started_at", Order.DESCENDING)
                limit(500)
            }
            .decodeList<JsonObject>()
            .mapNotNull { it.toSession() }

    suspend fun updateMe(id: String, displayName: String, handle: String, bio: String) {
        // the row already exists (signup creates it), so this is an update, not an upsert
        Supabase.client.from("profiles").update(buildJsonObject {
            put("display_name", displayName)
            if (handle.isNotBlank()) put("username", handle)
            put("bio", bio)
        }) { filter { eq("id", id) } }
    }

    /**
     * Friendship is a request the other person accepts, so "Friend" calls the
     * send_friend_request rpc (the table itself isn't writable by clients).
     * Latent has no Following or Muted state to map the other chips onto.
     */
    suspend fun setRelationship(friend: FriendProfile, status: Relationship) {
        if (status != Relationship.Friend || currentUserId() == null) return
        Supabase.client.postgrest.rpc("send_friend_request", buildJsonObject { put("p_username", friend.handle) })
    }

    suspend fun signOut() {
        Supabase.client.auth.signOut()
    }

    private fun JsonObject.toProfile(): FriendProfile? {
        val id = str("id") ?: return null
        return FriendProfile(
            id = id,
            handle = str("username") ?: "",
            displayName = str("display_name") ?: str("username") ?: "",
            avatarUrl = str("avatar_url"),
            bio = str("bio"),
        )
    }

    private fun JsonObject.toSession(): Session? {
        val id = str("id") ?: return null
        return Session(
            id = id,
            startedAtSec = epochSec("started_at") ?: return null,
            durationSec = long("duration_secs") ?: 0L,
            tag = (get("work_type") as? JsonObject)?.str("label"),
            privacy = Privacy.fromWire(str("visibility")),
            kudosCount = count("kudos"),
            commentCount = count("comments"),
            sharedAtSec = epochSec("feed_published_at"),
        )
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

/** Where you stand with someone: the "Friend ▾" chip. */
enum class Relationship(val wire: String, val label: String) {
    Friend("friend", "Friend"),
    Following("following", "Following"),
    Muted("muted", "Muted"),
}
