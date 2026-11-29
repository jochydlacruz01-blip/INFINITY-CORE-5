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

    @Test fun rejectsServerLeafCertificateWhenImportedAsPrivateCa() {
        val certificate = testServerLeaf()
        val pin = InfinityConnectCertificateTrust.sha256Fingerprint(certificate)
        val result = InfinityConnectCertificateTrust.verifyPrivateServerCa(certificate, pin)
        assertFalse(result.trusted)
        assertEquals("ca.basic_constraints.required", result.reason)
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

    @Test fun acceptsServerChainValidatedByExplicitPrivateCaAndLeafPin() {
        val root = testRootCa()
        val leaf = testServerLeaf()
        val pin = InfinityConnectCertificateTrust.sha256Fingerprint(leaf)
        val manager = InfinityConnectMtlsTransport.PinnedServerTrustManager(pin, root)
        manager.checkServerTrusted(arrayOf(leaf, root), "RSA")
    }

    @Test fun rejectsPrivateCaChainWhenLeafPinDoesNotMatch() {
        val root = testRootCa()
        val leaf = testServerLeaf()
        val manager = InfinityConnectMtlsTransport.PinnedServerTrustManager("A".repeat(64), root)
        val result = runCatching { manager.checkServerTrusted(arrayOf(leaf, root), "RSA") }
        assertTrue("A valid PKIX chain with the wrong leaf pin must be rejected.", result.isFailure)
    }

    @Test fun rejectsPrivateCaChainWhenNoExplicitCaWasImported() {
        val leaf = testServerLeaf()
        val manager = InfinityConnectMtlsTransport.PinnedServerTrustManager(
            InfinityConnectCertificateTrust.sha256Fingerprint(leaf), null
        )
        val result = runCatching { manager.checkServerTrusted(arrayOf(leaf), "RSA") }
        assertTrue("An untrusted private CA must not be accepted.", result.isFailure)
    }

    private fun testRootCa() = requireNotNull(
        InfinityConnectCertificateTrust.parseDer(Base64.getDecoder().decode(TEST_ROOT_CA_DER_BASE64))
    )

    private fun testServerLeaf() = requireNotNull(
        InfinityConnectCertificateTrust.parseDer(Base64.getDecoder().decode(TEST_SERVER_LEAF_DER_BASE64))
    )

    companion object {
        // Public-only test fixture: self-signed RSA-2048 CA, CA:TRUE, keyCertSign+cRLSign, SHA-256.
        private const val TEST_ROOT_CA_DER_BASE64 =
            "MIIDPDCCAiSgAwIBAgICEAAwDQYJKoZIhvcNAQELBQAwLTErMCkGA1UEAwwiSU5GSU5JVFkgQ09OTkVDVCBVbml0IFRlc3QgUm9vdCBDQTAeFw0yMDAxMDEwMDAwMDBaFw0zNTEyMzEyMzU5NTlaMC0xKzApBgNVBAMMIklORklOSVRZIENPTk5FQ1QgVW5pdCBUZXN0IFJvb3QgQ0EwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDQeTp7OhY0KfF44ZFHhjWMfHhZAiED2t+AdSD1xIu2XQq8Khlz2sk9N6t2A3MijoadlMpLdbI/myBRZKwiJH0RbSfRY8k9p4LYUo+G4S7pglRH5cGqByyQ38z+KQdeweXzuvHzrF8y5+D7es7J1AOCHtulJTOBUnsBeNWxRhKm+hAm57jgO6ggiLWyptXoGP3dFpqjLxzUx9imX94eYbJdMF+ejtVpiDSXUhH1UzMgIjbI6hT7UPtGdqyy5D1EJf1ZmMm9W8S/gA13ErXsXWHwzkhrmr/+JzXiaDoaGOclsLHXhGMBE3ZCyYiWYXTWEdWj3OtkNuDZqjKOmegckWJJAgMBAAGjZjBkMBIGA1UdEwEB/wQIMAYBAf8CAQEwDgYDVR0PAQH/BAQDAgEGMB0GA1UdDgQWBBRifiW2nnHC8bSaRAwIBckYK5B+eTAfBgNVHSMEGDAWgBRifiW2nnHC8bSaRAwIBckYK5B+eTANBgkqhkiG9w0BAQsFAAOCAQEALGrr8PPeEhU+gKDGTeHaNExvT8a4zMtpwDjSxP75Gj4uloTw8wceRaiFLwn76ohIWUUFpGEtqhzdcrWQeX93JY07teOK5uhOU/vRy4u6+Z2t4Hep+bIT2Qms4kjxX0G1rVh8t/qqJ46lZkUtNd1e8sIXSCj8WqzlF7n+RX8WsnTGwRqYAu0VyiVpKIdr8ATVDXtb2ImGtew5kl5T/brR5xbtMDq6Oanu3rK5qZg/0z+JVTbhSUGeMLzqOu404x4Ib7/8222ieaeQakMQqWolFFlc6E40mQ2j4EjcXdknV8uG6JKYnEWXiBx+09XvA9Oe3UtxakWitDP+V5K14ZtF7w=="

        private const val TEST_SERVER_LEAF_DER_BASE64 =
            "MIIDSDCCAjCgAwIBAgICEAEwDQYJKoZIhvcNAQELBQAwLTErMCkGA1UEAwwiSU5GSU5JVFkgQ09OTkVDVCBVbml0IFRlc3QgUm9vdCBDQTAeFw0yMDAxMDEwMDAwMDBaFw0zMDEyMzEyMzU5NTlaMBcxFTATBgNVBAMMDDE5Mi4xNjguMS4xMDCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAKZzg1PKBam8PzPtbrkc2cHsgFUU5dwKPoNJq6qtvZ/qkzXaDBDvz8TnoDu3gL5RJu7uUHZheR4azorp+ufZnyvbyHl3E96JrkCzMepLSsgqp79E5B8w7r9enqIn4ZD27mCvuBuORuyZgSUXtCmSwHy3Gq5EWv5t5Hw5r1JF3Q/deS4S3YMDE1dBIIct0xBLDggSrOPwAEsIUF2TyebJE2I8Z0OQQAA0Wg+guqcz/PXNtRi3gnvpELAPNya4ljSRO31R4NidDlGI1hKDSnKOlFFNCyLFbuJ6JBCHUBwpTFbYC0MGt+o/P6+P7NeOM7tTSvs3IlillB0mLqdX7FjssjMCAwEAAaOBhzCBhDAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIFoDATBgNVHSUEDDAKBggrBgEFBQcDATAPBgNVHREECDAGhwTAqAEKMB0GA1UdDgQWBBQgaKI1Dk7GYFwIfFyHangLW00+ezAfBgNVHSMEGDAWgBRifiW2nnHC8bSaRAwIBckYK5B+eTANBgkqhkiG9w0BAQsFAAOCAQEAFeI2GULkzGK7NNE76tJJbCZlmRYTKZuoeSgnLD/oltlF82jMW3YBccfjOaM/5C0n+fX1Au/abquEJA9ztcYDVTfqG7fTm5N3mudYy6kH3PNgnk8MkJxWc4fMq5b3pJ5oktyD4NuLf49KylJtWc52KbIy40P8pstmqxHjIHWKot5CHCrdo7EEEw0lZqEbYe11ffSZg24T6gSYeP89c4SigzrdlskJeLEKRCirz7OHvoRsy45WKx/5zRSkFNjPvdt+CqnTk5DBT00OxnVe32OisFkvXjUUQYhfjWtkVshqe4A3OjwRcP0dCuZ3cSssGZ3m3f+PYNx1moheazoY4RDpIQ=="
    }
}
