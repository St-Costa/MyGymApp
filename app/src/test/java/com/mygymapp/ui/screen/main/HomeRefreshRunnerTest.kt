package com.mygymapp.ui.screen.main

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

class HomeRefreshRunnerTest {
    @Test fun `concurrent plain refreshes schedule only one load`() {
        val firstDispatch = CountDownLatch(1)
        val releaseDispatch = CountDownLatch(1)
        val dispatches = AtomicInteger()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (dispatches.incrementAndGet() == 1) {
                    firstDispatch.countDown()
                    check(releaseDispatch.await(5, TimeUnit.SECONDS))
                }
                Dispatchers.Default.dispatch(context, block)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val callers = Executors.newFixedThreadPool(2)
        val runner = HomeRefreshRunner(scope) { awaitCancellation() }
        try {
            val first = callers.submit { runner.refresh() }
            assertTrue(firstDispatch.await(5, TimeUnit.SECONDS))
            callers.submit { runner.refresh() }.get(2, TimeUnit.SECONDS)
            assertEquals("Second caller must coalesce before first dispatch returns", 1, dispatches.get())
            releaseDispatch.countDown()
            first.get(5, TimeUnit.SECONDS)
        } finally {
            releaseDispatch.countDown()
            scope.cancel()
            callers.shutdownNow()
        }
    }

    @Test fun `superseded load cannot publish after forced refresh`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseOld = CompletableDeferred<Unit>()
        val newPublished = CompletableDeferred<Unit>()
        val oldFinished = CompletableDeferred<Unit>()
        val count = AtomicInteger()
        val state = AtomicInteger()
        val runner = HomeRefreshRunner(scope) { run ->
            if (count.incrementAndGet() == 1) {
                firstEntered.complete(Unit)
                withContext(NonCancellable) {
                    releaseOld.await()
                    run.publish { state.set(1) }
                    oldFinished.complete(Unit)
                }
            } else {
                run.publish { state.set(2) }
                newPublished.complete(Unit)
            }
        }
        try {
            withTimeout(5_000) {
                runner.refresh()
                firstEntered.await()
                runner.refresh(force = true)
                newPublished.await()
                releaseOld.complete(Unit)
                oldFinished.await()
                assertEquals(2, state.get())
            }
        } finally {
            releaseOld.complete(Unit)
            scope.cancel()
        }
    }
}
