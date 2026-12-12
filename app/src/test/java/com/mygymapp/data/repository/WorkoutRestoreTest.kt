package com.mygymapp.data.repository

import com.mygymapp.data.model.*
import com.mygymapp.data.parser.WorkoutParser
import com.mygymapp.data.sync.SyncLedgerRepository
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

class WorkoutRestoreTest {
    private val root = Files.createTempDirectory("workout-restore-test").toFile()
    private val fm = FileManager(root)
    private val repo = WorkoutRepository(fm, SyncLedgerRepository(fm))
    private val ex = "ex-12345678"

    @Test fun `late exit from an earlier visit cannot overwrite a reopened slot`() = runBlocking {
        val initial = session("11111111", "2026-12-12", 0.0).copy(completedAt = "",
            exercises = session("11111111", "2026-12-12", 0.0).exercises.map {
                it.copy(completed = false, startedAt = "2026-12-12T09:00:00")
            })
        repo.save(initial)
        val oldExit = initial.copy(exercises = initial.exercises.map {
            it.copy(sets = listOf(ExerciseSet.Strength(reps = 10, weight = 10.0)))
        })
        repo.updateSession(initial.id) { fresh ->
            fresh.copy(exercises = fresh.exercises.map {
                it.copy(startedAt = "2026-12-12T10:00:00",
                    sets = listOf(ExerciseSet.Strength(reps = 20, weight = 20.0)))
            })
        }
        repo.saveExerciseSlots(oldExit, setOf(ex))
        val slot = repo.getSession(initial.id, LocalDate.parse(initial.date))!!.exercises.single()
        assertEquals("2026-12-12T10:00:00", slot.startedAt)
        assertEquals(20, (slot.sets.single() as ExerciseSet.Strength).reps)
    }

    private fun session(id: String, date: String, weight: Double) = WorkoutSession(
        id = id, routineId = "rt-12345678", routineName = "R", date = date,
        completedAt = "${date}T10:00:00",
        exercises = listOf(WorkoutExercise(
            exerciseId = ex, exerciseName = "Bench", bodypart = "Chest",
            type = ExerciseType.FORZA, completed = true,
            sets = listOf(ExerciseSet.Strength(reps = 10, weight = weight)),
        )),
    )

    @Test fun `saving after cache loss rebuilds old PR instead of blessing partial history`() = runBlocking {
        repo.save(session("11111111", "2026-12-10", 100.0))
        File(root, "history/_stats/$ex.yaml").delete()
        repo.save(session("22222222", "2026-12-12", 50.0))
        val stats = repo.getExerciseStats(ex).forContext(SlotContext.NORMAL)!!
        assertEquals(100.0, stats.pr!!.weight, 0.0)
        assertEquals(2, stats.previousHistory.size)
    }

    @Test fun `restore rebuilds indices and sidecars despite preexisting migration sentinel`() = runBlocking {
        repo.save(session("11111111", "2026-12-10", 50.0))
        repo.migrateOldSessionFiles()
        repo.getExerciseStats(ex)
        assertTrue(File(root, "history/_idx/.migrated").exists())
        repo.invalidateRestoredHistory()
        val restored = session("22222222", "2026-12-12", 100.0)
        repo.fileFor(restored).writeText(WorkoutParser.toMarkdown(restored))
        // Even before rebuilding, an absent index must not hide source records.
        assertEquals(2, repo.getSessionsForExercise(ex).size)
        repo.migrateOldSessionFiles()
        assertEquals(2, repo.getSessionsForExercise(ex).size)
        assertEquals(100.0, repo.getExerciseStats(ex).forContext(SlotContext.NORMAL)!!.pr!!.weight, 0.0)
    }

    @Test fun `concurrent read modify writes cannot lose set additions`() = runBlocking {
        val initial = session("11111111", "2026-12-12", 0.0).copy(completedAt = "")
        repo.save(initial)
        (1..8).map {
            async(Dispatchers.Default) {
                repo.updateSession(initial.id) { fresh ->
                    fresh.copy(exercises = fresh.exercises.map { slot ->
                        slot.copy(sets = slot.sets + ExerciseSet.Strength())
                    })
                }
            }
        }.awaitAll()
        assertEquals(9, repo.getSession(initial.id, LocalDate.parse(initial.date))!!.exercises.single().sets.size)
    }

    @Test fun `slot save preserves concurrent other slots and session envelope`() = runBlocking {
        val initial = session("11111111", "2026-12-12", 50.0)
        val other = initial.exercises.single().copy(exerciseId = "ex-87654321")
        val snapshot = initial.copy(exercises = initial.exercises + other)
        repo.save(snapshot)
        repo.updateSession(initial.id) { fresh ->
            fresh.copy(sessionRpe = 7, exercises = fresh.exercises.map {
                if (it.exerciseId == other.exerciseId) it.copy(completedEmpty = true) else it
            })
        }
        repo.saveExerciseSlots(snapshot, setOf(ex))
        val result = repo.getSession(initial.id, LocalDate.parse(initial.date))!!
        assertEquals(7, result.sessionRpe)
        assertTrue(result.exercises.last().completedEmpty)
    }
}
