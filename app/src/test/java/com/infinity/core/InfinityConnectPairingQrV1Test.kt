package com.infinity.core

import java.util.Base64
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityConnectPairingQrV1Test {
    private val requestId = "abcdefab-cdef-abcd-efab-cdefabcdefab"
    private val companionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
    private val signature = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(70) { 1 })
    private val challengeJson = """{"protocolVersion":1,"requestId":"$requestId","companionDeviceId":"$companionId","issuedAtUnixMs":1000,"expiresAtUnixMs":301000,"nonce":"$nonce","caSha256":"ABABABABABABABABABABABABABABABABABABABABABABABABABABABABABABABAB","signature":"$signature"}"""

    @Test fun parsesQrEnvelopeAndPreservesExactSignedChallengeBytes() {
        val ca = byteArrayOf(1, 2, 3, 4, 5)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(ca)
        val payload = "$challengeJson\n$encoded"
        val envelope = InfinityConnectPairingQrV1.parseQrPayload(payload)
        assertTrue(envelope != null)
        assertEquals(challengeJson, envelope!!.challengeJson.toString(Charsets.UTF_8))
        assertTrue(envelope.caCertificateDer.contentEquals(ca))
        assertEquals(UUID.fromString(companionId), envelope.challenge.companionDeviceId)
    }

    @Test fun rejectsMalformedOrOversizedQrEnvelope() {
        val ca = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3))
        assertNull(InfinityConnectPairingQrV1.parseQrPayload(challengeJson))
        assertNull(InfinityConnectPairingQrV1.parseQrPayload("$challengeJson\n$ca\nextra"))
        assertNull(InfinityConnectPairingQrV1.parseQrPayload("$challengeJson\ninvalid="))
        assertNull(InfinityConnectPairingQrV1.parseQrPayload("x".repeat(96 * 1024 + 1)))
    }

    @Test fun requestPackageBindsCanonicalAndroidIdAndCarriesCsrAndProof() {
        val ca = byteArrayOf(1, 2, 3)
        val encodedCa = Base64.getUrlEncoder().withoutPadding().encodeToString(ca)
        val envelope = InfinityConnectPairingQrV1.parseQrPayload("$challengeJson\n$encodedCa")!!
        val csr = byteArrayOf(9, 8, 7)
        val proof = ByteArray(70) { 2 }
        val packageBytes = InfinityConnectPairingQrV1.createRequestPackage(
            envelope, "11111111-2222-4333-8444-555555555555", csr, proof)
        val json = packageBytes.toString(Charsets.UTF_8)
        assertTrue(json.contains("\"protocolVersion\":1"))
        assertTrue(json.contains("\"androidDeviceId\":\"11111111-2222-4333-8444-555555555555\""))
        assertTrue(json.contains(Base64.getUrlEncoder().withoutPadding().encodeToString(csr)))
        assertTrue(json.contains(Base64.getUrlEncoder().withoutPadding().encodeToString(proof)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonCanonicalAndroidDeviceId() {
        val ca = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1))
        val envelope = InfinityConnectPairingQrV1.parseQrPayload("$challengeJson\n$ca")!!
        InfinityConnectPairingQrV1.createRequestPackage(
            envelope, "AAAAAAAA-BBBB-4CCC-8DDD-EEEEEEEEEEEE", byteArrayOf(1), ByteArray(70))
    }

    @Test fun rejectsLiteralBackslashNSeparatorsFromMalformedQrProducer() {
        val ca = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3))
        // A producer must emit actual LF bytes, not the two printable characters "\\n".
        assertNull(InfinityConnectPairingQrV1.parseQrPayload("$challengeJson\\n$ca"))
    }
}
