package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityFilesSortPolicyTest {
    private val folder = InfinityFileSortEntry("d", "Z carpeta", "vnd.android.document/directory", -1, 0)
    private val smallPdf = InfinityFileSortEntry("p", "informe.pdf", "application/pdf", 100, 1000)
    private val largeTxt = InfinityFileSortEntry("t", "notas.txt", "text/plain", 900, 2000)
    private val recentPdf = InfinityFileSortEntry("r", "reciente.pdf", "application/pdf", 300, 5000)

    @Test
    fun directoriesStayFirstAndAlphabeticalForEveryMode() {
        val result = infinitySortFiles(listOf(recentPdf, folder, smallPdf, largeTxt), InfinityFilesSortMode.SIZE)
        assertEquals(listOf("Z carpeta", "notas.txt", "reciente.pdf", "informe.pdf"), result.map { it.name })
    }

    @Test
    fun sortsFilesByNameIgnoringCase() {
        val result = infinitySortFiles(listOf(recentPdf, smallPdf, largeTxt), InfinityFilesSortMode.NAME)
        assertEquals(listOf("informe.pdf", "notas.txt", "reciente.pdf"), result.map { it.name })
    }

    @Test
    fun sortsFilesBySizeDescendingAndUnknownSizesLast() {
        val unknown = smallPdf.copy(documentId = "u", name = "sin-tamano", size = -1)
        val result = infinitySortFiles(listOf(unknown, smallPdf, largeTxt), InfinityFilesSortMode.SIZE)
        assertEquals(listOf("notas.txt", "informe.pdf", "sin-tamano"), result.map { it.name })
    }

    @Test
    fun sortsFilesByLastModifiedDescending() {
        val result = infinitySortFiles(listOf(smallPdf, recentPdf, largeTxt), InfinityFilesSortMode.RECENT)
        assertEquals(listOf("reciente.pdf", "notas.txt", "informe.pdf"), result.map { it.name })
    }

    @Test
    fun sortsFilesByMimeTypeThenName() {
        val result = infinitySortFiles(listOf(largeTxt, recentPdf, smallPdf), InfinityFilesSortMode.TYPE)
        assertEquals(listOf("informe.pdf", "reciente.pdf", "notas.txt"), result.map { it.name })
    }
    @Test
    fun filtersOnlyFolders() {
        val result = infinityFilterFiles(
            listOf(folder, smallPdf, largeTxt),
            InfinityFilesTypeFilter.FOLDERS
        )
        assertEquals(listOf("Z carpeta"), result.map { it.name })
    }

    @Test
    fun filtersOnlyFiles() {
        val result = infinityFilterFiles(
            listOf(folder, smallPdf, largeTxt),
            InfinityFilesTypeFilter.FILES
        )
        assertEquals(listOf("informe.pdf", "notas.txt"), result.map { it.name })
    }

    @Test
    fun allFilterPreservesEveryEntry() {
        val entries = listOf(folder, smallPdf, largeTxt)
        assertEquals(entries, infinityFilterFiles(entries, InfinityFilesTypeFilter.ALL))
    }
}
