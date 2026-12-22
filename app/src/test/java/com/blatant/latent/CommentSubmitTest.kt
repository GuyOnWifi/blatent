package com.blatant.latent

import com.blatant.latent.data.remote.CommentSubmit
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contract of the PostgREST comments insert the native iPhone client makes. */
class CommentSubmitTest {

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    @Test
    fun replyPayloadCarriesClientIdAndParentWithNativeFieldSet() {
        val payload = CommentSubmit.insertPayload(
            id = "11111111-1111-1111-1111-111111111111",
            sessionId = "session-1",
            authorId = "user-1",
            body = "  nice work  ",
            parentCommentId = "comment-parent",
        )

        assertEquals(
            listOf("author_id", "body", "id", "parent_comment_id", "session_id"),
            payload.keys.toList(),
        )
        assertEquals("user-1", payload.text("author_id"))
        assertEquals("nice work", payload.text("body"))
        assertEquals("11111111-1111-1111-1111-111111111111", payload.text("id"))
        assertEquals("comment-parent", payload.text("parent_comment_id"))
        assertEquals("session-1", payload.text("session_id"))
    }

    @Test
    fun topLevelPayloadSendsClientIdAndExplicitNullParent() {
        val payload = CommentSubmit.insertPayload(
            id = "22222222-2222-2222-2222-222222222222",
            sessionId = "session-2",
            authorId = "user-2",
            body = "first",
            parentCommentId = "   ",
        )

        assertEquals(listOf("author_id", "body", "id", "parent_comment_id", "session_id"), payload.keys.toList())
        assertEquals("22222222-2222-2222-2222-222222222222", payload.text("id"))
        assertTrue(payload["parent_comment_id"] is JsonNull)
    }

    @Test
    fun representationArrayMustEchoTheClientGeneratedId() {
        val id = "33333333-3333-3333-3333-333333333333"

        assertEquals(
            id,
            CommentSubmit.insertedId(
                """[{"id":"$id","author_id":"user-1","body":"reply","parent_comment_id":"parent","session_id":"session-1"}]""",
                id,
            ),
        )
        // Empty or malformed representations are not a confirmed write.
        assertNull(CommentSubmit.insertedId("[]", id))
        assertNull(CommentSubmit.insertedId("""[{"body":"missing id"}]""", id))
        assertNull(CommentSubmit.insertedId("""[{"id":null}]""", id))
        assertNull(CommentSubmit.insertedId("""[{"id":"different-id"}]""", id))
        assertNull(CommentSubmit.insertedId("""{"id":"$id"}""", id))
        assertNull(CommentSubmit.insertedId("not json", id))
        assertNull(CommentSubmit.insertedId(null, id))
        assertNull(CommentSubmit.insertedId("""[{"id":""}]""", ""))
    }

    @Test
    fun insertRequestsRepresentation() {
        assertEquals("return=representation", CommentSubmit.PREFER)
    }
}
