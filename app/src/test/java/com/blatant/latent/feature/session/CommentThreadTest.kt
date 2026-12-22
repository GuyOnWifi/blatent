package com.blatant.latent.feature.session

import com.blatant.latent.data.FeedComment
import org.junit.Assert.assertEquals
import org.junit.Test

class CommentThreadTest {

    private fun comment(
        id: String,
        createdAtSec: Long,
        parentCommentId: String? = null,
    ) = FeedComment(
        id = id,
        authorHandle = "handle_$id",
        authorAvatarUrl = null,
        body = "body $id",
        createdAtSec = createdAtSec,
        authorDisplayName = "Name $id",
        authorId = "user_$id",
        parentCommentId = parentCommentId,
    )

    @Test
    fun groupsRepliesUnderTopLevelOldestFirstAndFlattensNestedReplies() {
        val topA = comment("a", 100)
        val topB = comment("b", 200)
        val replyEarly = comment("a-r1", 120, parentCommentId = "a")
        val nested = comment("a-r2", 130, parentCommentId = "a-r1")
        val replyLate = comment("a-r3", 160, parentCommentId = "a")
        val bReply = comment("b-r1", 210, parentCommentId = "b")

        val scrambled = listOf(bReply, nested, topB, replyLate, topA, replyEarly)
        val rows = commentThreadRows(scrambled)

        assertEquals(
            listOf("a", "a-r1", "a-r2", "a-r3", "b", "b-r1"),
            rows.map { it.comment.id },
        )
        assertEquals(
            listOf(0, 1, 1, 1, 0, 1),
            rows.map { it.depth },
        )
    }

    @Test
    fun orphanReplyWithMissingParentIsShownAsTopLevel() {
        val orphan = comment("orphan", 50, parentCommentId = "deleted")
        val top = comment("top", 100)
        val reply = comment("reply", 110, parentCommentId = "top")

        val rows = commentThreadRows(listOf(top, orphan, reply))

        assertEquals(listOf("orphan", "top", "reply"), rows.map { it.comment.id })
        assertEquals(listOf(0, 0, 1), rows.map { it.depth })
    }
}
