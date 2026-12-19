package com.blatant.latent.feature.friends

import com.blatant.latent.data.Prefs
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.runCatchingCancellable
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Everything on the Friends page beyond the bare graph [FriendsRepository] holds. */
data class FriendsExtrasState(
    val suggestions: List<Suggestion> = emptyList(),
    val suggestionsLoaded: Boolean = false,
    /** `friend_order`: your saved Default order, friend ids first to last. */
    val savedOrder: List<String> = emptyList(),
    /** `friend_closeness`: friend id → score, higher is closer. */
    val closeness: Map<String, Double> = emptyMap(),
    /** `friend_settings.notify_live`, when the server has a row for that friend. */
    val notifyLive: Map<String, Boolean> = emptyMap(),
)

/**
 * Friends page extras, all best effort: every call here may fail or be missing
 * on an older backend, and the page still works from [FriendsRepository] alone.
 * Live schema (observed from the iPhone app):
 *  - rpc friend_sync(p_limit, p_cursor) → {people, next_cursor} (suggestion source)
 *  - rpc mutual_friends(p_user_id, p_limit) → rows {id, username, display_name, avatar_url, total}
 *  - rpc friend_closeness() → rows {friend_id, score}
 *  - GET friend_order, GET friend_settings (notify_live, …)
 */
object FriendsExtras {

    private val _state = MutableStateFlow(FriendsExtrasState())
    val state: StateFlow<FriendsExtrasState> = _state.asStateFlow()

    private val lock = Mutex()
    private var owner: String? = null

    private val myId: String?
        get() = runCatchingCancellable { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    fun clear() {
        _state.value = FriendsExtrasState()
        owner = null
    }

    /** Order, closeness and bell settings. Each keeps its last value when its call fails. */
    suspend fun refresh() {
        val me = myId
        if (!Supabase.enabled || me == null) { clear(); return }
        lock.withLock {
            if (owner != me) { _state.value = FriendsExtrasState(); owner = me }
            val order = runCatchingCancellable {
                FriendsLogic.parseFriendOrder(select("friend_order"))
            }.getOrNull()
            val closeness = runCatchingCancellable {
                FriendsLogic.parseCloseness(rpcRows("friend_closeness"))
            }.getOrNull()
            val notify = runCatchingCancellable {
                FriendsLogic.parseNotifyLive(select("friend_settings"))
            }.getOrNull()
            _state.update {
                it.copy(
                    savedOrder = order ?: it.savedOrder,
                    closeness = closeness ?: it.closeness,
                    // Keep any optimistic toggles the server hasn't echoed yet.
                    notifyLive = notify?.let { n -> it.notifyLive + n } ?: it.notifyLive,
                )
            }
        }
    }

    /**
     * Suggestions: `friend_sync` first; when it gives nothing usable, friends of
     * your friends (from `list_friends_of`) ranked by how many you share. Missing
     * mutual counts are filled from `mutual_friends` for the cards on screen.
     */
    suspend fun refreshSuggestions(limit: Int = 12) {
        val me = myId ?: return
        if (!Supabase.enabled) return
        val graph = FriendsRepository.state.value
        val dismissed = runCatchingCancellable { Prefs.dismissedSuggestions.first() }.getOrDefault(emptySet())
        val exclude = buildSet {
            add(me)
            graph.friends.forEach { add(it.id) }
            graph.incoming.forEach { add(it.id) }
            graph.sent.forEach { add(it.id) }
            addAll(dismissed)
        }

        val synced = runCatchingCancellable {
            val body = withNetworkTimeout {
                Supabase.client.postgrest.rpc("friend_sync", buildJsonObject {
                    put("p_limit", limit * 2)
                    put("p_cursor", JsonNull)
                }).decodeAs<JsonElement>()
            }
            FriendsLogic.parseSyncPage(body).first.mapNotNull { row ->
                val p = row.toPerson() ?: return@mapNotNull null
                // A sync row can describe someone already in your graph; those
                // say so with a status we don't need to read: excluded by id.
                Suggestion(p, FriendsLogic.mutualCountOf(row))
            }
        }.getOrNull().orEmpty().filter { it.person.id !in exclude }.distinctBy { it.person.id }

        var picks = synced
        if (picks.isEmpty() && graph.friends.isNotEmpty()) {
            // Ask about the closest friends first: their circles are the likeliest overlap.
            val closeness = _state.value.closeness
            val sample = graph.friends.sortedByDescending { closeness[it.id] ?: 0.0 }.take(8)
            val lists = coroutineScope {
                sample.map { f -> async { FriendsRepository.friendsOf(f.handle).getOrNull() } }
                    .mapNotNull { it.await() }
            }
            picks = FriendsLogic.friendsOfFriends(lists, exclude)
        }
        picks = picks.take(limit)
        FriendsRepository.rememberPeople(picks.map { it.person })

        // Fill in "N mutual friends" for the cards that don't have it yet.
        val filled = coroutineScope {
            picks.map { s ->
                async {
                    if (s.mutualCount != null) s
                    else s.copy(mutualCount = runCatchingCancellable { mutualCount(s.person.id) }.getOrNull())
                }
            }.map { it.await() }
        }
        if (myId != me) return
        _state.update { it.copy(suggestions = filled, suggestionsLoaded = true) }
    }

    private suspend fun mutualCount(userId: String): Int =
        FriendsLogic.parseMutualTotal(
            rpcRows("mutual_friends", buildJsonObject {
                put("p_user_id", userId)
                put("p_limit", 3)
            }),
        )

    /** Hides a suggestion now and for good on this device. */
    suspend fun dismiss(userId: String) {
        _state.update { s -> s.copy(suggestions = s.suggestions.filterNot { it.person.id == userId }) }
        runCatchingCancellable { Prefs.dismissSuggestion(userId) }
    }

    /** Drops someone from suggestions once you've asked them. */
    fun markRequested(userId: String) {
        _state.update { s -> s.copy(suggestions = s.suggestions.filterNot { it.person.id == userId }) }
    }

    /**
     * Turns a friend's live-session alert on or off. The local switch (the one
     * Settings → Live sessions shows) always flips; the server row is best
     * effort. Returns null when the server took it too.
     */
    suspend fun setNotifyLive(friend: Person, on: Boolean): String? {
        _state.update { it.copy(notifyLive = it.notifyLive + (friend.id to on)) }
        runCatchingCancellable { Prefs.setLiveAlert(friend.handle, on) }
        val me = myId ?: return "Sign in first."
        val ok = runCatchingCancellable {
            withNetworkTimeout {
                val updated = Supabase.client.from("friend_settings").update(buildJsonObject {
                    put("notify_live", on)
                }) {
                    select()
                    filter {
                        eq("user_id", me)
                        eq("friend_id", friend.id)
                    }
                }.decodeList<JsonObject>()
                if (updated.isEmpty()) {
                    Supabase.client.from("friend_settings").insert(buildJsonObject {
                        put("user_id", me)
                        put("friend_id", friend.id)
                        put("notify_live", on)
                    })
                }
            }
        }.isSuccess
        return if (ok) null else "Saved on this phone. Couldn't sync it to Latent."
    }

    private suspend fun select(table: String): List<JsonObject> = withNetworkTimeout {
        Supabase.client.from(table).select().decodeList<JsonObject>()
    }

    private suspend fun rpcRows(name: String, args: JsonObject = buildJsonObject {}): List<JsonObject> =
        withNetworkTimeout { Supabase.client.postgrest.rpc(name, args).decodeList<JsonObject>() }

    private fun JsonObject.toPerson(): Person? = with(FriendsLogic) {
        val id = str("id") ?: str("user_id") ?: return null
        val handle = str("username") ?: str("handle") ?: return null
        Person(
            id = id,
            handle = handle,
            displayName = str("display_name") ?: handle,
            avatarUrl = str("avatar_url"),
        )
    }
}
