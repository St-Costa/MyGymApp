package com.mygymapp.data.sync

import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker

/**
 * The single rule every `…SyncWorker.doWork()` applies before draining its ledger, and the
 * one thing that decides whether a catalogue edit / measurement kicks an immediate upload.
 *
 * See `docs/SYNC.md` §1.5. Semantics of the "Sincronizzazione attiva" toggle
 * ([SyncConfigRepository.isEnabled]):
 *
 * | trigger                          | toggle OFF        | toggle ON |
 * |----------------------------------|-------------------|-----------|
 * | catalogue edit / readiness / weigh-in / loose ECG | queue only | upload now |
 * | **end of session** (`registerRoutine`)            | **upload all** (force) | upload all |
 * | app opened ([AppOpenSync])       | **no-op**         | runs |
 * | "Invia" / "Verifica backup" | runs (force) | runs |
 *
 * `isConfigured()` (URL + token present) is the hard precondition — nothing ever leaves the
 * phone without it, regardless of the toggle or [force].
 *
 * [force] is carried on the WorkManager `inputData` of the one-off request: `true` only when
 * the run was asked for by an explicit, user-meaningful action (session finalize, a manual
 * "send everything" button). The app-open pass never sets it.
 */
fun shouldSyncRun(configured: Boolean, enabled: Boolean, force: Boolean): Boolean =
    configured && (enabled || force)

/** WorkManager inputData key for the [shouldSyncRun] `force` flag. */
const val SYNC_FORCE_KEY = "force"

/** [restart] replaces a run stuck in backoff after the system stopped it ([InterruptedSendRestarter]). */
internal fun sendWorkPolicy(force: Boolean, restart: Boolean): ExistingWorkPolicy = when {
    restart -> ExistingWorkPolicy.REPLACE
    force -> ExistingWorkPolicy.APPEND_OR_REPLACE
    else -> ExistingWorkPolicy.KEEP
}

/** 30s + 1 + 2 + 4 + 8 minutes of exponential backoff. */
private const val MAX_SEND_RETRIES = 5

internal fun shouldRetrySend(runAttemptCount: Int): Boolean = runAttemptCount < MAX_SEND_RETRIES

/**
 * Bounded retry for the sync workers: rides out a short outage, then stops waking the phone.
 * The ledger entry stays queued and [AppOpenSync] sends it the next time the app is opened.
 */
internal fun CoroutineWorker.retryOrWaitForNextOpen(): ListenableWorker.Result =
    if (shouldRetrySend(runAttemptCount)) ListenableWorker.Result.retry() else ListenableWorker.Result.failure()
