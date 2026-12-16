package com.blatant.latent.feature.friends

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** Someone you might know, with how many friends you share. */
data class Suggestion(val person: Person, val mutualCount: Int?)

/** The two views of YOUR FRIENDS the sort pill switches between. */
enum class FriendSort(val label: String) {
    Default("Default"),
    NotLoggedYet("Not logged yet"),
}

/**
 * Pure helpers for the Friends page: parsing the loosely-shaped rows the
 * backend hands back and ordering the list. Kept free of Android and network
 * so they can be unit tested.
 */
object FriendsLogic {

    /**
     * The Default order: the saved `friend_order` first (when the account has
     * one), then everyone else by closeness score, highest first, and finally
     * the server's own order for ties and unknowns. Stable, so rows never
     * shuffle between refreshes when nothing changed.
     */
    fun defaultOrder(
        friends: List<Person>,
        savedOrder: List<String>,
        closeness: Map<String, Double>,
    ): List<Person> {
        val rank = savedOrder.withIndex().associate { (i, id) -> id to i }
        val serverIndex = friends.withIndex().associate { (i, p) -> p.id to i }
        return friends.sortedWith(
            compareBy<Person> { rank[it.id] ?: Int.MAX_VALUE }
                .thenByDescending { closeness[it.id] ?: Double.NEGATIVE_INFINITY }
                .thenBy { serverIndex[it.id] ?: Int.MAX_VALUE },
        )
    }

    /** What the list shows for a sort choice. "Not logged yet" keeps the Default order. */
    fun shown(
        friends: List<Person>,
        sort: FriendSort,
        savedOrder: List<String>,
        closeness: Map<String, Double>,
    ): List<Person> {
        val ordered = defaultOrder(friends, savedOrder, closeness)
        return when (sort) {
            FriendSort.Default -> ordered
            FriendSort.NotLoggedYet -> ordered.filter { it.loggedToday != true }
        }
    }

    /**
     * `friend_order` rows. Two shapes are accepted: one row holding an array of
     * ids (`friend_ids` / `order` / `ids`), or one row per friend with a
     * position (`position` / `sort_order` / `rank` / `idx` / `index`).
     */
    fun parseFriendOrder(rows: List<JsonObject>): List<String> {
        for (row in rows) {
            val arr = listOf("friend_ids", "order", "ids", "friend_order")
                .firstNotNullOfOrNull { row[it] as? JsonArray }
            if (arr != null) return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }
        val posKeys = listOf("position", "sort_order", "rank", "idx", "index", "order_index")
        return rows.mapNotNull { row ->
            val id = row.str("friend_id") ?: return@mapNotNull null
            val pos = posKeys.firstNotNullOfOrNull { row.num(it) } ?: Double.MAX_VALUE
            id to pos
        }.sortedBy { it.second }.map { it.first }.distinct()
    }

    /** `friend_closeness` rows → friend id to score. */
    fun parseCloseness(rows: List<JsonObject>): Map<String, Double> =
        rows.mapNotNull { row ->
            val id = row.str("friend_id") ?: row.str("user_id") ?: return@mapNotNull null
            val score = row.num("score") ?: return@mapNotNull null
            id to score
        }.toMap()

    /** `friend_settings` rows → friend id to notify_live (rows without the flag are skipped). */
    fun parseNotifyLive(rows: List<JsonObject>): Map<String, Boolean> =
        rows.mapNotNull { row ->
            val id = row.str("friend_id") ?: return@mapNotNull null
            val on = (row["notify_live"] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
                ?: return@mapNotNull null
            id to on
        }.toMap()

    /** `mutual_friends` rows carry the full count in `total` on every row. */
    fun parseMutualTotal(rows: List<JsonObject>): Int =
        rows.firstNotNullOfOrNull { it.num("total")?.toInt() } ?: rows.size

    /**
     * `friend_sync` answers `{people: [...], next_cursor}` (or, defensively, a
     * bare array). Returns the people rows and the cursor.
     */
    fun parseSyncPage(body: JsonElement): Pair<List<JsonObject>, String?> = when (body) {
        is JsonObject -> {
            val people = (body["people"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            people to body.str("next_cursor")
        }
        is JsonArray -> body.mapNotNull { it as? JsonObject } to null
        else -> emptyList<JsonObject>() to null
    }

    /** The mutual count a suggestion row might carry under any of its likely names. */
    fun mutualCountOf(row: JsonObject): Int? =
        listOf("mutual_count", "mutual_friends_count", "mutuals", "mutual_friends", "total")
            .firstNotNullOfOrNull { key ->
                when (val v = row[key]) {
                    is JsonArray -> v.size
                    is JsonPrimitive -> v.intOrNull ?: v.doubleOrNull?.toInt()
                    else -> null
                }
            }

    /**
     * Friends-of-friends as a fallback suggestion source: everyone who shows up
     * in your friends' lists who isn't you or already in your graph, ranked by
     * how many of your friends they share.
     */
    fun friendsOfFriends(
        lists: List<List<Person>>,
        exclude: Set<String>,
    ): List<Suggestion> {
        val counts = LinkedHashMap<String, Pair<Person, Int>>()
        for (list in lists) {
            for (p in list.distinctBy { it.id }) {
                if (p.id in exclude) continue
                // Leftover rows for deleted accounts: a bare handle and no picture.
                if (p.displayName == p.handle && p.avatarUrl == null) continue
                val prev = counts[p.id]
                counts[p.id] = (prev?.first ?: p) to ((prev?.second ?: 0) + 1)
            }
        }
        return counts.values
            .sortedByDescending { it.second }
            .map { (p, n) -> Suggestion(p, n) }
    }

    fun mutualLabel(n: Int?): String = when {
        n == null || n <= 0 -> "Suggested for you"
        n == 1 -> "1 mutual friend"
        else -> "$n mutual friends"
    }

    internal fun JsonObject.str(key: String): String? =
        ((get(key) as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.num(key: String): Double? =
        ((get(key) as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive)?.let {
            it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull()
        }
}
