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
import com.mygymapp.data.polar.ReadinessRepository
import com.mygymapp.data.util.AppLogger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Drains the readiness sync ledger — the readiness-event counterpart of [SyncWorker].
 * Deliberately its own worker rather than a generalized one (docs/SYNC.md
 * "Extensibility"): readiness events fire immediately after a 60s measurement, whereas
 * sessions fire once at workout end, and keeping them independent means retrying one kind
 * never contends with or risks the other.
 */
@HiltWorker
class ReadinessSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val ledger: ReadinessLedgerRepository,
    private val config: SyncConfigRepository,
    private val api: ReadinessSyncApi,
    private val readinessRepository: ReadinessRepository,
    private val appLogger: AppLogger,
    private val healthProbe: SyncHealthProbe,
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "ReadinessSyncWorker"
        private const val UNIQUE_EXPEDITED_NAME = "readiness-sync-expedited"

        /** Exposed so the Options screen can observe completion and refresh its status line. */
        const val EXPEDITED_WORK_NAME = UNIQUE_EXPEDITED_NAME
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // See docs/SYNC.md §1.5 + [shouldSyncRun]. Toggle OFF ⇒ only a forced run drains
        // the queue (session finalize / manual send); the app-open pass is a no-op and a
        // new readiness event is queued but not uploaded until then.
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
                val event = readinessRepository.getById(entry.sessionId)
                val sourceFile = event?.let { readinessRepository.fileFor(it) }
                if (event == null || sourceFile == null || !sourceFile.exists()) {
                    appLogger.w(TAG, "Sync dead: readiness event ${entry.sessionId} file not found on disk")
                    ledger.markDead(entry.sessionId, "readiness file not found on disk", expected = entry)
                    continue
                }

                // Always hash the file fresh right before sending, not entry.contentHash from
                // enqueue time — same reasoning as SyncWorker.doWork().
                val file = try { uploads.snapshot(sourceFile) } catch (e: java.io.IOException) {
                    ledger.markFailed(entry, "snapshot failed: ${e.message}")
                    anyFailure = true
                    continue
                }
                val currentHash = ledger.hashOf(file)
                val snapshotEvent = try {
                    readinessRepository.fromMarkdown(file.readText(), entry.sessionId)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    ledger.markFailed(entry, "cannot parse snapshot: ${e.message}")
                    anyFailure = true
                    continue
                }
                if (snapshotEvent.id != entry.sessionId) {
                    ledger.markFailed(entry, "readiness ID does not match the queued file")
                    anyFailure = true
                    continue
                }

                when (val result = SyncRequestContext.with(preflight) { api.postReadiness(
                    serverUrl = serverUrl,
                    bearerToken = token,
                    eventId = entry.sessionId,
                    relPath = entry.relPath,
                    contentHash = currentHash,
                    appVersion = BuildConfig.VERSION_NAME,
                    file = file,
                    stepsAvgPerDay = snapshotEvent.stepsAvgPerDay,
                    stepsDaysSpanned = snapshotEvent.stepsDaysSpanned,
                    stepsPreviousDay = snapshotEvent.stepsPreviousDay,
                    sleepQuality = snapshotEvent.sleepQuality,
                    baseHash = entry.lastSentHash,
                ) }) {
                    is SyncResult.Success -> {
                        if (!ledger.markSent(entry, currentHash)) anyFailure = true
                        appLogger.i(TAG, "Synced readiness ${entry.sessionId}: ${result.status}")
                    }
                    is SyncResult.Failure -> {
                        ledger.markFailed(entry, result.reason)
                        appLogger.w(TAG, "Readiness sync failed for ${entry.sessionId}: ${result.reason}")
                        anyFailure = true
                    }
                }
            }

            if (anyFailure || ledger.getPending().isNotEmpty()) retryOrWaitForNextOpen() else Result.success()
        }
    }

    object Scheduler {
        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /** [force] `true` bypasses the "Sincronizzazione attiva" toggle for this run —
         *  session finalize / manual send only. */
        fun runExpedited(context: Context, force: Boolean = false, restart: Boolean = false): Operation {
            val request = OneTimeWorkRequestBuilder<ReadinessSyncWorker>()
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
