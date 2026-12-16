package com.blatant.latent.feature.friends

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendsLogicTest {

    private fun person(id: String, logged: Boolean? = null, name: String = "Name $id") =
        Person(id = id, handle = "h$id", displayName = name, avatarUrl = "u", loggedToday = logged)

    private fun rows(json: String): List<JsonObject> =
        Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }

    @Test fun defaultOrderUsesSavedOrderThenClosenessThenServer() {
        val friends = listOf(person("a"), person("b"), person("c"), person("d"))
        val out = FriendsLogic.defaultOrder(
            friends,
            savedOrder = listOf("c"),
            closeness = mapOf("d" to 5.0, "b" to 1.0),
        )
        assertEquals(listOf("c", "d", "b", "a"), out.map { it.id })
    }

    @Test fun defaultOrderKeepsServerOrderWithoutSignals() {
        val friends = listOf(person("x"), person("y"), person("z"))
        assertEquals(friends, FriendsLogic.defaultOrder(friends, emptyList(), emptyMap()))
    }

    @Test fun notLoggedYetHidesOnlyThoseWhoLogged() {
        val friends = listOf(person("a", true), person("b", false), person("c", null))
        val out = FriendsLogic.shown(friends, FriendSort.NotLoggedYet, emptyList(), emptyMap())
        assertEquals(listOf("b", "c"), out.map { it.id })
    }

    @Test fun parsesFriendOrderAsArrayOrPositions() {
        assertEquals(
            listOf("b", "a"),
            FriendsLogic.parseFriendOrder(rows("""[{"user_id":"me","friend_ids":["b","a"]}]""")),
        )
        assertEquals(
            listOf("a", "c", "b"),
            FriendsLogic.parseFriendOrder(
                rows("""[{"friend_id":"b","position":3},{"friend_id":"a","position":1},{"friend_id":"c","position":2}]"""),
            ),
        )
    }

    @Test fun parsesClosenessAndSettings() {
        assertEquals(
            mapOf("a" to 0.5, "b" to 2.0),
            FriendsLogic.parseCloseness(rows("""[{"friend_id":"a","score":0.5},{"friend_id":"b","score":"2"},{"friend_id":"c"}]""")),
        )
        assertEquals(
            mapOf("a" to true, "b" to false),
            FriendsLogic.parseNotifyLive(rows("""[{"friend_id":"a","notify_live":true},{"friend_id":"b","notify_live":false},{"friend_id":"c"}]""")),
        )
    }

    @Test fun mutualTotalPrefersTotalColumn() {
        assertEquals(7, FriendsLogic.parseMutualTotal(rows("""[{"id":"x","total":7},{"id":"y","total":7}]""")))
        assertEquals(1, FriendsLogic.parseMutualTotal(rows("""[{"id":"x"}]""")))
        assertEquals(0, FriendsLogic.parseMutualTotal(emptyList()))
    }

    @Test fun syncPageReadsPeopleAndCursor() {
        val (people, cursor) = FriendsLogic.parseSyncPage(
            Json.parseToJsonElement("""{"people":[{"id":"a","username":"al","mutual_count":3}],"next_cursor":"n1"}"""),
        )
        assertEquals(1, people.size)
        assertEquals("n1", cursor)
        assertEquals(3, FriendsLogic.mutualCountOf(people[0]))
        val (bare, none) = FriendsLogic.parseSyncPage(JsonArray(emptyList()))
        assertEquals(0, bare.size)
        assertNull(none)
    }

    @Test fun friendsOfFriendsRanksByShared() {
        val a = person("a"); val b = person("b"); val me = person("me"); val ghost = Person("g", "g", "g", null)
        val out = FriendsLogic.friendsOfFriends(
            listOf(listOf(a, b, me, ghost), listOf(b), listOf(b, a, b)),
            exclude = setOf("me"),
        )
        assertEquals(listOf("b" to 3, "a" to 2), out.map { it.person.id to it.mutualCount })
    }

    @Test fun mutualLabels() {
        assertEquals("Suggested for you", FriendsLogic.mutualLabel(null))
        assertEquals("1 mutual friend", FriendsLogic.mutualLabel(1))
        assertEquals("4 mutual friends", FriendsLogic.mutualLabel(4))
    }
}
