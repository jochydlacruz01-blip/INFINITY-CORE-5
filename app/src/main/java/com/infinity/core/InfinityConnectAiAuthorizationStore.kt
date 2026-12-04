package com.infinity.core

import androidx.compose.runtime.mutableStateOf

/**
 * Process-only handoff from CONNECT to the desktop AI surface.
 * The bearer token is intentionally never written to preferences, files, or saved state.
 */
internal object InfinityConnectAiAuthorizationStore {
    val authorization = mutableStateOf<InfinityConnectRemoteAuthorization?>(null)

    fun update(value: InfinityConnectRemoteAuthorization?) {
        authorization.value = value
    }
}