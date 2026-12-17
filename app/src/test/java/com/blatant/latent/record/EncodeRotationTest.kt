package com.blatant.latent.record

import org.junit.Assert.assertEquals
import org.junit.Test

/** Clip frame rotation for each lens across the four physical start poses. */
class EncodeRotationTest {

    private val poses = intArrayOf(0, 90, 180, 270)

    @Test fun backLensAddsStartOrientation() {
        for (rotation in poses) {
            for (start in poses) {
                assertEquals(
                    (rotation + start) % 360,
                    encodeRotationDegrees(
                        front = false,
                        rotationDegrees = rotation,
                        sessionStartOrientation = start,
                    ),
                )
            }
        }
    }

    @Test fun frontLensSubtractsStartOrientation() {
        for (rotation in poses) {
            for (start in poses) {
                assertEquals(
                    (rotation - start + 360) % 360,
                    encodeRotationDegrees(
                        front = true,
                        rotationDegrees = rotation,
                        sessionStartOrientation = start,
                    ),
                )
            }
        }
    }

    @Test fun portraitStartLeavesBothLensesOnSensorRotation() {
        for (rotation in poses) {
            assertEquals(
                rotation,
                encodeRotationDegrees(front = true, rotationDegrees = rotation, sessionStartOrientation = 0),
            )
            assertEquals(
                rotation,
                encodeRotationDegrees(front = false, rotationDegrees = rotation, sessionStartOrientation = 0),
            )
        }
    }

    @Test fun sidewaysFrontStartDiffersFromBackByHalfTurn() {
        for (start in intArrayOf(90, 270)) {
            val front = encodeRotationDegrees(true, 90, start)
            val back = encodeRotationDegrees(false, 90, start)
            assertEquals((back + 180) % 360, front)
        }
    }
}
