package com.mygymapp.data.sync

import java.io.File
import java.nio.file.Files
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

    @Test fun `ecg ledger cannot make verification read outside data root`() {
        val root = Files.createTempDirectory("backup-inventory").toFile()
        val row = EcgSyncLedgerEntry(sessionId = "../secret", relPath = "ecg/../secret.ecg")
        assertThrows(IllegalArgumentException::class.java) { collectBackupInventory(root, listOf(row)) }
    }
}
