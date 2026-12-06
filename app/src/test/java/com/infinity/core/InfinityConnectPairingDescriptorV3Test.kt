package com.infinity.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID

class InfinityConnectPairingDescriptorV3Test {
    private val caPrivateKeyDer = Base64.getDecoder().decode(
        "MIG2AgEAMBAGByqGSM49AgEGBSuBBAAiBIGeMIGbAgEBBDCXftcBoELD3DOkvFh0u+KqfISDMUndf0UWXJa4PTGFAXOZutB/y1rUbzJScATdBfmhZANiAAQ5zzoSpgObTa9jXESPZCjphd3oFmOV6UKHycQNIbT6oJzqo2SU0Hpqy4abzMWwsH3zwPcVKbMyN394/WEruQCXWND5X8pSyHSU8q9E5PXDhv/TgmD7WEm9CAh0QMCWVfg="
    )
    private val caCertificateDer = Base64.getDecoder().decode(
        "MIICATCCAYegAwIBAgIUXchRDy555jchrPCqADYo6HV3HaAwCgYIKoZIzj0EAwMwLjEsMCoGA1UEAwwjSU5GSU5JVFkgQ09OTkVDVCBBbmRyb2lkIFYzIFRlc3QgQ0EwHhcNMjYxMjA2MDAzNTI5WhcNMzYxMjAzMDAzNTI5WjAuMSwwKgYDVQQDDCNJTkZJTklUWSBDT05ORUNUIEFuZHJvaWQgVjMgVGVzdCBDQTB2MBAGByqGSM49AgEGBSuBBAAiA2IABDnPOhKmA5tNr2NcRI9kKOmF3egWY5XpQofJxA0htPqgnOqjZJTQemrLhpvMxbCwffPA9xUpszI3f3j9YSu5AJdY0PlfylLIdJTyr0Tk9cOG/9OCYPtYSb0ICHRAwJZV+KNmMGQwHQYDVR0OBBYEFDuUJP4zc3S6L/6fyTOdp/u084E0MB8GA1UdIwQYMBaAFDuUJP4zc3S6L/6fyTOdp/u084E0MBIGA1UdEwEB/wQIMAYBAf8CAQAwDgYDVR0PAQH/BAQDAgEGMAoGCCqGSM49BAMDA2gAMGUCMAIw6m6NbcgXOvLmGcWI8idu1te2OVHhZaucYw38/FS/hiYWM/irmA2BztjlMeRGAQIxAI+CssMtOtjJDpsxUTLm0UXnH077uluxEA59rboB3IjXmNuW2trWRfDmSRl3BaRbqg=="
    )

    @Test fun parsesV3QrAndKeepsPairingAndClientAuthoritiesSeparate() {
        val privateKey = KeyFactory.getInstance("EC")
            .generatePrivate(PKCS8EncodedKeySpec(caPrivateKeyDer))
        val now = System.currentTimeMillis()
        val requestId = UUID.fromString("abcdefab-cdef-abcd-efab-cdefabcdefab")
        val companionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val caPin = MessageDigest.getInstance("SHA-256").digest(caCertificateDer)
        val unsignedChallenge = InfinityConnectPairingChallengeV1.Challenge(
            1, requestId, companionId, now - 1_000L, now + 299_000L,
            ByteArray(32) { it.toByte() }, caPin, ByteArray(8)
        )
        val challengeSigner = Signature.getInstance("SHA384withECDSA")
        challengeSigner.initSign(privateKey)
        challengeSigner.update(InfinityConnectPairingChallengeV1.signatureInput(unsignedChallenge))
        val challenge = unsignedChallenge.copy(signature = challengeSigner.sign())
        val descriptor = createDescriptor(challenge, privateKey, caPin, ByteArray(32) { 0x5a })
        val challengeJson = challengeJson(challenge)
        val payload = challengeJson + "\n" +
            Base64.getUrlEncoder().withoutPadding().encodeToString(caCertificateDer) + "\n" +
            Base64.getUrlEncoder().withoutPadding().encodeToString(descriptor)

        val envelope = InfinityConnectPairingQrV1.parseQrPayload(payload)
        assertNotNull(envelope)
        val parsed = requireNotNull(envelope).connectionDescriptor
        assertNotNull(parsed)
        assertArrayEquals(caPin, parsed!!.authoritySha256)
        assertArrayEquals(ByteArray(32) { 0x5a }, parsed.clientAuthoritySha256)
        assertEquals("infinity-pc.tailnet.ts.net", parsed.host)
        assertEquals(7443, parsed.port)
    }

    @Test fun rejectsTamperedClientAuthorityPinAndTruncatedDescriptor() {
        val privateKey = KeyFactory.getInstance("EC")
            .generatePrivate(PKCS8EncodedKeySpec(caPrivateKeyDer))
        val now = System.currentTimeMillis()
        val requestId = UUID.randomUUID()
        val companionId = UUID.randomUUID()
        val caPin = MessageDigest.getInstance("SHA-256").digest(caCertificateDer)
        val base = InfinityConnectPairingChallengeV1.Challenge(
            1, requestId, companionId, now - 1_000L, now + 299_000L,
            ByteArray(32), caPin, ByteArray(8)
        )
        val signer = Signature.getInstance("SHA384withECDSA")
        signer.initSign(privateKey)
        signer.update(InfinityConnectPairingChallengeV1.signatureInput(base))
        val challenge = base.copy(signature = signer.sign())
        val encoded = createDescriptor(challenge, privateKey, caPin, ByteArray(32) { 0x33 })
        val tampered = encoded.copyOf()
        tampered[tampered.size - 12] = (tampered[tampered.size - 12].toInt() xor 1).toByte()
        assertNull(InfinityConnectPairingDescriptorV3.parseAndVerify(
            tampered, caCertificateDer, challenge, now
        ))
        assertNull(InfinityConnectPairingDescriptorV3.parseAndVerify(
            ByteArray(160), caCertificateDer, challenge, now
        ))
    }

    private fun createDescriptor(
        challenge: InfinityConnectPairingChallengeV1.Challenge,
        privateKey: java.security.PrivateKey,
        pairingPin: ByteArray,
        clientPin: ByteArray
    ): ByteArray {
        val host = "infinity-pc.tailnet.ts.net".toByteArray(Charsets.US_ASCII)
        val unsigned = ByteBuffer.allocate(
            8 + 2 + 16 + 16 + 8 + 8 + 2 + 2 + host.size + 32 + 32 + 32
        ).order(ByteOrder.BIG_ENDIAN)
            .put("INFCQR03".toByteArray(Charsets.US_ASCII))
            .putShort(3)
            .put(uuidBytes(challenge.requestId))
            .put(uuidBytes(challenge.companionDeviceId))
            .putLong(challenge.issuedAtUnixMs)
            .putLong(challenge.expiresAtUnixMs)
            .putShort(7443)
            .putShort(host.size.toShort())
            .put(host)
            .put(ByteArray(32) { 0x11 })
            .put(pairingPin)
            .put(clientPin)
            .array()
        val domain = "INFINITY-CONNECT-QR-LOCATOR-V3\u0000".toByteArray(Charsets.US_ASCII)
        val signer = Signature.getInstance("SHA384withECDSA")
        signer.initSign(privateKey)
        signer.update(domain + unsigned)
        val signature = signer.sign()
        return ByteBuffer.allocate(unsigned.size + 2 + signature.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(unsigned)
            .putShort(signature.size.toShort())
            .put(signature)
            .array()
    }

    private fun challengeJson(challenge: InfinityConnectPairingChallengeV1.Challenge): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val nonce = encoder.encodeToString(challenge.nonce)
        val signature = encoder.encodeToString(challenge.signature)
        val ca = challenge.caSha256.joinToString("") { "%02X".format(it.toInt() and 0xff) }
        return """{"protocolVersion":1,"requestId":"${challenge.requestId}","companionDeviceId":"${challenge.companionDeviceId}","issuedAtUnixMs":${challenge.issuedAtUnixMs},"expiresAtUnixMs":${challenge.expiresAtUnixMs},"nonce":"$nonce","caSha256":"$ca","signature":"$signature"}"""
    }

    private fun uuidBytes(value: UUID): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .putLong(value.mostSignificantBits).putLong(value.leastSignificantBits).array()
}
