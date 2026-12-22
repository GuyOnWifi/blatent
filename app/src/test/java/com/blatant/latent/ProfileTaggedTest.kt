package com.blatant.latent.feature.profile

import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** Tagged-tab selection over authorized candidate sessions and RPC-resolved people. */
class ProfileTaggedTest {

    private fun session(
        id: String,
        started: Long,
        privacy: Privacy = Privacy.Friends,
        draft: Boolean = false,
        tagged: List<FriendProfile> = emptyList(),
    ) = Session(
        id = id,
        startedAtSec = started,
        durationSec = 60L,
        privacy = privacy,
        isDraft = draft,
        taggedPeople = tagged,
    )

    @Test
    fun candidatesDropPrivateDraftsBlankIdsAndDuplicates() {
        val candidates = ProfileRemote.eligibleTaggedCandidates(
            listOf(
                session("private", 50L, Privacy.Private),
                session("draft", 40L, draft = true),
                session(" ", 1L),
                session("visible", 30L),
                session("visible", 99L),
            ),
        )
        assertEquals(listOf("visible"), candidates.map { it.id })
        assertEquals(30L, candidates.single().startedAtSec)
    }

    @Test
    fun selectionKeepsOnlyMatchingVisibleSessionsNewestFirstWithPeople() {
        val older = session("older", 100L, tagged = listOf(FriendProfile("u1", "shlok", "Shlok")))
        val newer = session("newer", 200L)
        val private = session("private", 300L, Privacy.Private)
        val other = session("other", 400L)
        val people = mapOf(
            "older" to listOf(FriendProfile("u1", "shlok", "Shlok")),
            "newer" to listOf(FriendProfile("u9", "shlok", "Shlok")),
            "private" to listOf(FriendProfile("u1", "shlok", "Shlok")),
            "other" to listOf(FriendProfile("u2", "maya", "Maya")),
        )

        val selected = ProfileRemote.selectTaggedSessions(
            listOf(older, newer, private, other),
            people,
            userId = "u1",
            handle = "shlok",
        )
        assertEquals(listOf("newer", "older"), selected.map { it.id })
        assertEquals(listOf("u9"), selected[0].taggedPeople.map { it.id })
    }

    @Test
    fun blankTargetMatchesNobody() {
        val s = session("s1", 10L)
        val people = mapOf("s1" to listOf(FriendProfile("", "", "")))
        assertEquals(
            emptyList<Session>(),
            ProfileRemote.selectTaggedSessions(listOf(s), people, userId = null, handle = " "),
        )
    }

    private fun rows(json: String): List<JsonObject> =
        (Json.parseToJsonElement(json.trimIndent()) as JsonArray).map { it as JsonObject }

    @Test
    fun sessionWithRowsMapEmbeddedSessionAndWorkTypesLabel() {
        val sessions = ProfileRemote.parseTaggedSessions(
            rows(
                """
                [
                  {"session":{
                    "id":"s1","owner_id":"owner-1",
                    "started_at":"2026-03-04T12:00:00Z",
                    "ended_at":"2026-03-04T12:30:00Z",
                    "duration_secs":1800,"aim":null,"note":"Read chapter 3",
                    "visibility":"friends","audience_group_ids":["g1"],
                    "capture_mode":"timelapse",
                    "feed_published_at":"2026-03-04T12:35:00Z",
                    "time_zone":"UTC","post_card":{"song":{"id":"song-1"}},
                    "work_type_id":"wt-1","work_types":{"label":"Study"}
                  }}
                ]
                """,
            ),
        )
        assertEquals(1, sessions.size)
        val s = sessions.single()
        assertEquals("s1", s.id)
        assertEquals(Instant.parse("2026-03-04T12:00:00Z").epochSecond, s.startedAtSec)
        assertEquals(Instant.parse("2026-03-04T12:30:00Z").epochSecond, s.endedAtSec)
        assertEquals(1800L, s.durationSec)
        assertEquals("Read chapter 3", s.note)
        assertEquals(Privacy.Friends, s.privacy)
        assertEquals("Study", s.tag)
        assertEquals(Instant.parse("2026-03-04T12:35:00Z").epochSecond, s.sharedAtSec)
        assertEquals(0, s.kudosCount)
        assertEquals(0, s.commentCount)
    }

    @Test
    fun sessionWithRowsDedupeSortAndDropMalformedRows() {
        val sessions = ProfileRemote.parseTaggedSessions(
            rows(
                """
                [
                  {"session":{"id":"s-old","started_at":100,"duration_secs":10,"visibility":"friends"}},
                  {"session":{"id":"s-b","started_at":200,"duration_secs":20,"visibility":"friends"}},
                  {"session":{"id":"s-a","started_at":200,"duration_secs":15,"visibility":"friends"}},
                  {"session":{"id":"s-new","started_at":"1970-01-01T00:05:00Z","duration_secs":30,"visibility":"friends"}},
                  {"session":{"id":"s-new","started_at":999,"duration_secs":1,"visibility":"private"}},
                  {"session":{"id":"no-start","duration_secs":5,"visibility":"friends"}},
                  {"session":{"started_at":300,"duration_secs":5}},
                  {"session":null},
                  {"nothing":true}
                ]
                """,
            ),
        )
        assertEquals(listOf("s-new", "s-b", "s-a", "s-old"), sessions.map { it.id })
        assertEquals(30L, sessions.first().durationSec)
        assertEquals(Privacy.Friends, sessions.first().privacy)
    }

    @Test
    fun sessionWithRowsKeepExistingWorkTypeAliasAndVisibilityMapping() {
        val sessions = ProfileRemote.parseTaggedSessions(
            rows(
                """
                [
                  {"session":{"id":"alias","started_at":10,"visibility":"group","work_type":{"label":"Reading"}}},
                  {"session":{"id":"array","started_at":20,"visibility":"private","work_types":[{"label":"Writing"}]}}
                ]
                """,
            ),
        )
        assertEquals(listOf("array", "alias"), sessions.map { it.id })
        assertEquals("Writing", sessions[0].tag)
        assertEquals(Privacy.Private, sessions[0].privacy)
        assertEquals("Reading", sessions[1].tag)
        assertEquals(Privacy.Group, sessions[1].privacy)
    }
}
