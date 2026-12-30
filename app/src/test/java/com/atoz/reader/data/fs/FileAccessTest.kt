package com.atoz.reader.data.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileAccessTest {

    @Test
    fun listsDirectoriesAndTxtFilesOnly() {
        val dir = Files.createTempDirectory("reader-dir").toFile()
        try {
            File(dir, "b.txt").writeText("b")
            File(dir, "A.TXT").writeText("a")
            File(dir, "note.md").writeText("md")
            File(dir, "sub").mkdir()
            File(dir, "sub/inside.txt").writeText("x")

            val listing = FileAccess.listDirectory(dir)!!
            assertEquals(listOf("a.txt", "b.txt").map { it.uppercase() }, listing.txtFiles.map { it.name.uppercase() })
            assertEquals(1, listing.directories.size)
            assertEquals("sub", listing.directories.first().name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unreadableDirectoryReturnsNull() {
        assertNull(FileAccess.listDirectory(File("does-not-exist-reader-test")))
    }

    @Test
    fun titleStripsExtension() {
        assertEquals("三体", FileAccess.titleFromFile(File("三体.txt")))
        assertEquals("a.b", FileAccess.titleFromFile(File("a.b.txt")))
    }

    @Test
    fun identifiesTxtFiles() {
        val dir = Files.createTempDirectory("reader-txt").toFile()
        try {
            val txt = File(dir, "book.TXT").apply { writeText("x") }
            val md = File(dir, "book.md").apply { writeText("x") }
            assertTrue(FileAccess.isTxtFile(txt))
            assertFalse(FileAccess.isTxtFile(md))
            assertTrue(FileAccess.isReadableFile(txt))
            assertFalse(FileAccess.isReadableFile(File(dir, "missing.txt")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
