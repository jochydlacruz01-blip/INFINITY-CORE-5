package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityWindowPlacementRulesTest {
    @Test
    fun newlyOpenedWindowMovesAwayFromAnOccupiedCascadeSlot() {
        val occupied = listOf(InfinityWindowBounds(90f, 75f, 370f, 330f))

        val position = infinityNonOverlappingWindowPosition(
            index = 0,
            viewportWidth = 900f,
            viewportHeight = 700f,
            windowWidth = 370f,
            windowHeight = 330f,
            occupied = occupied
        )

        assertTrue(position.first >= 0f && position.second >= 0f)
        assertTrue(position.first + 370f <= 900f)
        assertTrue(position.second + 330f <= 700f)
        assertTrue(
            position.first >= occupied[0].x + occupied[0].width + 18f ||
                position.first + 370f + 18f <= occupied[0].x ||
                position.second >= occupied[0].y + occupied[0].height + 18f ||
                position.second + 330f + 18f <= occupied[0].y
        )
    }

    @Test
    fun usesFreeSpaceAlongOccupiedWindowEdgeInsteadOfOverlappingFallback() {
        val occupied = listOf(InfinityWindowBounds(90f, 75f, 370f, 330f))

        val position = infinityNonOverlappingWindowPosition(
            index = 0,
            viewportWidth = 900f,
            viewportHeight = 700f,
            windowWidth = 370f,
            windowHeight = 330f,
            occupied = occupied
        )

        assertEquals(478f, position.first, 0f)
        assertEquals(75f, position.second, 0f)
        assertTrue(position.first + 370f <= 900f)
        assertTrue(position.second + 330f <= 700f)
    }

    @Test
    fun newWindowAvoidsEveryOccupiedWindowAndUsesNearestVerticalGap() {
        val occupied = listOf(
            InfinityWindowBounds(90f, 75f, 370f, 330f),
            InfinityWindowBounds(478f, 75f, 370f, 330f)
        )

        val position = infinityNonOverlappingWindowPosition(
            index = 0,
            viewportWidth = 900f,
            viewportHeight = 800f,
            windowWidth = 370f,
            windowHeight = 330f,
            occupied = occupied
        )

        assertEquals(90f, position.first, 0f)
        assertEquals(423f, position.second, 0f)
        occupied.forEach { bounds ->
            val separated = position.first + 370f + 18f <= bounds.x ||
                position.first >= bounds.x + bounds.width + 18f ||
                position.second + 330f + 18f <= bounds.y ||
                position.second >= bounds.y + bounds.height + 18f
            assertTrue("New window overlaps an existing window at $bounds", separated)
        }
    }

    @Test
    fun emptyWorkspaceUsesTheExistingCascadePosition() {
        val expected = infinityInitialWindowPosition(2, 900f, 700f, 370f, 330f)
        val actual = infinityNonOverlappingWindowPosition(
            2, 900f, 700f, 370f, 330f, emptyList()
        )

        assertEquals(expected, actual)
    }

    @Test
    fun invalidOccupiedBoundsDoNotBlockAPlacement() {
        val position = infinityNonOverlappingWindowPosition(
            0, 900f, 700f, 370f, 330f,
            listOf(InfinityWindowBounds(Float.NaN, 0f, 370f, 330f))
        )

        assertEquals(90f, position.first, 0f)
        assertEquals(75f, position.second, 0f)
    }

    @Test
    fun placementRemainsInsideTinyViewportWhenNoFreeSlotExists() {
        val position = infinityNonOverlappingWindowPosition(
            0, 200f, 150f, 370f, 330f,
            listOf(InfinityWindowBounds(0f, 0f, 200f, 150f))
        )

        assertEquals(0f, position.first, 0f)
        assertEquals(0f, position.second, 0f)
    }
}
