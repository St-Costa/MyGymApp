package com.mygymapp.data.util

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SaveOnceTest {
    @Test fun `two back requests allow only one durable save and navigation`() = runBlocking {
        val gate = SaveOnce()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var writes = 0
        val first = async { gate.save { entered.complete(Unit); release.await(); writes++ } }
        entered.await()
        val second = async { gate.save { writes++ } }
        release.complete(Unit)
        assertTrue(first.await())
        assertFalse(second.await())
        assertEquals(1, writes)
    }

    @Test fun `failed save remains retryable`() = runBlocking {
        val gate = SaveOnce()
        try { gate.save { throw java.io.IOException("disk full") }; fail() } catch (_: java.io.IOException) { }
        assertTrue(gate.save { })
    }

    @Test fun `cancelled save releases the gate for teardown recovery`() = runBlocking {
        val gate = SaveOnce()
        val entered = CompletableDeferred<Unit>()
        val job = launch { gate.save { entered.complete(Unit); awaitCancellation() } }
        entered.await()
        job.cancelAndJoin()
        assertTrue(gate.save { })
    }
}
