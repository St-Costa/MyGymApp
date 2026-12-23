package com.mygymapp.data.sync

import com.mygymapp.data.repository.FileManager
import com.mygymapp.data.util.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local durable ledger for scale weigh-in sync — the third independent record type
 * alongside sessions ([SyncLedgerRepository]) and readiness ([ReadinessLedgerRepository]).
 * Same deliberate non-generalization reasoning as readiness (docs/SYNC.md
 * "Extensibility"): a dedicated small class per record type instead of touching what's
 * already verified in production.
 *
 * One difference from the other two: a weigh-in's ID is an ISO date string (`2026-08-05`),
 * not an 8-hex UUID — see [com.mygymapp.data.repository.ScaleHistoryRepository], "one
 * weigh-in per calendar day, overwrite on re-save same day." That's still fine as a YAML
 * map key here (quoted the same defensive way as the other two ledgers) and as the
 * idempotency key server-side — a same-day re-weigh naturally produces a content-hash
 * update to the same id, handled by the existing "different hash for known id = update"
 * rule (docs/SYNC.md §2.2 step 5), not a new row.
 */
@Singleton
class ScaleWeighInLedgerRepository @Inject constructor(
    private val fileManager: FileManager,
) {
    private val mutex = Mutex()
    private val loadSettings = LoadSettings.builder().build()

    private fun ledgerFile(): File = File(fileManager.getDir("_sync"), "scale_state.yml")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun hashOf(file: File): String = "sha256:${sha256(file.readBytes())}"

    private fun readAllUnlocked(): MutableMap<String, SyncLedgerEntry> {
        val file = ledgerFile()
        if (!file.exists()) return mutableMapOf()
        val raw = try {
            file.readText()
        } catch (_: Exception) {
            return mutableMapOf()
        }
        if (raw.isBlank()) return mutableMapOf()
        val root = try {
            Load(loadSettings).loadFromString(raw)
        } catch (_: Exception) {
            quarantineCorruptFile(file)
            null
        }
        val entriesMap = (root as? Map<*, Any?>)?.get("weighIns") as? Map<*, Any?>
        if (entriesMap == null) {
            if (root != null) quarantineCorruptFile(file)
            return mutableMapOf()
        }

        val result = LinkedHashMap<String, SyncLedgerEntry>()
        for ((rawKey, raw) in entriesMap) {
            val id = rawKey?.toString() ?: continue
            @Suppress("UNCHECKED_CAST")
            val fields = raw as? Map<String, Any?> ?: continue
            result[id] = SyncLedgerEntry(
                sessionId = id,
                relPath = fields["relPath"] as? String ?: "",
                status = (fields["status"] as? String)?.let {
                    runCatching { SyncStatus.valueOf(it) }.getOrNull()
                } ?: SyncStatus.PENDING,
                attempts = (fields["attempts"] as? Number)?.toInt() ?: 0,
                lastAttemptAt = fields["lastAttemptAt"] as? String ?: "",
                lastError = fields["lastError"] as? String ?: "",
                contentHash = fields["contentHash"] as? String ?: "",
                lastSentHash = fields["lastSentHash"] as? String ?: "",
            )
        }
        return result
    }

    suspend fun getAll(): List<SyncLedgerEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { readAllUnlocked().values.toList() }
    }

    suspend fun getPending(): List<SyncLedgerEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            readAllUnlocked().values.filter {
                it.status == SyncStatus.PENDING || it.status == SyncStatus.FAILED
            }
        }
    }

    private fun writeAllUnlocked(entries: Map<String, SyncLedgerEntry>) {
        val sb = StringBuilder()
        sb.appendLine(if (entries.isEmpty()) "weighIns: {}" else "weighIns:")
        for ((id, entry) in entries) {
            // Quoted defensively like the other ledgers, though a date-string id
            // ("2026-08-05") is not YAML-integer-ambiguous the way an all-digit 8-hex id
            // is — kept for consistency and because it costs nothing.
            sb.appendLine("  \"${escapeLedgerString(id)}\":")
            sb.appendLine("    relPath: \"${escapeLedgerString(entry.relPath)}\"")
            sb.appendLine("    status: ${entry.status.name}")
            sb.appendLine("    attempts: ${entry.attempts}")
            sb.appendLine("    lastAttemptAt: \"${escapeLedgerString(entry.lastAttemptAt)}\"")
            sb.appendLine("    lastError: \"${escapeLedgerString(entry.lastError)}\"")
            sb.appendLine("    contentHash: \"${escapeLedgerString(entry.contentHash)}\"")
            sb.appendLine("    lastSentHash: \"${escapeLedgerString(entry.lastSentHash)}\"")
        }
        AtomicFiles.writeTextAtomically(ledgerFile(), sb.toString())
    }

    suspend fun enqueue(id: String, relPath: String, file: File) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readAllUnlocked()
            val existing = all[id]
            all[id] = SyncLedgerEntry(
                sessionId = id,
                relPath = relPath,
                status = SyncStatus.PENDING,
                attempts = 0,
                contentHash = hashOf(file),
                lastSentHash = existing?.takeIf { it.relPath == relPath }?.confirmedHash().orEmpty(),
            )
            writeAllUnlocked(all)
        }
    }

    /** Queue missing or changed content without resetting an existing delivery receipt. */
    /** Scan a batch under one lock and write the ledger only when it changes. */
    suspend fun ensureAllQueued(files: List<Triple<String, String, File>>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readAllUnlocked()
            var changed = false
            for ((id, relPath, file) in files) {
                if (!file.isFile) continue
                val hash = hashOf(file)
                val existing = all[id]
                if (existing?.contentHash == hash && existing.relPath == relPath && existing.status != SyncStatus.EXPIRED) continue
                all[id] = SyncLedgerEntry(sessionId = id, relPath = relPath, contentHash = hash,
                    lastSentHash = existing?.takeIf { it.relPath == relPath }?.confirmedHash().orEmpty())
                changed = true
            }
            if (changed) writeAllUnlocked(all)
        }
    }

    suspend fun ensureQueued(id: String, relPath: String, file: File) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readAllUnlocked()
            val hash = hashOf(file)
            val existing = all[id]
            if (existing?.contentHash == hash && existing.relPath == relPath && existing.status != SyncStatus.EXPIRED) return@withLock
            all[id] = SyncLedgerEntry(sessionId = id, relPath = relPath, contentHash = hash,
                lastSentHash = existing?.takeIf { it.relPath == relPath }?.confirmedHash().orEmpty())
            writeAllUnlocked(all)
        }
    }

    suspend fun markSent(expected: SyncLedgerEntry, deliveredHash: String = expected.contentHash) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val id = expected.sessionId
            val all = readAllUnlocked()
            val existing = all[id] ?: return@withLock false
            if (existing != expected) return@withLock false
            if (!existing.status.canTransitionTo(SyncStatus.SENT)) return@withLock false
            all[id] = existing.copy(
                status = SyncStatus.SENT,
                attempts = existing.attempts + 1,
                lastAttemptAt = java.time.LocalDateTime.now().toString(),
                lastError = "",
                contentHash = deliveredHash,
                lastSentHash = deliveredHash,
            )
            writeAllUnlocked(all)
            true
        }
    }

    /**
     * Dead-letter for entries whose source file is gone for good — same contract as
     * [SyncLedgerRepository.markDead]: EXPIRED, out of `getPending()`, reason recorded.
     */
    suspend fun markDead(id: String, reason: String, expected: SyncLedgerEntry? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readAllUnlocked()
            val existing = all[id] ?: return@withLock
            if (expected != null && existing != expected) return@withLock
            if (!existing.status.canTransitionTo(SyncStatus.EXPIRED)) return@withLock
            all[id] = existing.copy(
                status = SyncStatus.EXPIRED,
                attempts = existing.attempts + 1,
                lastAttemptAt = java.time.LocalDateTime.now().toString(),
                lastError = reason.take(500).replace(Regex("[\\r\\n]+"), " "),
            )
            writeAllUnlocked(all)
        }
    }

    suspend fun markFailed(expected: SyncLedgerEntry, error: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val id = expected.sessionId
            val all = readAllUnlocked()
            val existing = all[id] ?: return@withLock false
            if (existing != expected) return@withLock false
            if (!existing.status.canTransitionTo(SyncStatus.FAILED)) return@withLock false
            all[id] = existing.copy(
                status = SyncStatus.FAILED,
                attempts = existing.attempts + 1,
                lastAttemptAt = java.time.LocalDateTime.now().toString(),
                // See SyncLedgerRepository.markFailed for why newlines are stripped: a raw
                // HTTP error body/exception message can contain them, and a literal '\n'
                // inside the quoted YAML scalar would corrupt the whole ledger on next read.
                lastError = error.take(500).replace(Regex("[\\r\\n]+"), " "),
            )
            writeAllUnlocked(all)
            true
        }
    }
}
