package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class InfinityFuturisticSceneTest {
    @Test
    fun selectedBackgroundPresetsProduceDistinctSceneTints() {
        val nebula = infinityFuturisticSceneTint("nebula")
        val interstellar = infinityFuturisticSceneTint("interstellar")
        val punk = infinityFuturisticSceneTint("punk")
        val aurora = infinityFuturisticSceneTint("aurora")

        assertNotEquals(nebula, interstellar)
        assertNotEquals(nebula, punk)
        assertNotEquals(nebula, aurora)
        assertNotEquals(punk, aurora)
    }

    @Test
    fun threeDefaultWorkspacePresetsResolveToDifferentSceneCompositions() {
        assertEquals("command", infinityWorkspaceSceneKind(infinityVirtualDesktopDefaultBackground(1)))
        assertEquals("workstation", infinityWorkspaceSceneKind(infinityVirtualDesktopDefaultBackground(2)))
        assertEquals("personal", infinityWorkspaceSceneKind(infinityVirtualDesktopDefaultBackground(3)))
        assertEquals(3, listOf(1, 2, 3).map { infinityWorkspaceSceneKind(infinityVirtualDesktopDefaultBackground(it)) }.distinct().size)
    }

    @Test
    fun commandOrbitalAccentsDoNotFlattenWorkAndPersonalScenes() {
        assertEquals(true, infinityShowCommandOrbitalAccents(1))
        assertEquals(false, infinityShowCommandOrbitalAccents(2))
        assertEquals(false, infinityShowCommandOrbitalAccents(3))
    }

    @Test
    fun unknownPresetFallsBackToNebulaTint() {
        assertEquals(infinityFuturisticSceneTint("nebula"), infinityFuturisticSceneTint("unknown"))
    }
}
