package com.infinity.core

/**
 * In-memory handoff from a freshly verified Windows identity and its encrypted-vault
 * remote grant to the desktop console. The bearer token is never persisted in this model.
 */
internal data class InfinityConnectRemoteAuthorization(
    val companionHost: String,
    val companionPort: Int,
    val clientKeyAlias: String,
    val companionServerPin: String,
    val expectedWindowsDeviceId: String,
    val remoteSessionId: String,
    val remoteSessionToken: String,
    val remoteSessionExpiry: String
)
