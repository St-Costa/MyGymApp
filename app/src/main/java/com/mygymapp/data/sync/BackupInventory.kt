package com.mygymapp.data.sync

import com.mygymapp.data.parser.MarkdownParser
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Maps local durable files to the paths used by the server manifest. */
internal fun collectBackupInventory(
    root: File,
    ecgRows: List<EcgSyncLedgerEntry>,
    today: LocalDate = LocalDate.now(),
): List<BackupLocalRecord> {
    val records = mutableListOf<BackupLocalRecord>()
    fun list(dir: File): List<File> = if (!dir.exists()) emptyList() else
        (dir.listFiles() ?: throw IOException("Cannot list ${dir.name}")).toList()
    fun walk(dir: File): Sequence<File> = if (!dir.exists()) emptySequence() else
        dir.walkTopDown().onFail { file, error -> throw IOException("Cannot scan ${file.name}", error) }
    fun addFlat(dirName: String, type: BackupRecordType) {
        list(File(root, dirName)).filter { it.isFile && it.extension == "md" }.forEach { file ->
            records += BackupLocalRecord(type, "$dirName/${file.name}", file.nameWithoutExtension, file)
        }
    }
    addFlat("exercises", BackupRecordType.EXERCISE)
    addFlat("routines", BackupRecordType.ROUTINE)
    val history = File(root, "history")
    walk(history).filter { file ->
        file.isFile && file.extension == "md" &&
            file.relativeTo(history).invariantSeparatorsPath.split('/').none { it.startsWith('_') } &&
            !isSessionStillOpen(file, today)
    }.forEach { file ->
        records += BackupLocalRecord(
            BackupRecordType.SESSION, file.relativeTo(history).invariantSeparatorsPath,
            file.nameWithoutExtension.substringAfterLast('_'), file,
        )
    }
    addFlat("readiness", BackupRecordType.READINESS)
    val scale = File(root, "scale")
    walk(scale).filter { it.isFile && it.extension == "md" }.forEach { file ->
        records += BackupLocalRecord(
            BackupRecordType.SCALE, file.relativeTo(scale).invariantSeparatorsPath,
            file.nameWithoutExtension, file,
        )
    }
    ecgRows.forEach { row ->
        require(row.relPath == "ecg/${row.sessionId}.ecg" &&
            '/' !in row.sessionId && '\\' !in row.sessionId && ".." !in row.sessionId) {
            "Invalid ECG ledger path"
        }
        if (row.status == SyncStatus.PENDING || row.status == SyncStatus.FAILED) {
            val file = File(root, row.relPath)
            if (file.isFile) records += BackupLocalRecord(BackupRecordType.ECG, row.relPath, row.sessionId, file)
        }
    }
    val absence = File(root, "history/_absences.yaml")
    if (absence.isFile) records += BackupLocalRecord(BackupRecordType.OTHER, "history/_absences.yaml", "", absence)
    return records.sortedBy { it.relPath }
}

/**
 * A workout in progress, or finished but not registered yet (no RPE). Repairing it would put
 * a partial copy on the server without a ledger baseline, and the real end-of-session upload
 * would then be rejected as a conflict. Only recent files are read: old sessions predate the
 * RPE field and are complete without it.
 */
internal fun isSessionStillOpen(file: File, today: LocalDate): Boolean {
    val date = runCatching { LocalDate.parse(file.name.take(10)) }.getOrNull() ?: return false
    if (date.isBefore(today.minusDays(1))) return false
    val fields = runCatching { MarkdownParser.parse(file.readText()).frontmatter }.getOrNull() ?: return false
    return fields["completedAt"]?.toString().isNullOrBlank() || fields["sessionRpe"] == null
}
