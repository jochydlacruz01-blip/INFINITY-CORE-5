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
            "MIIDTjCCAjagAwIBAgIUEehh3eoUi2vB51DdfSw/W0+KCVcwDQYJKoZIhvcNAQELBQAwLTErMCkGA1UEAwwiSU5GSU5JVFkgQ09OTkVDVCBVbml0IFRlc3QgUm9vdCBDQTAeFw0yNjExMjkxNTA1NTZaFw0zNjExMjYxNTA1NTZaMC0xKzApBgNVBAMMIklORklOSVRZIENPTk5FQ1QgVW5pdCBUZXN0IFJvb3QgQ0EwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQCMAB7oWpBwX9Cb99ymdg6EZSReuThr+KI4Mk5FP5Tlxnzxg5Oi/FYFPIEHiKdcDQJV/C1VoLmPA+7MHb1kXAvz5awR6ZQ99GJvz9GaVUS9PIJfQVMPhkFNZFrISWiE797/KbtwsnkEWjN3//jxYWEeED24K0H3rxLOFDVo4JJRV6n1d7bcCQvREwvWiWeTAqMO2qW9/o34BV2t2gJQFVkXoXBohKAXLhGm8U555oaHpsGz69dp5mQ6LnmuDuplYe4eXPEo6cR7mObctHsmTfXbdMmx9JpLXFz2R9bbjPOppM78HRO882zoeayhXFmGr6L+RPCVjGoOHLFNlVe94GwvAgMBAAGjZjBkMBIGA1UdEwEB/wQIMAYBAf8CAQEwDgYDVR0PAQH/BAQDAgEGMB0GA1UdDgQWBBR/Kbg2rob4tqQYuj3xkijpjCgbfDAfBgNVHSMEGDAWgBR/Kbg2rob4tqQYuj3xkijpjCgbfDANBgkqhkiG9w0BAQsFAAOCAQEAD2opmQoXonMBp8UmLwJwpFHqBjQxUaBXQ0+kC4Dctdt1IETJo+2X2JVHPK68/zSOlyWkC1JZN5hRhsuq9wHlLT690FvETdczVWvDKGJ1znnQcFwjxl0sp3C+lwhj7mkXRxfNDVRuz0u3z8bCWvzESIMwt/DctYyOCfCHB18p0q1tLD6ysCy/SNM8emrAuQjnIQ3TWflPdT9bcaBYMyUuI/TV3359Jizt4jc3W15mhfGrSOwnd8/lJxOBXp7UgmHUThXcmrbGDuL53XLRwNfQJdJEN3UEeRlpKlDaQvAG4XLB1L1m18n30AsWtdsDRNR1JoeIG/l6VjJ6K/n6eEN7YQ=="

        private const val TEST_SERVER_LEAF_DER_BASE64 =
            "MIIDWjCCAkKgAwIBAgIUHt0PmPLqmyZPCy5XHV9uaOLnjTwwDQYJKoZIhvcNAQELBQAwLTErMCkGA1UEAwwiSU5GSU5JVFkgQ09OTkVDVCBVbml0IFRlc3QgUm9vdCBDQTAeFw0yNjExMjkxNTA1NTZaFw0zMTExMjgxNTA1NTZaMBcxFTATBgNVBAMMDDE5Mi4xNjguMS4xMDCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALrWIywiZH+AEA12yRMNDoi3k1VvtnUOn5ozSLuYATItSH0LMXS+LCf9Xor/P6otVy4XZF3neZOUYtdaDeYgbZiI89Jt7ua+B51VLrzDf5F3ncWBs313Hl/EhVgGM84vAiyS4zfvl/OQebSI9/KRpyY3ePfClpmYa/a+vpL/bkGuHS6As03oMl2PTz6wLYC+OQIGFda7wL7P2k232rbujj5Ie1unLJtd2lADq5yyAASzZbOc8x9YlAFamMIW9HDm/bsP/n+knNPVLi22GGybISqpk1QMmPioAO81oC3rkzFnW97cp6wlxYRA+FiSvuoLstQ62yJd+Tv4PNHttqAsmLMCAwEAAaOBhzCBhDAMBgNVHRMBAf8EAjAAMA4GA1UdDwEB/wQEAwIFoDATBgNVHSUEDDAKBggrBgEFBQcDATAPBgNVHREECDAGhwTAqAEKMB0GA1UdDgQWBBSOSsT5+V+IHys+Zo1qIJD+h3YzxzAfBgNVHSMEGDAWgBR/Kbg2rob4tqQYuj3xkijpjCgbfDANBgkqhkiG9w0BAQsFAAOCAQEAY7pPx0XKtrFfgQ4HMrnKMAt0xDy2TuKCSbPTerZE9tpyETKh7G5cYc6NFA/zxHdaj9W60AXgmDRdN1q0WyN3qh+I9Fh4DHgbypCpOQnpkwRqP1xjA8KivFiVMEQHlkgd1ltlyAuEXMgjX0iastnwMI/VvULcVXCjcWAfqNebV/BySmy/kT7lnW7vw6urxwCeqqYoHYI+gIqo90hOdolsf6M384WHig/iQR64V8uXE+qsRPXwUVzUc/GhjxEQdVLIZUeOXbL6kVDp4VH3Iva9QZgkk784X+W32LMzW+T6B3YNP9Jq/uXKEEvhq0pNS2YHj+2rlBtFKV94VBSruUSMyA=="
    }
}
