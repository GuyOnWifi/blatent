package com.blatant.latent.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryStackLayoutTest {

    private val screen = 390f

    private fun diameter(width: Float = screen) = width * STORY_RING_DIAMETER_FRACTION
    private fun offset(width: Float = screen) = diameter(width) * STORY_STACK_OFFSET_FRACTION

    private fun layout(
        width: Float = screen,
        vararg stacks: Pair<String, Int>,
    ): List<StoryStackSlot> = layoutStoryStacks(
        screenWidth = width,
        diameter = diameter(width),
        stackOffset = offset(width),
        stacks = stacks.map { StoryStackRequest(it.first, it.second) },
    )

    private fun assertClose(expected: Float, actual: Float) {
        assertEquals(expected, actual, 0.001f)
    }

    @Test
    fun oneVisibleGroupCentersItsStackAndHasFullAnchorWidth() {
        val slot = layout(screen, "nudged" to 2).single()
        val expectedWidth = storyStackWidth(diameter(), offset(), 2)

        assertEquals("nudged", slot.key)
        assertEquals(2, slot.count)
        assertClose(expectedWidth, slot.width)
        assertClose((screen - expectedWidth) / 2f, slot.left)
        assertClose(screen / 2f, slot.centerX)
    }

    @Test
    fun twoVisibleGroupsWithoutLiveCenterOnQuarterAndThreeQuarter() {
        val slots = layout(screen, "nudged" to 3, "done" to 2)

        assertEquals(listOf("nudged", "done"), slots.map { it.key })
        assertClose(screen * 0.25f, slots[0].centerX)
        assertClose(screen * 0.75f, slots[1].centerX)
        assertClose(storyStackWidth(diameter(), offset(), 3), slots[0].width)
        assertClose(storyStackWidth(diameter(), offset(), 2), slots[1].width)
        assertTrue(slots[0].right < slots[1].left)

        // Any two visible buckets use both quarter slots in their own order.
        val liveAndDone = layout(screen, "live" to 1, "done" to 1)
        assertEquals(listOf("live", "done"), liveAndDone.map { it.key })
        assertClose(screen * 0.25f, liveAndDone[0].centerX)
        assertClose(screen * 0.75f, liveAndDone[1].centerX)
    }

    @Test
    fun threeVisibleGroupsPreserveEstablishedPositionsAndOrder() {
        val slots = layout(screen, "live" to 1, "nudged" to 2, "done" to 3)
        val liveW = storyStackWidth(diameter(), offset(), 1)
        val nudgedW = storyStackWidth(diameter(), offset(), 2)
        val doneW = storyStackWidth(diameter(), offset(), 3)
        val third = screen / 3f

        assertEquals(listOf("live", "nudged", "done"), slots.map { it.key })
        assertClose(STORY_STACK_EDGE_INSET_DP, slots[0].left)
        assertClose(liveW, slots[0].width)
        // Same Nudged and Done formulas as the previous fixed-thirds row.
        assertClose(third + (third - nudgedW) / 2f, slots[1].left)
        assertClose(third * 2f + third - doneW - STORY_STACK_EDGE_INSET_DP, slots[2].left)
        assertClose(screen / 2f, slots[1].centerX)
        assertTrue(slots[0].right < slots[1].left)
        assertTrue(slots[1].right < slots[2].left)
    }

    @Test
    fun expandedGroupStartsFromItsResponsiveSlotAnchor() {
        val slots = layout(screen, "nudged" to 2, "done" to 3)
        val expanded = slots.first { it.key == "done" }
        val slotW = screen * 0.185f
        val d = diameter()
        val step = offset()

        // Done is at the three-quarter anchor, not the old right-edge slot.
        assertClose(screen * 0.75f, expanded.centerX)
        assertClose(
            storyStackWidth(d, step, 3),
            expanded.width,
        )

        // First avatar's wider hitbox is centered on the stack anchor; further
        // avatars step right by stackOffset and cap at the third layer.
        val firstStart = storyStackPersonStartLeft(
            stackLeft = expanded.left,
            layerIndex = 0,
            stackOffset = step,
            slotWidth = slotW,
            diameter = d,
        )
        val secondStart = storyStackPersonStartLeft(
            stackLeft = expanded.left,
            layerIndex = 1,
            stackOffset = step,
            slotWidth = slotW,
            diameter = d,
        )
        val thirdStart = storyStackPersonStartLeft(
            stackLeft = expanded.left,
            layerIndex = 2,
            stackOffset = step,
            slotWidth = slotW,
            diameter = d,
        )
        val fourthStart = storyStackPersonStartLeft(
            stackLeft = expanded.left,
            layerIndex = 3,
            stackOffset = step,
            slotWidth = slotW,
            diameter = d,
        )
        assertClose(expanded.left, firstStart + (slotW - d) / 2f)
        assertClose(step, secondStart - firstStart)
        assertClose(step, thirdStart - secondStart)
        assertClose(thirdStart, fourthStart)
    }

    @Test
    fun narrowWidthsClampInsideBoundsAndKeepVisibleOrder() {
        for (width in listOf(320f, 200f, 120f, 40f, 1f)) {
            val two = layout(width, "nudged" to 3, "done" to 3)
            for (slot in two) {
                assertTrue("left=${slot.left}", slot.left >= 0f)
                assertTrue("right=${slot.right} > $width", slot.right <= width + 0.001f)
            }
            assertTrue(two[0].right <= two[1].left + 0.001f)

            val three = layout(width, "live" to 3, "nudged" to 3, "done" to 3)
            for (slot in three) {
                assertTrue("left=${slot.left}", slot.left >= 0f)
                assertTrue("right=${slot.right} > $width", slot.right <= width + 0.001f)
            }
            assertTrue(three[0].right <= three[1].left + 0.001f)
            assertTrue(three[1].right <= three[2].left + 0.001f)
        }

        // Degenerate widths and non-finite measurements still produce finite,
        // non-negative anchors rather than throwing from clamping.
        val zero = layoutStoryStacks(
            screenWidth = 0f,
            diameter = diameter(),
            stackOffset = offset(),
            stacks = listOf(StoryStackRequest("done", 2)),
        ).single()
        assertEquals(0f, zero.left, 0f)
        assertClose(storyStackWidth(diameter(), offset(), 2), zero.width)
        assertTrue(zero.width.isFinite())

        val invalid = layoutStoryStacks(
            screenWidth = Float.NaN,
            diameter = Float.POSITIVE_INFINITY,
            stackOffset = Float.NaN,
            stacks = listOf(
                StoryStackRequest("nudged", 3),
                StoryStackRequest("done", 3),
            ),
        )
        assertTrue(invalid.all { it.left.isFinite() && it.width.isFinite() })
        assertTrue(invalid.all { it.left == 0f && it.width == 0f })
    }
}
