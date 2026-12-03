package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityWindowSnapshotRecoveryRulesTest {
    @Test fun corruptPrimaryCanBeReplacedWhenEvidenceSlotIsAvailable() {
        assertEquals(true, infinityCanPersistWindowRecovery("[broken", "saved_windows_recovery_backup_2"))
    }

    @Test fun corruptPrimaryIsNeverReplacedWhenEvidenceSlotsAreFull() {
        assertEquals(false, infinityCanPersistWindowRecovery("[broken", null))
        assertEquals(false, infinityCanPersistWindowRecovery("[broken", ""))
    }

    @Test fun missingOrBlankPrimaryDoesNotRequireAnEvidenceSlot() {
        assertEquals(true, infinityCanPersistWindowRecovery(null, null))
        assertEquals(true, infinityCanPersistWindowRecovery("", null))
        assertEquals(true, infinityCanPersistWindowRecovery("   ", null))
    }

    private fun snapshot(kind: String, extra: String = ""): String =
        """[{"id":"window_1","title":"Browser","kind":"$kind","x":24,"y":100,"width":370,"height":330,"minimized":false,"workspace":2,"maximized":false$extra}]"""

    @Test fun validInternalAppWindowRequiresItsMatchingPackageIdentity() {
        val packageName = "com.example.browser"
        val kind = infinityInternalAppWindowKind(packageName)
        assertTrue(
            infinityIsValidWindowSnapshot(
                snapshot(kind, ""","appPackageName":"$packageName"""")
            )
        )
    }

    @Test fun internalAppWindowWithoutPackageIdentityIsRejected() {
        val kind = infinityInternalAppWindowKind("com.example.browser")
        assertFalse(infinityIsValidWindowSnapshot(snapshot(kind)))
    }

    @Test fun internalAppWindowWithMismatchedPackageIdentityIsRejected() {
        val kind = infinityInternalAppWindowKind("com.example.browser")
        assertFalse(
            infinityIsValidWindowSnapshot(
                snapshot(kind, ""","appPackageName":"com.example.other"""")
            )
        )
    }

    @Test fun ordinaryWindowCannotSmuggleAnAppPackageIdentity() {
        assertFalse(
            infinityIsValidWindowSnapshot(
                snapshot("notes", ""","appPackageName":"com.example.browser"""")
            )
        )
    }
}
