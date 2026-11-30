package com.infinity.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.UUID

class InfinityConnectPairingChallengeV1Test {
    private val caDer = Base64.getDecoder().decode(
        "MIIBYTCCAQigAwIBAgIEB1vNFTAKBggqhkjOPQQDAjAlMSMwIQYDVQQDDBpJTkZJTklUWS1QQUlSSU5HLVRFU1QtUk9PVDAeFw0yNTAxMDEwMDAwMDBaFw0zNTAxMDEwMDAwMDBaMCUxIzAhBgNVBAMMGklORklOSVRZLVBBSVJJTkctVEVTVC1ST09UMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE3GgDMEIfVepBoJghPgNDoTQV0TcDQqnm9uhum+AJo1vPGTcjpjY8mhQeO7xMzjqHUQTmepNvXP6SzfHgiw6q1qMmMCQwEgYDVR0TAQH/BAgwBgEB/wIBADAOBgNVHQ8BAf8EBAMCAQYwCgYIKoZIzj0EAwIDRwAwRAIgKRAvMgnY5vrH2eRZsQS4ZNwD/FwiIo6BPcPwjZv0iQwCIAttBppydgK2GPutbezFIKwhxkgjalUe4lNTd8XeeYP5"
    )
    private val payload = """{"protocolVersion":1,"requestId":"11111111-2222-3333-4444-555555555555","companionDeviceId":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee","issuedAtUnixMs":1796083200000,"expiresAtUnixMs":1796083500000,"nonce":"AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8","caSha256":"1311108E9F19189F750C6AEEE6002C89842C244F151F2BF4E8DC18CD58B144BE","signature":"MEYCIQCzdqq6g4bVmf3HtC8gkDnSvXLemEZ6MmQp3Vn33U6tMgIhAPyP1tyUJaipQ2Q4VRjCsr6c1lBkXTSN3DOviokQ6Gt-"}"""

    @Test
    fun acceptsWindowsCompatibleP256Sha256SignatureVector() {
        val challenge = InfinityConnectPairingChallengeV1.parse(payload.toByteArray(Charsets.UTF_8))
        assertNotNull(challenge)
        assertTrue(
            InfinityConnectPairingChallengeV1.verify(
                challenge!!,
                caDer,
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                1796083200000L
            )
        )
    }

    @Test
    fun rejectsTamperedNonceAndWrongCompanionIdentity() {
        val challenge = InfinityConnectPairingChallengeV1.parse(payload.toByteArray(Charsets.UTF_8))
        assertNotNull(challenge)
        val original = challenge!!
        val changedNonce = original.nonce.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(
            InfinityConnectPairingChallengeV1.verify(
                original.copy(nonce = changedNonce), caDer, original.companionDeviceId, 1796083200000L
            )
        )
        assertFalse(
            InfinityConnectPairingChallengeV1.verify(
                original, caDer, UUID.fromString("bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee"), 1796083200000L
            )
        )
    }

    @Test
    fun parserRejectsUnknownDuplicateAndOversizedFields() {
        assertNotNull(InfinityConnectPairingChallengeV1.parse(payload.toByteArray(Charsets.UTF_8)))
        val unknown = payload.dropLast(1) + ",\"unexpected\":\"x\"}"
        assertFalse(InfinityConnectPairingChallengeV1.parse(unknown.toByteArray()) != null)
        val duplicate = payload.replace("\"protocolVersion\":1", "\"protocolVersion\":1,\"protocolVersion\":1")
        assertFalse(InfinityConnectPairingChallengeV1.parse(duplicate.toByteArray()) != null)
        assertFalse(InfinityConnectPairingChallengeV1.parse(ByteArray(4097) { 0x20 }) != null)
    }
}
