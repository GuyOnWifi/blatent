package com.blatant.latent.feature.friends

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.runCatchingCancellable
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Someone on Latent, plus the friendship row that links them to you (when there is one). */
data class Person(
    val id: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    val friendshipId: String? = null,
    /** IANA zone from list_friends, used to judge "logged today" in their day. */
    val timeZone: String? = null,
    /** Weekly streak as the backend displays it (`streak_states.state.displayed`). */
    val streakWeeks: Int? = null,
    /** True when they have a session today in their own time zone. */
    val loggedToday: Boolean? = null,
)

/** Where you stand with someone, in the words the buttons use. */
enum class Standing { None, Friends, Requested, WantsYou }

data class FriendsSnapshot(
    val friends: List<Person> = emptyList(),
    /** People who asked you. Accept or decline. */
    val incoming: List<Person> = emptyList(),
    /** People you asked. Cancel while they haven't answered. */
    val sent: List<Person> = emptyList(),
    /** False until the first answer lands, so screens can tell "loading" from "none". */
    val loaded: Boolean = false,
    /**
     * True when a pull was attempted and nothing came back (offline, server down)
     * while we still have nothing to show. Without it a failing first load looks
     * exactly like a pending one and the page sits on "Loading…" forever.
     */
    val failed: Boolean = false,
) {
    fun standing(handle: String): Standing = when {
        friends.any { it.handle == handle } -> Standing.Friends
        sent.any { it.handle == handle } -> Standing.Requested
        incoming.any { it.handle == handle } -> Standing.WantsYou
        else -> Standing.None
    }
}

/**
 * The friend graph, straight from the shared backend. Live schema (probed):
 *  - rpc list_friends(), list_friend_requests() (incoming), list_sent_requests() (outgoing)
 *  - rpc search_people(p_query) → people by name or handle, non-friends included
 *    (profiles of strangers are hidden from the table itself, so this is the only way to find them)
 *  - rpc send_friend_request(p_username) → friendships row; sending twice is harmless
 *  - rpc respond_to_friend_request(p_friendship_id, p_accept)
 *  - rpc remove_friend(p_user_id) for accepted friendships
 *  - no cancel rpc: the requester deletes their own pending row from `friendships`
 * One shared instance so the Home badge and the Friends page agree.
 */
object FriendsRepository {

    private val _state = MutableStateFlow(FriendsSnapshot())
    val state: StateFlow<FriendsSnapshot> = _state.asStateFlow()

    private val myId: String?
        get() = runCatchingCancellable { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    /**
     * The last list we saw for someone else's page, kept in memory so going back
     * to it paints the same rows straight away instead of collapsing to a single
     * "Loading…" item (which reset the scroll position to the top).
     */
    private val friendsOfCache = java.util.concurrent.ConcurrentHashMap<String, List<Person>>()

    /**
     * People we've already received from a sanctioned people RPC (`search_people`,
     * `list_friends_of`, etc.), keyed by normalized handle. Search can return
     * strangers whose rows the `profiles` table's RLS hides from direct selects,
     * so a tapped search result needs this identity when its profile opens.
     */
    private val knownPeople = java.util.concurrent.ConcurrentHashMap<String, Person>()

    fun cachedFriendsOf(handle: String): List<Person>? = friendsOfCache[handle]

    internal fun rememberPeople(people: Iterable<Person>) {
        for (p in people) {
            val key = personKey(p.handle)
            if (key.isNotEmpty()) knownPeople[key] = p
        }
    }

    fun knownPerson(handle: String): Person? = knownPeople[personKey(handle)]

    private fun personKey(handle: String): String = handle.trim().removePrefix("@").lowercase()

    /** Drops everything on sign-out so the next account never sees the last one's friends. */
    fun clear() {
        _state.value = FriendsSnapshot()
        owner = null
        friendsOfCache.clear()
        knownPeople.clear()
        FriendsExtras.clear()
    }

    /** Whose lists these are; a different account means start over. */
    private var owner: String? = null

    /** One pull at a time: see [refresh]. */
    private val refreshLock = Mutex()

    /** Pull all three lists. A failed list keeps what we had rather than blanking the page. */
    suspend fun refresh() {
        val me = myId
        if (!Supabase.enabled || me == null) { clear(); return }
        // Who calls: the home badge timer, the friends page timer, and every action's
        // post-write refresh. Without a lock two overlapping pulls can finish out of
        // order and the older answer wins, resurrecting a request you just cancelled.
        refreshLock.withLock {
            if (owner != me) { _state.value = FriendsSnapshot(); knownPeople.clear(); owner = me }
            val old = _state.value
            val friends = runCatchingCancellable { rpcList("list_friends") }.getOrNull()
            val incoming = runCatchingCancellable { rpcList("list_friend_requests") }.getOrNull()
            val sent = runCatchingCancellable { rpcList("list_sent_requests") }.getOrNull()
            val baseFriends = friends ?: old.friends
            val ids = baseFriends.map { it.id }
            // Both calls are batched over the friend ids. If either fails we keep
            // the last values instead of flashing a row's streak/check away.
            val streaks = if (ids.isEmpty()) emptyMap() else
                runCatchingCancellable { fetchStreaks(ids) }.getOrNull()
            val logged = if (ids.isEmpty()) emptySet() else
                runCatchingCancellable { fetchLoggedToday(ids, baseFriends) }.getOrNull()
            val oldById = old.friends.associateBy { it.id }
            val enriched = baseFriends.map { p ->
                val o = oldById[p.id]
                p.copy(
                    streakWeeks = streaks?.get(p.id) ?: o?.streakWeeks,
                    loggedToday = logged?.let { p.id in it } ?: o?.loggedToday,
                )
            }
            val loaded = old.loaded || friends != null || incoming != null || sent != null
            _state.value = FriendsSnapshot(
                friends = enriched,
                incoming = incoming ?: old.incoming,
                sent = sent ?: old.sent,
                loaded = loaded,
                // nothing loaded yet and this attempt came back empty-handed
                failed = !loaded,
            )
        }
    }

    /**
     * rpc streak_states(p_user_ids) → one row per person:
     * {user_id, authoritative, state:{displayed, current, ...}}. `displayed` is
     * the same number the iPhone puts next to the flame ("7 week streak").
     */
    private suspend fun fetchStreaks(ids: List<String>): Map<String, Int> =
        withNetworkTimeout {
            Supabase.client.postgrest.rpc("streak_states", buildJsonObject {
                put("p_user_ids", JsonArray(ids.map { JsonPrimitive(it) }))
            }).decodeList<JsonObject>().mapNotNull { row ->
                val id = row.str("user_id") ?: return@mapNotNull null
                val state = row["state"] as? JsonObject ?: return@mapNotNull null
                val n = (state["displayed"] as? JsonPrimitive)?.intOrNull
                    ?: (state["current"] as? JsonPrimitive)?.intOrNull
                    ?: return@mapNotNull null
                id to n
            }.toMap()
        }

    /**
     * Who studied today: one batched read over the friends' visible sessions.
     * `streak_states` has no "logged today" flag, so this asks the sessions table
     * directly and compares each session's local date to the friend's own day.
     */
    private suspend fun fetchLoggedToday(ids: List<String>, friends: List<Person>): Set<String> {
        val zones = friends.associate { it.id to it.timeZone }
        val earliest = zones.values.map { zoneOf(it) }.distinct()
            .plus(ZoneId.systemDefault())
            .minOfOrNull { zone ->
                LocalDate.now(zone).minusDays(1).atStartOfDay(zone).toInstant()
            }
        val rows = withNetworkTimeout {
            Supabase.client.from("sessions")
                .select(Columns.raw("owner_id, started_at, time_zone")) {
                    filter {
                        isIn("owner_id", ids)
                        if (earliest != null) gte("started_at", earliest.toString())
                    }
                    limit(1000)
                }
                .decodeList<JsonObject>()
        }
        return rows.mapNotNull { row ->
            val uid = row.str("owner_id") ?: return@mapNotNull null
            val started = row.str("started_at")?.let {
                runCatchingCancellable { OffsetDateTime.parse(it).toInstant() }.getOrNull()
            } ?: return@mapNotNull null
            val zone = zoneOf(zones[uid] ?: row.str("time_zone"))
            if (started.atZone(zone).toLocalDate() == LocalDate.now(zone)) uid else null
        }.toSet()
    }

    private fun zoneOf(name: String?): ZoneId =
        runCatchingCancellable {
            if (name.isNullOrBlank()) ZoneId.systemDefault() else ZoneId.of(name)
        }.getOrDefault(ZoneId.systemDefault())

    /**
     * Someone else's friend list — for tapping the Friends stat on a profile
     * that isn't yours. Their graph, not ours: `list_friends_of(p_user_id)`.
     * A failure is handed back as one: "we couldn't ask" is not "they have no
     * friends", and the page says so instead of pretending the list is empty.
     */
    suspend fun friendsOf(handle: String): Result<List<Person>> {
        if (!Supabase.enabled) return Result.success(emptyList())
        // The table select only sees friends; for someone we already know from
        // search/list RPCs use their id directly instead of treating RLS as "no id".
        val id = knownPerson(handle)?.id ?: (try {
            Supabase.client.from("profiles").select(Columns.raw("id")) {
                filter { eq("username", handle) }
            }.decodeList<JsonObject>().firstOrNull()?.str("id")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }) ?: return Result.success(emptyList())
        return try {
            Result.success(rpcList("list_friends_of", buildJsonObject { put("p_user_id", id) }))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }.onSuccess { friendsOfCache[handle] = it }
    }

    /** People matching a name or handle, minus you. Failure ≠ nobody matched. */
    suspend fun search(query: String): Result<List<Person>> {
        val q = query.trim().removePrefix("@")
        if (q.length < 2) return Result.success(emptyList())
        val me = myId ?: return Result.failure(IllegalStateException("Sign in first."))
        return try {
            Result.success(
                rpcList("search_people", buildJsonObject { put("p_query", q) })
                    .filter { it.id != me },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Null on success, otherwise a sentence that says what went wrong. */
    suspend fun send(handle: String): String? = act {
        Supabase.client.postgrest.rpc("send_friend_request", buildJsonObject { put("p_username", handle) })
    }

    suspend fun respond(friendshipId: String, accept: Boolean): String? = act {
        Supabase.client.postgrest.rpc("respond_to_friend_request", buildJsonObject {
            put("p_friendship_id", friendshipId)
            put("p_accept", accept)
        })
    }

    /** Takes back a request nobody has answered yet. */
    suspend fun cancel(friendshipId: String): String? = act {
        Supabase.client.from("friendships").delete {
            filter {
                eq("id", friendshipId)
                eq("status", "pending")
            }
        }
    }

    suspend fun remove(userId: String): String? = act {
        Supabase.client.postgrest.rpc("remove_friend", buildJsonObject { put("p_user_id", userId) })
    }

    private suspend fun act(block: suspend () -> Unit): String? {
        if (!Supabase.enabled || myId == null) return "Sign in first."
        val failure = runCatchingCancellable { block() }.exceptionOrNull()
        refresh()
        return failure?.let(::describe)
    }

    /** The server's own sentences are short and readable ("no user with username x"). */
    private fun describe(e: Throwable): String {
        val m = e.message.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        return when {
            m.isBlank() -> "Couldn't reach Latent. Try again."
            m.contains("no user with username", true) -> m.substringBefore('\n').replaceFirstChar { it.uppercase() } + "."
            m.length > 120 -> "Couldn't do that. Try again."
            else -> m.replaceFirstChar { it.uppercase() }.let { if (it.endsWith('.')) it else "$it." }
        }
    }

    private suspend fun rpcList(name: String, args: JsonObject = buildJsonObject {}): List<Person> =
        // Ceiling every call: a hanging socket used to leave the friends page on
        // "Loading…" for the OS timeout (~35s) with no way to say what went wrong.
        withNetworkTimeout {
            Supabase.client.postgrest.rpc(name, args).decodeList<JsonObject>()
                .mapNotNull { it.toPerson() }
                .also { people -> rememberPeople(people) }
        }

    private fun JsonObject.toPerson(): Person? {
        val id = str("id") ?: return null
        val handle = str("username") ?: return null
        return Person(
            id = id,
            handle = handle,
            displayName = str("display_name") ?: handle,
            avatarUrl = str("avatar_url"),
            friendshipId = str("friendship_id"),
            timeZone = str("time_zone"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        ((get(key) as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive)?.contentOrNull
}
