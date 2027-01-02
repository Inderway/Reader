package com.atoz.reader.domain.shelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParentFolderNamingTest {

    @Test
    fun nestedDirectoryUnderPrimaryStorageUsesDirectParentName() {
        assertEquals(
            "噬血狂袭",
            ParentFolderNaming.shelfFolderNameFor("/storage/emulated/0/Books/噬血狂袭/第一卷.txt"),
        )
        assertEquals(
            "噬血狂袭",
            ParentFolderNaming.shelfFolderNameFor("/storage/emulated/0/Download/噬血狂袭/第一卷.txt"),
        )
    }

    @Test
    fun primaryStorageRootsReturnNull() {
        assertNull(ParentFolderNaming.shelfFolderNameFor("/storage/emulated/0/第一卷.txt"))
        assertNull(ParentFolderNaming.shelfFolderNameFor("/storage/emulated/1/第一卷.txt"))
    }

    @Test
    fun removableVolumeRootReturnsNullButItsSubdirectoryUsesFolderName() {
        assertNull(ParentFolderNaming.shelfFolderNameFor("/storage/ABCD-1234/第一卷.txt"))
        assertEquals(
            "Books",
            ParentFolderNaming.shelfFolderNameFor("/storage/ABCD-1234/Books/第一卷.txt"),
        )
    }

    @Test
    fun singleSegmentAndFilesystemRootsReturnNull() {
        assertNull(ParentFolderNaming.shelfFolderNameFor("/sdcard/第一卷.txt"))
        assertNull(ParentFolderNaming.shelfFolderNameFor("/data/第一卷.txt"))
        assertNull(ParentFolderNaming.shelfFolderNameFor("/第一卷.txt"))
    }

    @Test
    fun relativePathReturnsNull() {
        assertNull(ParentFolderNaming.shelfFolderNameFor("第一卷.txt"))
        assertNull(ParentFolderNaming.shelfFolderNameFor("Books/噬血狂袭/第一卷.txt"))
    }

    @Test
    fun customStorageRootMatchReturnsNullRegardlessOfSurroundingSlashes() {
        val path = "/storage/emulated/0/Download/Books/第一卷.txt"
        assertNull(ParentFolderNaming.shelfFolderNameFor(path, setOf("/storage/emulated/0/Download/Books")))
        assertNull(ParentFolderNaming.shelfFolderNameFor(path, setOf("/storage/emulated/0/Download/Books/")))
        assertNull(ParentFolderNaming.shelfFolderNameFor(path, setOf("storage/emulated/0/Download/Books")))
    }

    @Test
    fun customStorageRootDoesNotSuppressItsSubdirectories() {
        assertEquals(
            "噬血狂袭",
            ParentFolderNaming.shelfFolderNameFor(
                "/storage/emulated/0/Download/噬血狂袭/第一卷.txt",
                setOf("/storage/emulated/0/Download"),
            ),
        )
    }

    @Test
    fun blankParentDirectoryNameReturnsNull() {
        assertNull(ParentFolderNaming.shelfFolderNameFor("/storage/emulated/0/Books/   /第一卷.txt"))
    }
}
