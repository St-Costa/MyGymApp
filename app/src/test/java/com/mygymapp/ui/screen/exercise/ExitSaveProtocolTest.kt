package com.mygymapp.ui.screen.exercise

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class ExitSaveProtocolTest {
    private class Vm : ExerciseSessionViewModel() {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        @Volatile var writes = 0
        @Volatile var fail = false
        override suspend fun saveProgressOnExit() {
            entered.complete(Unit)
            release.await()
            if (fail) throw java.io.IOException("disk full")
            writes++
        }
        fun cleared() = onCleared()
        fun complete() = markCompletionAndSave { writes++ }
    }

    @Test fun `Back waits for persistence and two requests navigate only once`() = runBlocking {
        val vm = Vm()
        val navigation = async(start = CoroutineStart.UNDISPATCHED) { vm.exitSavedEvent.first() }
        vm.requestExit()
        vm.entered.await()
        assertFalse(navigation.isCompleted)
        assertTrue(vm.savePending.value)
        vm.requestExit()
        vm.complete()
        vm.release.complete(Unit)
        withTimeout(5_000) { navigation.await() }
        assertEquals(1, vm.writes)
        assertNull(withTimeoutOrNull(100) { vm.exitSavedEvent.first() })
        vm.cleared()
    }

    @Test fun `teardown joins an exit already in flight`() = runBlocking {
        val vm = Vm()
        vm.requestExit()
        vm.entered.await()
        vm.cleared()
        vm.release.complete(Unit)
        withTimeout(5_000) { vm.exitSavedEvent.first() }
        assertEquals(1, vm.writes)
    }

    @Test fun `failed exit reports an error without navigation and can retry`() = runBlocking {
        val vm = Vm()
        vm.fail = true
        vm.requestExit()
        vm.release.complete(Unit)
        withTimeout(5_000) { vm.saveError.filterNotNull().first() }
        assertFalse(vm.savePending.value)
        assertEquals(0, vm.writes)
        assertNull(withTimeoutOrNull(100) { vm.exitSavedEvent.first() })
        vm.fail = false
        vm.requestExit()
        withTimeout(5_000) { vm.exitSavedEvent.first() }
        assertEquals(1, vm.writes)
        vm.cleared()
    }
}
