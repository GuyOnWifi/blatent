package com.blatant.latent

import com.blatant.latent.data.DraftRules
import com.blatant.latent.data.PostMedia
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionPhotos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DraftRulesTest {

    private fun session(
        id: String,
        startedAtSec: Long,
        draft: Boolean = false,
        video: String? = null,
    ) = Session(
        id = id,
        startedAtSec = startedAtSec,
        durationSec = 600,
        videoLocalPath = video,
        isDraft = draft,
    )

    @Test
    fun visibleDraftsListsOnlyUnpostedNewestFirst() {
        val sessions = listOf(
            session("old-draft", 100, draft = true),
            session("posted", 200, draft = false),
            session("new-draft", 300, draft = true),
        )
        assertEquals(listOf("new-draft", "old-draft"), DraftRules.visibleDrafts(sessions).map { it.id })
        // Posting a draft removes it from the Drafts list.
        val posted = sessions.map { if (it.id == "new-draft") it.copy(isDraft = false) else it }
        assertEquals(listOf("old-draft"), DraftRules.visibleDrafts(posted).map { it.id })
    }

    @Test
    fun postedSessionsAreUnchangedByDraftFiltering() {
        val sessions = listOf(
            session("a", 10, draft = false),
            session("b", 20, draft = true),
        )
        assertEquals(listOf("a"), DraftRules.posted(sessions).map { it.id })
        // Legacy/default sessions construct as posted, so existing rows stay put.
        assertFalse(session("legacy", 5).isDraft)
    }

    @Test
    fun draftsAreNeverQueuedForPushOrUpload() {
        assertFalse(DraftRules.pushable(rowIsDraft = true))
        assertTrue(DraftRules.pushable(rowIsDraft = false))
        assertFalse(DraftRules.uploadAllowed(localIsDraft = true))
        assertTrue(DraftRules.uploadAllowed(localIsDraft = false))
        // No local row (e.g. cloud-only media refresh) keeps the previous behaviour.
        assertTrue(DraftRules.uploadAllowed(localIsDraft = null))
    }

    @Test
    fun historySyncNeverOverwritesLocalDrafts() {
        val localIds = setOf("draft-1", "posted-1")
        val remoteIds = listOf("draft-1", "posted-1", "cloud-only")
        assertEquals(listOf("cloud-only"), DraftRules.historyInsertIds(localIds, remoteIds))
        assertFalse(DraftRules.shouldInsertHistoryRow(localIds, "draft-1"))
        assertTrue(DraftRules.shouldInsertHistoryRow(localIds, "cloud-only"))
    }

    @Test
    fun launchBackfillSkipsDraftsAndKeepsPostedClips() {
        val sessions = listOf(
            session("draft-with-clip", 30, draft = true, video = "/clips/draft.mp4"),
            session("posted-with-clip", 20, draft = false, video = "/clips/posted.mp4"),
            session("posted-no-clip", 10, draft = false, video = null),
            session("posted-blank-clip", 5, draft = false, video = ""),
        )
        assertEquals(
            listOf("posted-with-clip"),
            DraftRules.backfillClips(sessions).map { it.id },
        )
    }

    @Test
    fun launchBackfillIncludesPhotoOnlyPostedSessionsButNotDraftPhotos() {
        fun photo(id: String) = PostMedia(
            id = id,
            kind = PostMedia.Kind.Image,
            url = SessionPhotos.fileUri(File("/tmp/latent-session-photos/$id.jpg")),
            position = 1,
        )
        val sessions = listOf(
            session("draft-with-photo", 30, draft = true).copy(media = listOf(photo("d"))),
            session("posted-photo-only", 20, draft = false).copy(media = listOf(photo("p1"))),
            session("posted-clip-and-photo", 10, draft = false, video = "/clips/both.mp4")
                .copy(media = listOf(photo("p2"))),
            session("posted-neither", 5, draft = false),
        )
        assertEquals(
            listOf("posted-photo-only", "posted-clip-and-photo"),
            DraftRules.backfillClips(sessions).map { it.id },
        )
    }

    @Test
    fun autoSavedDraftKeepsItsVideoPath() {
        val saved = session("auto", 42, draft = true, video = "/clips/auto.mp4")
        assertEquals("/clips/auto.mp4", saved.videoLocalPath)
        assertEquals(listOf("auto"), DraftRules.visibleDrafts(listOf(saved)).map { it.id })
        // Posting flips only the flag: the local video stays available for upload.
        val posted = saved.copy(isDraft = false)
        assertEquals(saved.videoLocalPath, posted.videoLocalPath)
        assertTrue(DraftRules.pushable(rowIsDraft = posted.isDraft == true))
        assertTrue(DraftRules.uploadAllowed(posted.isDraft))
    }
}
