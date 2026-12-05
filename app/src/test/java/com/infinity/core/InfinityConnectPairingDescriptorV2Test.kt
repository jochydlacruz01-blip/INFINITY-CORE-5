package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InfinityConnectPairingDescriptorV2Test {
    @Test fun acceptsOnlyTailscaleMagicDnsHostnames() {
        assertEquals("tablet-pc.tailnet.ts.net", InfinityConnectPairingDescriptorV2.normalizeDnsHost("Tablet-PC.Tailnet.ts.net."))
        assertNull(InfinityConnectPairingDescriptorV2.normalizeDnsHost("100.64.0.2"))
        assertNull(InfinityConnectPairingDescriptorV2.normalizeDnsHost("example.com"))
        assertNull(InfinityConnectPairingDescriptorV2.normalizeDnsHost("tablet-pc.tailnet.example"))
        assertNull(InfinityConnectPairingDescriptorV2.normalizeDnsHost("single-label"))
        assertNull(InfinityConnectPairingDescriptorV2.normalizeDnsHost("-bad.tailnet.ts.net"))
        assertNull(InfinityConnectPairingDescriptorV2.normalizeDnsHost("pc.tailnet.ts.net/path"))
    }

    @Test fun rejectsTruncatedAndOversizedDescriptors() {
        val challenge = challenge()
        assertNull(InfinityConnectPairingDescriptorV2.parseAndVerify(
            ByteArray(149), ByteArray(1), challenge, 1000))
        assertNull(InfinityConnectPairingDescriptorV2.parseAndVerify(
            ByteArray(1025), ByteArray(1), challenge, 1000))
    }

    @Test fun descriptorMagicAndVersionAreRequired() {
        assertNull(InfinityConnectPairingDescriptorV2.parseAndVerify(
            ByteArray(160), ByteArray(1), challenge(), 1000))
    }

    @Test fun protocolChallengeHasExpectedIdentifiersAndNonce() {
        val challenge = challenge()
        assertTrue(challenge.nonce.size == 32)
        assertEquals(36, challenge.requestId.toString().length)
    }

    private fun challenge() = InfinityConnectPairingChallengeV1.Challenge(
        1,
        UUID.fromString("abcdefab-cdef-abcd-efab-cdefabcdefab"),
        UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
        1000,
        301000,
        ByteArray(32),
        ByteArray(32),
        ByteArray(70)
    )
}
