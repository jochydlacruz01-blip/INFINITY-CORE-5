package com.infinity.core

import org.junit.Assert.*
import org.junit.Test

class InfinityConnectReconnectPolicyTest {
    @Test fun transientFailuresRetryWithBoundedBackoff() {
        val expected = listOf(1000L, 2000L, 4000L, 8000L, 16000L)
        expected.forEachIndexed { index, delay ->
            val decision = InfinityConnectReconnectPolicy.decide(index, InfinityConnectFailureKind.TIMEOUT)
            assertTrue(decision.retry)
            assertEquals(delay, decision.delayMillis)
        }
        assertFalse(InfinityConnectReconnectPolicy.decide(5, InfinityConnectFailureKind.NETWORK).retry)
    }

    @Test fun permanentFailuresNeverRetry() {
        listOf(
            InfinityConnectFailureKind.AUTHENTICATION,
            InfinityConnectFailureKind.INVALID_CONFIGURATION,
            InfinityConnectFailureKind.USER_CANCELLED
        ).forEach {
            assertFalse(InfinityConnectReconnectPolicy.decide(0, it).retry)
        }
    }

    @Test fun extremeAttemptCounterDoesNotOverflowOrCrash() {
        val decision = InfinityConnectReconnectPolicy.decide(
            Int.MAX_VALUE,
            InfinityConnectFailureKind.NETWORK
        )
        assertFalse(decision.retry)
        assertEquals(Int.MAX_VALUE, decision.attempt)
        assertEquals(0L, decision.delayMillis)
    }

    @Test fun maxAttemptsCanDisableRetry() {
        assertFalse(
            InfinityConnectReconnectPolicy.decide(
                0,
                InfinityConnectFailureKind.SERVER,
                0
            ).retry
        )
    }

    @Test fun httpAuthenticationFailuresAreNeverRetried() {
        assertEquals(
            InfinityConnectFailureKind.AUTHENTICATION,
            InfinityConnectReconnectPolicy.classify(InfinityConnectHttpStatusException(401))
        )
        assertEquals(
            InfinityConnectFailureKind.AUTHENTICATION,
            InfinityConnectReconnectPolicy.classify(InfinityConnectHttpStatusException(403))
        )
    }

    @Test fun transientHttpFailuresUseBoundedRetryKinds() {
        assertEquals(
            InfinityConnectFailureKind.TIMEOUT,
            InfinityConnectReconnectPolicy.classify(InfinityConnectHttpStatusException(429))
        )
        assertEquals(
            InfinityConnectFailureKind.SERVER,
            InfinityConnectReconnectPolicy.classify(InfinityConnectHttpStatusException(503))
        )
    }

    @Test fun tlsAndInvalidConfigurationFailuresAreNotRetried() {
        assertEquals(
            InfinityConnectFailureKind.AUTHENTICATION,
            InfinityConnectReconnectPolicy.classify(javax.net.ssl.SSLHandshakeException("pin mismatch"))
        )
        assertEquals(
            InfinityConnectFailureKind.INVALID_CONFIGURATION,
            InfinityConnectReconnectPolicy.classify(IllegalArgumentException("invalid endpoint"))
        )
    }

    @Test fun networkTimeoutAndCancellationAreClassifiedSeparately() {
        assertEquals(
            InfinityConnectFailureKind.TIMEOUT,
            InfinityConnectReconnectPolicy.classify(java.net.SocketTimeoutException("timeout"))
        )
        assertEquals(
            InfinityConnectFailureKind.NETWORK,
            InfinityConnectReconnectPolicy.classify(java.io.IOException("network unavailable"))
        )
        assertEquals(
            InfinityConnectFailureKind.USER_CANCELLED,
            InfinityConnectReconnectPolicy.classify(kotlinx.coroutines.CancellationException("cancelled"))
        )
    }
}
