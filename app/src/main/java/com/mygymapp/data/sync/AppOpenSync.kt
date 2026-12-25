package com.mygymapp.data.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import com.mygymapp.MainActivity
import com.mygymapp.data.repository.WorkoutRepository
import com.mygymapp.data.util.AppLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything the phone does with the server on its own initiative, run when the app comes to
 * the foreground and never on a schedule: queue registered sessions missing from the ledger,
 * send what is queued, then compare the whole store with the server and re-upload missing
 * files (docs/BACKUP.md §3.7). Conflicts are notified, never overwritten.
 *
 * Runs in-process rather than as WorkManager work so nothing wakes the phone later.
 */
@Singleton
class AppOpenSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: SyncConfigRepository,
    private val workoutRepository: WorkoutRepository,
    private val verifier: BackupVerifier,
    private val status: BackupCheckStatusRepository,
    private val sessions: SyncLedgerRepository,
    private val readiness: ReadinessLedgerRepository,
    private val scale: ScaleWeighInLedgerRepository,
    private val repo: RepoLedgerRepository,
    private val appLogger: AppLogger,
    private val restarter: InterruptedSendRestarter,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** Main thread only (Activity.onStart). */
    fun onAppOpened() {
        if (job?.isActive == true) return
        if (!isOpenCheckDue(status.last()?.checkedAtMillis, System.currentTimeMillis())) return
        job = scope.launch {
            try {
                delay(START_DELAY_MS)
                run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appLogger.e(TAG, "Sync at app open failed", e)
            }
        }
    }

    private suspend fun run() {
        // Before the gate: it also deletes raw ECG files past their age cap, sync on or off.
        EcgSyncWorker.Scheduler.runExpedited(context).await()
        if (!shouldSyncRun(config.isConfigured(), config.isEnabled(), force = false)) return

        // A process death between the durable save and enqueue must not orphan a session.
        val registered = workoutRepository.getAllCompletedSessions().filter { it.sessionRpe != null }
        sessions.ensureAllQueued(registered.map { session ->
            Triple(session.id, workoutRepository.relPathFor(session), workoutRepository.fileFor(session))
        })
        // await(): until the request is stored, awaitUploads() would see the previous, finished run.
        SyncWorker.Scheduler.runExpedited(context).await()
        ReadinessSyncWorker.Scheduler.runExpedited(context).await()
        ScaleWeighInSyncWorker.Scheduler.runExpedited(context).await()
        RepoSyncWorker.Scheduler.runExpedited(context).await()
        restarter.watch(force = false)
        awaitUploads()

        // A hard failure (server unreachable) is not recorded, so the next open tries again.
        val report = (verifier.run(repair = true) as? BackupVerifyOutcome.Done)?.report ?: return
        val queued = (sessions.getAll() + readiness.getAll() + scale.getAll())
            .filter { it.status == SyncStatus.PENDING }.map { it.relPath } +
            repo.getAll().filter { it.status == SyncStatus.PENDING }.map { it.relPath }
        val problems = backupProblemsToNotify(report.errors, queued)
        val fingerprint = problems.map { "${it.fileName}: ${it.detail}" }.sorted().joinToString("\n")
        if (problems.isEmpty()) notifications.cancel(NOTIFICATION_ID)
        else if (fingerprint != status.notifiedProblems()) notifyProblems(problems.size)
        status.setNotifiedProblems(fingerprint)
    }

    /** Comparing while uploads are in flight would report them as differences. */
    private suspend fun awaitUploads() {
        val workManager = WorkManager.getInstance(context)
        withTimeoutOrNull(UPLOAD_WAIT_MS) {
            listOf(
                SyncWorker.Scheduler.EXPEDITED_WORK_NAME,
                ReadinessSyncWorker.EXPEDITED_WORK_NAME,
                ScaleWeighInSyncWorker.EXPEDITED_WORK_NAME,
                EcgSyncWorker.EXPEDITED_WORK_NAME,
                RepoSyncWorker.EXPEDITED_WORK_NAME,
            ).forEach { name ->
                workManager.getWorkInfosForUniqueWorkFlow(name).first { infos ->
                    // ENQUEUED after an attempt means "failed, waiting to retry": don't wait for it,
                    // unless the system stopped it, because then the restarter runs it again.
                    infos.all {
                        it.state.isFinished ||
                            (it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 && !it.wasInterrupted())
                    }
                }
            }
        }
    }

    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    private fun notifyProblems(count: Int) {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Server backup", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Files the backup check could not align with the server" },
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notifications.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(if (count == 1) "1 file is not backed up correctly" else "$count files are not backed up correctly")
                .setContentText("Open Options and run Verify & Repair for details.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val TAG = "AppOpenSync"
        private const val CHANNEL_ID = "backup_check"
        private const val NOTIFICATION_ID = 1004
        /** Lets the home screen load first. */
        private const val START_DELAY_MS = 3_000L
        private const val UPLOAD_WAIT_MS = 30_000L

        /**
         * Up to 1.218 five workers woke every 4 hours. WorkManager persists them across
         * updates, so they must be cancelled explicitly.
         */
        fun cancelLegacyPeriodicWork(context: Context) {
            val workManager = WorkManager.getInstance(context)
            listOf(
                "sync-periodic", "readiness-sync-periodic", "scale-sync-periodic",
                "ecg-sync-periodic", "repo-sync-periodic",
            ).forEach { workManager.cancelUniqueWork(it) }
        }
    }
}

/** Switching to another app and back during a workout is not a new opening. */
internal const val OPEN_CHECK_MIN_INTERVAL_MS = 30 * 60_000L

/** A last check in the future (clock moved back) counts as due. */
internal fun isOpenCheckDue(lastCheckAtMillis: Long?, nowMillis: Long): Boolean =
    lastCheckAtMillis == null || nowMillis - lastCheckAtMillis !in 0 until OPEN_CHECK_MIN_INTERVAL_MS

/**
 * Drops differences the queue is about to fix by itself: a file edited moments ago is still
 * PENDING in its ledger. FAILED rows stay in: that is how a rejected (conflicting) upload looks.
 */
internal fun backupProblemsToNotify(errors: List<BackupError>, queuedPaths: List<String>): List<BackupError> {
    val queuedNames = queuedPaths.mapTo(HashSet()) { it.substringAfterLast('/') }
    return errors.filter { it.fileName !in queuedNames }
}
