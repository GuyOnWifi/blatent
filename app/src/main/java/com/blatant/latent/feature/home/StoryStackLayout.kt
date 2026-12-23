package com.blatant.latent.feature.home

/** Native story-ring measurements shared by Home and the pure layout tests. */
internal const val STORY_RING_DIAMETER_FRACTION = 0.179f
internal const val STORY_STACK_OFFSET_FRACTION = 0.2f
internal const val STORY_STACK_EDGE_INSET_DP = 16f

/** One visible status stack in display order (Live, Nudged, Done). */
internal data class StoryStackRequest(val key: String, val count: Int)

/** Where a collapsed stack sits, in dp, relative to the feed row. */
internal data class StoryStackSlot(
    val key: String,
    val count: Int,
    val width: Float,
    val left: Float,
) {
    val right: Float get() = left + width
    val centerX: Float get() = left + width / 2f
}

/** Width of a layered stack capped at three avatars, matching StackPreview. */
internal fun storyStackWidth(diameter: Float, stackOffset: Float, count: Int): Float {
    val layers = (minOf(3, count.coerceAtLeast(0)) - 1).coerceAtLeast(0)
    val safeDiameter = if (diameter.isFinite()) diameter.coerceAtLeast(0f) else 0f
    val safeOffset = if (stackOffset.isFinite()) stackOffset.coerceAtLeast(0f) else 0f
    return safeDiameter + safeOffset * layers
}

/**
 * Positions only the stacks that actually have people, keeping their order.
 *
 * - One visible stack is centered.
 * - Two visible stacks center on the quarter and three-quarter points, whether
 *   they are Nudged + Done (Live absent) or any other ordered pair.
 * - Three visible stacks keep the established row: Live left-aligned at the
 *   edge inset, Nudged centered, Done right-aligned at the edge inset.
 *
 * Desired positions are clamped into [0, width - stackWidth] so narrow rows or
 * oversized stacks cannot place a hitbox off-screen or throw from coerceIn.
 */
internal fun layoutStoryStacks(
    screenWidth: Float,
    diameter: Float,
    stackOffset: Float,
    stacks: List<StoryStackRequest>,
    edgeInset: Float = STORY_STACK_EDGE_INSET_DP,
): List<StoryStackSlot> {
    if (stacks.isEmpty()) return emptyList()
    val width = if (screenWidth.isFinite()) screenWidth.coerceAtLeast(0f) else 0f
    val inset = if (edgeInset.isFinite()) edgeInset.coerceAtLeast(0f) else 0f
    val count = stacks.size
    val widths = stacks.map { storyStackWidth(diameter, stackOffset, it.count) }
    // Three groups keep their 16dp side insets on normal rows. On very narrow
    // rows shrink those insets just enough that the three hitboxes stay in
    // left-to-right order instead of crossing over the centered middle stack.
    val sideInset = if (count == 3) {
        val middleLeft = (width - widths[1]) / 2f
        val roomOnLeft = middleLeft - widths[0]
        val roomOnRight = width - widths[2] - (middleLeft + widths[1])
        minOf(inset, roomOnLeft, roomOnRight).coerceAtLeast(0f)
    } else {
        inset
    }
    return stacks.mapIndexed { index, request ->
        val stackWidth = widths[index]
        val desiredLeft = when (count) {
            1 -> (width - stackWidth) / 2f
            2 -> {
                val center = width * if (index == 0) 0.25f else 0.75f
                center - stackWidth / 2f
            }
            3 -> when (index) {
                0 -> sideInset
                1 -> (width - stackWidth) / 2f
                else -> width - stackWidth - sideInset
            }
            else -> {
                // The three status buckets never exceed three; keep a safe
                // even distribution if this helper is reused with more rows.
                val center = width * (index + 0.5f) / count
                center - stackWidth / 2f
            }
        }
        val maxLeft = (width - stackWidth).coerceAtLeast(0f)
        StoryStackSlot(
            key = request.key,
            count = request.count,
            width = stackWidth,
            left = desiredLeft.coerceIn(0f, maxLeft),
        )
    }
}

/**
 * Left edge of a person's collapsed slot while the stack unfolds. The slot is
 * wider than the avatar and centered on it, so the avatar travels from the
 * same layered position it occupied in [StoryStackSlot].
 */
internal fun storyStackPersonStartLeft(
    stackLeft: Float,
    layerIndex: Int,
    stackOffset: Float,
    slotWidth: Float,
    diameter: Float,
): Float {
    val stackIdx = layerIndex.coerceIn(0, 2)
    return stackLeft + stackOffset * stackIdx - (slotWidth - diameter) / 2f
}
