package com.mygymapp.ui.screen.options

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygymapp.data.BeepVolumeRepository
import com.mygymapp.data.PowerliftingScheduleRepository
import com.mygymapp.data.polar.ConnectionState
import com.mygymapp.data.polar.KnownPolarDeviceRepository
import com.mygymapp.data.polar.PolarManager
import com.mygymapp.data.polar.PolarSelfTest
import com.mygymapp.data.polar.ReadinessRepository
import com.mygymapp.data.polar.UserProfile
import com.mygymapp.data.polar.UserProfileRepository
import com.mygymapp.data.scale.KnownScaleRepository
import com.mygymapp.data.repository.FileManager
import com.mygymapp.data.repository.ScaleHistoryRepository
import com.mygymapp.data.repository.WorkoutRepository
import com.mygymapp.data.sync.EcgSyncLedgerRepository
import com.mygymapp.data.sync.EcgSyncWorker
import com.mygymapp.data.sync.ReadinessLedgerRepository
import com.mygymapp.data.sync.ReadinessSyncWorker
import com.mygymapp.data.sync.BackupCheckStatus
import com.mygymapp.data.sync.BackupCheckStatusRepository
import com.mygymapp.data.sync.BackupVerifier
import com.mygymapp.data.sync.BackupVerifyReport
import com.mygymapp.data.sync.backupVerifyOutcomeBox
import com.mygymapp.data.sync.RepoLedgerRepository
import com.mygymapp.data.sync.RepoSyncWorker
import com.mygymapp.data.sync.RestoreApi
import com.mygymapp.data.sync.RestorePathPolicy
import com.mygymapp.data.sync.RestoreResult
import com.mygymapp.data.sync.RepoSyncCoordinator
import com.mygymapp.data.sync.RestoreCounts
import com.mygymapp.data.sync.writeRestoredFileSafely
import com.mygymapp.data.sync.restoreInBatches
import com.mygymapp.data.repository.ExerciseRepository
import com.mygymapp.data.repository.RoutineRepository
import com.mygymapp.data.DataChangedSignal
import com.mygymapp.ui.screen.main.HomeStateLoader
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import com.mygymapp.data.sync.ScaleWeighInLedgerRepository
import com.mygymapp.data.sync.ScaleWeighInSyncWorker
import com.mygymapp.data.sync.SyncApi
import com.mygymapp.data.sync.SyncConfigRepository
import com.mygymapp.data.steps.HealthConnectStepsReader
import com.mygymapp.data.steps.StepLedgerRepository
import com.mygymapp.data.sync.SyncLedgerRepository
import com.mygymapp.data.sync.SyncWorker
import com.mygymapp.data.util.AppLogger
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

data class OptionsUiState(
    // Profile (gender, birth year, height) — feeds every age/gender-dependent formula
    // (Keytel calories, Tanaka HRmax, TRIMP, VO2max, BIA body-fat %). Lives here (first
    // card) rather than on the Heart & Scale screen since it's a one-off setting, not
    // something tweaked during a live BLE session.
    val profile: UserProfile = UserProfile(),
    /** Monday of the selected powerlifting anchor week, or null if not set. */
    val anchorMonday: LocalDate? = null,
    val intervalWeeks: Int = 4,
    /** Readiness-beep volume 0–100 (local `SharedPreferences("sound")`, never synced). */
    val beepVolume: Int = BeepVolumeRepository.DEFAULT_BEEP_VOLUME,
    // Server sync (docs/SYNC.md)
    val syncServerUrl: String = "",
    val syncBearerToken: String = "",
    val syncEnabled: Boolean = false,
    val syncPendingCount: Int = 0,
    val syncSessionsPending: Int = 0,
    val syncReadinessPending: Int = 0,
    val syncScalePending: Int = 0,
    val syncEcgPending: Int = 0,
    val syncRepoPending: Int = 0,
    val syncLastSuccessAt: String? = null,
    val syncLastError: String? = null,
    val syncIsTestingConnection: Boolean = false,
    val syncConnectionTestResult: Boolean? = null, // null = not tested yet this session
    val syncIsResyncing: Boolean = false,
    // Set when syncIsResyncing starts, to 0..1 as ledgers drain — see resyncAll().
    val syncResyncProgress: Float = 0f,
    val syncResyncMessage: String? = null,
    // Full-store restore (docs/BACKUP.md §3.6) — "Ripristina".
    val syncIsRestoring: Boolean = false,
    val syncRestoreResult: String? = null,
    // Backup round-trip check (docs/BACKUP.md §3.7) — "Verifica backup".
    val backupVerifyRunning: Boolean = false,
    val backupVerifyProgress: String? = null,
    val backupVerifyError: String? = null,          // set instead of report on a hard failure
    val backupVerifyReport: BackupVerifyReport? = null,
    val backupResolveMessage: String? = null,
    /** Last completed full check, manual or at app open (AppOpenSync). */
    val lastBackupCheck: BackupCheckStatus? = null,
    // ECG debug send (docs/SYNC.md "Fourth record type: raw ECG")
    val ecgDebugRecording: Boolean = false,
    val ecgDebugSecondsLeft: Int = 0,
    val ecgDebugResult: String? = null,
    // Step-counter debug (Options → "Debug contapassi")
    val stepDebugRunning: Boolean = false,
    val stepDebugResult: String? = null,
    // Polar self-test (Options → Debug): live HR sample + offline formula checks.
    val polarSelfTestRunning: Boolean = false,
    val polarSelfTestSecondsLeft: Int = 0,
    /** True while hunting the strap, false while sampling HR once connected. */
    val polarSelfTestSearching: Boolean = false,
    val polarSelfTestResult: String? = null,
)

@HiltViewModel
class OptionsViewModel @Inject constructor(
    private val scheduleRepository: PowerliftingScheduleRepository,
    private val beepVolumeRepository: BeepVolumeRepository,
    private val profileRepo: UserProfileRepository,
    private val syncConfigRepository: SyncConfigRepository,
    private val syncLedgerRepository: SyncLedgerRepository,
    private val syncApi: SyncApi,
    private val workoutRepository: WorkoutRepository,
    private val readinessRepository: ReadinessRepository,
    private val readinessLedgerRepository: ReadinessLedgerRepository,
    private val scaleHistoryRepository: ScaleHistoryRepository,
    private val scaleWeighInLedgerRepository: ScaleWeighInLedgerRepository,
    private val ecgSyncLedgerRepository: EcgSyncLedgerRepository,
    private val repoLedgerRepository: RepoLedgerRepository,
    private val restoreApi: RestoreApi,
    private val exerciseRepository: ExerciseRepository,
    private val routineRepository: RoutineRepository,
    private val dataChangedSignal: DataChangedSignal,
    private val homeStateLoader: HomeStateLoader,
    private val backupVerifier: BackupVerifier,
    private val backupCheckStatusRepository: BackupCheckStatusRepository,
    private val fileManager: FileManager,
    private val polarManager: PolarManager,
    private val appLogger: AppLogger,
    private val stepLedgerRepository: StepLedgerRepository,
    private val healthConnectStepsReader: HealthConnectStepsReader,
    private val knownPolarDeviceRepository: KnownPolarDeviceRepository,
    private val knownScaleRepository: KnownScaleRepository,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        OptionsUiState(
            profile = profileRepo.get(),
            anchorMonday = scheduleRepository.anchorMonday(),
            intervalWeeks = scheduleRepository.intervalWeeks(),
            beepVolume = beepVolumeRepository.volume(),
            syncServerUrl = syncConfigRepository.serverUrl(),
            syncBearerToken = syncConfigRepository.bearerToken(),
            syncEnabled = syncConfigRepository.isEnabled(),
        )
    )
    val uiState: StateFlow<OptionsUiState> = _uiState

    init {
        refreshSyncStatus()
        observeSyncWorkerCompletion()
        pollSyncStatusWhileScreenOpen()
    }

    /**
     * The status line ("N sessioni in attesa") was only ever refreshed right after
     * enqueueing work, not when that work actually *finished* — SyncWorker runs
     * asynchronously in the background (WorkManager), so "Resync all" would enqueue 58
     * sessions, immediately show "58 in attesa", and never update again even though the
     * worker went on to deliver all 58 within seconds. Observing WorkManager's own state
     * for the expedited work name means the status line refreshes itself the moment the
     * worker actually completes, regardless of who triggered it (auto-enqueue on session
     * end, "Resync all", or the pass at app open).
     */
    private fun observeSyncWorkerCompletion() {
        val workManager = WorkManager.getInstance(appContext)
        listOf(
            SyncWorker.Scheduler.EXPEDITED_WORK_NAME,
            ReadinessSyncWorker.EXPEDITED_WORK_NAME,
            ScaleWeighInSyncWorker.EXPEDITED_WORK_NAME,
            EcgSyncWorker.EXPEDITED_WORK_NAME,
            RepoSyncWorker.EXPEDITED_WORK_NAME,
        ).forEach { workName ->
            viewModelScope.launch {
                workManager.getWorkInfosForUniqueWorkFlow(workName).collect { infos ->
                    if (infos.any { it.state.isFinished }) {
                        refreshSyncStatus()
                    }
                }
            }
        }
    }

    /**
     * Safety net alongside [observeSyncWorkerCompletion]: that observer only fires when a
     * *specific* unique WorkManager job transitions to a finished state, which can miss
     * cases where the pending count changed for another reason (e.g. a worker still
     * `ENQUEUED` waiting on network constraints never reaches `isFinished` on this launch,
     * or the app-open pass running in the background fires while this screen
     * isn't observing it at all). A light poll while the screen is open — cheap, since
     * every ledger read is a small local YAML file — keeps the pending list from ever
     * looking silently stuck.
     */
    private fun pollSyncStatusWhileScreenOpen() {
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(5_000L)
                refreshSyncStatus()
            }
        }
    }

    // ─── Profile (gender, birth year, height) ────────────────────────────────

    fun updateGender(isMale: Boolean) {
        val profile = _uiState.value.profile.copy(isMale = isMale)
        _uiState.value = _uiState.value.copy(profile = profile)
        viewModelScope.launch { profileRepo.save(profile) }
    }

    fun updateHeight(heightCm: Int) {
        val profile = _uiState.value.profile.copy(heightCm = heightCm)
        _uiState.value = _uiState.value.copy(profile = profile)
        viewModelScope.launch { profileRepo.save(profile) }
    }

    fun updateBirthYear(birthYear: Int?) {
        val profile = _uiState.value.profile.copy(birthYear = birthYear)
        _uiState.value = _uiState.value.copy(profile = profile)
        viewModelScope.launch { profileRepo.save(profile) }
    }

    /** Select any day; the whole week (its Monday) becomes the anchor. */
    fun selectWeek(date: LocalDate) {
        val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
        _uiState.value = _uiState.value.copy(anchorMonday = monday)
        persist()
    }

    fun setInterval(weeks: Int) {
        _uiState.value = _uiState.value.copy(intervalWeeks = weeks.coerceAtLeast(1))
        persist()
    }

    fun clearSchedule() {
        _uiState.value = _uiState.value.copy(anchorMonday = null)
        persist()
    }

    /** Slider drag: persist immediately so a kill loses nothing; preview on release. */
    fun onBeepVolumeChange(volume: Int) {
        val coerced = BeepVolumeRepository.coerceBeepVolume(volume)
        beepVolumeRepository.setVolume(coerced)
        _uiState.value = _uiState.value.copy(beepVolume = coerced)
    }

    /** Slider release: play one beep at the just-set volume (hear what you picked). */
    fun previewBeepVolume() {
        polarManager.previewBeep(_uiState.value.beepVolume)
    }

    private fun persist() {
        scheduleRepository.save(_uiState.value.anchorMonday, _uiState.value.intervalWeeks)
    }

    // ─── Server sync (docs/SYNC.md §1.5) ────────────────────────────────────

    fun setSyncServerUrl(url: String) {
        _uiState.value = _uiState.value.copy(syncServerUrl = url, syncConnectionTestResult = null)
        persistSyncConfig()
    }

    fun setSyncBearerToken(token: String) {
        _uiState.value = _uiState.value.copy(syncBearerToken = token, syncConnectionTestResult = null)
        persistSyncConfig()
    }

    fun setSyncEnabled(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(syncEnabled = enabled)
        persistSyncConfig()
        // Turning it on: flush every queue that built up while it was off. force = true so
        // this run happens even though the toggle write may not have propagated yet.
        if (enabled) {
            SyncWorker.Scheduler.runExpedited(appContext, force = true)
            ReadinessSyncWorker.Scheduler.runExpedited(appContext, force = true)
            ScaleWeighInSyncWorker.Scheduler.runExpedited(appContext, force = true)
            EcgSyncWorker.Scheduler.runExpedited(appContext, force = true)
            RepoSyncWorker.Scheduler.runExpedited(appContext, force = true)
        }
    }

    private fun persistSyncConfig() {
        val s = _uiState.value
        syncConfigRepository.save(s.syncServerUrl, s.syncBearerToken, s.syncEnabled)
    }

    fun testConnection() {
        val url = _uiState.value.syncServerUrl
        if (url.isBlank()) return
        _uiState.value = _uiState.value.copy(syncIsTestingConnection = true, syncConnectionTestResult = null)
        viewModelScope.launch {
            val reachable = withContext(Dispatchers.IO) {
                syncApi.checkHealth(url) is com.mygymapp.data.sync.SyncResult.Success
            }
            _uiState.value = _uiState.value.copy(
                syncIsTestingConnection = false,
                syncConnectionTestResult = reachable,
            )
        }
    }

    /**
     * Reads all four ledgers (sessions + readiness + scale + ecg) fresh from disk — never
     * cached — and exposes both the per-type breakdown (shown as a bullet list) and the
     * summed total. Readiness has no dedicated UI bullet (no screen shows it standalone
     * today) but is still folded into [OptionsUiState.syncPendingCount].
     */
    private fun refreshSyncStatus() {
        viewModelScope.launch {
            val sessions = syncLedgerRepository.getPending()
            val readiness = readinessLedgerRepository.getPending()
            val scale = scaleWeighInLedgerRepository.getPending()
            val ecg = ecgSyncLedgerRepository.getPending()
            val repo = repoLedgerRepository.getPending()
            val errors = sessions.map { Triple(it.lastAttemptAt, "Session ${it.sessionId}", it.lastError) } +
                readiness.map { Triple(it.lastAttemptAt, "Readiness ${it.sessionId}", it.lastError) } +
                scale.map { Triple(it.lastAttemptAt, "Weigh-in ${it.sessionId}", it.lastError) } +
                ecg.map { Triple(it.lastAttemptAt, "ECG ${it.sessionId}", it.lastError) } +
                repo.map { Triple(it.lastAttemptAt, it.relPath, it.lastError) }
            val lastError = errors.filter { it.third.isNotBlank() }.maxByOrNull { it.first }
            val lastSuccess = syncLedgerRepository.lastSuccessfulSyncAt()
            _uiState.value = _uiState.value.copy(
                syncPendingCount = sessions.size + readiness.size + scale.size + ecg.size + repo.size,
                syncSessionsPending = sessions.size,
                syncReadinessPending = readiness.size,
                syncScalePending = scale.size,
                syncEcgPending = ecg.size,
                syncRepoPending = repo.size,
                syncLastSuccessAt = lastSuccess,
                lastBackupCheck = backupCheckStatusRepository.last(),
                syncLastError = lastError?.let {
                    val detail = if (it.third.startsWith("HTTP 404"))
                        "Server needs an update for safe sync" else it.third
                    "${it.second}: $detail"
                },
            )
        }
    }

    /** Queue local records missing from the ledger or changed since their last receipt. */
    fun resyncAll() {
        // Guards against a double-tap firing this twice concurrently — Compose recomposes
        // (and disables the button) only after this state write lands, so a second tap
        // landing in that window would otherwise race the first run and could read a file
        // the first run's EcgSyncWorker had already deleted (readBytes() on a gone file
        // throws FileNotFoundException, crashing the app — this happened for real, see
        // CHANGELOG).
        if (_uiState.value.syncIsResyncing) return
        _uiState.value = _uiState.value.copy(syncIsResyncing = true, syncResyncProgress = 0f, syncResyncMessage = "Preparing files…")
        viewModelScope.launch {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            appLogger.i(TAG, "Manual send started")
            try {
                val sessions = workoutRepository.getAllCompletedSessions()
                val readinessEvents = readinessRepository.getAll()
                val weighIns = scaleHistoryRepository.getAll()
                val ecgFiles = fileManager.getDir("ecg").listFiles { f -> f.extension == "ecg" }?.toList().orEmpty()
                // Full-store backup (docs/BACKUP.md §3.3): scan exercise/routine files for changes,
                // including files missing from the ledger, for the
                // fifth pipeline. Deletions are not re-derived here (a gone file leaves no
                // trace to walk); those flow through markDeleted() at delete time only.
                val repoFiles = (
                    fileManager.getDir("exercises").listFiles { f -> f.extension == "md" }?.toList().orEmpty() +
                        fileManager.getDir("routines").listFiles { f -> f.extension == "md" }?.toList().orEmpty()
                    )

                withContext(Dispatchers.IO) {
                    syncLedgerRepository.ensureAllQueued(sessions.map { session ->
                        Triple(session.id, workoutRepository.relPathFor(session), workoutRepository.fileFor(session))
                    })
                    readinessLedgerRepository.ensureAllQueued(readinessEvents.map { event ->
                        Triple(event.id, "readiness/${event.id}.md", readinessRepository.fileFor(event))
                    })
                    scaleWeighInLedgerRepository.ensureAllQueued(weighIns.map { weighIn ->
                        Triple(weighIn.id, scaleHistoryRepository.relPathFor(weighIn.id), scaleHistoryRepository.fileFor(weighIn.id))
                    })
                    ecgFiles.forEach { file ->
                        // Unlike the other three, this file can vanish between the listFiles()
                        // snapshot above and here — EcgSyncWorker deletes it as soon as a
                        // concurrent send confirms SENT (see class doc: "not a true backfill").
                        val bytes = try { file.readBytes() } catch (_: java.io.FileNotFoundException) { null }
                        if (bytes != null) {
                            val sessionId = file.nameWithoutExtension
                            ecgSyncLedgerRepository.ensureQueued(sessionId, "ecg/${file.name}", bytes)
                        }
                    }
                    repoFiles.forEach { file ->
                        if (file.exists()) {
                            val relPath = "${file.parentFile?.name}/${file.name}"
                            // requeueIfChanged is a no-op if the exact bytes are already SENT —
                            // so a "resync all" tap won't needlessly re-POST an unchanged
                            // exercise, only genuinely-stale or never-sent ones.
                            repoLedgerRepository.requeueIfChanged(relPath, file.readBytes())
                        }
                    }
                }

                // Use the current queue size as an approximate progress baseline. New or
                // concurrently completed work can change the pending count during the send.
                val totalQueued = pendingSyncCount()
                val preparationMs = android.os.SystemClock.elapsedRealtime() - startedAt
                appLogger.i(TAG, "Manual send prepared: pending=$totalQueued, preparationMs=$preparationMs")
                _uiState.value = _uiState.value.copy(syncResyncMessage = "Sending: $totalQueued items pending…")

                // "Invia" is itself the opt-in — force past the toggle.
                SyncWorker.Scheduler.runExpedited(appContext, force = true)
                ReadinessSyncWorker.Scheduler.runExpedited(appContext, force = true)
                ScaleWeighInSyncWorker.Scheduler.runExpedited(appContext, force = true)
                EcgSyncWorker.Scheduler.runExpedited(appContext, force = true)
                RepoSyncWorker.Scheduler.runExpedited(appContext, force = true)

                val remaining = if (totalQueued > 0) trackResyncProgress(totalQueued) else 0
                val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedAt
                appLogger.i(TAG, "Manual send finished: pending=$remaining, elapsedMs=$elapsedMs")
                _uiState.value = _uiState.value.copy(
                    syncResyncMessage = if (remaining == 0) "No items pending. Use Verify & Repair to check the server."
                        else "Still pending: $remaining items. Sending will retry in the background.",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                appLogger.e(TAG, "Manual send failed", e)
                _uiState.value = _uiState.value.copy(syncResyncMessage = "Send failed: ${e.message ?: "unknown error"}")
            } finally {
                refreshSyncStatus()
                _uiState.value = _uiState.value.copy(syncIsResyncing = false)
            }
        }
    }

    /**
     * Polls the five ledgers' pending counts every second and derives a 0..1 progress
     * fraction from how much of [totalQueued] has drained, until either everything's gone
     * or a 60s timeout elapses (workers retry on their own after that — this is a UI
     * progress indicator, not a substitute for WorkManager's own retry/backoff).
     */
    private suspend fun pendingSyncCount(): Int = syncLedgerRepository.pendingCount() +
        readinessLedgerRepository.getPending().size + scaleWeighInLedgerRepository.getPending().size +
        ecgSyncLedgerRepository.getPending().size + repoLedgerRepository.pendingCount()

    private suspend fun trackResyncProgress(totalQueued: Int): Int {
        val deadline = System.currentTimeMillis() + RESYNC_PROGRESS_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            val stillPending = pendingSyncCount()
            _uiState.value = _uiState.value.copy(
                syncResyncProgress = resyncProgress(totalQueued, stillPending),
                syncResyncMessage = "Sending: $stillPending items pending…",
            )
            if (stillPending <= 0) return 0
            kotlinx.coroutines.delay(1_000L)
        }
        return pendingSyncCount()
    }

    // ─── Full-store restore (docs/BACKUP.md §3.6) ───────────────────────────

    /**
     * "Ripristina": `GET /v1/manifest`, then pull every file the phone is
     * missing or whose local bytes differ. Pull-only — never deletes a local file the
     * server lacks (a local-only draft must survive), and hash-diffed so an unchanged file
     * is skipped. After writing, the repo ledger entry is set to SENT so the next push
     * doesn't bounce the just-restored file back. Derived caches (`_idx`, `_stats`,
     * `_gitgraph.yaml`) are invalidated before history writes and rebuilt before catalog reload.
     *
     * Covers all record types on the server (sessions/readiness/scale/ecg/exercises/
     * routines) — a fresh install rebuilds its whole `history/` from here.
     */
    fun restoreFromServer() {
        if (_uiState.value.syncIsRestoring) return
        if (!syncConfigRepository.isConfigured()) {
            _uiState.value = _uiState.value.copy(syncRestoreResult = "Server sync not configured")
            return
        }
        _uiState.value = _uiState.value.copy(syncIsRestoring = true, syncRestoreResult = null)
        viewModelScope.launch {
            try {
                RepoSyncCoordinator.withLock {
                    try {
                        val serverUrl = syncConfigRepository.serverUrl()
                        val token = syncConfigRepository.bearerToken()
                        val result = withContext(Dispatchers.IO) {
                            // Fast path: one gzip'd tarball of every live file. `since=null` — an
                            // explicit restore always wants the full set, not the incremental delta.
                            when (val tar = restoreApi.fetchTarball(serverUrl, token, since = null)) {
                                is RestoreResult.Tarball -> {
                                    val r = applyRestoredFiles(tar.members.map { it.relPath to it.bytes }).summary()
                                    if (tar.manifestSha.isNotBlank()) {
                                        syncConfigRepository.setLastTarballManifestSha(tar.manifestSha)
                                    }
                                    r
                                }
                                is RestoreResult.Failure -> {
                                    // Fallback: manifest + batched /v1/repo/files (older server, or the
                                    // tarball endpoint unavailable).
                                    restoreViaManifest(serverUrl, token)
                                        ?: "Restore failed: ${tar.reason}"
                                }
                                else -> "Unexpected server response (tarball)."
                            }
                        }
                        // The restore may have (re)written exercises/_settings.md bypassing
                        // UserProfileRepository's cache — pick it up so the profile card shows
                        // the restored values without an app restart.
                        profileRepo.refresh()
                        // Same for the paired-device mirror (exercises/_devices.md): heal the
                        // SharedPreferences so both auto-reconnects work without re-pairing.
                        knownPolarDeviceRepository.healFromBackup()
                        knownScaleRepository.healFromBackup()
                        refreshSyncStatus()
                        _uiState.value = _uiState.value.copy(
                            profile = profileRepo.get(),
                            syncRestoreResult = result,
                        )
                    } finally {
                        // Also heal a partial/cancelled restore before releasing the upload lock.
                        withContext(NonCancellable + Dispatchers.IO) {
                            workoutRepository.migrateOldSessionFiles()
                            exerciseRepository.reload()
                            routineRepository.reload()
                            dataChangedSignal.notifyExercisesChanged()
                            dataChangedSignal.notifyRoutinesChanged()
                            homeStateLoader.refresh(force = true)
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                appLogger.e(TAG, "Restore failed", e)
                _uiState.value = _uiState.value.copy(syncRestoreResult = "Restore failed: ${e.message}")
            } finally {
                _uiState.value = _uiState.value.copy(syncIsRestoring = false)
            }
        }
    }

    /**
     * Write pulled files to disk, pull-only: never delete a local file the server lacks,
     * skip one whose bytes already match, and set the repo ledger to SENT for
     * exercises/routines so the next push doesn't bounce them back. Returns the summary line.
     *
     * Overwriting a same-path local file with different bytes stashes the local bytes
     * first under `gymdata/_conflicts/<timestamp>/` (best-effort, never fails the
     * restore) and counts the file as overwritten — a same-path local draft newer than
     * the server copy is recoverable by hand instead of silently destroyed. There is no
     * merge UI; `_conflicts/` is local-only (never enqueued, never matched by the
     * restore allowlist) and rides the tar backup. Prune it by hand if it grows.
     */
    private suspend fun applyRestoredFiles(files: List<Pair<String, ByteArray>>, downloadFailures: Int = 0): RestoreCounts {
        if (files.any { it.first.startsWith("history/") }) workoutRepository.invalidateRestoredHistory()
        var restoredExercises = 0
        var restoredRoutines = 0
        var restoredOther = 0
        var overwritten = 0
        var failed = downloadFailures
        val conflictStamp = java.time.LocalDateTime.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")) +
            "-" + java.util.UUID.randomUUID().toString().take(8)
        for ((relPath, bytes) in files) {
            // Allowlist, not just traversal check: the server must never make the phone
            // overwrite sync ledgers, logs, caches or derived sidecars (Sprint 1).
            if (!RestorePathPolicy.isAllowedRestorePath(relPath)) { failed++; continue }
            val target = java.io.File(fileManager.root, relPath)
            // Hash + file I/O off the Main thread — restore batches can be hundreds of files.
            val write = withContext(Dispatchers.IO) {
                val stash = java.io.File(fileManager.root, conflictBackupRelPath(relPath, conflictStamp))
                writeRestoredFileSafely(target, stash, bytes)
            }
            if (!write.wrote) appLogger.w(TAG, "Restore skipped $relPath: unable to preserve or write local data")
            else if (write.overwroteLocal) appLogger.i(TAG, "Restore saved the previous copy of $relPath")
            if (write.unchanged) {
                if (relPath.startsWith("exercises/") || relPath.startsWith("routines/")) {
                    repoLedgerRepository.markRestored(relPath, write.hash)
                }
                continue
            }
            if (!write.wrote) { failed++; continue }
            if (write.overwroteLocal) overwritten++
            when {
                relPath.startsWith("exercises/") -> {
                    // exercises/_settings.md is the file-backed user profile, not an
                    // exercise (see UserProfileRepository) — restored and ledger-marked
                    // like everything else, just counted separately.
                    if (relPath.substringAfterLast('/').startsWith("_")) restoredOther++
                    else restoredExercises++
                    repoLedgerRepository.markRestored(relPath, write.hash)
                }
                relPath.startsWith("routines/") -> {
                    restoredRoutines++
                    repoLedgerRepository.markRestored(relPath, write.hash)
                }
                else -> restoredOther++
            }
        }
        return RestoreCounts(restoredExercises, restoredRoutines, restoredOther, overwritten, failed)
    }

    private fun RestoreCounts.summary(): String =
        buildRestoreSummary(exercises, routines, other, overwritten, failed)

    /** Fallback restore: `GET /v1/manifest`, then batched `POST /v1/repo/files`. */
    private suspend fun restoreViaManifest(serverUrl: String, token: String): String? {
        val manifest = restoreApi.fetchManifest(serverUrl, token)
        if (manifest !is RestoreResult.Manifest) return null
        // Only pull what's missing or hash-mismatched (file reads on IO dispatcher).
        val wanted = withContext(Dispatchers.IO) {
            manifest.entries.filter { entry ->
                if (!RestorePathPolicy.isAllowedRestorePath(entry.relPath)) return@filter false
                val target = java.io.File(fileManager.root, entry.relPath)
                val localHash = if (target.exists()) {
                    "sha256:" + java.security.MessageDigest.getInstance("SHA-256")
                        .digest(target.readBytes()).joinToString("") { "%02x".format(it) }
                } else null
                localHash != entry.contentHash
            }
        }
        if (wanted.isEmpty()) return "Already in sync, nothing to restore"

        return restoreInBatches(
            wanted,
            fetch = { paths -> restoreApi.fetchFiles(serverUrl, token, paths) },
            apply = { files, failures -> applyRestoredFiles(files, failures) },
        ).summary()
    }

    // ─── Backup round-trip check (docs/BACKUP.md §3.7) ──────────────────────

    /** Compares the server manifest and repairs locally available missing files. */
    fun verifyBackupRoundTrip() {
        if (_uiState.value.backupVerifyRunning) return
        _uiState.value = _uiState.value.copy(
            backupVerifyRunning = true,
            backupVerifyProgress = "Starting backup check…",
            backupVerifyError = null,
            backupVerifyReport = null,
            backupResolveMessage = null,
        )
        viewModelScope.launch {
            val outcome = backupVerifier.run(repair = true) { progress ->
                _uiState.value = _uiState.value.copy(backupVerifyProgress = progress)
            }
            refreshSyncStatus()
            val (error, report) = backupVerifyOutcomeBox(outcome)
            _uiState.value = _uiState.value.copy(
                backupVerifyRunning = false,
                backupVerifyProgress = null,
                backupVerifyError = error,
                backupVerifyReport = report,
            )
        }
    }

    /** User has explicitly chosen the phone versions listed in the latest comparison. */
    fun usePhoneForBackupConflicts() {
        val conflicts = _uiState.value.backupVerifyReport?.conflicts.orEmpty()
        if (conflicts.isEmpty() || _uiState.value.backupVerifyRunning) return
        _uiState.value = _uiState.value.copy(
            backupVerifyRunning = true, backupVerifyProgress = "Resolving conflicts…", backupResolveMessage = null,
        )
        viewModelScope.launch {
            try {
                val resolved = backupVerifier.resolveFromPhone(conflicts) { progress ->
                    _uiState.value = _uiState.value.copy(backupVerifyProgress = progress)
                }
                val outcome = backupVerifier.run { progress ->
                    _uiState.value = _uiState.value.copy(backupVerifyProgress = progress)
                }
                val (error, report) = backupVerifyOutcomeBox(outcome)
                _uiState.value = _uiState.value.copy(
                    backupVerifyError = error,
                    backupVerifyReport = report,
                    backupResolveMessage = "Applied ${resolved.applied}/${conflicts.size} phone versions." +
                        resolved.errors.take(3).joinToString(separator = "; ", prefix = if (resolved.errors.isEmpty()) "" else " "),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                appLogger.e(TAG, "Conflict resolution failed", e)
                _uiState.value = _uiState.value.copy(backupVerifyError = "Conflict resolution failed: ${e.message}")
            } finally {
                _uiState.value = _uiState.value.copy(backupVerifyRunning = false, backupVerifyProgress = null)
                refreshSyncStatus()
            }
        }
    }

    // ─── ECG debug send (docs/SYNC.md "Fourth record type: raw ECG") ────────

    /**
     * Records ~10s of raw ECG from the currently connected Polar device and immediately
     * queues+sends it via the same [EcgSyncLedgerRepository]/[EcgSyncWorker] pipeline a
     * real workout session uses — a manual way to exercise `POST /v1/ecg` end to end
     * without needing to run a full session. Uses a synthetic id (`debug-{timestamp}`, not
     * a real 8-hex session id) so the server can tell debug uploads apart from genuine
     * session ECG recordings if it ever needs to.
     *
     * Requires a connected Polar device (checked via [PolarManager.connectionState]) and a
     * configured sync server — same requirement as "Invia", since a
     * debug recording with nowhere to send it would just accumulate on disk.
     */
    fun sendDebugEcg() {
        when (
            ecgDebugGate(
                polarConnected = polarManager.connectionState.value == ConnectionState.CONNECTED,
                serverConfigured = syncConfigRepository.isConfigured(),
            )
        ) {
            EcgDebugGate.NO_POLAR -> {
                _uiState.value = _uiState.value.copy(ecgDebugResult = "Polar not connected")
                return
            }
            EcgDebugGate.NO_SERVER -> {
                _uiState.value = _uiState.value.copy(ecgDebugResult = "Server sync not configured")
                return
            }
            EcgDebugGate.READY -> Unit
        }

        val debugId = "debug-${System.currentTimeMillis()}"
        val totalSeconds = (DEBUG_ECG_RECORD_MILLIS / 1000L).toInt()
        _uiState.value = _uiState.value.copy(
            ecgDebugRecording = true,
            ecgDebugSecondsLeft = totalSeconds,
            ecgDebugResult = null,
        )
        viewModelScope.launch {
            // Explicit live-data request: leave HR standby (e.g. afternoon, parked after the
            // skipped readiness) so the strap is actually streaming during the recording.
            polarManager.resumeLiveHr()
            polarManager.startEcgRecording(debugId)
            // Countdown shown in the button label — one tick per second, ticking down to 0
            // rather than up, so what's on screen matches "time remaining" directly.
            for (secondsLeft in totalSeconds - 1 downTo 0) {
                kotlinx.coroutines.delay(1_000L)
                _uiState.value = _uiState.value.copy(ecgDebugSecondsLeft = secondsLeft)
            }
            polarManager.stopEcgRecording()

            val fileSize = polarManager.ecgFileSize(debugId)
            if (fileSize <= 0L) {
                _uiState.value = _uiState.value.copy(
                    ecgDebugRecording = false,
                    ecgDebugResult = "No data recorded (Polar sent no ECG samples)",
                )
                return@launch
            }

            withContext(Dispatchers.IO) {
                val file = polarManager.ecgFileFor(debugId)
                ecgSyncLedgerRepository.enqueue(debugId, "ecg/${debugId}.ecg", file.readBytes())
            }
            // Debug send is an explicit action — force past the toggle.
            EcgSyncWorker.Scheduler.runExpedited(appContext, force = true)
            refreshSyncStatus()

            _uiState.value = _uiState.value.copy(
                ecgDebugRecording = false,
                    ecgDebugResult = "Recorded $fileSize bytes, queued for upload ($debugId)",
            )
        }
    }

    // ─── Step-counter debug (SYNC.md § Daily step average) ───────────────────

    /**
     * Confirms the Health Connect steps path actually works end to end — Health Connect
     * installed, permission granted, a real value comes back — without waiting for the next
     * readiness test. See [HealthConnectStepsReader]'s class doc for why this reads through
     * Health Connect rather than the raw `TYPE_STEP_COUNTER` sensor.
     *
     * Deliberately uses [StepLedgerRepository.peek] rather than
     * [StepLedgerRepository.recordReadingAndComputeAverage]: this button can be pressed any
     * number of times, and must never itself advance/consume the checkpoint the real
     * readiness flow diffs against, or it would corrupt the next real reading's day-span.
     *
     * "Ultime 24h" in the UI label is the delta since the last saved checkpoint (usually
     * yesterday's readiness test), not a literal rolling 24h window (see SYNC.md).
     */
    fun checkStepCounterDebug() {
        if (_uiState.value.stepDebugRunning) return
        _uiState.value = _uiState.value.copy(stepDebugRunning = true, stepDebugResult = null)
        viewModelScope.launch {
            if (!healthConnectStepsReader.isAvailable()) {
                _uiState.value = _uiState.value.copy(
                    stepDebugRunning = false,
                    stepDebugResult = "Health Connect not available on this device",
                )
                return@launch
            }
            if (!healthConnectStepsReader.hasReadPermission()) {
                _uiState.value = _uiState.value.copy(
                    stepDebugRunning = false,
                    stepDebugResult = "Steps permission (Health Connect) not granted — reopen the Heart screen to request it",
                )
                return@launch
            }

            val reading = stepLedgerRepository.peek(healthConnectStepsReader)
            val resultText = if (reading != null) {
                "OK — steps since last checkpoint: ${reading.avgStepsPerDay.toInt()}" +
                    if (reading.daysSpanned == 1) " (1 day)." else " over ${reading.daysSpanned} days (average)."
            } else {
                "OK, permission granted, but no previous checkpoint to compare (first readiness test not done yet)."
            }
            _uiState.value = _uiState.value.copy(stepDebugRunning = false, stepDebugResult = resultText)
        }
    }

    companion object {
        private const val TAG = "OptionsViewModel"
        private const val DEBUG_ECG_RECORD_MILLIS = 10_000L
        private const val RESYNC_PROGRESS_TIMEOUT_MILLIS = 60_000L
        /** Live HR sampling window for the Polar self-test below. */
        private const val POLAR_SELF_TEST_SECONDS = 60
        /** How long the self-test hunts the strap before giving up. */
        private const val POLAR_SEARCH_TIMEOUT_SECONDS = 30
    }

    // ─── Polar self-test (Options → Debug) ───────────────────────────────────────

    /**
     * End-to-end check of the session-metrics pipeline without a workout: samples live HR
     * from the connected strap for [POLAR_SELF_TEST_SECONDS], then runs the pure
     * [PolarSelfTest] formula checks on synthetic fixtures and reports everything.
     *
     * Read-only by construction — it only *collects* `PolarManager.heartRate` (waking the
     * stream from standby first via `resumeLiveHr()`, so a parked strap isn't misreported
     * as silent) and runs pure functions. It never starts a session, never writes history/sidecars, never enqueues
     * sync: pressing it any number of times leaves the workout list untouched (same
     * guarantee as the step-counter debug's checkpoint rule above).
     */
    fun runPolarSelfTest() {
        if (_uiState.value.polarSelfTestRunning) return
        _uiState.value = _uiState.value.copy(
            polarSelfTestRunning = true,
            polarSelfTestSearching = false,
            polarSelfTestSecondsLeft = POLAR_SELF_TEST_SECONDS,
            polarSelfTestResult = null,
        )
        viewModelScope.launch {
            // Not connected yet: hunt the strap from here, no detour to the Heart
            // screen. Permissions are requested centrally on the Home screen, so a
            // miss here only means the user revoked them afterwards.
            if (polarManager.connectionState.value != ConnectionState.CONNECTED) {
                if (!hasBlePermissions()) {
                    _uiState.value = _uiState.value.copy(
                        polarSelfTestRunning = false,
                        polarSelfTestResult = "Missing Bluetooth permissions — open the main screen to grant them and retry",
                    )
                    return@launch
                }
                val searchSeconds = POLAR_SEARCH_TIMEOUT_SECONDS
                _uiState.value = _uiState.value.copy(
                    polarSelfTestSearching = true,
                    polarSelfTestSecondsLeft = searchSeconds,
                )
                try {
                    polarManager.startScan()
                } catch (e: SecurityException) {
                    _uiState.value = _uiState.value.copy(
                        polarSelfTestRunning = false,
                        polarSelfTestSearching = false,
                        polarSelfTestResult = "Missing Bluetooth permissions — open the main screen to grant them and retry",
                    )
                    return@launch
                }
                val ticker = launch {
                    for (secondsLeft in searchSeconds - 1 downTo 0) {
                        kotlinx.coroutines.delay(1_000L)
                        _uiState.value = _uiState.value.copy(polarSelfTestSecondsLeft = secondsLeft)
                    }
                }
                val connected = try {
                    kotlinx.coroutines.withTimeoutOrNull(searchSeconds * 1_000L) {
                        polarManager.connectionState.first { it == ConnectionState.CONNECTED }
                    } != null
                } finally {
                    ticker.cancel()
                    polarManager.stopScan()
                }
                if (!connected) {
                    val hint = if (polarManager.hasKnownDevice()) {
                        "Polar not found within ${searchSeconds}s — turn it on, bring it closer and retry"
                    } else {
                        "No strap ever connected — open the Heart screen for the first connection, then retry from here"
                    }
                    _uiState.value = _uiState.value.copy(
                        polarSelfTestRunning = false,
                        polarSelfTestSearching = false,
                        polarSelfTestResult = hint,
                    )
                    return@launch
                }
                _uiState.value = _uiState.value.copy(polarSelfTestSearching = false)
            }
            // Explicit live-data request: leave HR standby (e.g. afternoon, parked after the
            // skipped readiness) — otherwise the sample collection below would see zero
            // samples and misreport a healthy-but-parked strap as silent. Still read-only:
            // resuming the stream writes no history/sidecars and enqueues no sync.
            polarManager.resumeLiveHr()
            val totalSeconds = POLAR_SELF_TEST_SECONDS
            _uiState.value = _uiState.value.copy(polarSelfTestSecondsLeft = totalSeconds)
            val samples = mutableListOf<Int>()
            val collectJob = launch {
                polarManager.heartRate.collect { hr ->
                    if (hr != null && hr > 0) samples += hr
                }
            }
            try {
                // Same countdown shape as the ECG debug above: ticks down to 0.
                for (secondsLeft in totalSeconds - 1 downTo 0) {
                    kotlinx.coroutines.delay(1_000L)
                    _uiState.value = _uiState.value.copy(polarSelfTestSecondsLeft = secondsLeft)
                }
            } finally {
                collectJob.cancel()
            }
            val liveSummary = polarSelfTestLiveSummary(samples, totalSeconds)
            val report = PolarSelfTest.formatReport(liveSummary, PolarSelfTest.runOfflineChecks())
            _uiState.value = _uiState.value.copy(
                polarSelfTestRunning = false,
                polarSelfTestSearching = false,
                polarSelfTestResult = report,
            )
        }
    }

    private fun hasBlePermissions(): Boolean {
        val perms = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            arrayOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return perms.all {
            androidx.core.content.ContextCompat.checkSelfPermission(appContext, it) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }
}

/**
 * RelPath (under `gymdata/`) where a locally-overwritten file's bytes are stashed before
 * a restore overwrites them — one timestamped dir per restore run. Pure, unit-tested.
 */
internal fun conflictBackupRelPath(relPath: String, conflictStamp: String): String =
    "_conflicts/$conflictStamp/$relPath"

/** Summary line for [OptionsViewModel.applyRestoredFiles] — pure, unit-tested. */
internal fun buildRestoreSummary(
    exercises: Int,
    routines: Int,
    other: Int,
    overwritten: Int,
    failed: Int,
): String = buildString {
    append("Restored $exercises exercises, $routines routines")
    if (other > 0) append(", $other other files")
    if (overwritten > 0) append(", $overwritten overwritten (local copy in _conflicts/)")
    if (failed > 0) append(" ($failed failed)")
}
