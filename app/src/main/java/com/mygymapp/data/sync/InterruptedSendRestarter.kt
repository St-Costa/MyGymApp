package com.mygymapp.data.sync

import android.content.Context
import androidx.work.Operation
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.mygymapp.data.util.AppLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android can stop a sync worker in the middle of a send. WorkManager then treats it like a
 * failed attempt and waits 30 s of backoff, although the server is fine. For a short time
 * after a send starts, this restarts a stopped worker at once and logs the stop reason.
 *
 * A worker that really failed (`Result.retry()`) keeps its backoff. A second delivery of the
 * same bytes is harmless: the server answers `duplicate`.
 */
@Singleton
class InterruptedSendRestarter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appLogger: AppLogger,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var forceActive = false

    /** Call right after starting the workers, with the same [force]. */
    @Synchronized
    fun watch(force: Boolean) {
        // An app-open pass must not downgrade a forced end-of-session send still in progress.
        val effectiveForce = force || (job?.isActive == true && forceActive)
        job?.cancel()
        forceActive = effectiveForce
        job = scope.launch {
            withTimeoutOrNull(WATCH_MS) {
                WORKERS.forEach { (name, start) -> launch { watchOne(name, start, effectiveForce) } }
            }
        }
    }

    private suspend fun watchOne(name: String, start: StartWorker, force: Boolean) {
        val restarted = mutableSetOf<UUID>()
        // No early exit on "finished": the first emission can still be the previous run.
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name).collect { infos ->
            val stopped = infos.firstOrNull { it.wasInterrupted() && it.id !in restarted } ?: return@collect
            val restart = shouldRestartInterrupted(restarted.size)
            // Values: WorkInfo.STOP_REASON_* (7 = connectivity constraint lost).
            appLogger.w(TAG, "$name interrupted by the system: stopReason=${stopped.stopReason} restart=$restart")
            restarted += stopped.id
            if (restart) start(context, force, true)
        }
    }

    private companion object {
        const val TAG = "InterruptedSend"
        const val WATCH_MS = 60_000L

        val WORKERS: Map<String, StartWorker> = mapOf(
            SyncWorker.Scheduler.EXPEDITED_WORK_NAME to SyncWorker.Scheduler::runExpedited,
            EcgSyncWorker.EXPEDITED_WORK_NAME to EcgSyncWorker.Scheduler::runExpedited,
            RepoSyncWorker.EXPEDITED_WORK_NAME to RepoSyncWorker.Scheduler::runExpedited,
            ReadinessSyncWorker.EXPEDITED_WORK_NAME to ReadinessSyncWorker.Scheduler::runExpedited,
            ScaleWeighInSyncWorker.EXPEDITED_WORK_NAME to ScaleWeighInSyncWorker.Scheduler::runExpedited,
        )
    }
}

/** (context, force, restart) */
private typealias StartWorker = (Context, Boolean, Boolean) -> Operation

private const val MAX_IMMEDIATE_RESTARTS = 3

internal fun shouldRestartInterrupted(restartsSoFar: Int): Boolean = restartsSoFar < MAX_IMMEDIATE_RESTARTS

internal fun WorkInfo.wasInterrupted(): Boolean = wasInterrupted(state, stopReason)

/** Back in the queue because the system stopped it, not because it asked for a retry. */
internal fun wasInterrupted(state: WorkInfo.State, stopReason: Int): Boolean =
    state == WorkInfo.State.ENQUEUED && stopReason != WorkInfo.STOP_REASON_NOT_STOPPED
