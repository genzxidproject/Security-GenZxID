package com.example

import com.example.data.transfer.*
import org.junit.Assert.*
import org.junit.Test

class UploadConflictTest {
    private fun source(name: String, id: Int = 1) = UploadEntry("content://test/$id", name, "/site")
    private val index = source("index.html")
    private val remote = mapOf("/site" to mapOf("index.html" to "v1", "index (1).html" to "v2", "folder" to null, "link" to null))

    @Test fun keepBothSkipsExistingCopiesAndReservesLaterSelections() {
        val entries = listOf(index, source("index.html", 2), source("index (2).html", 3), source("folder", 4), source("link", 5))
        val choices = planUploads(entries, remote)
        assertEquals(listOf("index (3).html", "index (4).html", "index (2).html", "folder (1)", "link (1)"),
            choices.map { it.keep.name })
        assertTrue(choices.all { it.keep.replaceVersion == null })
        assertEquals(listOf(index.copy(replaceVersion = "v1")), choices.mapNotNull { it.replace })
        assertEquals(entries.size, choices.map { (it.replace ?: it.keep).name }.distinct().size)
    }

    @Test fun duplicateLocalNamesAndDotfilesCannotOverwriteEachOther() {
        val choices = planUploads(listOf(source(".env"), source(".env", 2), source(".env", 3)), remote)
        assertEquals(listOf(".env", ".env (1)", ".env (2)"), choices.map { it.keep.name })
        assertTrue(choices.all { it.replace == null })
        assertEquals("site.html", uploadName("folder\\site.html"))
        assertThrows(UploadException::class.java) { uploadName("..") }
    }

    @Test fun retryRequiresNewApprovalAndReselectionRetainsTheReviewedCopyName() {
        val failed = index.copy(state = UploadState.FAILED, bytes = 5, replaceVersion = "old")
        assertEquals(index, failed.forRetry())
        val reviewed = planUploads(listOf(failed), remote).single()
        assertEquals("v1", reviewed.replace?.replaceVersion)
        val picked = matchUploadSources(listOf(index), listOf(index.name), listOf(reviewed.keep.name))
        assertEquals(reviewed.keep, picked.single())
        assertEquals(reviewed.keep, planUploads(picked, remote).single().keep)
        assertThrows(UploadException::class.java) {
            matchUploadSources(listOf(index, index), listOf(index.name), listOf(reviewed.keep.name))
        }
    }
}
