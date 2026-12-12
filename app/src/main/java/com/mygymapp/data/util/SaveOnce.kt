package com.mygymapp.data.util

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One successful editor save/navigation; a failed or cancelled attempt remains retryable. */
class SaveOnce {
    private val mutex = Mutex()
    private var saved = false

    suspend fun save(block: suspend () -> Unit): Boolean = mutex.withLock {
        if (saved) return@withLock false
        block()
        saved = true
        true
    }
}
