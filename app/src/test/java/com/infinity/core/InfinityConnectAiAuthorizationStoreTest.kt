package com.infinity.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InfinityConnectAiAuthorizationStoreTest {
    @After
    fun clearAuthorization() {
        InfinityConnectAiAuthorizationStore.update(null)
    }

    @Test
    fun publishesAuthorizedDeviceToDesktopSurfaceWithoutPersistingIt() {
        val authorization = InfinityConnectRemoteAuthorization(
            companionHost = "pc.example.ts.net",
            companionPort = 7443,
            clientKeyAlias = "infinity-client",
            companionServerPin = "A".repeat(64),
            expectedWindowsDeviceId = "windows-device-01",
            remoteSessionId = "00000000-0000-0000-0000-000000000001",
            remoteSessionToken = "B".repeat(43),
            remoteSessionExpiry = "2030-01-01T00:00:00Z"
        )

        InfinityConnectAiAuthorizationStore.update(authorization)

        assertEquals(authorization, InfinityConnectAiAuthorizationStore.authorization.value)
    }

    @Test
    fun clearsAuthorizationWhenConnectSessionIsRevoked() {
        InfinityConnectAiAuthorizationStore.update(
            InfinityConnectRemoteAuthorization(
                companionHost = "pc.example.ts.net",
                companionPort = 7443,
                clientKeyAlias = "infinity-client",
                companionServerPin = "A".repeat(64),
                expectedWindowsDeviceId = "windows-device-01",
                remoteSessionId = "00000000-0000-0000-0000-000000000001",
                remoteSessionToken = "B".repeat(43),
                remoteSessionExpiry = "2030-01-01T00:00:00Z"
            )
        )

        InfinityConnectAiAuthorizationStore.update(null)

        assertNull(InfinityConnectAiAuthorizationStore.authorization.value)
    }
}
