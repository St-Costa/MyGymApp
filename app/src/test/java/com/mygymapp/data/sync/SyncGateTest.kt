package com.mygymapp.data.sync

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "Sincronizzazione attiva" toggle semantics, docs/SYNC.md §1.5. One rule, all five
 * sync workers: a run drains its ledger iff the server is configured AND (the toggle is on
 * OR this run was explicitly forced — session finalize / a manual "send all" button).
 */
class SyncGateTest {

    @Test
    fun `only a send stopped by the system is restarted at once`() {
        val connectivityLost = WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY
        assertTrue(wasInterrupted(WorkInfo.State.ENQUEUED, connectivityLost))
        assertFalse("failed send keeps its backoff",
            wasInterrupted(WorkInfo.State.ENQUEUED, WorkInfo.STOP_REASON_NOT_STOPPED))
        assertFalse("already running again", wasInterrupted(WorkInfo.State.RUNNING, connectivityLost))
        assertFalse(wasInterrupted(WorkInfo.State.CANCELLED, connectivityLost))
        assertTrue(shouldRestartInterrupted(restartsSoFar = 2))
        assertFalse(shouldRestartInterrupted(restartsSoFar = 3))
    }

    @Test
    fun `restart replaces the run waiting in backoff`() {
        assertEquals(ExistingWorkPolicy.REPLACE, sendWorkPolicy(force = true, restart = true))
        assertEquals(ExistingWorkPolicy.REPLACE, sendWorkPolicy(force = false, restart = true))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, sendWorkPolicy(force = true, restart = false))
        assertEquals(ExistingWorkPolicy.KEEP, sendWorkPolicy(force = false, restart = false))
    }

    @Test
    fun `retries are bounded so an unreachable server stops waking the phone`() {
        assertTrue(shouldRetrySend(runAttemptCount = 0))
        assertTrue(shouldRetrySend(runAttemptCount = 4))
        assertFalse(shouldRetrySend(runAttemptCount = 5))
    }

    @Test
    fun `opening the app checks again only after the minimum interval`() {
        val now = 10 * OPEN_CHECK_MIN_INTERVAL_MS
        assertTrue(isOpenCheckDue(null, now))
        assertTrue(isOpenCheckDue(now - OPEN_CHECK_MIN_INTERVAL_MS, now))
        assertFalse(isOpenCheckDue(now - 1, now))
        assertTrue("clock moved back", isOpenCheckDue(now + 1, now))
    }

    @Test
    fun `nothing runs without a configured server`() {
        assertFalse(shouldSyncRun(configured = false, enabled = false, force = false))
        assertFalse(shouldSyncRun(configured = false, enabled = true, force = false))
        assertFalse(shouldSyncRun(configured = false, enabled = false, force = true))
        assertFalse("force cannot override a missing server URL/token",
            shouldSyncRun(configured = false, enabled = true, force = true))
    }

    @Test
    fun `toggle on runs regardless of force`() {
        assertTrue(shouldSyncRun(configured = true, enabled = true, force = false))
        assertTrue(shouldSyncRun(configured = true, enabled = true, force = true))
    }

    @Test
    fun `toggle off runs only when forced`() {
        assertFalse("periodic net / edit nudge is a no-op while the toggle is off",
            shouldSyncRun(configured = true, enabled = false, force = false))
        assertTrue("end-of-session / manual send forces past the toggle",
            shouldSyncRun(configured = true, enabled = false, force = true))
    }
}
