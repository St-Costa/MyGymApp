package com.mygymapp.data.repository

import android.content.Context
import com.mygymapp.data.model.AbsenceReason
import com.mygymapp.data.model.WorkoutAbsence
import com.mygymapp.data.parser.MarkdownParser
import com.mygymapp.data.sync.RepoLedgerRepository
import com.mygymapp.data.sync.RepoSyncWorker
import com.mygymapp.data.util.AtomicFiles
import com.mygymapp.data.sync.SyncConfigRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Persists the small current-week absence ledger alongside workout history. */
@Singleton
class AbsenceRepository @Inject constructor(
    private val fileManager: FileManager,
    private val repoLedgerRepository: RepoLedgerRepository,
    private val syncConfigRepository: SyncConfigRepository,
    @ApplicationContext private val appContext: Context,
) {
    private val mutex = Mutex()

    private fun file(): File = File(File(fileManager.root, "history"), "_absences.yaml")

    suspend fun getForWeek(weekMonday: LocalDate): Map<LocalDate, AbsenceReason> =
        getForRange(weekMonday, weekMonday.plusDays(7))

    suspend fun getForRange(start: LocalDate, endExclusive: LocalDate): Map<LocalDate, AbsenceReason> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                read().mapNotNull { absence ->
                    runCatching { LocalDate.parse(absence.date) }.getOrNull()
                        ?.takeIf { !it.isBefore(start) && it.isBefore(endExclusive) }
                        ?.let { it to absence.reason }
                }.toMap()
            }
        }

    suspend fun save(date: LocalDate, reason: AbsenceReason) = withContext(Dispatchers.IO) {
        val savedFile = mutex.withLock {
            val entries = read().associateBy { it.date }.toMutableMap()
            entries[date.toString()] = WorkoutAbsence(date.toString(), reason)
            write(entries.values.sortedBy { it.date })
        }
        repoLedgerRepository.requeueIfChanged("history/_absences.yaml", savedFile.readBytes())
        if (syncConfigRepository.isEnabled() && syncConfigRepository.isConfigured()) {
            RepoSyncWorker.Scheduler.runExpedited(appContext)
        }
    }

    private fun read(): List<WorkoutAbsence> {
        val source = file()
        if (!source.exists()) return emptyList()
        val raw = MarkdownParser.parse(source.readText()).frontmatter["absences"] as? List<*> ?: return emptyList()
        return raw.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val date = map["date"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val reason = map["reason"]?.toString()?.let { name ->
                AbsenceReason.entries.firstOrNull { it.name == name }
            } ?: return@mapNotNull null
            WorkoutAbsence(date, reason)
        }
    }

    private fun write(entries: List<WorkoutAbsence>): File {
        val yaml = entries.map { mapOf("date" to it.date, "reason" to it.reason.name) }
        val target = file()
        AtomicFiles.writeTextAtomically(
            target,
            MarkdownParser.serialize(mapOf("absences" to yaml), ""),
        )
        return target
    }
}
