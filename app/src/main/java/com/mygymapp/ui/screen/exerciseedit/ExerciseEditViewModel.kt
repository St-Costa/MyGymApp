package com.mygymapp.ui.screen.exerciseedit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygymapp.data.model.DEFAULT_BW_LOAD_PERCENT
import com.mygymapp.data.model.Exercise
import com.mygymapp.data.DataChangedSignal
import com.mygymapp.data.model.ExerciseType
import com.mygymapp.data.model.LoadMode
import com.mygymapp.data.model.Tempo
import com.mygymapp.data.model.TempoDuration
import com.mygymapp.data.model.stepped
import com.mygymapp.data.repository.ExerciseRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.mygymapp.data.util.SaveOnce
import com.mygymapp.data.util.AppLogger
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

data class ExerciseEditUiState(
    val id: String = "",
    val name: String = "",
    val type: ExerciseType = ExerciseType.FORZA,
    val bodypart: String = "",
    val link: String = "",
    val notes: String = "",
    val defaultRepRangeMin: Int = 8,
    val defaultRepRangeMax: Int = 12,
    // FORZA only: no external weight by design (plank, push-ups, mobility work). See
    // Exercise.isBodyweight for why this matters to tonnage/PR/e1RM analysis.
    val isBodyweight: Boolean = false,
    // One of 25/50/75/100 — only used (and always set) when isBodyweight is true. See
    // Exercise.bwLoadPercent.
    val bwLoadPercent: Int = DEFAULT_BW_LOAD_PERCENT,
    // FORZA only: an assisted machine (e.g. assisted pull-up/dip) where the number set on the
    // machine is subtracted from body weight. Mutually exclusive with isBodyweight — see
    // Exercise.LoadMode.
    val isAssisted: Boolean = false,
    // Poliquin tempo (FORZA only): per-phase durations, 0-5s or X. New exercises start
    // at 4-0-1-0; all-zero = disabled. See Tempo.
    val tempo: Tempo = Tempo.default(),
    // Preferito (stella): filtrabile nella lista con la chip ⭐.
    val isFavorite: Boolean = false,
    val existingBodyparts: List<String> = emptyList(),
    val isNew: Boolean = true,
    val deleted: Boolean = false,
    val saveError: String? = null,
)

@HiltViewModel
class ExerciseEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val exerciseRepository: ExerciseRepository,
    private val dataChangedSignal: DataChangedSignal,
    private val appLogger: AppLogger,
) : ViewModel() {

    private val exerciseId: String? = savedStateHandle.get<String>("id")?.takeIf { it.isNotBlank() }

    private val clearScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(ExerciseEditUiState())
    val uiState: StateFlow<ExerciseEditUiState> = _uiState

    /**
     * One-shot navigation event for deletion, sent alongside the `deleted` flag.
     * The screen collects this (not the boolean) — same reasoning as
     * `ExerciseSessionViewModel.completionEvent` (channel-backed, consumed exactly once).
     */
    private val _deletedEvent = Channel<Unit>(Channel.BUFFERED)
    val deletedEvent: Flow<Unit> = _deletedEvent.receiveAsFlow()

    init {
        viewModelScope.launch {
            val bodyparts = exerciseRepository.getBodyparts()
            if (exerciseId != null) {
                val exercise = exerciseRepository.getById(exerciseId)
                if (exercise != null) {
                    _uiState.value = ExerciseEditUiState(
                        id = exercise.id,
                        name = exercise.name,
                        type = exercise.type,
                        bodypart = exercise.bodypart,
                        link = exercise.link,
                        notes = exercise.notes,
                        defaultRepRangeMin = exercise.defaultRepRangeMin,
                        defaultRepRangeMax = exercise.defaultRepRangeMax,
                        isBodyweight = exercise.isBodyweight,
                        bwLoadPercent = if (exercise.isBodyweight) exercise.bwLoadPercent
                            else DEFAULT_BW_LOAD_PERCENT,
                        isAssisted = exercise.loadMode == LoadMode.ASSISTED,
                        // Legacy files without the key parse as disabled (all zeros).
                        tempo = exercise.tempo,
                        isFavorite = exercise.isFavorite,
                        existingBodyparts = bodyparts,
                        isNew = false,
                    )
                }
            } else {
                _uiState.value = _uiState.value.copy(existingBodyparts = bodyparts)
            }
            // Process-death restore: keystrokes newer than the last disk save survive in
            // the SavedStateHandle — overlay them over whatever the repo just loaded.
            _uiState.value = _uiState.value.withTextDraft(readExerciseTextDraft(savedStateHandle))
        }
    }

    fun onNameChange(value: String) {
        _uiState.value = _uiState.value.copy(name = value)
        savedStateHandle[DRAFT_NAME] = value
    }

    fun onTypeChange(type: ExerciseType) {
        _uiState.value = _uiState.value.copy(type = type)
    }

    fun onBodyweightChange(value: Boolean) {
        _uiState.value = applyBodyweightChange(_uiState.value, value)
    }

    fun onBwLoadPercentChange(value: Int) {
        _uiState.value = _uiState.value.copy(bwLoadPercent = value)
    }

    fun onAssistedChange(value: Boolean) {
        _uiState.value = applyAssistedChange(_uiState.value, value)
    }

    fun onBodypartChange(value: String) {
        _uiState.value = _uiState.value.copy(bodypart = value)
        savedStateHandle[DRAFT_BODYPART] = value
    }

    fun onLinkChange(value: String) {
        _uiState.value = _uiState.value.copy(link = value)
        savedStateHandle[DRAFT_LINK] = value
    }

    fun onNotesChange(value: String) {
        _uiState.value = _uiState.value.copy(notes = value)
        savedStateHandle[DRAFT_NOTES] = value
    }

    fun onRepMinChange(value: Int) {
        _uiState.value = applyRepMinChange(_uiState.value, value)
    }

    fun onRepMaxChange(value: Int) {
        _uiState.value = applyRepMaxChange(_uiState.value, value)
    }

    /** Stepper for one tempo phase (0..3): delta is +1/-1, clamped (0 min, X max). */
    fun onTempoStep(phaseIndex: Int, delta: Int) {
        val state = _uiState.value
        val stepped: TempoDuration = state.tempo.phaseAt(phaseIndex).stepped(delta)
        _uiState.value = state.copy(tempo = state.tempo.withPhaseAt(phaseIndex, stepped))
    }

    fun deleteExercise() {
        val id = exerciseId ?: return
        viewModelScope.launch {
            exerciseRepository.delete(id)
            dataChangedSignal.notifyExercisesChanged()
            _uiState.value = _uiState.value.copy(deleted = true)
            _deletedEvent.send(Unit)
        }
    }

    // Called from the Screen's back button / BackHandler before popBackStack().
    // Saves synchronously so the list screen sees fresh cache data immediately.
    private val saveGate = SaveOnce()

    fun onFavoriteChange(value: Boolean) {
        _uiState.value = _uiState.value.copy(isFavorite = value)
    }

    suspend fun saveNow(): Boolean {
        return try {
            saveGate.save {
                val state = _uiState.value
                if (state.isSavable()) {
                    val saved = exerciseRepository.save(state.toExercise())
                    // Preserve a minted id even if notification/navigation is subsequently cancelled.
                    _uiState.value = _uiState.value.copy(id = saved.id, isNew = false)
                    dataChangedSignal.notifyExercisesChanged()
                }
                _uiState.value = _uiState.value.copy(saveError = null)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            appLogger.e("ExerciseEdit", "Save failed", e)
            _uiState.value = _uiState.value.copy(saveError = "Could not save. Please retry Back.")
            false
        }
    }

    override fun onCleared() {
        super.onCleared()
        clearScope.launch {
            try { saveNow() } finally { clearScope.cancel() }
        }
    }

}

/**
 * Explicit editor rules (ISM-28): load-mode mutual exclusion, rep-range
 * coupling, the state→model mapping and the save guard. Pure so the
 * "what does this combination persist as" answers are unit-testable without
 * the ViewModel — the handlers above only assign state.
 */

/** Bodyweight and assisted are mutually exclusive (see [Exercise.LoadMode]). */
internal fun applyBodyweightChange(state: ExerciseEditUiState, value: Boolean): ExerciseEditUiState =
    state.copy(
        isBodyweight = value,
        isAssisted = if (value) false else state.isAssisted,
        // Re-seed to the default whenever bodyweight is switched on, so a bodyweight
        // exercise never persists with an out-of-range percent.
        bwLoadPercent = if (value) state.bwLoadPercent.takeIf { it in 1..100 }
            ?: DEFAULT_BW_LOAD_PERCENT else state.bwLoadPercent,
    )

internal fun applyAssistedChange(state: ExerciseEditUiState, value: Boolean): ExerciseEditUiState =
    state.copy(
        isAssisted = value,
        isBodyweight = if (value) false else state.isBodyweight,
    )

/** Keep max >= min: if the user raises min above max, pull max up with it. */
internal fun applyRepMinChange(state: ExerciseEditUiState, value: Int): ExerciseEditUiState {
    val newMin = value.coerceAtLeast(1)
    val newMax = if (newMin > state.defaultRepRangeMax) newMin else state.defaultRepRangeMax
    return state.copy(defaultRepRangeMin = newMin, defaultRepRangeMax = newMax)
}

/** Symmetric: if the user drops max below min, pull min down with it. */
internal fun applyRepMaxChange(state: ExerciseEditUiState, value: Int): ExerciseEditUiState {
    val newMax = value.coerceAtLeast(1)
    val newMin = if (newMax < state.defaultRepRangeMin) newMax else state.defaultRepRangeMin
    return state.copy(defaultRepRangeMin = newMin, defaultRepRangeMax = newMax)
}

/** A blank name or a deleted exercise silently drops the save — both entry points agree. */
internal fun ExerciseEditUiState.isSavable(): Boolean = name.isNotBlank() && !deleted

internal fun ExerciseEditUiState.toExercise() = Exercise(
    id = id,
    name = name.trim(),
    type = type,
    // CARDIO exercises don't use bodypart — they live in their own dedicated section
    // (ExerciseListViewModel), not grouped by muscle group. The field is hidden in the
    // editor for CARDIO; force it blank here too in case of stale state.
    bodypart = if (type == ExerciseType.CARDIO) "" else bodypart.trim(),
    link = link.trim(),
    notes = notes.trim(),
    defaultRepRangeMin = defaultRepRangeMin,
    defaultRepRangeMax = defaultRepRangeMax,
    isBodyweight = isBodyweight,
    // Persist the load percent only for bodyweight exercises; 0 otherwise (see
    // Exercise.bwLoadPercent / ExerciseParser).
    bwLoadPercent = if (isBodyweight) bwLoadPercent else 0,
    loadMode = when {
        isBodyweight -> LoadMode.BODYWEIGHT
        isAssisted -> LoadMode.ASSISTED
        else -> LoadMode.MANUAL
    },
    // Persisted only when not disabled (ExerciseParser omits the key then); enforced
    // FORZA-only at the UI level, but stored as-is so a type flip never loses data.
    tempo = tempo,
    isFavorite = isFavorite,
)

/**
 * Process-death drafts (Sprint 3): keystrokes in the text fields are mirrored into the
 * [SavedStateHandle] on every change and overlaid over the repo-loaded state at init, so
 * a killed process loses at most the numeric/stepper state (step 2), never typed text.
 * Strings only — the handle can't hold the complex UI state. Pure helpers, unit-tested.
 */
internal const val DRAFT_NAME = "draft_exercise_name"
internal const val DRAFT_BODYPART = "draft_exercise_bodypart"
internal const val DRAFT_LINK = "draft_exercise_link"
internal const val DRAFT_NOTES = "draft_exercise_notes"

internal data class ExerciseTextDraft(
    val name: String?,
    val bodypart: String?,
    val link: String?,
    val notes: String?,
)

internal fun readExerciseTextDraft(handle: SavedStateHandle): ExerciseTextDraft = ExerciseTextDraft(
    name = handle.get<String>(DRAFT_NAME),
    bodypart = handle.get<String>(DRAFT_BODYPART),
    link = handle.get<String>(DRAFT_LINK),
    notes = handle.get<String>(DRAFT_NOTES),
)

internal fun ExerciseEditUiState.withTextDraft(draft: ExerciseTextDraft): ExerciseEditUiState = copy(
    name = draft.name ?: name,
    bodypart = draft.bodypart ?: bodypart,
    link = draft.link ?: link,
    notes = draft.notes ?: notes,
)
