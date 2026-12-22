package com.blatant.latent

import com.blatant.latent.data.remote.Engagement
import com.blatant.latent.feature.session.commentThreadRows
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Mapping of the session comments/kudosers RPC payloads into app models. */
class SessionRpcMappingTest {

    @Test
    fun commentsRpcMapsAuthorFieldsRepliesAndKudos() {
        val body = Json.parseToJsonElement(
            """
            [
              {"id":"c1","parent_comment_id":null,"author_id":"u1","username":"shlok",
               "display_name":"Shlok Patel","avatar_url":"https://a/1","body":"first",
               "created_at":"2026-03-04T12:00:00Z","edited_at":null,"kudos_count":3,
               "liked_by_me":true,"gif":null,"photo":null},
              {"id":"c2","parent_comment_id":"c1","author_id":"u2","username":"rj",
               "display_name":null,"avatar_url":null,"body":"reply",
               "created_at":1700000000,"edited_at":null,"kudos_count":"1",
               "liked_by_me":false,"gif":"https://g/1","photo":null}
            ]
            """.trimIndent(),
        )

        val comments = Engagement.parseComments(body)
        assertEquals(listOf("c1", "c2"), comments.map { it.id })

        val first = comments[0]
        assertEquals("u1", first.authorId)
        assertEquals("shlok", first.authorHandle)
        assertEquals("Shlok Patel", first.authorDisplayName)
        assertEquals("https://a/1", first.authorAvatarUrl)
        assertEquals("first", first.body)
        assertEquals(Instant.parse("2026-03-04T12:00:00Z").epochSecond, first.createdAtSec)
        assertNull(first.parentCommentId)
        assertEquals(3, first.likeCount)
        assertTrue(first.likedByMe)

        val second = comments[1]
        assertEquals("c1", second.parentCommentId)
        assertEquals("rj", second.authorHandle)
        assertEquals("rj", second.authorDisplayName)
        assertNull(second.authorAvatarUrl)
        assertEquals("https://g/1", second.gifUrl)
        assertEquals(1, second.likeCount)
        assertFalse(second.likedByMe)

        val rows = commentThreadRows(comments)
        assertEquals(listOf("c1", "c2"), rows.map { it.comment.id })
        assertEquals(listOf(0, 1), rows.map { it.depth })
    }

    @Test
    fun kudosersRpcMapsNonFriendsAndMissingAvatar() {
        val body = Json.parseToJsonElement(
            """
            [
              {"actor_id":"u1","username":"shlok","display_name":"Shlok Patel","avatar_url":"https://a/1"},
              {"actor_id":"u2","username":"stranger","display_name":"Maya","avatar_url":null}
            ]
            """.trimIndent(),
        )
        val people = Engagement.parseKudosers(body)
        assertEquals(listOf("u1", "u2"), people.map { it.id })
        assertEquals(listOf("shlok", "stranger"), people.map { it.handle })
        assertEquals(listOf("Shlok Patel", "Maya"), people.map { it.displayName })
        assertEquals("https://a/1", people[0].avatarUrl)
        assertNull(people[1].avatarUrl)
        assertTrue(Engagement.parseKudosers(null).isEmpty())
    }
}
