package com.mygymapp.ui.components

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One press owns its repeat job. Release, scroll cancellation and disposal all stop it. */
internal suspend fun handlePickerPress(
    awaitRelease: suspend () -> Boolean,
    onTap: () -> Unit,
    onRepeat: (() -> Unit)?,
    holdMs: Long = 1_000L,
    repeatMs: Long = 500L,
) = coroutineScope {
    var repeated = false
    val repeatJob = onRepeat?.let { action ->
        launch {
            delay(holdMs)
            while (true) {
                repeated = true
                action()
                delay(repeatMs)
            }
        }
    }
    val released = try { awaitRelease() } finally { repeatJob?.cancel() }
    if (released && !repeated) onTap()
}
