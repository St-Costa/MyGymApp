package com.mygymapp.ui.screen.exercise

import androidx.lifecycle.ViewModel
import com.mygymapp.data.model.ExerciseSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import com.mygymapp.data.util.Breadcrumbs

/**
 * Shared plumbing for the per-exercise "do the sets, tap Complete, navigate back" screens
 * ([StrengthExerciseViewModel][com.mygymapp.ui.screen.strengthexercise.StrengthExerciseViewModel],
 * [StretchExerciseViewModel][com.mygymapp.ui.screen.stretchexercise.StretchExerciseViewModel],
 * [SupersetViewModel][com.mygymapp.ui.screen.superset.SupersetViewModel],
 * [CardioExerciseViewModel][com.mygymapp.ui.screen.cardioexercise.CardioExerciseViewModel]).
 *
 * All four had a byte-for-byte copy of the same `completionSaved` + `clearScope` +
 * `onCleared()` teardown; small divergences between the copies were an actual source of bugs
 * (the cardio copy saved completions on `viewModelScope`, which teardown cancels).
 * This centralises it:
 *
 *  - [clearScope] — a `SupervisorJob` scope that outlives ViewModel teardown, used for the
 *    final disk write so VM teardown cannot cancel it. A process death still stops
 *    the process; only the last committed version survives (see docs/CONVENTIONS.md#completionsaved-pattern and
 *    #oncleared-save).
 *  - [markCompletionAndSave] — run the completion write on [clearScope], tracked as
 *    [ExerciseSaveState.Completing], and flip [completionSaved] once it lands. The screen observes
 *    [completionEvent] and only then calls `onComplete()` (navigates back), so the write is
 *    always on disk before the active-routine screen reloads.
 *  - [markSwitched] — "Switch exercise": the swap write already happened elsewhere; this moves
 *    to [ExerciseSaveState.Switched] (carrying any still-running completion job) so [onCleared]
 *    joins instead of re-saving a slot that no longer exists.
 *  - [requestExit] — toolbar/system Back waits for the save and consumes [exitSavedEvent].
 *  - [onCleared] — if the exercise was completed/switched/exiting, join its job (so `cancel`
 *    can't abort a write still in flight) then tear the scope down; otherwise delegate to
 *    [saveProgressOnExit] for the back-navigation "save as incomplete" write.
 *
 * Subclasses implement only [saveProgressOnExit]; anything screen-specific in the completion
 * write is passed as the `block` lambda to [markCompletionAndSave].
 */
/**
 * Explicit save-state for one exercise/superset instance (ISM-03).
 *
 * Before this type existed the teardown decision lived in two correlated
 * fields — a `finished` flag plus a nullable `completionJob` — with the legal
 * combinations (`finished && job == null` after a bare switch, `!finished &&
 * job != null` impossible) only implied. [ExerciseSessionViewModel.onCleared]
 * now branches exhaustively over this: [Completing]/[Switched] join any
 * in-flight write before tearing the scope down, [Idle] takes the exit-save
 * path. In particular a switch that lands while a completion write is still
 * running carries the job along ([Switched.pendingCompletion]) instead of
 * relying on a shared nullable field surviving the flag flip.
 */
sealed interface ExerciseSaveState {
    /** Nothing requested yet — `onCleared` takes the exit-save path. */
    data object Idle : ExerciseSaveState

    /** Completion write launched — `onCleared` joins it, never re-saves. */
    data class Completing(val job: Job) : ExerciseSaveState

    /** Back waits for its durable exit save before popping the screen. */
    data class Exiting(val job: Job) : ExerciseSaveState

    /**
     * Slot swapped away — this instance is obsolete. Carries a possibly-running
     * completion write so `onCleared` still joins it (complete-then-switch in
     * one navigation), instead of dropping it.
     */
    data class Switched(val pendingCompletion: Job? = null) : ExerciseSaveState
}

abstract class ExerciseSessionViewModel : ViewModel() {

    protected val clearScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** See [ExerciseSaveState] — the single source for the teardown decision. */
    private var saveState: ExerciseSaveState = ExerciseSaveState.Idle
    private val saveLock = Any()
    private val _savePending = MutableStateFlow(false)
    val savePending: StateFlow<Boolean> = _savePending
    private val _saveError = MutableStateFlow<String?>(null)
    val saveError: StateFlow<String?> = _saveError
    private val _exitSavedEvent = Channel<Unit>(Channel.BUFFERED)
    val exitSavedEvent: Flow<Unit> = _exitSavedEvent.receiveAsFlow()

    private val _completionSaved = MutableStateFlow(false)
    val completionSaved: StateFlow<Boolean> = _completionSaved

    /**
     * One-shot navigation event, sent alongside [completionSaved]. Screens collect this
     * (not the boolean) to trigger `onComplete()`: observing a `LaunchedEffect(flag)` can
     * re-fire the navigation on recompositions where the flag is already true (animated
     * transitions, slow pops).
     *
     * A `Channel` (not a `SharedFlow` with `extraBufferCapacity`) backs this on purpose:
     * extra-buffer slots are only delivered to collectors that are *already* collecting —
     * a value emitted before anyone subscribes is invisible to late subscribers (only the
     * `replay` cache replays, and replay would wrongly re-fire after rotation). A buffered
     * channel queues the event for the first collector and each value is consumed exactly
     * once, in either order. Kept separate from the flag — the flag remains the durable
     * state (tests, readers), the event is the trigger.
     */
    private val _completionEvent = Channel<Unit>(Channel.BUFFERED)
    val completionEvent: Flow<Unit> = _completionEvent.receiveAsFlow()

    /**
     * Runs [block] (the completion write) on [clearScope], then flips [completionSaved].
     * Idempotent-ish: a second call is ignored, since the screen navigates away on the first.
     */
    protected fun markCompletionAndSave(block: suspend () -> Unit) {
        startSave(exiting = false, notify = true, block = block)
    }

    /** Called by toolbar/system Back. Navigation is emitted only after the write. */
    fun requestExit() {
        startSave(exiting = true, notify = true) { saveProgressOnExit() }
    }

    private fun startSave(exiting: Boolean, notify: Boolean, block: suspend () -> Unit): Job? {
        val job = synchronized(saveLock) {
            if (saveState != ExerciseSaveState.Idle) return null
            clearScope.launch(start = CoroutineStart.LAZY) {
                var failure: String? = null
                try {
                    block()
                    if (notify) {
                        if (exiting) _exitSavedEvent.send(Unit)
                        else {
                            _completionSaved.value = true
                            _completionEvent.send(Unit)
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Breadcrumbs.add("exercise-save", "Save failed: ${e.javaClass.simpleName}")
                    failure = "Could not save. Please retry."
                } finally {
                    synchronized(saveLock) {
                        if (failure != null && saveState !is ExerciseSaveState.Switched) saveState = ExerciseSaveState.Idle
                        _savePending.value = false
                        if (failure != null) _saveError.value = failure
                    }
                }
            }.also {
                saveState = if (exiting) ExerciseSaveState.Exiting(it) else ExerciseSaveState.Completing(it)
                _savePending.value = true
                _saveError.value = null
            }
        }
        job.start()
        return job
    }

    /**
     * Mark this instance done without a completion write — for "Switch exercise", where the
     * swap was already persisted by the shared [com.mygymapp.data.model.withExerciseSwitched]
     * path and this slot/VM is now obsolete.
     */
    protected fun markSwitched() = synchronized(saveLock) {
        saveState = when (val s = saveState) {
            is ExerciseSaveState.Completing -> ExerciseSaveState.Switched(s.job)
            is ExerciseSaveState.Exiting -> ExerciseSaveState.Switched(s.job)
            else -> ExerciseSaveState.Switched()
        }
    }

    /**
     * Called by [requestExit], or as a fallback from [onCleared] while still idle:
     * persist whatever is on screen as an *incomplete* slot. The base class owns
     * the job, retry state and scope cancellation; subclasses only perform the save.
     */
    protected abstract suspend fun saveProgressOnExit()

    /** Subclasses that need extra teardown (timers) override, call `super.onCleared()` first. */
    override fun onCleared() {
        super.onCleared()
        when (val s = synchronized(saveLock) { saveState }) {
            // Completed or switched: join any in-flight write so `cancel` can't
            // abort it, then tear the scope down. Never re-saves.
            is ExerciseSaveState.Completing -> joinAndTearDown(s.job)
            is ExerciseSaveState.Exiting -> joinAndTearDown(s.job)
            is ExerciseSaveState.Switched -> joinAndTearDown(s.pendingCompletion)
            // Plain back-navigation: persist as *incomplete*.
            ExerciseSaveState.Idle -> joinAndTearDown(startSave(exiting = true, notify = false) { saveProgressOnExit() })
        }
    }

    private fun joinAndTearDown(job: Job?) {
        clearScope.launch {
            try {
                job?.join()
            } finally {
                clearScope.cancel()
            }
        }
    }
}

/**
 * Back-navigation ("save as incomplete") set merge — the other half of the "Switch exercise"
 * eligibility story (see [com.mygymapp.data.model.WorkoutExercise.isSwitchEligible]).
 *
 * Exercise screens pre-fill every set with the previous session's numbers, so the values on
 * screen are *not* the lifter's input until a picker is touched. Persisting those pre-fills
 * verbatim on a zero-touch back-out would fabricate recorded data (`reps > 0 || weight > 0`)
 * and permanently lock the slot's switch icon — the "first open exercise lost its swap button"
 * bug: the first uncompleted slot is the one the lifter peeks into, so it was always the one
 * that lost the icon. Each set therefore resolves to:
 *
 * - [built] (the on-screen value) when the lifter touched it, when this is an explicit
 *   completion ([completed] — completions intentionally persist pre-fills, see the
 *   completed-empty guard), or when there is no usable on-disk value ([entry] null or a
 *   different set class, impossible for well-formed sessions);
 * - [entry] (whatever was on disk when the screen opened — zeros for a fresh slot) otherwise.
 *
 * Real input is never deleted: a set already recorded at entry stays recorded even if untouched
 * now — only *new* recorded data requires a touch.
 */
internal fun <T : ExerciseSet> mergeExitSets(
    built: T,
    touched: Boolean,
    completed: Boolean,
    entry: ExerciseSet?,
): T {
    @Suppress("UNCHECKED_CAST")
    return if (!completed && !touched && entry != null && entry::class == built::class) entry as T else built
}
