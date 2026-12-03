package com.infinity.core

/**
 * Pure decision policy for replacing the persisted Storage Access Framework root.
 * The Android grant is released only after a replacement grant is durable and
 * only when no saved wallpaper still depends on the previous URI.
 */
internal data class InfinitySafRootGrantDecision(
    val persistSelectedRoot: Boolean,
    val releasePreviousRoot: Boolean
)

internal object InfinitySafRootGrantPolicy {
    fun evaluate(
        previousPersistedRoot: String?,
        selectedRoot: String,
        newGrantPersisted: Boolean,
        wallpaperUris: Set<String>
    ): InfinitySafRootGrantDecision {
        val persistSelectedRoot = newGrantPersisted
        val releasePreviousRoot =
            newGrantPersisted &&
                !previousPersistedRoot.isNullOrBlank() &&
                previousPersistedRoot != selectedRoot &&
                previousPersistedRoot !in wallpaperUris
        return InfinitySafRootGrantDecision(
            persistSelectedRoot = persistSelectedRoot,
            releasePreviousRoot = releasePreviousRoot
        )
    }
}
