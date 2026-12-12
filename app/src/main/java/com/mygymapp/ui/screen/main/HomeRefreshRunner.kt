package com.mygymapp.ui.screen.main

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** Scheduling owner extracted from HomeStateLoader so concurrent calls can be exercised on JVM. */
internal class HomeRefreshRunner(
    private val scope: CoroutineScope,
    private val load: suspend (Run) -> Unit,
) {
    private var job: Job? = null
    private val lock = Any()
    private var generation = 0L

    class Run internal constructor(private val publishCurrent: (() -> Unit) -> Unit) {
        fun publish(block: () -> Unit) = publishCurrent(block)
    }

    fun refresh(force: Boolean = false) {
        var previous: Job? = null
        val next = synchronized(lock) {
            // LAZY is already owned even before start() reaches the dispatcher.
            val running = job?.let { !it.isCompleted && !it.isCancelled } == true
            when (refreshCommand(job != null, running, force)) {
                RefreshCommand.JOIN_RUNNING -> return
                RefreshCommand.CANCEL_AND_RESTART -> previous = job
                RefreshCommand.START -> Unit
            }
            val id = ++generation
            scope.launch(start = CoroutineStart.LAZY) {
                load(Run { publish ->
                    synchronized(lock) {
                        if (generation == id && job?.isCancelled != true) publish()
                    }
                })
            }.also { job = it }
        }
        // Dispatch/cancellation can execute arbitrary code: do both outside the lock.
        previous?.cancel()
        next.start()
    }
}
