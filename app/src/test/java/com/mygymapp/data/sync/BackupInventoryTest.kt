package com.mygymapp.data.sync

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupInventoryTest {
    @Test fun `local roots map to server paths without derived history files`() {
        val root = Files.createTempDirectory("backup-inventory").toFile()
        fun create(path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("data") }
        create("exercises/_settings.md")
        create("routines/a.md")
        create("history/2026/12/workout_s1.md")
        create("history/_stats/derived.md")
        create("history/_absences.yaml")
        create("readiness/r1.md")
        create("scale/2026/12/2026-12-01.md")
        create("ecg/e1.ecg")
        val rows = listOf(EcgSyncLedgerEntry(sessionId = "e1", relPath = "ecg/e1.ecg"))
        val records = collectBackupInventory(root, rows).associate { it.relPath to it.type }
        assertEquals(BackupRecordType.EXERCISE, records["exercises/_settings.md"])
        assertEquals(BackupRecordType.SESSION, records["2026/12/workout_s1.md"])
        assertEquals(BackupRecordType.SCALE, records["2026/12/2026-12-01.md"])
        assertEquals(BackupRecordType.READINESS, records["readiness/r1.md"])
        assertEquals(BackupRecordType.ECG, records["ecg/e1.ecg"])
        assertEquals(BackupRecordType.OTHER, records["history/_absences.yaml"])
        assertFalse(records.containsKey("_stats/derived.md"))
    }

    @Test fun `a session still open is left to the end-of-session upload`() {
        val root = Files.createTempDirectory("backup-inventory").toFile()
        val today = LocalDate.of(2026, 12, 25)
        fun session(name: String, completedAt: String, rpe: Int?) =
            File(root, "history/2026/12/$name.md").apply { parentFile!!.mkdirs() }.writeText(
                "---\nid: \"x\"\ncompletedAt: \"$completedAt\"\n" + (rpe?.let { "sessionRpe: $it\n" } ?: "") + "---\n",
            )
        session("2026-12-25_rt-1_running", "", null)
        session("2026-12-24_rt-1_unregistered", "2026-12-24T23:59:00", null)
        session("2026-12-25_rt-1_registered", "2026-12-25T09:00:00", 6)
        session("2026-12-01_rt-1_legacy", "2026-12-01T09:00:00", null)

        val paths = collectBackupInventory(root, emptyList(), today).map { it.relPath }

        assertEquals(
            listOf("2026/12/2026-12-01_rt-1_legacy.md", "2026/12/2026-12-25_rt-1_registered.md"),
            paths,
        )
    }

    @Test fun `ecg ledger cannot make verification read outside data root`() {
        val root = Files.createTempDirectory("backup-inventory").toFile()
        val row = EcgSyncLedgerEntry(sessionId = "../secret", relPath = "ecg/../secret.ecg")
        assertThrows(IllegalArgumentException::class.java) { collectBackupInventory(root, listOf(row)) }
    }
}
