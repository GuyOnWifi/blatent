package com.blatant.latent

import com.blatant.latent.data.LiveNowUser
import com.blatant.latent.data.Session
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.liveElapsedSec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class LiveAndNudgeGateTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 16)
    private val noon = today.atTime(12, 0).toEpochSecond(zone)

    private fun s(id: String, start: Long, dur: Long) = Session(id = id, startedAtSec = start, durationSec = dur)

    @Test fun gateNeeds25MinutesToday() {
        assertFalse(StatsRepository.canNudge(emptyList(), today, zone))
        assertFalse(StatsRepository.canNudge(listOf(s("a", noon, 24 * 60L)), today, zone))
        assertTrue(StatsRepository.canNudge(listOf(s("a", noon, 10 * 60L), s("b", noon + 3600, 15 * 60L)), today, zone))
    }

    @Test fun gateIgnoresYesterday() {
        val yesterday = noon - 86_400
        assertFalse(StatsRepository.canNudge(listOf(s("a", yesterday, 3 * 3600L)), today, zone))
        assertEquals(0L, StatsRepository.loggedSecOn(listOf(s("a", yesterday, 60L)), today, zone))
    }

    @Test fun liveClockIsNowMinusStart() {
        val u = LiveNowUser("eddie", "Eddie", null, startedAtSec = 1_000)
        assertEquals(125L, u.elapsedAt(1_125))
        // Same answer from any screen at the same instant, regardless of fetch time.
        assertEquals(u.elapsedAt(5_000), liveElapsedSec(1_000, 5_000))
        // Clock skew never shows a negative timer.
        assertEquals(0L, liveElapsedSec(2_000, 1_000))
    }
}
