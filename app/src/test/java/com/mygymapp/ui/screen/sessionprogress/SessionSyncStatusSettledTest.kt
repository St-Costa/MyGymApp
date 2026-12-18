package com.mygymapp.ui.screen.sessionprogress

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The end-of-session backup check waits on [isSettled] before reading the server
 * manifest, so the just-finished session is counted after its upload, not before.
 */
class SessionSyncStatusSettledTest {

    @Test
    fun `in-flight states are not settled`() {
        assertFalse(SessionSyncStatus.CHECKING.isSettled())
        assertFalse(SessionSyncStatus.PENDING.isSettled())
    }

    @Test
    fun `final states and sync off are settled`() {
        assertTrue(SessionSyncStatus.SENT.isSettled())
        assertTrue(SessionSyncStatus.FAILED.isSettled())
        assertTrue(SessionSyncStatus.SYNC_OFF.isSettled())
    }
}
