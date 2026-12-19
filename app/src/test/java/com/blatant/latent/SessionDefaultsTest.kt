package com.blatant.latent

import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Save session screen's default-tag rule. */
class SessionDefaultsTest {

    private fun session(id: String, startedAtSec: Long, tag: String? = null) = Session(
        id = id,
        startedAtSec = startedAtSec,
        durationSec = 600,
        tag = tag,
    )

    @Test
    fun picksTagOfMostRecentOtherSessionByStartTime() {
        val current = session("current", startedAtSec = 500)
        val all = listOf(
            session("old", startedAtSec = 100, tag = "Reading"),
            session("newest-other", startedAtSec = 400, tag = "Building Latent"),
            session("middle", startedAtSec = 200, tag = "Studying"),
        )
        assertEquals(
            "Building Latent",
            SessionDefaults.defaultTag(current, all, listOf("Locked in", "Reading")),
        )
    }

    @Test
    fun excludesTheCurrentSessionFromTheSearch() {
        val current = session("current", startedAtSec = 900, tag = null)
        val all = listOf(
            current,
            session("previous", startedAtSec = 300, tag = "Practice"),
        )
        assertEquals(
            "Practice",
            SessionDefaults.defaultTag(current, all, listOf("Locked in", "Reading")),
        )
    }

    @Test
    fun syncedHistoryCountsAsPreviousSessions() {
        // A cloud-synced row has no local video; it is still a saved session with a tag.
        val synced = Session(
            id = "cloud-row",
            startedAtSec = 800,
            durationSec = 1800,
            tag = "Studying",
            videoLocalPath = null,
        )
        val current = session("current", startedAtSec = 900)
        assertEquals(
            "Studying",
            SessionDefaults.defaultTag(
                current,
                listOf(session("local", 100, "Reading"), synced),
                listOf("Locked in", "Reading"),
            ),
        )
    }

    @Test
    fun fallsBackToFirstAvailableTagWhenThereIsNoOtherTaggedSession() {
        val current = session("current", startedAtSec = 900)
        assertEquals(
            "Locked in",
            SessionDefaults.defaultTag(current, emptyList(), listOf("Locked in", "Reading")),
        )
        // Most recent other session had no tag chosen: fall back rather than show blank.
        val untagged = session("untagged", startedAtSec = 500, tag = null)
        assertEquals(
            "Reading",
            SessionDefaults.defaultTag(current, listOf(untagged), listOf("Reading", "Practice")),
        )
        // Blank tags are ignored.
        assertEquals(
            "Practice",
            SessionDefaults.defaultTag(current, listOf(session("blank", 500, "  ")), listOf("Practice")),
        )
        assertNull(SessionDefaults.defaultTag(current, emptyList(), emptyList()))
    }

    @Test
    fun neverOverridesATagAlreadyChosenOnTheSession() {
        val chosen = session("current", startedAtSec = 900, tag = "Reading")
        val all = listOf(
            session("newest-other", startedAtSec = 1000, tag = "Building Latent"),
            chosen,
        )
        assertEquals(
            "Reading",
            SessionDefaults.defaultTag(chosen, all, listOf("Locked in", "Practice")),
        )
    }
}
