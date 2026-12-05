package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InfinityConnectSavedRdpCredentialCodecTest {
    private val pin = "0123456789ABCDEF".repeat(4)

    @Test
    fun roundTripsCredentialsAndOptionalEmptyDomain() {
        val expected = InfinityConnectSavedRdpCredentials(
            serverPin = pin,
            username = "infinity-user",
            domain = "",
            password = "correct horse battery staple"
        )
        val encoded = InfinityConnectSavedRdpCredentialCodec.encode(expected)
        assertEquals(expected, InfinityConnectSavedRdpCredentialCodec.decode(encoded))
    }

    @Test
    fun normalizesColonSeparatedPin() {
        val colonPin = pin.chunked(2).joinToString(":")
        val encoded = InfinityConnectSavedRdpCredentialCodec.encode(
            InfinityConnectSavedRdpCredentials(colonPin, "user", "DOMAIN", "secret")
        )
        assertEquals(pin, InfinityConnectSavedRdpCredentialCodec.decode(encoded)?.serverPin)
    }

    @Test
    fun rejectsInvalidVersionShapeAndNonCanonicalBase64() {
        assertNull(InfinityConnectSavedRdpCredentialCodec.decode("v0\na\nb\nc\nd"))
        assertNull(InfinityConnectSavedRdpCredentialCodec.decode("INFINITY-RDP-CREDENTIALS-V1\na\nb"))
        assertNull(InfinityConnectSavedRdpCredentialCodec.decode(
            "INFINITY-RDP-CREDENTIALS-V1\nAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\ndXNlcg\n\nc2VjcmV0"
        ))
    }

    @Test
    fun rejectsOversizedAndInvalidDecodedFields() {
        assertNull(InfinityConnectSavedRdpCredentialCodec.decode("x".repeat(4097)))
        val invalidPin = InfinityConnectSavedRdpCredentialCodec.encode(
            InfinityConnectSavedRdpCredentials(pin, "user", "", "secret")
        ).replaceFirst(
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(pin.toByteArray()),
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("not-a-pin".toByteArray())
        )
        assertNull(InfinityConnectSavedRdpCredentialCodec.decode(invalidPin))
    }
}
