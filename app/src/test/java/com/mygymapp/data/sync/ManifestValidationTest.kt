package com.mygymapp.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ManifestValidationTest {
    private val hash = "sha256:" + "a".repeat(64)

    @Test fun `valid fresh manifest retains the server paths and hashes`() {
        val entries = parseManifest("""{"fresh":true,"files":{"readiness/a.md":"$hash"}}""", true, 10)
        assertEquals(listOf(ManifestEntry("readiness/a.md", hash)), entries)
    }

    @Test fun `missing files is rejected rather than read as empty`() {
        assertThrows(IllegalArgumentException::class.java) { parseManifest("{}", false, 10) }
    }

    @Test fun `fresh verification cannot silently use an old server`() {
        assertThrows(IllegalArgumentException::class.java) { parseManifest("""{"files":{}}""", true, 10) }
    }

    @Test fun `malformed hashes and unsafe paths are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseManifest("""{"files":{"a.md":"bad"}}""", false, 10)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseManifest("""{"files":{"../a.md":"$hash"}}""", false, 10)
        }
    }

    @Test fun `manifest entry count is bounded`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseManifest("""{"files":{"a.md":"$hash"}}""", false, 0)
        }
    }

    @Test fun `duplicate file objects and paths are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseManifest("""{"files":{},"files":{}}""", false, 10)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseManifest("""{"files":{"a.md":"$hash","a.md":"$hash"}}""", false, 10)
        }
    }
}
