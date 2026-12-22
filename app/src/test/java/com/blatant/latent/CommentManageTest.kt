package com.blatant.latent

import com.blatant.latent.data.remote.CommentManage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Contract of the PostgREST comments PATCH/DELETE the native iPhone client makes. */
class CommentManageTest {

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    @Test
    fun updatePayloadSendsOnlyTheTrimmedBodyField() {
        val payload = CommentManage.updatePayload("  edited comment  ")

        assertEquals(listOf("body"), payload.keys.toList())
        assertEquals("edited comment", payload.text("body"))
    }

    @Test
    fun idFilterMatchesTheNativeEqFilter() {
        assertEquals("eq.comment-1", CommentManage.idFilter("comment-1"))
        assertEquals("eq.comment-1", CommentManage.idFilter(" comment-1 "))
    }

    @Test
    fun updateRepresentationMustEchoTheCommentIdAndNewBody() {
        val id = "11111111-1111-1111-1111-111111111111"
        assertEquals(
            "new body",
            CommentManage.updatedBody(
                """[{"id":"$id","author_id":"user-1","body":"new body"}]""",
                id,
                "  new body  ",
            ),
        )
        assertNull(CommentManage.updatedBody("[]", id, "new body"))
        assertNull(CommentManage.updatedBody("""[{"id":"$id","body":"old body"}]""", id, "new body"))
        assertNull(CommentManage.updatedBody("""[{"id":"$id","body":null}]""", id, "new body"))
        assertNull(CommentManage.updatedBody("""[{"id":"$id"}]""", id, "new body"))
        assertNull(CommentManage.updatedBody("""[{"body":"new body"}]""", id, "new body"))
        assertNull(CommentManage.updatedBody("""[{"id":"different-id","body":"new body"}]""", id, "new body"))
        assertNull(CommentManage.updatedBody("""{"id":"$id","body":"new body"}""", id, "new body"))
        assertNull(CommentManage.updatedBody("not json", id, "new body"))
        assertNull(CommentManage.updatedBody(null, id, "new body"))
        assertNull(CommentManage.updatedBody("""[{"id":"$id","body":"new body"}]""", id, ""))
        assertNull(CommentManage.updatedBody("""[{"id":"","body":"new body"}]""", "", "new body"))
    }

    @Test
    fun deleteRepresentationMustEchoTheDeletedId() {
        val id = "22222222-2222-2222-2222-222222222222"
        assertEquals(
            id,
            CommentManage.deletedId(
                """[{"id":"$id","author_id":"user-1","body":"deleted"}]""",
                id,
            ),
        )
        assertNull(CommentManage.deletedId("[]", id))
        assertNull(CommentManage.deletedId("""[{"id":"different-id"}]""", id))
        assertNull(CommentManage.deletedId("""[{"id":null}]""", id))
        assertNull(CommentManage.deletedId("""[{"body":"missing id"}]""", id))
        assertNull(CommentManage.deletedId("""{"id":"$id"}""", id))
        assertNull(CommentManage.deletedId("not json", id))
        assertNull(CommentManage.deletedId(null, id))
        assertNull(CommentManage.deletedId("""[{"id":""}]""", ""))
    }

    @Test
    fun writesRequestRepresentation() {
        assertEquals("return=representation", CommentManage.PREFER)
    }
}
