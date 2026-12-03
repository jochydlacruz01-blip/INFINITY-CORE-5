package com.infinity.core

import org.junit.Assert.assertEquals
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
}
