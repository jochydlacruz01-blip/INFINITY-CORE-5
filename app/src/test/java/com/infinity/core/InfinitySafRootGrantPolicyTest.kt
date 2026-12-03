package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinitySafRootGrantPolicyTest {
    @Test
    fun temporaryNewGrantKeepsPreviousDurableRootAndGrant() {
        assertEquals(
            InfinitySafRootGrantDecision(persistSelectedRoot = false, releasePreviousRoot = false),
            InfinitySafRootGrantPolicy.evaluate(
                previousPersistedRoot = "content://tree/old",
                selectedRoot = "content://tree/new",
                newGrantPersisted = false,
                wallpaperUris = emptySet()
            )
        )
    }

    @Test
    fun durableReplacementPersistsNewRootAndReleasesUnusedOldRoot() {
        assertEquals(
            InfinitySafRootGrantDecision(persistSelectedRoot = true, releasePreviousRoot = true),
            InfinitySafRootGrantPolicy.evaluate(
                previousPersistedRoot = "content://tree/old",
                selectedRoot = "content://tree/new",
                newGrantPersisted = true,
                wallpaperUris = emptySet()
            )
        )
    }

    @Test
    fun keepsPreviousGrantWhenWallpaperStillUsesIt() {
        assertEquals(
            InfinitySafRootGrantDecision(persistSelectedRoot = true, releasePreviousRoot = false),
            InfinitySafRootGrantPolicy.evaluate(
                previousPersistedRoot = "content://tree/old",
                selectedRoot = "content://tree/new",
                newGrantPersisted = true,
                wallpaperUris = setOf("content://tree/old")
            )
        )
    }

    @Test
    fun selectingSameRootDoesNotReleaseItsGrant() {
        assertEquals(
            InfinitySafRootGrantDecision(persistSelectedRoot = true, releasePreviousRoot = false),
            InfinitySafRootGrantPolicy.evaluate(
                previousPersistedRoot = "content://tree/same",
                selectedRoot = "content://tree/same",
                newGrantPersisted = true,
                wallpaperUris = emptySet()
            )
        )
    }

    @Test
    fun firstRootSelectionDoesNotAttemptToReleasePreviousGrant() {
        assertEquals(
            InfinitySafRootGrantDecision(persistSelectedRoot = true, releasePreviousRoot = false),
            InfinitySafRootGrantPolicy.evaluate(
                previousPersistedRoot = null,
                selectedRoot = "content://tree/first",
                newGrantPersisted = true,
                wallpaperUris = emptySet()
            )
        )
    }
}
