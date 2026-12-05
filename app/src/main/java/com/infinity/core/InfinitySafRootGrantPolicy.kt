package com.infinity.core

/**
 * Pure decision policy for replacing the persisted Storage Access Framework root.
 * A previous grant is released only after the replacement is durable and no
 * workspace wallpaper still references the previous URI.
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
        val persistSelectedRoot = newGrantPersisted && selectedRoot.isNotBlank()
        val releasePreviousRoot =
            persistSelectedRoot &&
                !previousPersistedRoot.isNullOrBlank() &&
                previousPersistedRoot != selectedRoot &&
                previousPersistedRoot !in wallpaperUris
        return InfinitySafRootGrantDecision(
            persistSelectedRoot = persistSelectedRoot,
            releasePreviousRoot = releasePreviousRoot
        )
    }
}
