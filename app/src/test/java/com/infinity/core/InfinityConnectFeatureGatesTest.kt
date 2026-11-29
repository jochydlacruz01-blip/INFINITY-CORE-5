package com.infinity.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityConnectFeatureGatesTest {
    @Test fun remoteCapabilitiesRemainDisabledUntilPhysicalInteroperabilityValidation() {
        assertFalse(InfinityConnectFeatureGates.REMOTE_DESKTOP_VALIDATED)
        assertFalse(InfinityConnectFeatureGates.FILE_TRANSFER_VALIDATED)
    }

    @Test fun validationWindowRequiresExplicitBuildFlagAndFutureExpiry() {
        assertFalse(InfinityConnectFeatureGates.isValidationWindowOpen(false, 2_000L, 1_000L))
        assertFalse(InfinityConnectFeatureGates.isValidationWindowOpen(true, 1_000L, 1_000L))
        assertFalse(InfinityConnectFeatureGates.isValidationWindowOpen(true, 900L, 1_000L))
        assertTrue(InfinityConnectFeatureGates.isValidationWindowOpen(true, 2_000L, 1_000L))
    }

    @Test fun remoteDesktopControlsFollowTheShortLivedValidationBuildWindow() {
        assertFalse(InfinityConnectFeatureGates.isRemoteDesktopEnabled(false, 2_000L, 1_000L))
        assertFalse(InfinityConnectFeatureGates.isRemoteDesktopEnabled(true, 1_000L, 1_000L))
        assertTrue(InfinityConnectFeatureGates.isRemoteDesktopEnabled(true, 2_000L, 1_000L))
    }

    @Test fun configuredValidationBuildHasARealExpiryAndNeverEnablesFileTransfer() {
        assertFalse(InfinityConnectFeatureGates.FILE_TRANSFER_VALIDATED)
        if (BuildConfig.INFINITY_REMOTE_ACCEPTANCE_BUILD) {
            assertTrue(
                BuildConfig.INFINITY_REMOTE_ACCEPTANCE_EXPIRES_AT_EPOCH >
                    System.currentTimeMillis() / 1_000L
            )
            assertTrue(InfinityConnectFeatureGates.isRemoteDesktopEnabled())
        }
    }

    @Test fun identityOnlySessionDoesNotRequireRemoteFeatureGates() {
        InfinityConnectFeatureGates.requireCapabilitiesEnabled(setOf("identity.read"))
    }

    @Test fun remoteSessionCreationIsBlockedAtTransportBoundary() {
        assertThrows(IllegalStateException::class.java) {
            InfinityConnectFeatureGates.requireCapabilitiesEnabled(
                setOf("identity.read", "remote.display", "remote.input"),
                isValidationBuild = false,
                expiresAtEpochSeconds = 0L,
                nowEpochSeconds = 1_000L
            )
        }
    }

    @Test fun fileTransferSessionCreationIsBlockedAtTransportBoundary() {
        assertThrows(IllegalStateException::class.java) {
            InfinityConnectFeatureGates.requireCapabilitiesEnabled(
                setOf("identity.read", "file.transfer")
            )
        }
    }

    @Test fun directRemoteTunnelOpeningIsBlocked() {
        assertThrows(IllegalStateException::class.java) {
            InfinityConnectFeatureGates.requireRemoteDesktopEnabled(
                isValidationBuild = false,
                expiresAtEpochSeconds = 0L,
                nowEpochSeconds = 1_000L
            )
        }
    }

    @Test fun directFileOperationsAreBlocked() {
        assertThrows(IllegalStateException::class.java) {
            InfinityConnectFeatureGates.requireFileTransferEnabled()
        }
    }
}
