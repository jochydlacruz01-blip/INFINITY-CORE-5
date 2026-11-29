package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Date

class InfinityConnectCertificateTrustTest {
    @Test fun rejectsEmptyAndOversizedDerCertificate() {
        assertNull(InfinityConnectCertificateTrust.parseDer(byteArrayOf()))
        assertNull(InfinityConnectCertificateTrust.parseDer(ByteArray(65 * 1024)))
    }

    @Test fun rejectsMalformedDerCertificate() {
        assertNull(InfinityConnectCertificateTrust.parseDer("not-a-certificate".toByteArray()))
    }

    @Test fun exposesDistinctServerAndClientAuthenticationPurposes() {
        assertEquals("1.3.6.1.5.5.7.3.1", InfinityConnectCertificateTrust.SERVER_AUTH_EKU)
        assertEquals("1.3.6.1.5.5.7.3.2", InfinityConnectCertificateTrust.CLIENT_AUTH_EKU)
    }

    @Test fun malformedPinIsRejectedBeforeCertificateTrustCanBeGranted() {
        assertNull(InfinityConnectPairing.normalizeSha256Fingerprint("not-a-pin"))
        assertFalse(InfinityConnectPairing.matchesCertificateFingerprint("not-a-pin", "A".repeat(64)))
    }

    @Test fun acceptsOnlyThePinnedStrongSelfSignedCaAsPrivateServerTrustAnchor() {
        val certificate = testRootCa()
        val pin = InfinityConnectCertificateTrust.sha256Fingerprint(certificate)
        val result = InfinityConnectCertificateTrust.verifyPrivateServerCa(
            certificate, pin, Date.from(java.time.Instant.parse("2030-01-01T00:00:00Z"))
        )
        assertTrue(result.reason, result.trusted)
        assertEquals("trusted_ca", result.reason)
    }

    @Test fun rejectsPrivateCaWhenFingerprintDoesNotMatch() {
        val certificate = testRootCa()
        val result = InfinityConnectCertificateTrust.verifyPrivateServerCa(certificate, "A".repeat(64))
        assertFalse(result.trusted)
        assertEquals("pin.mismatch", result.reason)
    }

    @Test fun rejectsPrivateCaBeforeItsValidityWindow() {
        val certificate = testRootCa()
        val pin = InfinityConnectCertificateTrust.sha256Fingerprint(certificate)
        val result = InfinityConnectCertificateTrust.verifyPrivateServerCa(certificate, pin, Date(0))
        assertFalse(result.trusted)
        assertEquals("certificate.expired_or_not_yet_valid", result.reason)
    }

    private fun testRootCa() = requireNotNull(
        InfinityConnectCertificateTrust.parseDer(Base64.getDecoder().decode(TEST_ROOT_CA_DER_BASE64))
    )

    companion object {
        // Public-only test fixture: self-signed RSA-2048 CA, CA:TRUE, keyCertSign+cRLSign, SHA-256.
        private const val TEST_ROOT_CA_DER_BASE64 =
            "MIIDRDCCAiygAwIBAgIUM42HokV2EvbE/1adBS+NsqMSny4wDQYJKoZIhvcNAQELBQAwKDEmMCQGA1UEAwwdSU5GSU5JVFkgQ09OTkVDVCBUZXN0IFJvb3QgQ0EwHhcNMjYxMTI5MTQ1NTU2WhcNMzYxMTI2MTQ1NTU2WjAoMSYwJAYDVQQDDB1JTkZJTklUWSBDT05ORUNUIFRlc3QgUm9vdCBDQTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAM7MBp3XzXP5ru8itqX0sTrGc+pCO8aPPN30P+bJSgxQVr5y16Nd+jUOMv0TYdBRkYHtSkf4LegOsrPuzcDaaWrKq47LP6M0jecKAUTcybORjfI7qV29Z7kXMKQ9xJzIXZUHtG+zKzF95Elj8epUVrYK2Nt0wWi2ISMiK4bFQ+7JjwHd1fbcWyjEND5luzVTj+axGRvvcu2Jd2zOOWmrvxRfTea3s7yNGKWUx31wSZAIDqGAV5ePDrsKkrt4YuH7fOqJvTQjhMNmp6tOZ3nhK3kktzbzWVI7i6H+fkY7VaGStgwTZ55jDA6xPim0YB/04tTTSJ2BRDvucMliJz1YvyUCAwEAAaNmMGQwHQYDVR0OBBYEFKz47qGOAf7gUwblM1f5PHesuc9PMB8GA1UdIwQYMBaAFKz47qGOAf7gUwblM1f5PHesuc9PMBIGA1UdEwEB/wQIMAYBAf8CAQEwDgYDVR0PAQH/BAQDAgEGMA0GCSqGSIb3DQEBCwUAA4IBAQCh667e5lo3fIousDSNFORZWT36K9VCbBCZlcwsRHCNTVzuA/0ETyQv2WuzgqD+Nd2TSdMN0pKM2XwDj7hmQuDPm70x1BG0oKbD9BT7SivG4kUGWG6oPPhwldROrAliPkO76EsK8BFY2jOmwCbiwUrLuXteIUu3wz03WKnvBFC/jyxo+9pnZE2Cbio5+pkzll93vSyCAUgBAMABN2DeuE2VuCl18x2kb4s3FHraAbT+Cqg1zesIVCSMAIgH7MYSgfO7Hx7tDptwvKg6f20yV+AAKPxm8SyhFa7tw7cYb/c8Tql9iabgqnWqBdWY2nYtqhukvcAsQILdaauQ8M4/rwYg"
    }
}
