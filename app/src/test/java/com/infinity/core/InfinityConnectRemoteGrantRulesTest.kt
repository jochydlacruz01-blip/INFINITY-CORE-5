package com.infinity.core

import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityConnectRemoteGrantRulesTest {
    private val now = Instant.parse("2026-11-28T12:00:00Z")
    private val sessionId = "6f8d1b8c-8a0e-4df1-a4c0-9b8b0c1f4c21"
    private val token = "A".repeat(43)

    @Test fun acceptsWellFormedUnexpiredGrant() {
        assertTrue(
            isInfinityConnectRemoteGrantActive(
                sessionId, token, "2026-11-28T12:10:00Z", now
            )
        )
    }

    @Test fun rejectsExpiredGrant() {
        assertFalse(
            isInfinityConnectRemoteGrantActive(
                sessionId, token, "2026-11-28T11:59:59Z", now
            )
        )
    }

    @Test fun rejectsMalformedSessionIdTokenAndExpiry() {
        assertFalse(isInfinityConnectRemoteGrantActive("not-a-guid", token, "2026-11-28T12:10:00Z", now))
        assertFalse(isInfinityConnectRemoteGrantActive(sessionId, "short", "2026-11-28T12:10:00Z", now))
        assertFalse(isInfinityConnectRemoteGrantActive(sessionId, token, "not-an-instant", now))
    }

    @Test fun pendingRevocationPreventsGrantRestoration() {
        assertFalse(
            isInfinityConnectRemoteGrantActive(
                sessionId, token, "2026-11-28T12:10:00Z", now,
                pendingRevocationSessionId = sessionId
            )
        )
    }

    @Test fun unrelatedPendingRevocationDoesNotBlockGrant() {
        assertTrue(
            isInfinityConnectRemoteGrantActive(
                sessionId, token, "2026-11-28T12:10:00Z", now,
                pendingRevocationSessionId = "different-session"
            )
        )
    }

    @Test fun rejectsGrantExpiringExactlyNow() {
        assertFalse(
            isInfinityConnectRemoteGrantActive(
                sessionId, token, "2026-11-28T12:00:00Z", now
            )
        )
    }
}
