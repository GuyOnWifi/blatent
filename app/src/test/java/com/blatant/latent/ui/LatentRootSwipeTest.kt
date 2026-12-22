package com.blatant.latent.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatentRootSwipeTest {

    @Test
    fun recordCannotBeSwipedAwayWhileSessionIsActive() {
        assertFalse(tabSwipeEnabled(Routes.RECORD, sessionActive = true))
        assertTrue(tabSwipeEnabled(Routes.RECORD, sessionActive = false))
        assertTrue(tabSwipeEnabled(Routes.HOME, sessionActive = true))
        assertTrue(tabSwipeEnabled(Routes.PROFILE, sessionActive = true))
        assertTrue(tabSwipeEnabled(null, sessionActive = false))
    }
}
