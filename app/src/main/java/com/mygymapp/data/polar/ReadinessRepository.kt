package com.mygymapp.data.polar

import com.mygymapp.data.parser.MarkdownParser
import com.mygymapp.data.repository.FileManager
import com.mygymapp.data.util.AtomicFiles
import com.mygymapp.data.util.GymIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists each 60s readiness measurement as its own file — `gymdata/readiness/{id}.md` —
 * so it survives past the in-memory `PolarManager.readinessResult` StateFlow and can be
 * synced to the self-hosted server immediately, independent of whether the user goes on
 * to complete a workout session that day. Same Markdown+YAML convention as every other
 * repository (see STORAGE.md), reusing [MarkdownParser] rather than a bespoke format.
 */
@Singleton
class ReadinessRepository @Inject constructor(
    private val fileManager: FileManager,
) {
    private val mutex = Mutex()

    private fun dir(): File = fileManager.getDir("readiness")

    private fun fileFor(id: String): File = File(dir(), "$id.md")

    // Independent daily self-report: no synthetic HRV measurements without a strap.
    // exercises/_*.md participates in full-store backup and is never an exercise.
    private fun sleepFile(): File = File(fileManager.getDir("exercises"), "_sleep.md")

    private fun sleepRatings(): Map<String, Any?> =
        sleepFile().takeIf { it.exists() }?.let {
            MarkdownParser.parse(it.readText()).frontmatter
        }.orEmpty()

    suspend fun getSleepQuality(date: LocalDate = LocalDate.now()): Int? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                (sleepRatings()[date.toString()] as? Number)?.toInt()?.takeIf { it in 1..5 }
            } ?: getLatestForDate(date)?.sleepQuality
        }

    suspend fun saveSleepQuality(value: Int, date: LocalDate = LocalDate.now()) =
        withContext(Dispatchers.IO) {
            require(value in 1..5)
            mutex.withLock {
                val ratings = sleepRatings().toMutableMap()
                ratings[date.toString()] = value
                val file = sleepFile()
                AtomicFiles.writeTextAtomically(file, MarkdownParser.serialize(ratings, ""))
                file
            }
        }

    suspend fun save(
        readiness: String,
        lnRmssd: Double,
        restingHr: Int,
        vo2max: Double,
        recommendation: String,
        stepsAvgPerDay: Double? = null,
        stepsDaysSpanned: Int? = null,
        stepsPreviousDay: Long? = null,
        sleepQuality: Int? = null,
    ): ReadinessEvent = withContext(Dispatchers.IO) {
        mutex.withLock {
            val event = ReadinessEvent(
                id = GymIds.newReadinessId { fileFor(it).exists() },
                // Offset-bearing (Sprint 5): a bare LocalDateTime misattributes the
                // measurement's day across DST/travel. Legacy files stay parseable —
                // see measuredDateOf/measuredInstantOf below.
                measuredAt = OffsetDateTime.now().toString(),
                readiness = readiness,
                lnRmssd = lnRmssd,
                restingHr = restingHr,
                vo2max = vo2max,
                recommendation = recommendation,
                stepsAvgPerDay = stepsAvgPerDay,
                stepsDaysSpanned = stepsDaysSpanned,
                stepsPreviousDay = stepsPreviousDay,
                sleepQuality = sleepQuality,
            )
            AtomicFiles.writeTextAtomically(fileFor(event.id), toMarkdown(event))
            event
        }
    }

    /**
     * Patches the `sleepQuality` field of an already-persisted measurement, leaving every
     * other field untouched, and returns the updated event (or `null` if the file is gone
     * or unparseable). Used when the user rates their sleep *after* the 60s measurement has
     * already been saved — e.g. an afternoon strap reconnect that reuses the morning's
     * result, or simply tapping the box a beat after the countdown ends. The caller is
     * responsible for re-queueing the file with the sync ledger afterwards.
     */
    suspend fun updateSleepQuality(id: String, sleepQuality: Int): ReadinessEvent? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = fileFor(id)
                if (!file.exists()) return@withContext null
                val current = runCatching { fromMarkdown(file.readText(), id) }.getOrNull()
                    ?: return@withContext null
                val updated = current.copy(sleepQuality = sleepQuality)
                AtomicFiles.writeTextAtomically(file, toMarkdown(updated))
                updated
            }
        }

    /** Absolute file for an already-known event, e.g. for the sync worker to read+hash. */
    fun fileFor(event: ReadinessEvent): File = fileFor(event.id)

    suspend fun getById(id: String): ReadinessEvent? = withContext(Dispatchers.IO) {
        val file = fileFor(id)
        if (!file.exists()) return@withContext null
        runCatching { fromMarkdown(file.readText(), id) }.getOrNull()
    }

    suspend fun getAll(): List<ReadinessEvent> = withContext(Dispatchers.IO) {
        dir().listFiles()?.filter { it.extension == "md" }?.mapNotNull { file ->
            runCatching { fromMarkdown(file.readText(), file.nameWithoutExtension) }.getOrNull()
        }?.sortedBy { measuredInstantOf(it.measuredAt) } ?: emptyList()
    }

    /**
     * Most recent measurement already taken on [date] (default today), if any — used to
     * skip the automatic on-connect measurement when one was already done today (e.g. the
     * strap disconnects and reconnects). Reuses [getAll] rather than a bespoke index since
     * there's at most one file per day in practice.
     */
    suspend fun getLatestForDate(date: LocalDate = LocalDate.now()): ReadinessEvent? =
        getAll().lastOrNull { event -> measuredDateOf(event.measuredAt) == date }

    /**
     * Chronological LnRMSSD history (oldest first), one value per persisted measurement,
     * used by [HrvBaselineCalculator] to derive the rolling z-score baseline. This replaces
     * the old `SharedPreferences("hrv_baseline")` mirror: the `.md` files are the single
     * source of truth, already in the backup tar and already synced. Invalid/zero values
     * are kept here and filtered by the calculator, matching the old behaviour.
     */
    suspend fun getLnRmssdHistory(): List<Double> = getAll().map { it.lnRmssd }

    /**
     * Chronological resting-HR history (oldest first), one value per persisted measurement.
     * Companion to [getLnRmssdHistory]; [HrvBaselineCalculator.hrRestBaseline] trims it to
     * the trailing window and VO2max takes its min.
     */
    suspend fun getRestingHrHistory(): List<Int> = getAll().map { it.restingHr }

    /**
     * Trailing 7-day average resting HR, used by [HrZoneCalculator] as a backup when
     * today's own reading is missing (readiness skipped, app not opened yet). Resting HR
     * moves only a few bpm day to day in a stable, regularly-training person, so a
     * week-long average is an acceptable stand-in — same reasoning as the sync server's
     * `resting_hr_7day_average` (see ECG_ADVANCED_ANALYSIS.md §6 in the server repo).
     */
    suspend fun getRecentAverageRestingHr(days: Long = 7): Int? {
        val cutoff = LocalDate.now().minusDays(days)
        val recent = getAll().filter { event ->
            val date = measuredDateOf(event.measuredAt)
            (date != null && !date.isBefore(cutoff)) && event.restingHr > 0
        }
        if (recent.isEmpty()) return null
        return recent.map { it.restingHr }.average().toInt()
    }

    private fun toMarkdown(e: ReadinessEvent): String = MarkdownParser.serialize(
        frontmatter = linkedMapOf(
            "id" to e.id,
            "measuredAt" to e.measuredAt,
            "readiness" to e.readiness,
            "lnRmssd" to e.lnRmssd,
            "restingHr" to e.restingHr,
            "vo2max" to e.vo2max,
            "recommendation" to e.recommendation,
            "stepsAvgPerDay" to e.stepsAvgPerDay,
            "stepsDaysSpanned" to e.stepsDaysSpanned,
            "stepsPreviousDay" to e.stepsPreviousDay,
            "sleepQuality" to e.sleepQuality,
        ),
        body = "",
    )

    internal fun fromMarkdown(content: String, fallbackId: String): ReadinessEvent {
        val doc = MarkdownParser.parse(content)
        val fm = doc.frontmatter
        return ReadinessEvent(
            id = fm["id"] as? String ?: fallbackId,
            measuredAt = fm["measuredAt"] as? String ?: "",
            readiness = fm["readiness"] as? String ?: "",
            lnRmssd = (fm["lnRmssd"] as? Number)?.toDouble() ?: 0.0,
            restingHr = (fm["restingHr"] as? Number)?.toInt() ?: 0,
            vo2max = (fm["vo2max"] as? Number)?.toDouble() ?: 0.0,
            recommendation = fm["recommendation"] as? String ?: "",
            stepsAvgPerDay = (fm["stepsAvgPerDay"] as? Number)?.toDouble(),
            stepsDaysSpanned = (fm["stepsDaysSpanned"] as? Number)?.toInt(),
            stepsPreviousDay = (fm["stepsPreviousDay"] as? Number)?.toLong(),
            sleepQuality = (fm["sleepQuality"] as? Number)?.toInt(),
        )
    }
}

/**
 * Timezone-safe readers for `ReadinessEvent.measuredAt` (Sprint 5). New files carry an
 * `OffsetDateTime` string; pre-Phase-159 files carry a bare `LocalDateTime` — both parse,
 * garbage yields null/`Instant.MIN` instead of throwing into callers. Pure, unit-tested.
 */
internal fun measuredDateOf(measuredAt: String): LocalDate? =
    runCatching { OffsetDateTime.parse(measuredAt).toLocalDate() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(measuredAt).toLocalDate() }.getOrNull()

internal fun measuredInstantOf(measuredAt: String): Instant =
    runCatching { OffsetDateTime.parse(measuredAt).toInstant() }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(measuredAt).atZone(ZoneId.systemDefault()).toInstant()
        }.getOrNull()
        ?: Instant.MIN
