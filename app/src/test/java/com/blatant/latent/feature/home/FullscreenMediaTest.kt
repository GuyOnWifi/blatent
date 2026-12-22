package com.blatant.latent.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FullscreenMediaTest {

    @Test
    fun portraitMediaFillsWidthAndCentresVertically() {
        val rect = fitMediaRect(
            mediaAspect = 9f / 16f,
            areaLeft = 0f,
            areaTop = 100f,
            areaWidth = 1080f,
            areaHeight = 2000f,
        )
        assertEquals(0f, rect.left, 0.01f)
        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(1920f, rect.height, 0.01f)
        assertEquals(140f, rect.top, 0.01f)
    }

    @Test
    fun landscapeMediaIsFullWidthAndCentred() {
        val rect = fitMediaRect(
            mediaAspect = 16f / 9f,
            areaLeft = 0f,
            areaTop = 100f,
            areaWidth = 1080f,
            areaHeight = 2000f,
        )
        assertEquals(0f, rect.left, 0.01f)
        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(607.5f, rect.height, 0.01f)
        assertEquals(100f + (2000f - 607.5f) / 2f, rect.top, 0.01f)
    }

    @Test
    fun veryTallMediaLetterboxesInsideHeight() {
        val rect = fitMediaRect(
            mediaAspect = 9f / 21f,
            areaLeft = 10f,
            areaTop = 0f,
            areaWidth = 1000f,
            areaHeight = 1000f,
        )
        assertEquals(1000f, rect.height, 0.01f)
        assertEquals(1000f * 9f / 21f, rect.width, 0.01f)
        assertEquals(10f + (1000f - rect.width) / 2f, rect.left, 0.01f)
        assertEquals(0f, rect.top, 0.01f)
    }

    @Test
    fun invalidAspectFallsBackToPortraitAndEmptyAreaGivesEmptyRect() {
        val fallback = fitMediaRect(0f, 0f, 0f, 900f, 1600f)
        assertEquals(900f, fallback.width, 0.01f)
        assertEquals(1600f, fallback.height, 0.01f)

        val empty = fitMediaRect(1f, 5f, 6f, 0f, 100f)
        assertEquals(FitRect(5f, 6f, 0f, 0f), empty)
    }

    @Test
    fun sidewaysLandscapeClipFitsFullWidthUsingDisplayAspect() {
        // Portrait-sized coded frame carrying a 90 degree rotation is a landscape clip.
        val aspect = mediaDisplayAspect(1080, 1920, rotationDegrees = 90)!!
        assertEquals(16f / 9f, aspect, 0.001f)
        val rect = fitMediaRect(
            mediaAspect = aspect,
            areaLeft = 0f,
            areaTop = 100f,
            areaWidth = 1080f,
            areaHeight = 2000f,
        )
        assertEquals(0f, rect.left, 0.01f)
        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(607.5f, rect.height, 0.01f)
        assertEquals(100f + (2000f - 607.5f) / 2f, rect.top, 0.01f)
    }

    @Test
    fun landscapeMediaInShortAreaLetterboxesTopAndBottom() {
        val rect = fitMediaRect(
            mediaAspect = 16f / 9f,
            areaLeft = 0f,
            areaTop = 0f,
            areaWidth = 2000f,
            areaHeight = 1000f,
        )
        assertEquals(1000f, rect.height, 0.01f)
        assertEquals(1000f * 16f / 9f, rect.width, 0.01f)
        assertEquals((2000f - rect.width) / 2f, rect.left, 0.01f)
        assertEquals(0f, rect.top, 0.01f)
    }

    @Test
    fun displayAspectHonoursRotationAndPixelRatio() {
        assertEquals(1920f / 1080f, mediaDisplayAspect(1920, 1080)!!, 0.001f)
        assertEquals(1080f / 1920f, mediaDisplayAspect(1920, 1080, rotationDegrees = 90)!!, 0.001f)
        assertEquals(1000f * 1.33f / 1000f, mediaDisplayAspect(1000, 1000, pixelRatio = 1.33f)!!, 0.001f)
        assertNull(mediaDisplayAspect(0, 1080))
    }
}
