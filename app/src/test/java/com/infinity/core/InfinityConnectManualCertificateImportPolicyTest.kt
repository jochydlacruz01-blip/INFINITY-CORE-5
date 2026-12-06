package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class InfinityConnectManualCertificateImportPolicyTest {
    private val requestId = UUID.fromString("abcdefab-cdef-abcd-efab-cdefabcdefab")
    private val companionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val deviceId = "11111111-2222-4333-8444-555555555555"
    private val caPin = ByteArray(32) { (it + 1).toByte() }
    // Deliberately expired: once the exact challenge has been verified and its CSR request
    // is active in memory, waiting for local Windows approval must not expire the import.
    private val challenge = InfinityConnectPairingChallengeV1.Challenge(
        protocolVersion = 1,
        requestId = requestId,
        companionDeviceId = companionId,
        issuedAtUnixMs = 1_000L,
        expiresAtUnixMs = 301_000L,
        nonce = ByteArray(32) { it.toByte() },
        caSha256 = caPin,
        signature = ByteArray(70) { 1 }
    )
    private val challengeBytes = """{"requestId":"$requestId","signed":"challenge"}""".toByteArray()
    private val envelope = InfinityConnectPairingQrV1.Envelope(
        challenge, challengeBytes, byteArrayOf(1, 2, 3)
    )

    private fun resolve(
        requestPresent: Boolean = true,
        requestIdValue: String = requestId.toString(),
        requestDeviceId: String = deviceId,
        currentDeviceId: String = deviceId,
        challengeHash: String = InfinityConnectManualCertificateImportPolicy.sha256Hex(challengeBytes),
        qr: InfinityConnectPairingQrV1.Envelope = envelope
    ) = InfinityConnectManualCertificateImportPolicy.authenticatedClientCaPin(
        qr, requestPresent, requestIdValue, requestDeviceId, currentDeviceId, challengeHash
    )

    @Test fun allowsDelayedManualImportAfterTheQrExpiryWhenRequestStillMatches() {
        assertEquals(
            caPin.joinToString("") { "%02X".format(it.toInt() and 0xFF) },
            resolve()
        )
    }

    @Test fun rejectsImportWithoutAnActiveInMemoryRequest() {
        assertNull(resolve(requestPresent = false))
    }

    @Test fun rejectsRequestIdOrDeviceIdentityMismatch() {
        assertNull(resolve(requestIdValue = UUID.randomUUID().toString()))
        assertNull(resolve(requestDeviceId = UUID.randomUUID().toString()))
        assertNull(resolve(currentDeviceId = UUID.randomUUID().toString()))
    }

    @Test fun rejectsDifferentChallengeBytesEvenWhenRequestIdMatches() {
        assertNull(resolve(challengeHash = "00".repeat(32)))
    }

    @Test fun usesTheV3AuthenticatedClientAuthorityNotThePairingAuthority() {
        val clientPin = ByteArray(32) { 0x5A.toByte() }
        val descriptor = InfinityConnectPairingDescriptorV2.Descriptor(
            requestId, companionId, 1_000L, 301_000L,
            "infinity-pc.tailnet.ts.net", 7443, ByteArray(32), caPin, clientPin
        )
        val v3Envelope = envelope.copy(connectionDescriptor = descriptor)
        assertEquals(
            clientPin.joinToString("") { "%02X".format(it.toInt() and 0xFF) },
            resolve(qr = v3Envelope)
        )
    }

    @Test fun rejectsMalformedClientAuthorityFingerprint() {
        val malformed = envelope.copy(
            connectionDescriptor = InfinityConnectPairingDescriptorV2.Descriptor(
                requestId, companionId, 1_000L, 301_000L,
                "infinity-pc.tailnet.ts.net", 7443, ByteArray(32), caPin, ByteArray(31)
            )
        )
        assertNull(resolve(qr = malformed))
    }
}
