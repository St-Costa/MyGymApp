package com.mygymapp.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupProblemsToNotifyTest {
    private val squat = BackupError(BackupErrorCategory.EXERCISE, "squat-ex-1.md", "Conflict")
    private val session = BackupError(BackupErrorCategory.SESSION, "2026-12-25_rt-1_a.md", "Conflict")

    @Test fun `files still queued for upload are not reported`() {
        assertEquals(
            listOf(session),
            backupProblemsToNotify(listOf(squat, session), queuedPaths = listOf("exercises/squat-ex-1.md")),
        )
    }

    @Test fun `everything is reported when nothing is queued`() {
        assertEquals(listOf(squat, session), backupProblemsToNotify(listOf(squat, session), emptyList()))
    }
}
