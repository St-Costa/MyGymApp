package com.mygymapp.data.util

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AtomicRenameTest {
    @Test fun `failed replacement never deletes the original`() {
        val root = Files.createTempDirectory("rename-test").toFile()
        val old = File(root, "old.md").apply { writeText("last good copy") }
        val invalidParent = File(root, "not-a-directory").apply { writeText("file") }
        try {
            AtomicFiles.writeRenamedText(File(invalidParent, "new.md"), "new", old)
            fail("Expected a write failure")
        } catch (_: java.io.IOException) { }
        assertEquals("last good copy", old.readText())
    }

    @Test fun `successful replacement retires the old path after committing`() {
        val root = Files.createTempDirectory("rename-test").toFile()
        val old = File(root, "old.md").apply { writeText("old") }
        val replacement = File(root, "new.md")
        AtomicFiles.writeRenamedText(replacement, "new", old)
        assertEquals("new", replacement.readText())
        assertFalse(old.exists())
    }
}
