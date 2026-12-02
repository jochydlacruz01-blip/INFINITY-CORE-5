package com.infinity.core

/** Small screens always retain horizontal access to every dock action. */
internal fun infinityDockRequiresHorizontalScroll(
    viewportWidthDp: Float,
    userEnabled: Boolean
): Boolean = userEnabled || (viewportWidthDp.isFinite() && viewportWidthDp in 1f..<600f)
