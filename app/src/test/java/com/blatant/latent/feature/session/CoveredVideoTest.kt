package com.blatant.latent.feature.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoveredVideoTest {

    @Test
    fun coverStaysUntilFirstFrameAndWhileHeldForPausedVideo() {
        // Playing: the poster covers the surface until a real frame renders.
        assertTrue(videoCoverVisible(renderedFirstFrame = false, holdCover = false))
        assertFalse(videoCoverVisible(renderedFirstFrame = true, holdCover = false))

        // Paused/prewarmed card: a pre-rendered frame must not replace the poster.
        assertTrue(videoCoverVisible(renderedFirstFrame = false, holdCover = true))
        assertTrue(videoCoverVisible(renderedFirstFrame = true, holdCover = true))
    }
}
