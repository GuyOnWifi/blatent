package com.blatant.latent.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameDurationTest {
    @Test fun matchesTheRequestedRate() {
        assertEquals(66_666_666L, frameDurationNs(15, 1_000_000_000L))
        assertEquals(33_333_333L, frameDurationNs(30, 1_000_000_000L))
    }

    @Test fun clampsToTheLens() {
        assertEquals(50_000_000L, frameDurationNs(15, 50_000_000L))
    }

    @Test fun skipsLensesWithoutManualControlAndBadRates() {
        assertNull(frameDurationNs(15, 0L))
        assertNull(frameDurationNs(0, 1_000_000_000L))
    }
}
