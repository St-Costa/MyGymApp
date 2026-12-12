package com.mygymapp.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TonnageMathTest {

    @Test
    fun `BW to manual switch matches last original set rather than average or total`() {
        val original = listOf(
            ExerciseSet.Strength(reps = 12, weight = 60.0, isBodyweight = true),
            ExerciseSet.Strength(reps = 10, weight = 60.0, isBodyweight = true),
            ExerciseSet.Strength(reps = 8, weight = 60.0, isBodyweight = true),
            ExerciseSet.Strength(),
        ).lastTonnageSet()!!
        val target = original.reps * original.weight
        assertEquals(480.0, target, 0.0)
        assertEquals(48.0, weightForSameTonnage(target, 10)!!, 0.0)
        assertEquals(8, repsForSameTonnage(target, 60.0))
        assertNull(emptyList<ExerciseSet.Strength>().lastTonnageSet())
    }

    @Test
    fun `estimate1RM applies the Epley formula`() {
        // 100kg x 5 reps -> 100 * (1 + 5/30) = 116.666...
        assertEquals(116.666, estimate1RM(100.0, 5), 0.001)
    }

    @Test
    fun `estimate1RM at 1 rep returns the weight lifted plus one thirtieth`() {
        assertEquals(100.0 * (1 + 1 / 30.0), estimate1RM(100.0, 1), 0.001)
    }

    @Test
    fun `bestEstimated1RM picks the highest estimate across sets`() {
        val sets = listOf(
            ExerciseSet.Strength(reps = 10, weight = 60.0),
            ExerciseSet.Strength(reps = 5, weight = 80.0),
            ExerciseSet.Strength(reps = 3, weight = 85.0),
        )

        val expected = sets.maxOf { estimate1RM(it.weight, it.reps) }
        assertEquals(expected, sets.bestEstimated1RM()!!, 0.001)
    }

    @Test
    fun `bestEstimated1RM excludes untouched sets with zero reps or weight`() {
        val sets = listOf(
            ExerciseSet.Strength(reps = 0, weight = 0.0),
            ExerciseSet.Strength(reps = 8, weight = 50.0),
        )

        assertEquals(estimate1RM(50.0, 8), sets.bestEstimated1RM()!!, 0.001)
    }

    @Test
    fun `bestEstimated1RM excludes bodyweight sets with zero external weight`() {
        val sets = listOf(
            ExerciseSet.Strength(reps = 12, weight = 0.0, isBodyweight = true),
        )

        assertNull(sets.bestEstimated1RM())
    }

    @Test
    fun `bestEstimated1RM on an empty list is null`() {
        assertNull(emptyList<ExerciseSet.Strength>().bestEstimated1RM())
    }

    @Test
    fun `materializeBodyweightWeight takes the percent of body weight rounded to half a kilo`() {
        // 75% of 73.3 = 54.975 -> rounds to 55.0
        assertEquals(55.0, materializeBodyweightWeight(75, 73.3), 0.0001)
        // 50% of 81.2 = 40.6 -> nearest 0.5 is 40.5
        assertEquals(40.5, materializeBodyweightWeight(50, 81.2), 0.0001)
        // 100% passes the body weight straight through (already on a 0.5 grid)
        assertEquals(80.0, materializeBodyweightWeight(100, 80.0), 0.0001)
        // 25% of 84.0 = 21.0
        assertEquals(21.0, materializeBodyweightWeight(25, 84.0), 0.0001)
    }

    @Test
    fun `materializeBodyweightWeight returns zero when there is no usable body weight`() {
        assertEquals(0.0, materializeBodyweightWeight(75, null), 0.0)
        assertEquals(0.0, materializeBodyweightWeight(75, 0.0), 0.0)
        assertEquals(0.0, materializeBodyweightWeight(75, -1.0), 0.0)
    }

    @Test
    fun `a materialized bodyweight set now contributes to tonnage and e1RM`() {
        val bw = materializeBodyweightWeight(75, 73.3) // 55.0
        val set = ExerciseSet.Strength(
            reps = 12, weight = bw, isBodyweight = true, bwLoadPercent = 75, bwBaseWeightKg = 73.3,
        )
        assertEquals(12 * 55.0, set.reps * set.weight, 0.0001)
        assertEquals(estimate1RM(55.0, 12), listOf(set).bestEstimated1RM()!!, 0.0001)
    }

    @Test
    fun `repsForSameTonnage always rounds up to the next whole rep`() {
        // 50 x 10 = 500; 500/55 = 9.09 -> 10, 500/45 = 11.11 -> 12.
        assertEquals(10, repsForSameTonnage(500.0, 55.0))
        assertEquals(12, repsForSameTonnage(500.0, 45.0))
        // 500/60 = 8.33 -> 9, 500/40 = 12.5 -> 13 (exact halves go up too).
        assertEquals(9, repsForSameTonnage(500.0, 60.0))
        assertEquals(13, repsForSameTonnage(500.0, 40.0))
        // Exact division stays put: 500/50 = 10 -> 10, never 11.
        assertEquals(10, repsForSameTonnage(500.0, 50.0))
    }

    @Test
    fun `repsForSameTonnage never returns zero reps`() {
        assertEquals(1, repsForSameTonnage(100.0, 500.0))
    }

    @Test
    fun `repsToBeatTonnage gives one more rep at the same weight`() {
        assertEquals(11, repsToBeatTonnage(10, 77.0, 77.0))
    }

    @Test
    fun `repsToBeatTonnage scales down when heavier and up when lighter`() {
        // 10 x 77 = 770; at 80 kg 10 reps (800) already beat it.
        assertEquals(10, repsToBeatTonnage(10, 77.0, 80.0))
        // At 74.9 kg (a cut) 10 reps are only 749 — 11 needed.
        assertEquals(11, repsToBeatTonnage(10, 77.0, 74.9))
    }

    @Test
    fun `repsToBeatTonnage returns null without usable inputs`() {
        assertNull(repsToBeatTonnage(0, 77.0, 77.0))
        assertNull(repsToBeatTonnage(10, 0.0, 77.0))
        assertNull(repsToBeatTonnage(10, 77.0, 0.0))
        assertNull(repsToBeatTonnage(10, -5.0, 77.0))
    }

    @Test
    fun `repsForSameTonnage returns null without a usable target or weight`() {
        assertNull(repsForSameTonnage(0.0, 50.0))
        assertNull(repsForSameTonnage(-10.0, 50.0))
        assertNull(repsForSameTonnage(500.0, 0.0))
        assertNull(repsForSameTonnage(500.0, -1.0))
    }

    @Test
    fun `weightForSameTonnage rounds up to the nearest half kilo`() {
        // 500 kg in 10 reps = exactly 50.0.
        assertEquals(50.0, weightForSameTonnage(500.0, 10)!!, 0.0)
        // 500/9 = 55.55.. -> 56.0 (up, never undershooting the target).
        assertEquals(56.0, weightForSameTonnage(500.0, 9)!!, 0.0)
        // 500/12 = 41.66.. -> 42.0.
        assertEquals(42.0, weightForSameTonnage(500.0, 12)!!, 0.0)
    }

    @Test
    fun `weightForSameTonnage returns null without a usable target or rep count`() {
        assertNull(weightForSameTonnage(0.0, 10))
        assertNull(weightForSameTonnage(-5.0, 10))
        assertNull(weightForSameTonnage(500.0, 0))
        assertNull(weightForSameTonnage(500.0, -2))
    }

    @Test
    fun `materializeAssistedWeight subtracts the assist offset from body weight`() {
        // 80kg body weight, 20kg assistance -> 60kg net load
        assertEquals(60.0, materializeAssistedWeight(80.0, 20.0), 0.0001)
        // Rounds to the nearest 0.5 kg: 73.3 - 10 = 63.3 -> 63.5
        assertEquals(63.5, materializeAssistedWeight(73.3, 10.0), 0.0001)
        // Zero assistance means full body weight is lifted
        assertEquals(80.0, materializeAssistedWeight(80.0, 0.0), 0.0001)
    }

    @Test
    fun `materializeAssistedWeight clamps to zero when assistance meets or exceeds body weight`() {
        assertEquals(0.0, materializeAssistedWeight(80.0, 80.0), 0.0)
        assertEquals(0.0, materializeAssistedWeight(80.0, 95.0), 0.0)
    }

    @Test
    fun `materializeAssistedWeight returns zero when there is no usable body weight`() {
        assertEquals(0.0, materializeAssistedWeight(null, 20.0), 0.0)
        assertEquals(0.0, materializeAssistedWeight(0.0, 20.0), 0.0)
        assertEquals(0.0, materializeAssistedWeight(-1.0, 20.0), 0.0)
    }

    @Test
    fun `a materialized assisted set now contributes to tonnage and e1RM as its net weight`() {
        val net = materializeAssistedWeight(80.0, 20.0) // 60.0
        val set = ExerciseSet.Strength(
            reps = 8, weight = net, isAssisted = true, assistOffsetKg = 20.0, bwBaseWeightKg = 80.0,
        )
        assertEquals(8 * 60.0, set.reps * set.weight, 0.0001)
        assertEquals(estimate1RM(60.0, 8), listOf(set).bestEstimated1RM()!!, 0.0001)
    }
}
