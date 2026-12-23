package com.mygymapp.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupComparisonTest {
    @Test fun `only a missing server file is eligible for repair`() {
        assertEquals(BackupComparison.MISSING, compareBackupHash("local", null))
        assertEquals(BackupComparison.MATCH, compareBackupHash("local", "local"))
        assertEquals(BackupComparison.CONFLICT, compareBackupHash("local", "other"))
    }

    @Test fun `success requires every record category to match and no unrecoverable ecg`() {
        assertFalse(BackupVerifyReport(readinessLocal = 1).allGood)
        assertFalse(BackupVerifyReport(scaleLocal = 1).allGood)
        assertFalse(BackupVerifyReport(ecgLocal = 1).allGood)
        assertFalse(BackupVerifyReport(ecgUnverified = 1).allGood)
        assertFalse(BackupVerifyReport(otherLocal = 1).allGood)
        assertFalse(BackupVerifyReport(errors = listOf(
            BackupError(BackupErrorCategory.ECG, "missing", "no local copy"),
        )).allGood)
        assertTrue(BackupVerifyReport(readinessLocal = 1, readinessMatching = 1).allGood)
    }

    @Test fun `expired real ecg is checked while discarded ghost data is ignored`() {
        assertTrue(EcgSyncLedgerEntry(sessionId = "a", relPath = "ecg/a.ecg", status = SyncStatus.EXPIRED).isRelevantEcgReceipt())
        assertFalse(EcgSyncLedgerEntry(sessionId = "b", relPath = "ecg/b.ecg", status = SyncStatus.EXPIRED,
            lastError = "ghost session deleted at boot").isRelevantEcgReceipt())
    }
}
