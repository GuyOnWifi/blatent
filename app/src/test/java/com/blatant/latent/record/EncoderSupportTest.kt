package com.blatant.latent.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncoderSupportTest {

    @Test fun zoomLabelAnchorsToWidestLensRatio() {
        assertEquals(1f, zoomRatioForLabel(1f, 1f, 10f), 1e-4f)
        assertEquals(2f, zoomRatioForLabel(2f, 1f, 10f), 1e-4f)
        assertEquals(5f, zoomRatioForLabel(5f, 1f, 10f), 1e-4f)
        // A lens whose widest ratio is >1 still labels that widest view 1.0x.
        assertEquals(2f, zoomRatioForLabel(1f, 2f, 10f), 1e-4f)
        assertEquals(4f, zoomRatioForLabel(2f, 2f, 10f), 1e-4f)
        assertEquals(10f, zoomRatioForLabel(5f, 2f, 10f), 1e-4f)
        // Defensive ranges.
        assertEquals(1f, zoomRatioForLabel(1f, Float.NaN, 10f), 1e-4f)
        assertEquals(2f, zoomRatioForLabel(2f, Float.NaN, 10f), 1e-4f)
        assertEquals(2f, zoomRatioForLabel(2f, 2f, 1f), 1e-4f)
    }

    @Test fun resumedSessionKeepsExistingSegmentDimensions() {
        assertEquals(720 to 1280, chooseEncoderDimensions(1080, 1920, 720, 1280))
        assertEquals(1280 to 720, chooseEncoderDimensions(1920, 1080, 1280, 720))
        assertEquals(1080 to 1920, chooseEncoderDimensions(1080, 1920, 0, 0))
        assertEquals(1920 to 1080, chooseEncoderDimensions(1920, 1080, 1, 2))
    }

    @Test fun encoderSizeStepsDownWhenRequestedSizeIsUnsupported() {
        val supported = setOf(720 to 1280, 1280 to 720, 360 to 640, 640 to 360)
        val portrait = chooseEncoderSize(1080, 1920) { w, h -> (w to h) in supported }
        assertEquals(720 to 1280, portrait)

        val landscape = chooseEncoderSize(1920, 1080) { w, h -> (w to h) in supported }
        assertEquals(1280 to 720, landscape)

        // A 720p-only device stays at 720p instead of picking a larger size.
        assertEquals(1280 to 720, chooseEncoderSize(1280, 720) { w, h -> (w to h) in supported })

        val preferred = chooseEncoderSize(1080, 1920) { _, _ -> true }
        assertEquals(1080 to 1920, preferred)

        val none = chooseEncoderSize(1080, 1920) { _, _ -> false }
        assertEquals(1080 to 1920, none)
        val throwing = chooseEncoderSize(1080, 1920) { _, _ -> error("unsupported") }
        assertEquals(1080 to 1920, throwing)
    }

    @Test fun bitrateIsClampedToEncoderRange() {
        assertEquals(24_000_000, clampBitrate(24_000_000, 1_000_000, 40_000_000))
        assertEquals(20_000_000, clampBitrate(24_000_000, 1_000_000, 20_000_000))
        assertEquals(1_000_000, clampBitrate(500_000, 1_000_000, 20_000_000))
        // Bad ranges never invert or crash.
        assertEquals(0, clampBitrate(5, -1, -5))
    }

    @Test fun old720pAndNew1080pSegmentsAreNotTheSameTrackFormat() {
        assertFalse(sameVideoFormat(720, 1280, "video/avc", 1080, 1920, "video/avc"))
        assertFalse(sameVideoFormat(720, 1280, "video/avc", 720, 1280, "video/hevc"))
        assertTrue(sameVideoFormat(720, 1280, "video/avc", 720, 1280, "video/avc"))
        // Unknown metadata on one side does not reject a readable segment.
        assertTrue(sameVideoFormat(0, 0, null, 1080, 1920, "video/avc"))
    }
}
