package com.mygymapp.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mygymapp.BuildConfig
import com.mygymapp.data.repository.WorkoutRepository
import com.mygymapp.data.util.AppLogger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Drains the sync ledger: for each PENDING/FAILED entry, re-reads the session file from
 * disk, verifies its hash still matches, and POSTs it to the configured server. See
 * `docs/SYNC.md` §1.3.
 *
 * Never performed inline from a ViewModel — always scheduled through [Scheduler] so a
 * flaky/absent server can never block session save or navigation (same discipline as the
 * `completionSaved`/`onCleared()` save patterns elsewhere in this codebase).
 *
 * Both `stored` and `duplicate` server responses count as success (idempotent receiver —
 * see `docs/SYNC.md` §2.2/§3.3). WorkManager retries for about 15 minutes; after that the
 * entry stays queued until the app is next opened ([AppOpenSync]).
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val ledger: SyncLedgerRepository,
    private val config: SyncConfigRepository,
    private val api: SyncApi,
    private val workoutRepository: WorkoutRepository,
    private val appLogger: AppLogger,
    private val healthProbe: SyncHealthProbe,
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "SyncWorker"
        private const val UNIQUE_EXPEDITED_NAME = "sync-expedited"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // See docs/SYNC.md §1.5 + [shouldSyncRun]. With "Sincronizzazione attiva" OFF, only a
        // forced run drains the queue: the app-open pass is a no-op, and a session that
        // finished while OFF is delivered only because registerRoutine() forces this run.
        // "Resync all" / "Verifica backup" also force. Queued entries are never lost — they
        // wait for the next forced run.
        val force = inputData.getBoolean(SYNC_FORCE_KEY, false)
        if (!shouldSyncRun(config.isConfigured(), config.isEnabled(), force)) {
            return@withContext Result.success()
        }
        val serverUrl = config.serverUrl()
        val token = config.bearerToken()

        val pending = ledger.getPending()
        if (pending.isEmpty()) return@withContext Result.success()

        val preflight = healthProbe.check(serverUrl, token)
        if (!preflight.available) return@withContext retryOrWaitForNextOpen()

        SyncUploadFiles(applicationContext.cacheDir).use { uploads ->
            var anyFailure = false
            for (entry in pending) {
                val session = try {
                    val sessionId = entry.sessionId
                    val date = entry.relPath.substringAfterLast('/').take(10)
                    workoutRepository.getSession(sessionId, LocalDate.parse(date))
                } catch (e: CancellationException) {
                    // Stopped by the system mid-read: not a missing file.
                    throw e
                } catch (_: Exception) {
                    null
                }

                val sourceFile = session?.let { workoutRepository.fileFor(it) }
                if (session == null || sourceFile == null || !sourceFile.exists()) {
                    // Gone for good (hand-deleted, reaped, or an unresolvable relPath) — it
                    // can never come back, so dead-letter instead of retrying forever.
                    appLogger.w(TAG, "Sync dead: session ${entry.sessionId} file not found on disk")
                    ledger.markDead(entry.sessionId, "session file not found on disk", expected = entry)
                    continue
                }

                // Always hash the file fresh right before sending (rather than trusting
                // entry.contentHash from enqueue time) — guards against content that changed
                // underneath the ledger between enqueue and this attempt (docs/SYNC.md §1.3
                // step 2). The server must be told the hash of what's actually in the request.
                val file = try { uploads.snapshot(sourceFile) } catch (e: java.io.IOException) {
                    ledger.markFailed(entry, "snapshot failed: ${e.message}")
                    anyFailure = true
                    continue
                }
                val currentHash = ledger.hashOf(file)

                when (val result = SyncRequestContext.with(preflight) { api.postSession(
                    serverUrl = serverUrl,
                    bearerToken = token,
                    sessionId = entry.sessionId,
                    relPath = entry.relPath,
                    contentHash = currentHash,
                    appVersion = BuildConfig.VERSION_NAME,
                    file = file,
                    baseHash = entry.lastSentHash,
                ) }) {
                    is SyncResult.Success -> {
                        if (!ledger.markSent(
                            entry,
                            deliveredHash = currentHash,
                            bytesSent = result.bytesSent,
                            durationMs = result.durationMs,
                            serverStatus = result.status,
                        )) anyFailure = true
                        appLogger.i(TAG, "Synced session ${entry.sessionId}: ${result.status}")
                    }
                    is SyncResult.Failure -> {
                        ledger.markFailed(entry, result.reason)
                        appLogger.w(TAG, "Sync failed for ${entry.sessionId}: ${result.reason}")
                        anyFailure = true
                    }
                }
            }

            // WorkManager's own exponential backoff (configured at enqueue time) handles
            // spacing out retries — returning retry() here just triggers that backoff.
            if (anyFailure || ledger.getPending().isNotEmpty()) retryOrWaitForNextOpen() else Result.success()
        }
    }

    /** Enqueues one-off [SyncWorker] runs. Call after each enqueue; [AppOpenSync] does at app open. */
    object Scheduler {
        /** Exposed so the Options screen can observe completion and refresh its status line. */
        const val EXPEDITED_WORK_NAME = UNIQUE_EXPEDITED_NAME

        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /**
         * Tries to send promptly. [force] `true` bypasses the "Sincronizzazione attiva"
         * toggle for this run — pass it only from session finalize / a manual "send all"
         * button. An edit-triggered nudge passes `false`.
         */
        fun runExpedited(context: Context, force: Boolean = false, restart: Boolean = false): Operation {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setInputData(androidx.work.workDataOf(SYNC_FORCE_KEY to force))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            return WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    UNIQUE_EXPEDITED_NAME,
                    sendWorkPolicy(force, restart),
                    request,
                )
        }
    }
}
