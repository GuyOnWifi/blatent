package com.blatant.latent

import com.blatant.latent.data.PostCard
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionFocus
import com.blatant.latent.feature.home.stampPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stamp rules from post_card, without a screen or a backend. */
class StampPlanTest {
    private fun session(
        card: PostCard?,
        focuses: List<SessionFocus> = listOf(SessionFocus("Deep work", 1500, 0)),
    ) = Session(
        id = "s",
        startedAtSec = 1_700_000_000,
        durationSec = 1500,
        tag = "Deep work",
        focuses = focuses,
        postCard = card,
    )

    @Test
    fun olderPostKeepsTheLegacyStamp() {
        val plan = stampPlan(session(card = null))
        assertTrue(plan.visible)
        assertTrue(plan.showFocus)
        assertTrue(plan.showDuration)
        assertTrue(plan.showTime)
        assertFalse(plan.multiFocus)
    }

    @Test
    fun hiddenStampDrawsNothing() {
        val plan = stampPlan(session(PostCard(showFocus = false, showDuration = false, showTime = false, hidesStamp = true)))
        assertFalse(plan.visible)
    }

    @Test
    fun stampOverlayOnTheClipDrawsTheStamp() {
        // A clip card listing a `stamp` overlay is an instruction native draws live
        // over the media; the uploaded mp4 has no stamp in it (bug #128).
        val plan = stampPlan(
            session(PostCard(showDuration = true, embeddedKinds = listOf("stamp"))),
        )
        assertTrue(plan.visible)
        assertTrue(plan.showDuration)
    }

    @Test
    fun stampOverlayWinsOverHidesStampAndKeepsLegacyParts() {
        val plan = stampPlan(
            session(
                PostCard(
                    showFocus = false, showDuration = false, showTime = false,
                    hidesStamp = true, embeddedKinds = listOf("Stamp"),
                ),
            ),
        )
        assertTrue(plan.visible)
        assertTrue(plan.showFocus)
        assertTrue(plan.showDuration)
        assertTrue(plan.showTime)
    }

    @Test
    fun otherOverlaysDoNotChangeTheStamp() {
        val plan = stampPlan(session(PostCard(embeddedKinds = listOf("text", "ink"))))
        assertTrue(plan.visible)
        assertTrue(plan.showFocus && plan.showDuration && plan.showTime)
    }

    @Test
    fun singleFocusPostDrawsOnlyWhatItAsksFor() {
        val plan = stampPlan(session(PostCard(showFocus = true, showDuration = true, showTime = false)))
        assertTrue(plan.visible)
        assertTrue(plan.showFocus)
        assertTrue(plan.showDuration)
        assertFalse(plan.showTime)
        assertFalse(plan.multiFocus)
    }

    @Test
    fun severalFocusesBecomeTheMultiFocusCard() {
        val focuses = listOf(
            SessionFocus("Deep work", 1500, 0),
            SessionFocus("Editing", 600, 1),
            SessionFocus("Reading", 900, 2),
        )
        val plan = stampPlan(session(PostCard(showFocus = true, hidesStamp = true), focuses))
        assertTrue(plan.visible)
        assertTrue(plan.multiFocus)
    }

    @Test
    fun oneTagIsNeverTheMultiFocusCard() {
        val plan = stampPlan(session(PostCard(showFocus = true), listOf(SessionFocus("Deep work", 900, 0))))
        assertTrue(plan.visible)
        assertEquals(false, plan.multiFocus)
    }
}
