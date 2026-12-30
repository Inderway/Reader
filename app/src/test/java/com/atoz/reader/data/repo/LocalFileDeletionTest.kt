package com.atoz.reader.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalFileDeletionTest {

    @Test
    fun deletesExistingFilesAndSkipsMissingOnes() {
        val dir = Files.createTempDirectory("reader-delete-test").toFile()
        try {
            val a = File(dir, "a.txt").apply { writeText("A") }
            val b = File(dir, "b.txt").apply { writeText("B") }
            val missing = File(dir, "missing.txt")
            val failed = deleteLocalFiles(listOf(a.path, missing.path, b.path, a.path))
            assertTrue(failed.isEmpty())
            assertFalse(a.exists())
            assertFalse(b.exists())
            assertTrue(dir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun collectsPathsThatCannotBeDeleted() {
        val dir = Files.createTempDirectory("reader-delete-fail-test").toFile()
        try {
            val nonEmptyDir = File(dir, "keep").apply { mkdirs() }
            val child = File(nonEmptyDir, "child.txt").apply { writeText("x") }
            val ok = File(dir, "ok.txt").apply { writeText("ok") }
            val failed = deleteLocalFiles(listOf(ok.path, nonEmptyDir.path))
            assertEquals(listOf(nonEmptyDir.path), failed)
            assertFalse(ok.exists())
            assertTrue(child.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
