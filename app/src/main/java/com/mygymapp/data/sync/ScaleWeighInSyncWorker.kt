package com.mygymapp.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mygymapp.BuildConfig
import com.mygymapp.data.repository.ScaleHistoryRepository
import com.mygymapp.data.util.AppLogger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Drains the scale weigh-in sync ledger — the third independent sync worker alongside
 * [SyncWorker] (sessions) and [ReadinessSyncWorker]. Same reasoning for staying dedicated
 * rather than generalized: see docs/SYNC.md "Extensibility".
 */
@HiltWorker
class ScaleWeighInSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val ledger: ScaleWeighInLedgerRepository,
    private val config: SyncConfigRepository,
    private val api: ScaleWeighInSyncApi,
    private val scaleHistoryRepository: ScaleHistoryRepository,
    private val appLogger: AppLogger,
    private val healthProbe: SyncHealthProbe,
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "ScaleWeighInSyncWorker"
        private const val UNIQUE_EXPEDITED_NAME = "scale-sync-expedited"
        private const val UNIQUE_PERIODIC_NAME = "scale-sync-periodic"

        /** Exposed so the Options screen can observe completion and refresh its status line. */
        const val EXPEDITED_WORK_NAME = UNIQUE_EXPEDITED_NAME
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // See docs/SYNC.md §1.5 + [shouldSyncRun]. Toggle OFF ⇒ only a forced run drains
        // the queue (session finalize / manual send); periodic net is a no-op.
        val force = inputData.getBoolean(SYNC_FORCE_KEY, false)
        if (!shouldSyncRun(config.isConfigured(), config.isEnabled(), force)) {
            return@withContext Result.success()
        }

        val serverUrl = config.serverUrl()
        val token = config.bearerToken()

        val pending = ledger.getPending()
        if (pending.isEmpty()) return@withContext Result.success()

        val preflight = healthProbe.check(serverUrl, token)
        if (!preflight.available) return@withContext Result.retry()

        SyncUploadFiles(applicationContext.cacheDir).use { uploads ->
            var anyFailure = false
            for (entry in pending) {
                val weighIn = scaleHistoryRepository.getById(entry.sessionId)
                val sourceFile = weighIn?.let { scaleHistoryRepository.fileFor(it.id) }
                if (weighIn == null || sourceFile == null || !sourceFile.exists()) {
                    appLogger.w(TAG, "Sync dead: weigh-in ${entry.sessionId} file not found on disk")
                    ledger.markDead(entry.sessionId, "weigh-in file not found on disk", expected = entry)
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

                when (val result = SyncRequestContext.with(preflight) { api.postWeighIn(
                    serverUrl = serverUrl,
                    bearerToken = token,
                    weighInId = entry.sessionId,
                    relPath = entry.relPath,
                    contentHash = currentHash,
                    appVersion = BuildConfig.VERSION_NAME,
                    file = file,
                    baseHash = entry.lastSentHash,
                ) }) {
                    is SyncResult.Success -> {
                        if (!ledger.markSent(entry, currentHash)) anyFailure = true
                        appLogger.i(TAG, "Synced weigh-in ${entry.sessionId}: ${result.status}")
                    }
                    is SyncResult.Failure -> {
                        ledger.markFailed(entry, result.reason)
                        appLogger.w(TAG, "Weigh-in sync failed for ${entry.sessionId}: ${result.reason}")
                        anyFailure = true
                    }
                }
            }

            if (anyFailure || ledger.getPending().isNotEmpty()) Result.retry() else Result.success()
        }
    }

    object Scheduler {
        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /** [force] `true` bypasses the "Sincronizzazione attiva" toggle for this run —
         *  session finalize / manual send only. */
        fun runExpedited(context: Context, force: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<ScaleWeighInSyncWorker>()
                .setConstraints(constraints)
                .setInputData(androidx.work.workDataOf(SYNC_FORCE_KEY to force))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    UNIQUE_EXPEDITED_NAME,
                    if (force) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                    request,
                )
        }

        /** Durability net — see [ReadinessSyncWorker.Scheduler.ensurePeriodic] for the reasoning. */
        fun ensurePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<ScaleWeighInSyncWorker>(4, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
