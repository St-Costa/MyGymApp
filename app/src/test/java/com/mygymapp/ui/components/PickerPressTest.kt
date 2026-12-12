package com.mygymapp.ui.components

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PickerPressTest {
    @Test fun `short release taps once without repeating`() = runBlocking {
        var taps = 0
        var repeats = 0
        handlePickerPress({ true }, { taps++ }, { repeats++ })
        assertEquals(1, taps)
        assertEquals(0, repeats)
    }

    @Test fun `scroll cancels without tap or repeat`() = runBlocking {
        var actions = 0
        handlePickerPress({ false }, { actions++ }, { actions++ })
        assertEquals(0, actions)
    }

    @Test fun `cancellation during hold stops repeat and never turns into a tap`() = runBlocking {
        val firstRepeat = CompletableDeferred<Unit>()
        var taps = 0
        var repeats = 0
        handlePickerPress(
            awaitRelease = { firstRepeat.await(); false },
            onTap = { taps++ },
            onRepeat = { repeats++; firstRepeat.complete(Unit) },
            holdMs = 1, repeatMs = 1_000,
        )
        assertEquals(1, repeats)
        assertEquals(0, taps)
        assertFalse(coroutineContext[Job]!!.children.any())
    }
}
