package com.blatant.latent.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleTapLikeTest {

    @Test
    fun heartPopsInWithSpringOvershootAndSettles() {
        val start = doubleTapHeartState(0L)
        assertEquals(0f, start.scale, 0.001f)
        assertEquals(1f, start.alpha, 0.001f)

        val peak = (0L..DOUBLE_TAP_HEART_POP_MS).maxOf { doubleTapHeartState(it).scale }
        assertTrue("spring should overshoot past full size", peak > 1f)

        val settled = doubleTapHeartState(DOUBLE_TAP_HEART_POP_MS)
        assertEquals(1f, settled.scale, 0.02f)
        assertEquals(1f, settled.alpha, 0f)
    }

    @Test
    fun heartHoldsForAbout300msThenFadesOut() {
        val holdStart = DOUBLE_TAP_HEART_POP_MS
        val holdEnd = holdStart + DOUBLE_TAP_HEART_HOLD_MS - 1L
        assertEquals(300L, DOUBLE_TAP_HEART_HOLD_MS)
        assertEquals(1f, doubleTapHeartState(holdStart).alpha, 0f)
        assertEquals(1f, doubleTapHeartState(holdEnd).alpha, 0f)

        val midFade = holdStart + DOUBLE_TAP_HEART_HOLD_MS + DOUBLE_TAP_HEART_FADE_MS / 2
        assertEquals(0.5f, doubleTapHeartState(midFade).alpha, 0.01f)

        val done = doubleTapHeartState(DOUBLE_TAP_HEART_TOTAL_MS)
        assertEquals(0f, done.alpha, 0f)
        assertEquals(1f, done.scale, 0f)
    }

    @Test
    fun negativeElapsedIsHidden() {
        val before = doubleTapHeartState(-1L)
        assertEquals(0f, before.alpha, 0f)
    }
}
