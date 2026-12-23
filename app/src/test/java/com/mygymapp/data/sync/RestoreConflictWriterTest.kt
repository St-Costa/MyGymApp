package com.mygymapp.data.sync

import com.mygymapp.data.util.AtomicFiles
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreConflictWriterTest {
    @Test fun `server restore preserves the previous local bytes`() {
        val root = Files.createTempDirectory("restore-conflict").toFile()
        val target = File(root, "file.md").apply { writeText("local") }
        val stash = File(root, "conflicts/file.md")
        val result = writeRestoredFileSafely(target, stash, "server".toByteArray())
        assertTrue(result.wrote)
        assertEquals("local", stash.readText())
        assertEquals("server", target.readText())
    }

    @Test fun `failed stash never destroys the local file`() {
        val root = Files.createTempDirectory("restore-conflict").toFile()
        val target = File(root, "file.md").apply { writeText("local") }
        val result = writeRestoredFileSafely(target, File(root, "stash"), "server".toByteArray()) { _, _ ->
            throw IOException("disk full")
        }
        assertFalse(result.wrote)
        assertEquals("local", target.readText())
    }

    @Test fun `local edit while stashing is not overwritten`() {
        val root = Files.createTempDirectory("restore-conflict").toFile()
        val target = File(root, "file.md").apply { writeText("local") }
        val stash = File(root, "stash")
        val result = writeRestoredFileSafely(target, stash, "server".toByteArray()) { path, bytes ->
            AtomicFiles.writeBytesAtomically(path, bytes)
            if (path == stash) target.writeText("new edit")
        }
        assertFalse(result.wrote)
        assertEquals("new edit", target.readText())
        assertEquals("local", stash.readText())
    }
}
