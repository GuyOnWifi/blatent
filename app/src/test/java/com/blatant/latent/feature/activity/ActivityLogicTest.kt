package com.blatant.latent.feature.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ActivityLogicTest {

    private fun kudos(id: String, session: String?, actor: String, at: Long, read: Boolean = true) = ActivityItem(
        id = id,
        kind = ActivityKind.Kudos,
        actors = listOf(ActivityActor(id = actor, handle = actor)),
        createdAt = at,
        readAt = if (read) "x" else null,
        sessionId = session,
    )

    @Test
    fun kudosOnTheSameSessionFoldIntoOneRowHoweverFarApart() {
        val day = 86_400L
        val items = listOf(
            kudos("1", "s1", "amy", 10 * day),
            ActivityItem("c", ActivityKind.Comment, listOf(ActivityActor(handle = "bo")), createdAt = 9 * day),
            kudos("2", "s1", "ace", 5 * day, read = false),
            kudos("3", "s2", "amy", 4 * day),
            kudos("4", "s1", "cy", 1 * day),
            kudos("5", "s1", "amy", 0), // same person twice counts once
        )
        val out = ActivityLogic.groupKudosBySession(items)
        assertEquals(listOf("1", "c", "3"), out.map { it.id })
        val s1 = out[0]
        assertEquals(listOf("amy", "ace"), s1.actors.map { it.handle })
        assertEquals(1, s1.others)
        assertEquals(10 * day, s1.createdAt)
        assertNull("unread while any member is unread", s1.readAt)
        assertEquals(listOf("1", "2", "4", "5"), s1.memberIds)
        assertEquals("amy, ace and 1 other", ActivityLogic.namesPhrase(s1.actors.map { it.label }, s1.others))
    }

    @Test
    fun kudosWithoutSessionStayApart() {
        val out = ActivityLogic.groupKudosBySession(listOf(kudos("1", null, "a", 2), kudos("2", null, "b", 1)))
        assertEquals(2, out.size)
    }

    @Test
    fun sectionsAreTodayYesterdayThisWeekThenOlder() {
        val zone: ZoneId = ZoneOffset.UTC
        val today = LocalDate.of(2026, 12, 16)
        fun at(d: LocalDate) = d.atTime(12, 0).toEpochSecond(ZoneOffset.UTC)
        val items = listOf(0L, 1L, 3L, 6L, 7L, 20L, 90L).mapIndexed { i, back ->
            ActivityItem("$i", ActivityKind.Nudge, emptyList(), createdAt = at(today.minusDays(back)))
        }
        val sections = ActivityLogic.sections(items, today, zone)
        assertEquals(
            listOf("Today", "Yesterday", "This week", "This month", "Earlier"),
            sections.map { it.first },
        )
        assertEquals(listOf("2", "3"), sections[2].second.map { it.id })
        assertEquals(listOf("4", "5"), sections[3].second.map { it.id })
    }

    @Test
    fun parsesFlatAndEnvelopedBodies() {
        val flat = """[{"id":"n1","kind":"kudos","created_at":"2026-12-16T10:00:00+00:00",
            "actor":{"id":"u1","username":"amy","display_name":"Amy","avatar_url":null},
            "payload":{"session_id":"s1"}}]"""
        val rows = ActivityLogic.rowsFromBody(flat)
        val item = ActivityLogic.parseRow(rows.single())!!
        assertEquals(ActivityKind.Kudos, item.kind)
        assertEquals("s1", item.sessionId)
        assertEquals("Amy", item.primaryActor?.label)
        assertNull(item.readAt)

        val wrapped = """[{"list_activity":{"items":[{"id":"n2","type":"friend_accepted",
            "actor_username":"bo","created_at":"2026-12-16 10:00:00+00","is_read":true}]}}]"""
        val w = ActivityLogic.parseRow(ActivityLogic.rowsFromBody(wrapped).single())!!
        assertEquals(ActivityKind.FriendAccepted, w.kind)
        assertEquals("bo", w.handle)
        assertTrue(w.createdAt > 0)
        assertEquals("server", w.readAt)

        val target = """{"items":[{"id":"n3","kind":"kudos","target_type":"session","target_id":"s9",
            "actors":[{"username":"a"},{"username":"b"}],"actor_count":5,
            "session":{"thumbnail_url":"https://x/y.jpg"}}]}"""
        val t = ActivityLogic.parseRow(ActivityLogic.rowsFromBody(target).single())!!
        assertEquals("s9", t.sessionId)
        assertEquals(3, t.others)
        assertEquals("https://x/y.jpg", t.thumbnailUrl)
    }

    @Test
    fun messageKindsAreRecognisedSoTheyCanBeDropped() {
        assertEquals(ActivityKind.Message, ActivityLogic.kindFor("message"))
        assertEquals(ActivityKind.Message, ActivityLogic.kindFor("direct_message"))
        assertEquals(ActivityKind.CommentLike, ActivityLogic.kindFor("comment_kudos"))
        assertEquals(ActivityKind.Kudos, ActivityLogic.kindFor("session_kudos"))
        assertEquals(ActivityKind.FriendRequest, ActivityLogic.kindFor("friend_request"))
        assertTrue(ActivityLogic.ACTIVITY_KINDS.none { ActivityLogic.kindFor(it) == ActivityKind.Message })
    }

    @Test
    fun namePartsSeparateNamesFromGlue() {
        val parts = ActivityLogic.nameParts(listOf("A", "B"), 3)
        val names = parts.filterIsInstance<ActivityLogic.NamePart.Name>().map { it.text }
        assertEquals(listOf("A", "B", "3 others"), names)
        assertEquals("A, B and 3 others", ActivityLogic.namesPhrase(listOf("A", "B"), 3))
        assertEquals("A and B", ActivityLogic.namesPhrase(listOf("A", "B"), 0))
        assertEquals("Someone", ActivityLogic.namesPhrase(emptyList(), 0))
    }
}
