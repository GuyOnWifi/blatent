package com.blatant.latent

import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.remote.PostPeople
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mapping of the native `list_session_with_v4` tagged-people rows. */
class PostPeopleTest {

    @Test
    fun rowsGroupBySessionAndSkipHiddenKeepingPending() {
        val body = Json.parseToJsonElement(
            """
            [
              {"session_id":"s1","friend_id":"u1","friend_session_id":"fs1","username":"shlok",
               "display_name":"Shlok Patel","avatar_url":"https://a/1","hidden":false,"pending":false,
               "shares_time":true,"credit_id":"c1","credit_secs":30,"source_secs":10,
               "source_span_secs":20,"can_share_time":true,"review_by":null},
              {"session_id":"s1","friend_id":"u2","friend_session_id":null,"username":"maya",
               "display_name":"Maya","avatar_url":null,"hidden":true,"pending":false,
               "shares_time":false,"credit_id":null,"credit_secs":0,"source_secs":0,
               "source_span_secs":0,"can_share_time":false,"review_by":null},
              {"session_id":"s1","friend_id":"u3","friend_session_id":null,"username":"rj",
               "display_name":"Riya","avatar_url":"https://a/3","hidden":false,"pending":true,
               "shares_time":false,"credit_id":null,"credit_secs":0,"source_secs":0,
               "source_span_secs":0,"can_share_time":false,"review_by":null},
              {"session_id":"s2","friend_id":"u2","friend_session_id":null,"username":"maya",
               "display_name":"Maya","avatar_url":"https://a/2","hidden":false,"pending":false,
               "shares_time":false,"credit_id":null,"credit_secs":0,"source_secs":0,
               "source_span_secs":0,"can_share_time":false,"review_by":null}
            ]
            """.trimIndent(),
        )

        val people = PostPeople.parse(body)
        assertEquals(setOf("s1", "s2"), people.keys)

        val s1 = people.getValue("s1")
        assertEquals(listOf("u1", "u3"), s1.map { it.id })
        assertEquals(listOf("shlok", "rj"), s1.map { it.handle })
        assertEquals(listOf("Shlok Patel", "Riya"), s1.map { it.displayName })
        assertEquals("https://a/1", s1[0].avatarUrl)
        assertEquals("https://a/3", s1[1].avatarUrl)

        val s2 = people.getValue("s2")
        assertEquals(listOf("u2"), s2.map { it.id })
        assertEquals("https://a/2", s2[0].avatarUrl)
    }

    @Test
    fun emptyOrMalformedBodyMapsToNothing() {
        assertTrue(PostPeople.parse(null).isEmpty())
        assertTrue(PostPeople.parse(Json.parseToJsonElement("[]")).isEmpty())
        assertTrue(PostPeople.parse(Json.parseToJsonElement("{}")).isEmpty())
    }

    @Test
    fun wrappedRowsHandleStringBooleansAliasesAndDuplicates() {
        val body = Json.parseToJsonElement(
            """
            {"data":[
              {"post_id":"s1","user_id":"u1","handle":"shlok","display_name":"","hidden":"false"},
              {"post_id":"s1","friend_id":"u1","username":"shlok","display_name":"Shlok","hidden":0},
              {"post_id":"s1","friend_id":"u2","username":"hidden","display_name":"Gone","hidden":"1"},
              {"post_id":"s1","friend_id":"u3","username":"pending","display_name":"Maybe","hidden":"t"}
            ]}
            """.trimIndent(),
        )
        val people = PostPeople.parse(body)
        val s1 = people.getValue("s1")
        assertEquals(listOf("u1"), s1.map { it.id })
        assertEquals("shlok", s1[0].handle)
        assertEquals("shlok", s1[0].displayName)
    }

    @Test
    fun sessionIdsTaggingMatchesStableIdOrNormalizedHandle() {
        val people = mapOf(
            "by-id" to listOf(FriendProfile("u1", "other", "Other")),
            "by-handle" to listOf(FriendProfile("", "@Shlok", "Shlok")),
            "not-target" to listOf(FriendProfile("u2", "maya", "Maya")),
        )
        assertEquals(setOf("by-id", "by-handle"), PostPeople.sessionIdsTagging(people, "u1", "shlok"))
        assertEquals(setOf("by-id"), PostPeople.sessionIdsTagging(people, "u1", null))
        assertEquals(setOf("by-handle"), PostPeople.sessionIdsTagging(people, null, " @shlok "))
        assertTrue(PostPeople.sessionIdsTagging(people, null, null).isEmpty())
        assertTrue(PostPeople.sessionIdsTagging(people, " ", "").isEmpty())
    }
}
