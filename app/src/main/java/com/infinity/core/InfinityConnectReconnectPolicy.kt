package com.infinity.core

import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

/** Bounded retry decisions for transient remote-session failures. No networking is performed. */
enum class InfinityConnectFailureKind { NETWORK, TIMEOUT, SERVER, AUTHENTICATION, INVALID_CONFIGURATION, USER_CANCELLED }

data class InfinityConnectRetryDecision(val retry: Boolean, val delayMillis: Long, val attempt: Int)

object InfinityConnectReconnectPolicy {
    private val delays = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)

    fun classify(failure: Throwable): InfinityConnectFailureKind {
        val causes = generateSequence(failure) { it.cause }.take(8).toList()
        if (causes.any { it is CancellationException }) return InfinityConnectFailureKind.USER_CANCELLED

        val http = causes.filterIsInstance<InfinityConnectHttpStatusException>().firstOrNull()
        if (http != null) {
            return when (http.statusCode) {
                408, 425, 429 -> InfinityConnectFailureKind.TIMEOUT
                in 500..599 -> InfinityConnectFailureKind.SERVER
                401, 403 -> InfinityConnectFailureKind.AUTHENTICATION
                else -> InfinityConnectFailureKind.INVALID_CONFIGURATION
            }
        }
        if (causes.any { it is SSLException || it is CertificateException }) {
            return InfinityConnectFailureKind.AUTHENTICATION
        }
        if (causes.any { it is SocketTimeoutException }) return InfinityConnectFailureKind.TIMEOUT
        if (causes.any { it is IOException }) return InfinityConnectFailureKind.NETWORK
        return InfinityConnectFailureKind.INVALID_CONFIGURATION
    }

    fun decide(
        attempt: Int,
        failure: InfinityConnectFailureKind,
        maxAttempts: Int = 5
    ): InfinityConnectRetryDecision {
        require(attempt >= 0) { "Attempt cannot be negative." }
        require(maxAttempts in 0..10) { "Maximum attempts must be between 0 and 10." }

        val transient = failure in setOf(
            InfinityConnectFailureKind.NETWORK,
            InfinityConnectFailureKind.TIMEOUT,
            InfinityConnectFailureKind.SERVER
        )
        val next = if (attempt == Int.MAX_VALUE) Int.MAX_VALUE else attempt + 1
        val allowed = transient && next <= maxAttempts

        return InfinityConnectRetryDecision(
            retry = allowed,
            delayMillis = if (allowed) delays[(next - 1).coerceAtMost(delays.lastIndex)] else 0L,
            attempt = next
        )
    }
}
