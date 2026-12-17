package com.blatant.latent

import com.blatant.latent.record.canTriggerFocusLock
import com.blatant.latent.record.encodeRotationDegrees
import com.blatant.latent.record.pickAntibandingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure capture-tuning helpers in CameraRecorder. */
class CameraRecorderTuningTest {

    @Test fun backLensAddsStartOrientationAndNormalizes() {
        assertEquals(90, encodeRotationDegrees(front = false, rotationDegrees = 90, sessionStartOrientation = 0))
        assertEquals(180, encodeRotationDegrees(front = false, rotationDegrees = 90, sessionStartOrientation = 90))
        assertEquals(0, encodeRotationDegrees(front = false, rotationDegrees = 270, sessionStartOrientation = 90))
    }

    @Test fun frontLensSubtractsStartOrientationAndNormalizes() {
        assertEquals(270, encodeRotationDegrees(front = true, rotationDegrees = 90, sessionStartOrientation = 180))
        assertEquals(90, encodeRotationDegrees(front = true, rotationDegrees = 0, sessionStartOrientation = 270))
        assertEquals(0, encodeRotationDegrees(front = true, rotationDegrees = -90, sessionStartOrientation = 270))
    }

    @Test fun antibandingUsesAutoOnlyWhenAdvertised() {
        assertEquals(3, pickAntibandingMode(intArrayOf(0, 1, 2, 3), autoMode = 3))
        assertNull(pickAntibandingMode(intArrayOf(0, 1, 2), autoMode = 3))
        assertNull(pickAntibandingMode(intArrayOf(), autoMode = 3))
    }

    @Test fun focusLockNeedsAutoModeAndAfRegions() {
        // AF_MODE_OFF only: fixed-focus lens, leave it alone.
        assertFalse(canTriggerFocusLock(intArrayOf(0), autoMode = 1, maxAfRegions = 5))
        assertFalse(canTriggerFocusLock(intArrayOf(1, 3), autoMode = 1, maxAfRegions = 0))
        assertTrue(canTriggerFocusLock(intArrayOf(0, 1, 3), autoMode = 1, maxAfRegions = 1))
    }
}
