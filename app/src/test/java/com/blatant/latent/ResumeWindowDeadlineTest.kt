package com.blatant.latent

import com.blatant.latent.record.RESUME_WINDOW_MS
import com.blatant.latent.record.ResumeWindow
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeWindowDeadlineTest {

    @Test
    fun deadlineCountsFromWhenYouLeft() {
        val leftAt = 1_000_000L
        val now = leftAt + 5 * 60_000L // came back 5 minutes later
        assertEquals(leftAt + RESUME_WINDOW_MS, ResumeWindow.deadlineFrom(leftAt, now))
    }

    @Test
    fun futureStopTimeIsClampedToNow() {
        val now = 2_000_000L
        assertEquals(now + RESUME_WINDOW_MS, ResumeWindow.deadlineFrom(now + 60_000L, now))
    }
}
