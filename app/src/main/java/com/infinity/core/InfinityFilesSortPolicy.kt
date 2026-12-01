package com.infinity.core

internal enum class InfinityFilesSortMode(val label: String) {
    NAME("Nombre"),
    SIZE("Tamaño"),
    RECENT("Más recientes"),
    TYPE("Tipo")
}

internal data class InfinityFileSortEntry(
    val documentId: String,
    val name: String,
    val mimeType: String?,
    val size: Long,
    val lastModified: Long
) {
    val isDirectory: Boolean
        get() = mimeType == "vnd.android.document/directory"
}

internal fun infinitySortFiles(
    entries: List<InfinityFileSortEntry>,
    mode: InfinityFilesSortMode
): List<InfinityFileSortEntry> {
    val directories = entries.filter { it.isDirectory }
    val files = entries.filterNot { it.isDirectory }
    val sortedDirectories = directories.sortedBy { it.name.lowercase() }
    val sortedFiles = when (mode) {
        InfinityFilesSortMode.NAME -> files.sortedBy { it.name.lowercase() }
        InfinityFilesSortMode.SIZE -> files.sortedWith(
            compareByDescending<InfinityFileSortEntry> { it.size.coerceAtLeast(0L) }
                .thenBy { it.name.lowercase() }
        )
        InfinityFilesSortMode.RECENT -> files.sortedWith(
            compareByDescending<InfinityFileSortEntry> { it.lastModified.coerceAtLeast(0L) }
                .thenBy { it.name.lowercase() }
        )
        InfinityFilesSortMode.TYPE -> files.sortedWith(
            compareBy<InfinityFileSortEntry> { it.mimeType.orEmpty().lowercase() }
                .thenBy { it.name.lowercase() }
        )
    }
    return sortedDirectories + sortedFiles
}
