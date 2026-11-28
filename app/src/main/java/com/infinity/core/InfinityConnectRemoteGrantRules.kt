package com.infinity.core

import java.time.Instant
import java.util.UUID

/**
 * A persisted remote grant is displayable only after a fresh mTLS identity check,
 * and only while its opaque session token and server-issued expiry remain valid.
 * The token itself is kept exclusively in InfinityConnectCredentialVault.
 */
internal fun isInfinityConnectRemoteGrantActive(
    sessionId: String,
    token: String,
    expiresAtUtc: String,
    now: Instant = Instant.now()
): Boolean {
    val validSessionId = runCatching {
        UUID.fromString(sessionId).toString() == sessionId
    }.getOrDefault(false)
    if (!validSessionId || !token.matches(Regex("[A-Za-z0-9_-]{43}"))) return false
    val expiry = runCatching { Instant.parse(expiresAtUtc) }.getOrNull() ?: return false
    return expiry.isAfter(now)
}
