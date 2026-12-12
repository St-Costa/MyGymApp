package com.mygymapp.data.sync

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class RestoreBatchTest {
    private val bytes = "saved content".toByteArray()
    private val hash = "sha256:" + MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
    private val wanted = listOf(ManifestEntry("exercises/a.md", hash), ManifestEntry("routines/b.md", hash))

    @Test fun `large restore applies batches before fetching more files`() = kotlinx.coroutines.runBlocking {
        val all = (1..1001).map { ManifestEntry("exercises/$it.md", hash) }
        var fetches = 0
        var applied = 0
        val counts = restoreInBatches(all, fetch = { paths ->
            assertEquals(fetches * 500, applied)
            fetches++
            RestoreResult.Files(paths.map { BatchFile(it, bytes, hash) })
        }, apply = { files, failures ->
            applied += files.size
            RestoreCounts(exercises = files.size, failed = failures)
        })
        assertEquals(3, fetches)
        assertEquals(1001, counts.exercises)
        assertEquals(0, counts.failed)
    }

    @Test fun `resource limit splits the batch and retains every successful file`() = kotlinx.coroutines.runBlocking {
        val all = (1..5).map { ManifestEntry("exercises/$it.md", hash) }
        var fetches = 0
        val counts = restoreInBatches(all, fetch = { paths ->
            fetches++
            if (paths.size > 2) RestoreResult.Failure("budget", splitToFit = true)
            else RestoreResult.Files(paths.map { BatchFile(it, bytes, hash) })
        }, apply = { files, failures -> RestoreCounts(other = files.size, failed = failures) })
        assertEquals(5, fetches)
        assertEquals(5, counts.other)
        assertEquals(0, counts.failed)
    }

    @Test fun `network failures are counted without recursively retrying every file`() = kotlinx.coroutines.runBlocking {
        var fetches = 0
        val counts = restoreInBatches(wanted, fetch = {
            fetches++
            RestoreResult.Failure("network down")
        }, apply = { files, failures -> RestoreCounts(other = files.size, failed = failures) })
        assertEquals(1, fetches)
        assertEquals(2, counts.failed)
    }

    @Test fun `an individually oversized file fails explicitly without infinite splitting`() = kotlinx.coroutines.runBlocking {
        val counts = restoreInBatches(wanted.take(1), fetch = {
            RestoreResult.Failure("too big", splitToFit = true)
        }, apply = { files, failures -> RestoreCounts(other = files.size, failed = failures) })
        assertEquals(1, counts.failed)
    }

    @Test fun `HTTP part reader stops before retaining bytes beyond the budget`() {
        val input = java.io.ByteArrayInputStream(ByteArray(100))
        try {
            readRestoreBytes(input, 3)
            fail("Expected a read limit")
        } catch (_: RestoreLimitException) { }
        assertEquals(96, input.available())
        assertEquals(0, readRestoreBytes(java.io.ByteArrayInputStream(byteArrayOf()), 0).size)
    }

    @Test fun `failed download counts every requested file as failed`() {
        val batch = validateRestoreBatch(wanted, RestoreResult.Failure("HTTP 500"))
        assertEquals(2, batch.failed)
        assertTrue(batch.files.isEmpty())
    }

    @Test fun `truncated response retains success and counts shortfall`() {
        val batch = validateRestoreBatch(wanted, RestoreResult.Files(listOf(BatchFile(wanted[0].relPath, bytes, hash))))
        assertEquals(1, batch.failed)
        assertEquals(wanted[0].relPath, batch.files.single().first)
    }

    @Test fun `wrong bytes absent duplicated and unrequested files cannot count as success`() {
        for (response in listOf(
            listOf(BatchFile(wanted[0].relPath, byteArrayOf(0), hash)),
            listOf(BatchFile(wanted[0].relPath, null, null)),
            List(2) { BatchFile(wanted[0].relPath, bytes, hash) },
            listOf(BatchFile("exercises/unrequested.md", bytes, hash)),
        )) {
            assertEquals(2, validateRestoreBatch(wanted, RestoreResult.Files(response)).failed)
        }
    }
}
