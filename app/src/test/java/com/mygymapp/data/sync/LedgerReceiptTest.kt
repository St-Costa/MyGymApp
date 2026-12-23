package com.mygymapp.data.sync

import com.mygymapp.data.repository.FileManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LedgerReceiptTest {
    private fun root() = Files.createTempDirectory("receipt-test").toFile()

    @Test fun `resetting an empty ledger preserves a readable empty map`() = runBlocking {
        val root = root()
        val ledger = SyncLedgerRepository(FileManager(root))
        ledger.resetAllToPending()
        assertTrue(ledger.getAll().isEmpty())
        assertFalse(File(root, "_sync").listFiles()!!.any { "corrupt" in it.name })
    }

    @Test fun `registered file recovery queues missing rows without resetting delivered content`() = runBlocking {
        val root = root()
        val ledger = SyncLedgerRepository(FileManager(root))
        val file = File(root, "session.md").apply { writeText("registered") }
        ledger.ensureQueued("12345678", "2026/12/session.md", file)
        assertTrue(ledger.markSent(ledger.getPending().single()))
        ledger.ensureQueued("12345678", "2026/12/session.md", file)
        assertTrue(ledger.getPending().isEmpty())
        file.writeText("updated")
        ledger.ensureQueued("12345678", "2026/12/session.md", file)
        assertEquals(ledger.hashOf(file), ledger.getPending().single().contentHash)
    }

    @Test fun `manual scan preserves receipts and queues changed readiness and scale`() = runBlocking {
        val root = root()
        val file = File(root, "entry.md").apply { writeText("v1") }
        val readiness = ReadinessLedgerRepository(FileManager(root))
        val scale = ScaleWeighInLedgerRepository(FileManager(root))
        readiness.ensureAllQueued(listOf(Triple("r1", "readiness/r1.md", file)))
        scale.ensureAllQueued(listOf(Triple("s1", "scale/s1.md", file)))
        assertTrue(readiness.markSent(readiness.getPending().single()))
        assertTrue(scale.markSent(scale.getPending().single()))
        readiness.ensureAllQueued(listOf(Triple("r1", "readiness/r1.md", file)))
        scale.ensureAllQueued(listOf(Triple("s1", "scale/s1.md", file)))
        assertTrue(readiness.getPending().isEmpty())
        assertTrue(scale.getPending().isEmpty())
        file.writeText("v2")
        readiness.ensureAllQueued(listOf(Triple("r1", "readiness/r1.md", file)))
        scale.ensureAllQueued(listOf(Triple("s1", "scale/s1.md", file)))
        assertEquals(readiness.hashOf(file), readiness.getPending().single().contentHash)
        assertEquals(scale.hashOf(file), scale.getPending().single().contentHash)
    }

    @Test fun `old upsert receipt cannot acknowledge an unsent delete`() = runBlocking {
        val ledger = RepoLedgerRepository(FileManager(root()))
        val path = "exercises/bench-ex-12345678.md"
        ledger.requeueIfChanged(path, "v1".toByteArray())
        val sent = ledger.getPending().single()
        ledger.markDeleted(path, sent.contentHash)
        assertFalse(ledger.markSent(sent))
        assertFalse(ledger.markFailed(sent, "late error"))
        val deletion = ledger.getPending().single()
        assertEquals(SyncStatus.DELETED_PENDING, deletion.status)
        assertTrue(ledger.markSent(deletion))
        assertTrue(ledger.getPending().isEmpty())
    }

    @Test fun `ecg receipt retains raw hash for later server verification`() = runBlocking {
        val ledger = EcgSyncLedgerRepository(FileManager(root()))
        ledger.enqueue("e1", "ecg/e1.ecg", "raw".toByteArray())
        val pending = ledger.getPending().single()
        assertTrue(ledger.markSent(pending, "sha256:compressed", "sha256:raw"))
        assertEquals("sha256:raw", ledger.getAll().single().rawContentHash)
    }

    @Test fun `manual ECG scan preserves active receipts and confirmed unchanged data`() = runBlocking {
        val ledger = EcgSyncLedgerRepository(FileManager(root()))
        val raw = "recording".toByteArray()
        ledger.ensureQueued("e1", "ecg/e1.ecg", raw)
        val inFlight = ledger.getPending().single()
        ledger.ensureQueued("e1", "ecg/e1.ecg", raw)
        assertTrue(ledger.markSent(inFlight, "sha256:compressed", ledger.hashOf(raw)))
        ledger.ensureQueued("e1", "ecg/e1.ecg", raw)
        assertTrue(ledger.getPending().isEmpty())
    }

    @Test fun `old delete receipt cannot acknowledge a recreated file`() = runBlocking {
        val ledger = RepoLedgerRepository(FileManager(root()))
        val path = "routines/bench-rt-12345678.md"
        ledger.markDeleted(path, "sha256:old")
        val sent = ledger.getPending().single()
        ledger.requeueIfChanged(path, "recreated".toByteArray())
        assertFalse(ledger.markSent(sent))
        assertEquals("upsert", ledger.getPending().single().op)
    }

    @Test fun `old session receipt leaves newer bytes pending`() = runBlocking {
        val root = root()
        val ledger = SyncLedgerRepository(FileManager(root))
        val file = File(root, "session.md").apply { writeText("v1") }
        ledger.enqueue("12345678", "2026/12/session.md", file)
        val sent = ledger.getPending().single()
        file.writeText("v2")
        ledger.requeueIfChanged(sent.sessionId, file)
        assertFalse(ledger.markSent(sent))
        assertFalse(ledger.markFailed(sent, "late error"))
        val pending = ledger.getPending().single()
        assertEquals(ledger.hashOf(file), pending.contentHash)
        assertTrue(ledger.markSent(pending))
    }

    @Test fun `editing a delivered file preserves the confirmed baseline across repeated scans`() = runBlocking {
        val root = root()
        val file = File(root, "record.md").apply { writeText("v1") }
        val sessions = SyncLedgerRepository(FileManager(root))
        val readiness = ReadinessLedgerRepository(FileManager(root))
        val scale = ScaleWeighInLedgerRepository(FileManager(root))
        sessions.ensureQueued("s1", "2026/12/s1.md", file)
        readiness.ensureQueued("r1", "readiness/r1.md", file)
        scale.ensureQueued("w1", "2026/12/w1.md", file)
        val originalHash = sessions.hashOf(file)
        assertTrue(sessions.markSent(sessions.getPending().single()))
        assertTrue(readiness.markSent(readiness.getPending().single()))
        assertTrue(scale.markSent(scale.getPending().single()))
        file.writeText("v2")
        sessions.ensureQueued("s1", "2026/12/s1.md", file)
        readiness.ensureQueued("r1", "readiness/r1.md", file)
        scale.ensureQueued("w1", "2026/12/w1.md", file)
        assertEquals(originalHash, sessions.getPending().single().lastSentHash)
        assertEquals(originalHash, readiness.getPending().single().lastSentHash)
        assertEquals(originalHash, scale.getPending().single().lastSentHash)
        file.writeText("v3")
        sessions.ensureQueued("s1", "2026/12/s1.md", file)
        assertEquals(originalHash, sessions.getPending().single().lastSentHash)
    }

    @Test fun `repo rescan keeps the last confirmed hash and an in-flight receipt`() = runBlocking {
        val ledger = RepoLedgerRepository(FileManager(root()))
        val path = "exercises/a.md"
        ledger.requeueIfChanged(path, "v1".toByteArray())
        assertTrue(ledger.markSent(ledger.getPending().single()))
        val baseline = ledger.getAll().single().contentHash
        ledger.requeueIfChanged(path, "v2".toByteArray())
        val inFlight = ledger.getPending().single()
        assertEquals(baseline, inFlight.lastSentHash)
        ledger.requeueIfChanged(path, "v2".toByteArray())
        assertTrue(ledger.markSent(inFlight))
    }

    @Test fun `missing repo file is not recorded as delivered and can be queued again`() = runBlocking {
        val ledger = RepoLedgerRepository(FileManager(root()))
        val path = "exercises/a.md"
        val bytes = "content".toByteArray()
        ledger.requeueIfChanged(path, bytes)
        assertTrue(ledger.markMissing(ledger.getPending().single()))
        assertEquals(SyncStatus.EXPIRED, ledger.getAll().single().status)
        assertEquals("", ledger.getAll().single().lastSentHash)
        ledger.requeueIfChanged(path, bytes)
        assertEquals(1, ledger.getPending().size)
    }

    @Test fun `a recovered session file can be queued after being marked missing`() = runBlocking {
        val root = root()
        val file = File(root, "record.md").apply { writeText("content") }
        val ledger = SyncLedgerRepository(FileManager(root))
        ledger.ensureQueued("s1", "2026/12/s1.md", file)
        ledger.markDead("s1", "missing", ledger.getPending().single())
        assertTrue(ledger.getPending().isEmpty())
        ledger.ensureQueued("s1", "2026/12/s1.md", file)
        assertEquals(1, ledger.getPending().size)
    }

    @Test fun `readiness scale and ECG also reject stale receipts`() = runBlocking {
        val root = root()
        val fm = FileManager(root)
        val file = File(root, "entry.md").apply { writeText("v1") }
        val readiness = ReadinessLedgerRepository(fm)
        val scale = ScaleWeighInLedgerRepository(fm)
        val ecg = EcgSyncLedgerRepository(fm)
        readiness.enqueue("r1", "readiness/r1.md", file)
        scale.enqueue("2026-12-12", "2026/12/2026-12-12.md", file)
        ecg.enqueue("e1", "ecg/e1.ecg", "v1".toByteArray())
        val oldReadiness = readiness.getPending().single()
        val oldScale = scale.getPending().single()
        val oldEcg = ecg.getPending().single()
        file.writeText("v2")
        readiness.enqueue("r1", oldReadiness.relPath, file)
        scale.enqueue(oldScale.sessionId, oldScale.relPath, file)
        ecg.enqueue("e1", oldEcg.relPath, "v2".toByteArray())
        assertFalse(readiness.markSent(oldReadiness))
        assertFalse(scale.markSent(oldScale))
        assertFalse(ecg.markSent(oldEcg))
        assertFalse(readiness.markFailed(oldReadiness, "old failure"))
        assertFalse(scale.markFailed(oldScale, "old failure"))
        assertFalse(ecg.markFailed(oldEcg, "old failure"))
        assertEquals(1, readiness.getPending().size)
        assertEquals(1, scale.getPending().size)
        assertEquals(1, ecg.getPending().size)
    }

    @Test fun `all five ledgers round trip backslashes quotes tabs and controls in errors`() = runBlocking {
        val root = root()
        val fm = FileManager(root)
        val file = File(root, "entry.md").apply { writeText("content") }
        val error = "HTTP 500: invalid C:\\oops \"quoted\"\t\u0001"
        val session = SyncLedgerRepository(fm)
        session.enqueue("a1", "2026/12/a1.md", file)
        session.markFailed(session.getPending().single(), error)
        assertEquals(error, session.getAll().single().lastError)
        val readiness = ReadinessLedgerRepository(fm)
        readiness.enqueue("r1", "readiness/r1.md", file)
        readiness.markFailed(readiness.getPending().single(), error)
        assertEquals(error, readiness.getAll().single().lastError)
        val scale = ScaleWeighInLedgerRepository(fm)
        scale.enqueue("2026-12-12", "2026/12/2026-12-12.md", file)
        scale.markFailed(scale.getPending().single(), error)
        assertEquals(error, scale.getAll().single().lastError)
        val ecg = EcgSyncLedgerRepository(fm)
        ecg.enqueue("e1", "ecg/e1.ecg", byteArrayOf(1))
        ecg.markFailed(ecg.getPending().single(), error)
        assertEquals(error, ecg.getPending().single().lastError)
        val repo = RepoLedgerRepository(fm)
        repo.requeueIfChanged("exercises/a.md", byteArrayOf(1))
        repo.markFailed(repo.getPending().single(), error)
        assertEquals(error, repo.getAll().single().lastError)
        assertFalse(File(root, "_sync").listFiles()!!.any { "corrupt" in it.name })
    }

    @Test fun `request snapshot stays immutable when source is replaced`() {
        val root = root()
        val source = File(root, "session.md").apply { writeText("v1") }
        lateinit var snapshot: File
        SyncUploadFiles(root).use { uploads ->
            snapshot = uploads.snapshot(source)
            source.writeText("v2")
            assertEquals("v1", snapshot.readText())
            assertEquals(source.name, snapshot.name)
        }
        assertFalse(snapshot.exists())
    }
}
