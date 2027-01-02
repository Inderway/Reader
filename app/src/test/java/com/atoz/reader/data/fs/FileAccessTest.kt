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
    fun listsDirectoriesAndBookFilesOnly() {
        val dir = Files.createTempDirectory("reader-dir").toFile()
        try {
            File(dir, "b.txt").writeText("b")
            File(dir, "A.TXT").writeText("a")
            File(dir, "C.epub").writeText("c")
            File(dir, "note.md").writeText("md")
            File(dir, "sub").mkdir()
            File(dir, "sub/inside.txt").writeText("x")

            val listing = FileAccess.listDirectory(dir)!!
            assertEquals(
                listOf("a.txt", "b.txt", "c.epub").map { it.uppercase() }.sorted(),
                listing.bookFiles.map { it.name.uppercase() }.sorted(),
            )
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
    fun identifiesTxtAndEpubFiles() {
        val dir = Files.createTempDirectory("reader-txt").toFile()
        try {
            val txt = File(dir, "book.TXT").apply { writeText("x") }
            val epub = File(dir, "book.EPUB").apply { writeText("x") }
            val md = File(dir, "book.md").apply { writeText("x") }
            assertTrue(FileAccess.isTxtFile(txt))
            assertFalse(FileAccess.isTxtFile(epub))
            assertFalse(FileAccess.isTxtFile(md))
            assertTrue(FileAccess.isEpubFile(epub))
            assertFalse(FileAccess.isEpubFile(txt))
            assertTrue(FileAccess.isBookFile(txt))
            assertTrue(FileAccess.isBookFile(epub))
            assertFalse(FileAccess.isBookFile(md))
            assertTrue(FileAccess.isReadableFile(txt))
            assertFalse(FileAccess.isReadableFile(File(dir, "missing.txt")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
