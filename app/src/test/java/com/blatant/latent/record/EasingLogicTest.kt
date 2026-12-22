package com.blatant.latent.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EasingLogicTest {

    // ---- tone / brightness / white-balance easing ----

    @Test fun firstFrameAndSmallShiftsAreIgnored() {
        val e = ToneEasing(transitionFrames = 45)
        assertEquals(ToneCorrection.NONE, e.update(FrameTone(100f, 130f, 130f)))
        // Within luma deadband and chroma deadband: pass through untouched.
        assertEquals(ToneCorrection.NONE, e.update(FrameTone(104f, 132f, 129f)))
        assertEquals(ToneCorrection.NONE, e.update(FrameTone(98f, 129f, 131f)))
    }

    @Test fun bigLastingBrightnessChangeFadesOverVideoFrames() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 45)
        e.update(FrameTone(100f, 128f, 128f))
        val corrections = ArrayList<ToneCorrection>()
        repeat(50) { corrections.add(e.update(FrameTone(125f, 128f, 128f))) }
        // Beginning: held at old brightness (gain ~100/125 = 0.8).
        assertTrue(abs(corrections[0].yGain - 0.8f) < 0.01f)
        // Mid-fade: strictly between old and true gain.
        val mid = corrections[22].yGain
        assertTrue(mid > 0.84f && mid < 0.99f)
        // End: matches true exposure again, no permanent drift.
        assertTrue(corrections.last().isIdentity)
        assertTrue(abs(e.referenceLuma - 125f) < 0.01f)
    }

    @Test fun transientBigChangeDoesNotStartAFade() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 45)
        e.update(FrameTone(100f, 128f, 128f))
        val spike = e.update(FrameTone(125f, 128f, 128f))
        assertTrue(abs(spike.yGain - 0.8f) < 0.01f)
        // One frame later it is back: ignored and reference unchanged.
        assertEquals(ToneCorrection.NONE, e.update(FrameTone(100f, 128f, 128f)))
        assertTrue(abs(e.referenceLuma - 100f) < 0.01f)
    }

    @Test fun briefHandCoverLeavesNoLingeringBrightnessCorrection() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 45)
        e.update(FrameTone(100f, 128f, 128f))
        // Dark cover for one or two encoded frames is not a sustained change.
        repeat(2) {
            val dark = e.update(FrameTone(20f, 128f, 128f))
            assertTrue(dark.yGain <= 1.25f + 1e-4f && dark.yGain >= 1f - 1e-4f)
            val back = e.update(FrameTone(100f, 128f, 128f))
            assertTrue(back.isIdentity)
            assertTrue(abs(e.referenceLuma - 100f) < 0.01f)
        }
        // A much brighter spike is also rejected without poisoning ref.
        val spike = e.update(FrameTone(500f, 128f, 128f))
        assertTrue(spike.yGain >= 0.75f - 1e-4f)
        val back = e.update(FrameTone(100f, 128f, 128f))
        assertTrue(back.isIdentity)
        assertTrue(abs(e.referenceLuma - 100f) < 0.01f)
    }

    @Test fun sustainedCoverAndRecoveryEaseOverTheFullTransition() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 45)
        e.update(FrameTone(100f, 128f, 128f))
        repeat(50) {
            val c = e.update(FrameTone(20f, 128f, 128f))
            assertTrue(c.yGain <= 1.25f + 1e-4f && c.yGain >= 1f - 1e-4f)
        }
        assertTrue(abs(e.referenceLuma - 20f) < 0.01f)
        // Uncovered: hold the drift-clamped reference, then recover smoothly
        // over the full transition instead of jumping or lingering forever.
        val first = e.update(FrameTone(100f, 128f, 128f))
        assertTrue(abs(first.yGain - 0.75f) < 0.01f)
        var lastGain = first.yGain
        repeat(46) {
            val c = e.update(FrameTone(100f, 128f, 128f))
            assertTrue(c.yGain >= lastGain - 1e-4f)
            assertTrue(c.yGain <= 1f + 1e-4f)
            assertTrue(c.yGain - lastGain <= 0.05f)
            lastGain = c.yGain
        }
        assertTrue(e.update(FrameTone(100f, 128f, 128f)).isIdentity)
        assertTrue(abs(e.referenceLuma - 100f) < 0.01f)
    }

    @Test fun midFadeLightingReversalReanchorsCleanly() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 45)
        e.update(FrameTone(100f, 128f, 128f))
        repeat(10) { e.update(FrameTone(20f, 128f, 128f)) }
        val healthy = e.update(FrameTone(100f, 128f, 128f))
        assertTrue(healthy.yGain >= 0.75f - 1e-4f && healthy.yGain <= 0.77f)
        repeat(46) { e.update(FrameTone(100f, 128f, 128f)) }
        assertTrue(e.update(FrameTone(100f, 128f, 128f)).isIdentity)
    }

    @Test fun brightnessCorrectionNeverDriftsFarFromTrueExposure() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 45, maxLumaDrift = 0.25f)
        e.update(FrameTone(100f, 128f, 128f))
        var c = ToneCorrection.NONE
        repeat(10) { c = e.update(FrameTone(500f, 128f, 128f)) }
        assertTrue(c.yGain <= 1.25f + 1e-4f && c.yGain >= 0.75f - 1e-4f)
        assertTrue(e.referenceLuma <= 500f * 1.25f + 0.1f)
    }

    @Test fun whiteBalanceShiftFadesAndClamps() {
        val e = ToneEasing(confirmFrames = 3, transitionFrames = 30, maxChromaDrift = 18f)
        e.update(FrameTone(100f, 128f, 128f))
        var last = ToneCorrection.NONE
        repeat(40) { last = e.update(FrameTone(100f, 140f, 120f)) }
        assertTrue(last.isIdentity)
        repeat(5) { last = e.update(FrameTone(100f, 250f, 0f)) }
        assertTrue(abs(last.uOffset) <= 18f + 1e-4f)
        assertTrue(abs(last.vOffset) <= 18f + 1e-4f)
    }

    @Test fun toneCorrectionAppliesToNv21() {
        val w = 4
        val h = 4
        val nv21 = ByteArray(w * h * 3 / 2)
        for (i in 0 until w * h) nv21[i] = 100.toByte()
        for (i in w * h until nv21.size step 2) {
            nv21[i] = 128.toByte() // V
            nv21[i + 1] = 128.toByte() // U
        }
        applyToneCorrection(nv21, w, h, ToneCorrection(1.2f, 4f, -3f))
        assertEquals(120, nv21[0].toInt() and 0xFF)
        assertEquals(125, nv21[w * h].toInt() and 0xFF)
        assertEquals(132, nv21[w * h + 1].toInt() and 0xFF)
        val tone = measureFrameTone(nv21, w, h, step = 1)
        assertEquals(120f, tone.luma, 0.01f)
    }

    // ---- sharpness / motion / sharpest-frame selection ----

    private fun checker(w: Int, h: Int, cell: Int = 2): ByteArray = ByteArray(w * h) { i ->
        val x = i % w
        val y = i / w
        if (((x / cell) + (y / cell)) % 2 == 0) 200.toByte() else 40.toByte()
    }

    @Test fun checkerboardIsSharperThanFlatFrame() {
        val w = 32
        val h = 32
        val sharp = lumaSharpness(checker(w, h), w, h)
        val flat = lumaSharpness(ByteArray(w * h) { 120.toByte() }, w, h)
        assertTrue(sharp > 0.2f)
        assertEquals(0f, flat, 1e-4f)
    }

    @Test fun motionDetectsChangedFramesButNotIdenticalOnes() {
        val w = 16
        val h = 16
        val a = ByteArray(w * h) { 80.toByte() }
        val b = ByteArray(w * h) { 80.toByte() }
        assertEquals(0f, frameMotion(a, b, w, h, step = 1), 1e-4f)
        val c = ByteArray(w * h) { 140.toByte() }
        assertTrue(frameMotion(a, c, w, h, step = 1) > 50f)
        assertTrue(canAverageStatic(0.5f))
        assertFalse(canAverageStatic(10f))
    }

    @Test fun pickSharpestSelectsBestCandidate() {
        assertEquals(2, pickSharpest(floatArrayOf(0.1f, 0.5f, 0.9f, 0.2f)))
        assertEquals(-1, pickSharpest(floatArrayOf()))
        assertEquals(0, pickSharpest(floatArrayOf(0.4f, 0.4f)))
    }

    // ---- focus capability, decisions, glide, search ----

    @Test fun manualFocusRequiresOffModeAndPositiveMinDistance() {
        assertTrue(supportsManualFocus(intArrayOf(0, 1, 3), 5f))
        assertFalse(supportsManualFocus(intArrayOf(0, 1, 3), 0f))
        assertFalse(supportsManualFocus(intArrayOf(0, 1, 3), Float.NaN))
        assertFalse(supportsManualFocus(intArrayOf(1, 3), 5f))
    }

    @Test fun fallbackAlwaysUsesARecoverableAfModeWhenPossible() {
        assertEquals(FocusFallback.CONTINUOUS_VIDEO, pickFocusFallback(intArrayOf(0, 1, 3, 4), 0))
        assertEquals(FocusFallback.CONTINUOUS_PICTURE, pickFocusFallback(intArrayOf(0, 4), 0))
        assertEquals(FocusFallback.TRIGGERED_AF, pickFocusFallback(intArrayOf(0, 1), 0))
        assertEquals(FocusFallback.FIXED_FOCUS, pickFocusFallback(intArrayOf(0), 0))
    }

    @Test fun faceMustChangeClearlyForAFewSecondsToRefocus() {
        val d = RefocusDecider(faceHoldMs = 2500, cooldownMs = 5000)
        val base = FaceBox(0.5f, 0.5f, 0.3f, 0.3f)
        assertEquals(RefocusReason.NONE, d.onFace(base, 0))
        // Tiny jitter ignored forever.
        assertTrue((1..200).all { d.onFace(FaceBox(0.505f, 0.497f, 0.303f, 0.298f), it * 50L) == RefocusReason.NONE })
        // Clearly moved: must persist ~2.5 s, then triggers once.
        val moved = FaceBox(0.7f, 0.5f, 0.3f, 0.3f)
        assertEquals(RefocusReason.NONE, d.onFace(moved, 10_000))
        assertEquals(RefocusReason.NONE, d.onFace(moved, 12_400))
        assertEquals(RefocusReason.FACE_CHANGED, d.onFace(moved, 12_500))
        assertEquals(RefocusReason.NONE, d.onFace(moved, 12_550))
    }

    @Test fun briefFaceChangeResetsTimer() {
        val d = RefocusDecider(faceHoldMs = 2500, cooldownMs = 5000)
        val base = FaceBox(0.5f, 0.5f, 0.3f, 0.3f)
        val bigger = FaceBox(0.5f, 0.5f, 0.45f, 0.3f)
        d.onFace(base, 0)
        assertEquals(RefocusReason.NONE, d.onFace(bigger, 1000))
        assertEquals(RefocusReason.NONE, d.onFace(bigger, 3000))
        assertEquals(RefocusReason.NONE, d.onFace(base, 3200)) // returned: reset
        assertEquals(RefocusReason.NONE, d.onFace(bigger, 4000))
        assertEquals(RefocusReason.NONE, d.onFace(bigger, 6000))
        assertEquals(RefocusReason.FACE_CHANGED, d.onFace(bigger, 6500))
    }

    @Test fun softPictureAlwaysTriggersAfterSustainedBlur() {
        val d = RefocusDecider(softHoldMs = 1500, softRatio = 0.62f, softAbsolute = 0.035f, cooldownMs = 5000)
        assertEquals(RefocusReason.NONE, d.onSharpness(0.10f, 0))
        assertEquals(RefocusReason.NONE, d.onSharpness(0.04f, 1000))
        assertEquals(RefocusReason.NONE, d.onSharpness(0.04f, 2400))
        assertEquals(RefocusReason.SOFT, d.onSharpness(0.04f, 2500))
    }

    @Test fun softnessCanRetryAgainAfterCooldownWhenStillSoft() {
        val d = RefocusDecider(softHoldMs = 1000, softAbsolute = 0.05f, cooldownMs = 3000)
        assertEquals(RefocusReason.NONE, d.onSharpness(0.02f, 0))
        assertEquals(RefocusReason.SOFT, d.onSharpness(0.02f, 1000))
        // Still soft during cooldown: no hammering, but not a permanent lock.
        assertEquals(RefocusReason.NONE, d.onSharpness(0.02f, 2000))
        assertEquals(RefocusReason.NONE, d.onSharpness(0.02f, 3500))
        assertEquals(RefocusReason.SOFT, d.onSharpness(0.02f, 4500))
    }

    @Test fun sharpFrameResetsSoftnessTimer() {
        val d = RefocusDecider(softHoldMs = 1000, softAbsolute = 0.05f, cooldownMs = 0)
        d.onSharpness(0.10f, 0)
        assertEquals(RefocusReason.NONE, d.onSharpness(0.02f, 100))
        assertEquals(RefocusReason.NONE, d.onSharpness(0.10f, 500))
        assertEquals(RefocusReason.NONE, d.onSharpness(0.02f, 600))
        assertEquals(RefocusReason.NONE, d.onSharpness(0.02f, 1400))
        assertEquals(RefocusReason.SOFT, d.onSharpness(0.02f, 1600))
    }

    @Test fun focusGlideMovesInSmallStepsAndSettles() {
        val g = FocusGlide(minDiopters = 0f, maxDiopters = 10f, stepDiopters = 0.2f)
        g.setInitial(0.5f)
        g.glideTo(1.1f)
        val p1 = g.step()!!
        assertEquals(0.7f, p1, 1e-4f)
        val p2 = g.step()!!
        assertEquals(0.9f, p2, 1e-4f)
        val p3 = g.step()!!
        assertEquals(1.1f, p3, 1e-4f)
        assertNull(g.step())
        assertFalse(g.isMoving)
        // Clamps to lens range.
        g.glideTo(99f)
        var last = 0f
        while (g.isMoving) last = g.step() ?: last
        assertEquals(10f, last, 1e-4f)
    }

    @Test fun focusSearchHillClimbsToBestDiopter() {
        val search = FocusSearch(minDiopters = 0f, maxDiopters = 10f, step = 0.25f)
        val peak = 3.0f
        fun sharpAt(d: Float): Float = 1f / (1f + (d - peak) * (d - peak))
        search.start(currentDiopters = 0f, preferredDirection = 1f)
        var next: Float? = search.next(sharpAt(search.position))
        var guard = 0
        while (next != null && guard++ < 200) {
            next = search.next(sharpAt(next))
        }
        assertFalse(search.active)
        assertTrue("found ${search.bestPosition}", abs(search.bestPosition - peak) <= 0.3f)
    }

    @Test fun faceSizeEstimatesReasonableFocusDistance() {
        val d = estimateFocusDiopters(FaceBox(0.5f, 0.5f, 0.25f, 0.33f), 3f, 5f, 10f)
        assertNotNull(d)
        assertTrue(d!! in 2.0f..3.5f)
        assertNull(estimateFocusDiopters(FaceBox(0.5f, 0.5f, 0f, 0f), 3f, 5f, 10f))
        // Closest-focus clamp.
        val close = estimateFocusDiopters(FaceBox(0.5f, 0.5f, 1f, 1f), 3f, 5f, 2f)!!
        assertEquals(2f, close, 0.01f)
    }

    @Test fun antiBandingExposureAndIsoController() {
        assertEquals(60, mainsHzForCountry("US"))
        assertEquals(50, mainsHzForCountry("DE"))
        assertEquals(50, chooseMainsHz(intArrayOf(0, 1), "US"))
        assertEquals(60, chooseMainsHz(intArrayOf(0, 2), "DE"))
        assertEquals(60, chooseMainsHz(intArrayOf(0, 1, 2, 3), "US"))
        assertEquals(10_000_000L, antiBandingPeriodNs(50))
        assertEquals(8_333_333L, antiBandingPeriodNs(60))
        assertEquals(10_000_000L, pickShortExposureNs(50, 100_000L, 100_000_000L))
        assertEquals(2 * 10_000_000L, pickShortExposureNs(50, 100_000L, 100_000_000L, preferredNs = 20_000_000L))
        assertEquals(8_333_333L, pickShortExposureNs(60, 100_000L, 100_000_000L))
        // Cannot exceed the sensor's max.
        assertTrue(pickShortExposureNs(50, 100_000L, 5_000_000L) <= 5_000_000L)
        // Sensor minimum above one mains period snaps up to whole periods when it fits.
        assertEquals(2 * 8_333_333L, pickShortExposureNs(60, 15_000_000L, 100_000_000L))
        // If the advertised range has no room below the minimum, clamp to min.
        assertEquals(15_000_000L, pickShortExposureNs(60, 15_000_000L, 12_000_000L))
    }

    @Test fun manualExposureRaisesIsoWhenDarkAndLowersWhenBright() {
        val c = ManualExposureController(minIso = 50, maxIso = 3200)
        val start = c.iso
        val raised = c.update(40f, 1000L, minIntervalMs = 0)
        assertNotNull(raised)
        assertTrue(raised!! > start)
        val raisedAgain = c.update(40f, 2000L, minIntervalMs = 0)!!
        assertTrue(raisedAgain > raised)
        val lowered = c.update(230f, 3000L, minIntervalMs = 0)!!
        assertTrue(lowered < raisedAgain)
        // Too soon: throttled.
        assertNull(c.update(40f, 3010L, minIntervalMs = 100L))
        // Bounded by max ISO.
        repeat(20) { c.update(1.1f, 10_000L + it, minIntervalMs = 0) }
        assertTrue(c.iso <= 3200)
    }

    @Test fun manualExposureStartsFromAutoExposureEquivalent() {
        val c = ManualExposureController(minIso = 50, maxIso = 3200)
        c.seedFromAuto(autoIso = 400, autoExposureNs = 20_000_000L, fixedExposureNs = 10_000_000L)
        assertEquals(800, c.iso)
        c.onCaptureResumed()
        assertEquals(800, c.iso)
        c.seedFromAuto(autoIso = 4000, autoExposureNs = 20_000_000L, fixedExposureNs = 10_000_000L)
        assertEquals(3200, c.iso)
    }

    @Test fun manualExposureResetClearsStaleIsoAndFallback() {
        val c = ManualExposureController(minIso = 50, maxIso = 3200)
        repeat(30) { c.update(20f, 1000L + it * 200L, minIntervalMs = 100L) }
        assertTrue(c.iso > 50)
        assertTrue(c.wantsAutoFallback)
        c.reset()
        assertEquals(50, c.iso)
        assertFalse(c.wantsAutoFallback)
    }

    @Test fun manualExposureResumeKeepsIsoAndRestartsFallbackWindow() {
        val c = ManualExposureController(minIso = 100, maxIso = 100, fallbackHoldMs = 1500L)
        c.update(20f, 1000L, minIntervalMs = 0)
        c.update(20f, 2600L, minIntervalMs = 0)
        assertTrue(c.wantsAutoFallback)
        c.onCaptureResumed()
        assertEquals(100, c.iso)
        assertFalse(c.wantsAutoFallback)
        // The hold period restarts rather than falling back on the next frame.
        c.update(20f, 3000L, minIntervalMs = 0)
        assertFalse(c.wantsAutoFallback)
    }

    @Test fun briefDarkCoverStepsIsoGentlyAndDoesNotFallback() {
        val c = ManualExposureController(
            minIso = 50,
            maxIso = 3200,
            maxStepRatio = 1.4f,
            fallbackHoldMs = 1500L,
        )
        // Settle at the target first (a normal steady recording).
        assertNull(c.update(112f, 900L, minIntervalMs = 0))
        val first = c.update(40f, 1000L, minIntervalMs = 0)!!
        assertTrue(first <= (50 * 1.4f).toInt() + 1)
        var last = first
        repeat(3) { i ->
            val next = c.update(0f, 1100L + i * 120L, minIntervalMs = 0)
            if (next != null) {
                assertTrue(next <= (last * 1.4f).toInt() + 1)
                last = next
            }
            assertFalse(c.wantsAutoFallback)
        }
        assertTrue(last > first)
        // Recovery steps down gradually rather than collapsing to the floor.
        val recovered = c.update(230f, 2000L, minIntervalMs = 0)!!
        assertTrue(recovered < last)
        assertTrue(recovered >= (last / 1.4f).toInt() - 1)
        assertFalse(c.wantsAutoFallback)
    }

    @Test fun manualExposureRequestsAutoFallbackWhenFixedShutterSaturates() {
        // Bright daylight: even minimum ISO is still blown out.
        val bright = ManualExposureController(minIso = 50, maxIso = 3200, fallbackHoldMs = 1500L)
        assertNull(bright.update(250f, 1000L, minIntervalMs = 0))
        assertFalse(bright.wantsAutoFallback)
        assertNull(bright.update(250f, 1100L, minIntervalMs = 0))
        assertFalse(bright.wantsAutoFallback)
        assertNull(bright.update(250f, 2600L, minIntervalMs = 0))
        assertTrue(bright.wantsAutoFallback)

        // Dark room: even maximum ISO is still too dark.
        val dark = ManualExposureController(minIso = 100, maxIso = 100, fallbackHoldMs = 1500L)
        assertNull(dark.update(20f, 1000L, minIntervalMs = 0))
        assertNull(dark.update(20f, 1100L, minIntervalMs = 0))
        assertFalse(dark.wantsAutoFallback)
        assertNull(dark.update(20f, 2600L, minIntervalMs = 0))
        assertTrue(dark.wantsAutoFallback)

        // A normal scene never asks for fallback.
        val normal = ManualExposureController(minIso = 50, maxIso = 3200)
        repeat(5) { normal.update(110f, 1000L + it * 200L, minIntervalMs = 100L) }
        assertFalse(normal.wantsAutoFallback)
    }

    @Test fun softRefocusDoesNotInterruptALensMoveButFaceChangeCanRetarget() {
        assertTrue(shouldStartRefocus(RefocusReason.SOFT, lensMoving = false))
        assertFalse(shouldStartRefocus(RefocusReason.SOFT, lensMoving = true))
        assertTrue(shouldStartRefocus(RefocusReason.FACE_CHANGED, lensMoving = false))
        assertTrue(shouldStartRefocus(RefocusReason.FACE_CHANGED, lensMoving = true))
    }
}
