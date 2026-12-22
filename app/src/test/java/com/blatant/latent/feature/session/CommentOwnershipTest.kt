package com.blatant.latent.feature.session

import com.blatant.latent.data.FeedComment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentOwnershipTest {

    private fun comment(authorId: String) = FeedComment(
        id = "comment-1",
        authorHandle = "handle",
        authorAvatarUrl = null,
        body = "body",
        createdAtSec = 100,
        authorDisplayName = "Name",
        authorId = authorId,
    )

    @Test
    fun onlyTheSignedInAuthorOwnsTheComment() {
        assertTrue(isOwnComment(comment("user-1"), "user-1"))
        assertFalse(isOwnComment(comment("user-1"), "user-2"))
        assertFalse(isOwnComment(comment("user-1"), null))
        assertFalse(isOwnComment(comment("user-1"), "  "))
    }

    @Test
    fun missingAuthorIdIsNeverOwned() {
        assertFalse(isOwnComment(comment(""), ""))
        assertFalse(isOwnComment(comment(""), "user-1"))
    }
}
