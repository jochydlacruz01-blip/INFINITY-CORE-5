package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityDesktopThemeFallbackTest {
    @Test
    fun unknownThemeUsesStableMidnightAccentInBothModes() {
        assertEquals(infinityThemeAccentColor("midnight"), infinityThemeAccentColor("unknown-theme"))
        assertEquals(
            infinityThemeAccentColor("midnight", lightMode = true),
            infinityThemeAccentColor("unknown-theme", lightMode = true)
        )
    }

    @Test
    fun unknownThemeUsesStableMidnightBackgroundInBothModes() {
        assertEquals(
            infinityThemeBackgroundStops("midnight", lightMode = false),
            infinityThemeBackgroundStops("unknown-theme", lightMode = false)
        )
        assertEquals(
            infinityThemeBackgroundStops("midnight", lightMode = true),
            infinityThemeBackgroundStops("unknown-theme", lightMode = true)
        )
    }

    @Test
    fun everySupportedThemeProvidesThreeUsableGradientStops() {
        listOf("midnight", "ocean", "violet", "emerald", "sunset").forEach { theme ->
            listOf(false, true).forEach { light ->
                val stops = infinityThemeBackgroundStops(theme, light)
                assertEquals(3, stops.size)
                assertEquals(3, stops.distinct().size)
            }
        }
    }
}
