package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InfinityConnectOnlineEnrollmentTransportTest {
    private val requestId = "abcdefab-cdef-abcd-efab-cdefabcdefab"
    private val deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val csrSha256 = "A".repeat(64)

    @Test
    fun parsesWindowsSubmissionContract() {
        val result = InfinityConnectOnlineEnrollmentTransport.parseSubmissionFields(
            responseRequestId = requestId,
            responseDeviceId = deviceId,
            responseStatus = "pending",
            expectedRequestId = requestId,
            expectedDeviceId = deviceId
        )

        assertEquals(requestId, result.requestId)
        assertEquals(deviceId, result.androidDeviceId)
        assertEquals("pending", result.state)
    }

    @Test
    fun rejectsSubmissionForDifferentRequestOrDevice() {
        assertThrows(IllegalArgumentException::class.java) {
            InfinityConnectOnlineEnrollmentTransport.parseSubmissionFields(
                requestId, deviceId, "pending",
                "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", deviceId
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            InfinityConnectOnlineEnrollmentTransport.parseSubmissionFields(
                requestId, deviceId, "pending",
                requestId, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            InfinityConnectOnlineEnrollmentTransport.parseSubmissionFields(
                requestId, deviceId, "approved", requestId, deviceId
            )
        }
    }

    @Test
    fun parsesAllWindowsEnrollmentTerminalStatesIncludingExpired() {
        listOf("pending", "approved", "rejected", "expired").forEach { state ->
            val result = InfinityConnectOnlineEnrollmentTransport.parseStatusFields(
                requestId, deviceId, state, csrSha256, requestId, deviceId
            )
            assertEquals(state, result.state)
        }
    }

    @Test
    fun rejectsMismatchedIdentityAndMalformedCsrFingerprint() {
        assertThrows(IllegalArgumentException::class.java) {
            InfinityConnectOnlineEnrollmentTransport.parseStatusFields(
                requestId, deviceId, "pending", csrSha256, requestId,
                "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            InfinityConnectOnlineEnrollmentTransport.parseStatusFields(
                requestId, deviceId, "pending", "not-a-pin", requestId, deviceId
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            InfinityConnectOnlineEnrollmentTransport.parseStatusFields(
                requestId, deviceId, "unknown", csrSha256, requestId, deviceId
            )
        }
    }
}
