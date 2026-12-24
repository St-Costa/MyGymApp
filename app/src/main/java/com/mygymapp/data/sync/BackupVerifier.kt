package com.mygymapp.data.sync

import com.mygymapp.data.repository.FileManager
import com.mygymapp.data.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One changed exercise/routine, rendered git-diffstat-style: `<displayName>  -+++`. */
data class BackupDiffEntry(
    /** Human name from the file's `name:` frontmatter (falls back to the de-slugged filename). */
    val displayName: String,
    /** Lines added vs. the version the server had before this push (all lines, for a brand-new file). */
    val added: Int,
    /** Lines removed vs. the previous server version (0 for a brand-new file). */
    val removed: Int,
)

/** Which section a [BackupError] is rendered under. */
enum class BackupErrorCategory { EXERCISE, ROUTINE, SESSION, READINESS, SCALE, ECG, OTHER }

/**
 * One file the server rejected or that failed to transfer. Shown as a red row *inside its
 * own section* (Esercizi / Routine / Sessioni), same shape as a diff row but with the raw
 * filename: `push-rt-b997ec72.md → HTTP 422: contentHash mismatch`.
 */
data class BackupError(
    val category: BackupErrorCategory,
    /** Full filename, e.g. `calf-raise-ex-7ca58254.md` — errors use the raw name, not `name:`. */
    val fileName: String,
    /** HTTP code + any server message, or the exception summary. */
    val detail: String,
)

/** Hashes shown to the user when deciding whether to replace a server version. */
data class BackupConflict(
    val type: BackupRecordType,
    val relPath: String,
    val localHash: String,
    val serverHash: String,
)

data class BackupResolveResult(val applied: Int, val errors: List<String>)

/**
 * Structured result of a full-store backup round-trip (docs/BACKUP.md §3.7).
 *
 * [exercises] / [routines]: files this run actually pushed, each with its line diffstat.
 * [exercisesMatching]/[exercisesLocal] etc. drive the `(X/Y allineate)` count in each
 * section header — Y is how many such files exist on the phone, X how many are byte-for-
 * byte on the server after this run. Sessions (`history/**/*.md`) are count-only.
 * [sessionsChanged] names the differing sessions (backfill case).
 * [errors]: each rendered under its own section; all also written to `gymdata/logs/app.log`.
 */
data class BackupVerifyReport(
    val exercises: List<BackupDiffEntry> = emptyList(),
    val routines: List<BackupDiffEntry> = emptyList(),
    val exercisesLocal: Int = 0,
    val exercisesMatching: Int = 0,
    val routinesLocal: Int = 0,
    val routinesMatching: Int = 0,
    val sessionsLocal: Int = 0,
    val sessionsMatching: Int = 0,
    val sessionsChanged: List<String> = emptyList(),
    val readinessLocal: Int = 0,
    val readinessMatching: Int = 0,
    val scaleLocal: Int = 0,
    val scaleMatching: Int = 0,
    val ecgLocal: Int = 0,
    val ecgMatching: Int = 0,
    val ecgServerOnly: Int = 0,
    val ecgUnverified: Int = 0,
    val otherLocal: Int = 0,
    val otherMatching: Int = 0,
    val errors: List<BackupError> = emptyList(),
    val conflicts: List<BackupConflict> = emptyList(),
    /** Wall time of the whole round-trip (manifest → pushes → read-back). */
    val elapsedMs: Long = 0,
    /** Total bytes actually uploaded this run (sum of the pushed files' sizes). */
    val bytesUploaded: Long = 0,
) {
    fun errorsOf(cat: BackupErrorCategory) = errors.filter { it.category == cat }

    val allGood: Boolean
        get() = errors.isEmpty() &&
            exercisesMatching == exercisesLocal &&
            routinesMatching == routinesLocal &&
            sessionsMatching == sessionsLocal &&
            readinessMatching == readinessLocal && scaleMatching == scaleLocal &&
            ecgMatching == ecgLocal && ecgUnverified == 0 && otherMatching == otherLocal
}

sealed interface BackupVerifyOutcome {
    data class HardFail(val reason: String) : BackupVerifyOutcome
    data class Done(val report: BackupVerifyReport) : BackupVerifyOutcome
}

/**
 * Terminal verify-box content, shared by Options ("Verifica backup") and the
 * end-of-session summary (ISM-25/26): exactly one of error/report is ever set
 * (HardFail → error, Done → report). Callers clear `running`/`progress`
 * alongside. Pure so both boxes stay in sync by construction instead of by
 * two copies of the same `when` drifting apart.
 */
fun backupVerifyOutcomeBox(outcome: BackupVerifyOutcome): Pair<String?, BackupVerifyReport?> =
    when (outcome) {
        is BackupVerifyOutcome.HardFail -> outcome.reason to null
        is BackupVerifyOutcome.Done -> null to outcome.report
    }

/** Compares a fresh server manifest and optionally repairs files absent from the server. */
@Singleton
class BackupVerifier @Inject constructor(
    private val fileManager: FileManager,
    private val repoLedgerRepository: RepoLedgerRepository,
    private val repoSyncApi: RepoSyncApi,
    private val restoreApi: RestoreApi,
    private val config: SyncConfigRepository,
    private val appLogger: AppLogger,
    private val healthProbe: SyncHealthProbe,
    private val ecgLedger: EcgSyncLedgerRepository,
    private val repairApi: BackupRepairApi,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) {
    private companion object {
        const val TAG = "BackupVerifier"

        /** Types delivered through the repo pipeline and tracked by [RepoLedgerRepository]. */
        val REPO_TYPES = setOf(BackupRecordType.EXERCISE, BackupRecordType.ROUTINE, BackupRecordType.OTHER)
    }

    /** Apply explicitly selected phone versions only against the server hashes the user saw. */
    suspend fun resolveFromPhone(
        conflicts: List<BackupConflict>,
        onProgress: (String) -> Unit = {},
    ): BackupResolveResult = withContext(Dispatchers.IO) {
        RepoSyncCoordinator.withLock {
            if (!config.isConfigured()) return@withLock BackupResolveResult(0, listOf("Server sync not configured"))
            val serverUrl = config.serverUrl()
            val token = config.bearerToken()
            val preflight = healthProbe.check(serverUrl, token)
            if (!preflight.available) return@withLock BackupResolveResult(0, listOf("Server unreachable: ${preflight.reason}"))
            val inventory = collectBackupInventory(fileManager.root, ecgLedger.getAll()).associateBy { it.type to it.relPath }
            val repoRows = repoLedgerRepository.getAll().associateBy { it.relPath }
            val errors = mutableListOf<String>()
            var applied = 0
            for ((index, conflict) in conflicts.withIndex()) {
                onProgress("Resolving ${index + 1}/${conflicts.size}…")
                val record = inventory[conflict.type to conflict.relPath]
                if (record == null) {
                    errors += "${conflict.relPath}: file is no longer available"
                    continue
                }
                if (repoRows[conflict.relPath]?.op == "delete") {
                    errors += "${conflict.relPath}: a deletion is pending"
                    continue
                }
                val bytes = try { record.file.readBytes() } catch (e: java.io.IOException) {
                    errors += "${conflict.relPath}: ${e.message}"
                    continue
                }
                if (repoLedgerRepository.hashOf(bytes) != conflict.localHash) {
                    errors += "${conflict.relPath}: phone file changed; check again"
                    continue
                }
                val failure = if (record.type in REPO_TYPES) {
                    val temp = File.createTempFile("backup-resolve-", ".tmp", appContext.cacheDir)
                    try {
                        temp.writeBytes(bytes)
                        when (val result = SyncRequestContext.with(preflight) {
                            repoSyncApi.postBulk(serverUrl, token, com.mygymapp.BuildConfig.VERSION_NAME,
                                listOf(RepoBulkEntry(record.relPath, "upsert", conflict.localHash, temp,
                                    conflict.serverHash, mustExist = true)))
                        }) {
                            is RepoBulkOutcome.Failure -> result.reason
                            is RepoBulkOutcome.Applied -> {
                                val item = result.results.singleOrNull()
                                if (item != null && item.relPath == record.relPath && item.isSuccess) null
                                else item?.error ?: "Invalid server receipt"
                            }
                        }
                    } finally { temp.delete() }
                } else {
                    when (val result = SyncRequestContext.with(preflight) {
                        repairApi.post(serverUrl, token, record, bytes, baseHash = conflict.serverHash)
                    }) {
                        is SyncResult.Success -> null
                        is SyncResult.Failure -> result.reason
                    }
                }
                if (failure == null) applied++ else errors += "${conflict.relPath}: $failure"
            }
            appLogger.i(TAG, "Conflict resolution requested=${conflicts.size}, applied=$applied, errors=${errors.size}")
            BackupResolveResult(applied, errors)
        }
    }

    suspend fun run(
        repair: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): BackupVerifyOutcome = withContext(Dispatchers.IO) {
        RepoSyncCoordinator.withLock {
            try {
                val startedAt = System.currentTimeMillis()
                if (!config.isConfigured()) return@withLock BackupVerifyOutcome.HardFail("Server sync not configured")
                val serverUrl = config.serverUrl()
                val token = config.bearerToken()
                onProgress("Checking connection…")
                val preflight = healthProbe.check(serverUrl, token)
                if (!preflight.available) return@withLock BackupVerifyOutcome.HardFail("Server unreachable: ${preflight.reason}")

                onProgress("Checking local files…")
                val root = fileManager.root
                val ecgRows = ecgLedger.getAll()
                val records = collectBackupInventory(root, ecgRows)
                if (records.isEmpty() && ecgRows.none {
                        it.isRelevantEcgReceipt() || it.status == SyncStatus.PENDING || it.status == SyncStatus.FAILED
                    }
                ) {
                    return@withLock BackupVerifyOutcome.HardFail("Nothing to verify")
                }
                val repoRows = repoLedgerRepository.getAll().associateBy { it.relPath }

                onProgress("Comparing with the server…")
                fun manifest(): RestoreResult = restoreApi.fetchManifest(serverUrl, token, fresh = true)
                val first = when (val result = manifest()) {
                    is RestoreResult.Manifest -> result.entries.associate { it.relPath to it.contentHash }
                    is RestoreResult.Failure -> return@withLock BackupVerifyOutcome.HardFail("Manifest not retrieved: ${result.reason}")
                    else -> return@withLock BackupVerifyOutcome.HardFail("Unexpected manifest response")
                }
                val failures = mutableMapOf<String, String>()
                var bytesUploaded = 0L
                var attempted = 0
                var repaired = 0
                for ((index, record) in records.withIndex()) {
                    onProgress("Checking ${index + 1}/${records.size}…")
                    val bytes = try { record.file.readBytes() } catch (e: java.io.IOException) {
                        failures[record.relPath] = "Cannot read local file: ${e.message}"
                        continue
                    }
                    if (compareBackupHash(repoLedgerRepository.hashOf(bytes), first[record.relPath]) != BackupComparison.MISSING) continue
                    if (record.type == BackupRecordType.SESSION && first.keys.any {
                            it != record.relPath && it.matches(Regex("""\d{4}/\d{2}/[^/]+_${Regex.escape(record.id)}\.md"""))
                        }
                    ) {
                        failures[record.relPath] = "A session with the same ID exists at another server path"
                        continue
                    }
                    if (!repair) continue
                    if (repoRows[record.relPath]?.op == "delete") {
                        failures[record.relPath] = "Local deletion is pending; file was not restored"
                        continue
                    }
                    onProgress("Repairing ${++attempted} missing files…")
                    when (val result = SyncRequestContext.with(preflight) {
                        repairApi.post(serverUrl, token, record, bytes)
                    }) {
                        is SyncResult.Success -> { repaired++; bytesUploaded += result.bytesSent }
                        is SyncResult.Failure -> failures[record.relPath] = result.reason
                    }
                }
                val finalManifest = if (attempted > 0) {
                    onProgress("Verifying repaired files…")
                    when (val result = manifest()) {
                        is RestoreResult.Manifest -> result.entries.associate { it.relPath to it.contentHash }
                        is RestoreResult.Failure -> return@withLock BackupVerifyOutcome.HardFail("Repair attempted, but verification failed: ${result.reason}")
                        else -> return@withLock BackupVerifyOutcome.HardFail("Unexpected verification response")
                    }
                } else first

                fun category(type: BackupRecordType): BackupErrorCategory = when (type) {
                    BackupRecordType.EXERCISE -> BackupErrorCategory.EXERCISE
                    BackupRecordType.ROUTINE -> BackupErrorCategory.ROUTINE
                    BackupRecordType.SESSION -> BackupErrorCategory.SESSION
                    BackupRecordType.READINESS -> BackupErrorCategory.READINESS
                    BackupRecordType.SCALE -> BackupErrorCategory.SCALE
                    BackupRecordType.ECG -> BackupErrorCategory.ECG
                    BackupRecordType.OTHER -> BackupErrorCategory.OTHER
                }
                val errors = mutableListOf<BackupError>()
                val conflicts = mutableListOf<BackupConflict>()
                val local = mutableMapOf<BackupRecordType, Int>()
                val matching = mutableMapOf<BackupRecordType, Int>()
                val confirmedRepoHashes = mutableMapOf<String, String>()
                for (record in records) {
                    local[record.type] = (local[record.type] ?: 0) + 1
                    var localHash: String? = null
                    val comparison = try {
                        val computed = repoLedgerRepository.hashOf(record.file.readBytes())
                        localHash = computed
                        compareBackupHash(computed, finalManifest[record.relPath])
                    } catch (e: java.io.IOException) {
                        failures[record.relPath] = "Cannot read local file: ${e.message}"
                        null
                    }
                    if (comparison == BackupComparison.MATCH && record.relPath !in failures) {
                        matching[record.type] = (matching[record.type] ?: 0) + 1
                        if (record.type in REPO_TYPES) confirmedRepoHashes[record.relPath] = localHash!!
                    } else {
                        if (comparison == BackupComparison.CONFLICT && record.relPath !in failures) {
                            conflicts += BackupConflict(record.type, record.relPath, localHash!!, finalManifest.getValue(record.relPath))
                        }
                        val detail = failures[record.relPath] ?: when (comparison) {
                            BackupComparison.MISSING -> "Missing from server"
                            BackupComparison.CONFLICT -> "Conflict: server content differs; no overwrite"
                            else -> "Could not verify"
                        }
                        errors += BackupError(category(record.type), record.file.name, detail)
                    }
                }
                repoLedgerRepository.confirmOnServer(confirmedRepoHashes)
                ecgRows.filter {
                    (it.status == SyncStatus.PENDING || it.status == SyncStatus.FAILED) &&
                        !File(root, it.relPath).isFile
                }.forEach { row ->
                    errors += BackupError(BackupErrorCategory.ECG, row.sessionId,
                        "Queued ECG is missing from the phone; cannot repair")
                }
                var ecgServerOnly = 0
                var ecgUnverified = 0
                ecgRows.filter { it.isRelevantEcgReceipt() && !File(root, it.relPath).isFile }.forEach { row ->
                    val serverHash = finalManifest[row.relPath]
                    when {
                        serverHash == null -> errors += BackupError(BackupErrorCategory.ECG, row.sessionId,
                            "Missing on server and no longer on phone; cannot repair")
                        row.rawContentHash.isBlank() -> { ecgServerOnly++; ecgUnverified++ }
                        serverHash == row.rawContentHash -> ecgServerOnly++
                        else -> errors += BackupError(BackupErrorCategory.ECG, row.sessionId,
                            "Server content differs and the phone copy is gone; cannot repair")
                    }
                }
                fun total(type: BackupRecordType) = local[type] ?: 0
                fun aligned(type: BackupRecordType) = matching[type] ?: 0
                val report = BackupVerifyReport(
                    exercisesLocal = total(BackupRecordType.EXERCISE), exercisesMatching = aligned(BackupRecordType.EXERCISE),
                    routinesLocal = total(BackupRecordType.ROUTINE), routinesMatching = aligned(BackupRecordType.ROUTINE),
                    sessionsLocal = total(BackupRecordType.SESSION), sessionsMatching = aligned(BackupRecordType.SESSION),
                    readinessLocal = total(BackupRecordType.READINESS), readinessMatching = aligned(BackupRecordType.READINESS),
                    scaleLocal = total(BackupRecordType.SCALE), scaleMatching = aligned(BackupRecordType.SCALE),
                    ecgLocal = total(BackupRecordType.ECG), ecgMatching = aligned(BackupRecordType.ECG),
                    ecgServerOnly = ecgServerOnly, ecgUnverified = ecgUnverified,
                    otherLocal = total(BackupRecordType.OTHER), otherMatching = aligned(BackupRecordType.OTHER),
                    errors = errors, conflicts = conflicts,
                    elapsedMs = System.currentTimeMillis() - startedAt, bytesUploaded = bytesUploaded,
                )
                appLogger.i(TAG, "Backup ${if (repair) "repair" else "check"}: local=${records.size}, attempted=$attempted, repaired=$repaired, errors=${errors.size}, elapsedMs=${report.elapsedMs}, bytes=$bytesUploaded")
                BackupVerifyOutcome.Done(report)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                appLogger.e(TAG, "Backup verification failed", e)
                BackupVerifyOutcome.HardFail("Backup check failed: ${e.message ?: "unknown error"}")
            }
        }
    }


}

/** Ghost sessions are deliberately discarded; expired real recordings need an explicit report. */
internal fun EcgSyncLedgerEntry.isRelevantEcgReceipt(): Boolean =
    status == SyncStatus.SENT || (status == SyncStatus.EXPIRED &&
        !lastError.contains("ghost session", ignoreCase = true) &&
        !lastError.contains("ecg file and session not found", ignoreCase = true))

/**
 * git-style line diffstat between [old] and [new] bytes: a line present in old but not new
 * (by count) is a removal, present in new but not old is an addition. Multiset difference,
 * not an LCS — good enough for a small YAML file and cheap. A brand-new file (`old` empty)
 * counts every line as added, at least 1.
 *
 * Top-level + `internal` so it's unit-testable without constructing a [BackupVerifier].
 */
internal fun lineDiffStat(old: ByteArray, new: ByteArray): Pair<Int, Int> {
    if (old.isEmpty()) return String(new).count { it == '\n' }.coerceAtLeast(1) to 0
    val oldCounts = HashMap<String, Int>()
    for (l in String(old).split('\n')) oldCounts[l] = (oldCounts[l] ?: 0) + 1
    val newCounts = HashMap<String, Int>()
    for (l in String(new).split('\n')) newCounts[l] = (newCounts[l] ?: 0) + 1
    var added = 0
    var removed = 0
    for ((line, n) in newCounts) added += (n - (oldCounts[line] ?: 0)).coerceAtLeast(0)
    for ((line, n) in oldCounts) removed += (n - (newCounts[line] ?: 0)).coerceAtLeast(0)
    return added to removed
}
