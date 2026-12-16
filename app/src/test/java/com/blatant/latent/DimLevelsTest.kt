package com.blatant.latent

import com.blatant.latent.feature.record.DimCopy
import com.blatant.latent.feature.record.DimLevels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DimLevelsTest {

    @Test fun clockAtFullIsVeryDimNotFullPanel() {
        val d = DimLevels.of(video = 0f, clock = 1f, system = 1f)
        assertEquals(DimLevels.CLOCK_MAX, d.panel, 1e-4f)
        assertEquals(1f, d.clockAlpha, 1e-4f)
        assertEquals(0f, d.nonClockAlpha, 1e-4f)
    }

    @Test fun neverAboveThePhonesBrightness() {
        val d = DimLevels.of(video = 0.8f, clock = 1f, system = 0.3f)
        assertTrue(d.panel <= 0.3f)
        val dark = DimLevels.of(video = 0f, clock = 1f, system = 0.02f)
        assertTrue(dark.panel <= 0.02f)
    }

    @Test fun bothZeroIsBlack() {
        val d = DimLevels.of(0f, 0f, 1f)
        assertEquals(0f, d.panel, 0f)
        assertEquals(0f, d.clockAlpha, 0f)
    }

    @Test fun videoHundredNeverDims() {
        assertTrue(DimLevels.neverDims(1f))
        assertTrue(DimLevels.neverDims(0.996f))
        assertFalse(DimLevels.neverDims(0.99f))
    }

    @Test fun previewIsRelativeToThePhone() {
        val p = DimLevels.preview(video = 0.25f, clock = 0f, system = 0.5f)
        assertEquals(0.5f, p.nonClockAlpha, 1e-4f)
        assertEquals(0f, p.clockAlpha, 1e-4f)
    }

    @Test fun exactCopy() {
        assertEquals("The screen goes fully dark while dimmed.", DimCopy.video(0f))
        assertEquals("The screen is 42% bright while dimmed.", DimCopy.video(0.42f))
        assertEquals("The screen never dims.", DimCopy.video(1f))
        assertEquals("The clock stays fully lit.", DimCopy.clock(1f))
        assertEquals("The clock is 7% bright while dimmed.", DimCopy.clock(0.07f))
        assertEquals("The screen dims after 5 seconds", DimCopy.automatic(5, 0.3f))
        assertEquals("Nothing dims at 100 brightness", DimCopy.automatic(5, 1f))
        assertEquals("Rings until you stop it, even in Silent.", DimCopy.alarm("alarm"))
        assertEquals("Buzzes until you stop it.", DimCopy.alarm("vibrate"))
    }
}
