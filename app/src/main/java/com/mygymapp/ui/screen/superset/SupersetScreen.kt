package com.mygymapp.ui.screen.superset

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mygymapp.data.model.Exercise
import com.mygymapp.data.model.ExerciseType
import com.mygymapp.ui.components.CollapsibleAutoSaveDescription
import com.mygymapp.ui.components.FullscreenLoading
import com.mygymapp.ui.components.HeartRateBar
import com.mygymapp.ui.components.MediaPreview
import com.mygymapp.ui.components.PrBadge
import com.mygymapp.ui.components.ScrollPickerInput
import com.mygymapp.ui.components.TempoAnimation
import com.mygymapp.ui.components.TempoBoxesRowWidth
import com.mygymapp.ui.service.StopwatchService
import com.mygymapp.ui.theme.ForzaColor
import com.mygymapp.ui.theme.OnSkipped
import com.mygymapp.ui.theme.SkippedColor
import com.mygymapp.ui.theme.StretchColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupersetScreen(
    onComplete: () -> Unit,
    onBack: () -> Unit,
    // `side` is the 1-based position of the chain member (1..3).
    onSwitchExercise: (bodypart: String, type: String, excludeIds: Set<String>, side: Int) -> Unit =
        { _, _, _, _ -> },
    onSwitched: (side: Int, newExerciseId: String) -> Unit = { _, _ -> },
    viewModel: SupersetViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val savePending by viewModel.savePending.collectAsState()
    val saveError by viewModel.saveError.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    BackHandler { viewModel.requestExit() }
    LaunchedEffect(Unit) { viewModel.exitSavedEvent.collect { onBack() } }
    LaunchedEffect(saveError) { saveError?.let { snackbar.showSnackbar(it) } }
    val context = LocalContext.current
    // One-shot: collect the completion event, don't observe the boolean flag (a
    // LaunchedEffect(flag) can re-fire navigation on recompositions with flag=true).
    LaunchedEffect(Unit) {
        viewModel.completionEvent.collect { onComplete() }
    }
    val switchedMember by viewModel.switchedMember.collectAsState()
    LaunchedEffect(switchedMember) {
        switchedMember?.let { (index, id) -> onSwitched(index + 1, id) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (uiState.members.isNotEmpty()) {
                            uiState.members.joinToString(" + ") { it.exercise.name }
                        } else {
                            "Superset"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = viewModel::requestExit) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.isLoading || savePending) {
            FullscreenLoading(padding)
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(modifier = Modifier.height(8.dp))

                // Per-member swap mirror: each member's icon is offered only while that
                // member is untouched (same signal its "completedEmpty" close uses) — one
                // member can be switched while another already has sets. L'icona vive
                // nella info-card del membro (la vecchia riga "A + B" è stata rimossa:
                // i nomi stanno nel titolo in alto come negli esercizi normali).
                val touchedByMember = remember(uiState.sets) {
                    uiState.sets.groupBy { it.exerciseIndex }.mapValues { (_, memberSets) ->
                        memberSets.any {
                            it.repsTouched || it.weightTouched ||
                                (it.exerciseType == ExerciseType.STRETCH && it.done)
                        }
                    }
                }

                // Exercise info cards (media + notes)
                uiState.members.forEachIndexed { index, member ->
                    ExerciseInfoCard(
                        exercise = member.exercise,
                        description = member.description,
                        onDescriptionChange = { viewModel.updateDescriptionAt(index, it) },
                        onDescriptionSave = { viewModel.saveDescriptionAt(index, it) },
                        switchEligible = member.switchEligible &&
                            touchedByMember[index] != true,
                        onSwitch = {
                            onSwitchExercise(
                                member.exercise.bodypart,
                                member.exercise.type.toFileString(),
                                uiState.excludeIds,
                                index + 1,
                            )
                        },
                    )
                }

                // Heart rate + recovery semaphore
                HeartRateBar()

                // Poliquin tempo loops (FORZA members only): one full-size loop per
                // member with an enabled tempo, stacked under HeartRateBar — same
                // TempoAnimation as StrengthExerciseScreen, with the member name above
                // so 2–3 different tempos stay distinguishable. Hidden when no member
                // has one (all disabled, e.g. legacy/STRETCH-only chain).
                uiState.members.forEach { member ->
                    val tempo = member.exercise.tempo
                    if (member.exercise.type == ExerciseType.FORZA && !tempo.isDisabled) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = member.exercise.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = ForzaColor,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TempoAnimation(tempo = tempo, showLabel = false)
                        }
                    }
                }

                // Shared countdown shown once if at least one exercise is STRETCH — like the
                // standalone stretch screen: runs down the stretch set duration and loops
                // at zero (StopwatchService buzzes every 30s in-loop, three times fast on
                // each loop completion). Red in the last 5s.
                val hasStretch = uiState.members.any { it.exercise.type == ExerciseType.STRETCH }
                if (hasStretch) {
                    val remaining = uiState.remainingSeconds
                    val formatted = remember(remaining) {
                        "%02d:%02d".format(remaining / 60, remaining % 60)
                    }
                    Text(
                        text = formatted,
                        style = MaterialTheme.typography.displaySmall,
                        textAlign = TextAlign.Center,
                        color = when {
                            uiState.isStopwatchRunning && remaining <= 5 -> MaterialTheme.colorScheme.error
                            uiState.isStopwatchRunning -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // Countdown button — the duration travels to StopwatchService so the
                    // loop (and its buzzes) keeps running with the screen off. Same as the
                    // standalone stretch screen: no `Xs · loop N` caption, the big mm:ss
                    // above is enough. Same effective width as the 4 Poliquin boxes above
                    // (4×52dp + gaps) so the two line up.
                    Button(
                        onClick = {
                            val wasRunning = uiState.isStopwatchRunning
                            viewModel.toggleStopwatch()
                            val svcIntent = Intent(context, StopwatchService::class.java).apply {
                                action = if (wasRunning) StopwatchService.ACTION_STOP else StopwatchService.ACTION_START
                                if (!wasRunning) {
                                    putExtra(
                                        StopwatchService.EXTRA_DURATION_SECONDS,
                                        uiState.countdownDuration,
                                    )
                                }
                            }
                            if (wasRunning) context.startService(svcIntent) else context.startForegroundService(svcIntent)
                        },
                        modifier = Modifier.width(TempoBoxesRowWidth).align(Alignment.CenterHorizontally),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (uiState.isStopwatchRunning)
                                MaterialTheme.colorScheme.error
                            else
                                MaterialTheme.colorScheme.secondary,
                        ),
                    ) {
                        com.mygymapp.ui.components.ActionButtonText(if (uiState.isStopwatchRunning) "STOP" else "START")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.primary, thickness = 1.dp)

                // Interleaved set items grouped per round (one card per superset round)
                val chainSize = uiState.members.size.coerceAtLeast(1)
                uiState.sets.chunked(chainSize).forEachIndexed { roundIndex, roundSets ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            roundSets.forEachIndexed { localIndex, setUi ->
                                val listIndex = roundIndex * chainSize + localIndex
                                val member = uiState.members.getOrNull(setUi.exerciseIndex)
                                SupersetSetItem(
                                    setUi = setUi,
                                    repRangeMin = member?.repRangeMin ?: 0,
                                    repRangeMax = member?.repRangeMax ?: 0,
                                    prReps = member?.prReps ?: 0,
                                    prWeight = member?.prWeight ?: 0.0,
                                    prBwBaseWeightKg = member?.prBwBaseWeightKg ?: 0.0,
                                    prE1rmReps = member?.prE1rmReps ?: 0,
                                    prE1rmWeight = member?.prE1rmWeight ?: 0.0,
                                    prE1rmBwBaseWeightKg = member?.prE1rmBwBaseWeightKg ?: 0.0,
                                    prTargetReps = member?.prTargetReps,
                                    prSessionDate = member?.prSessionDate ?: "",
                                    prE1rmSessionDate = member?.prE1rmSessionDate ?: "",
                                    previousSessionDate = member?.previousSessionDate ?: "",
                                    isBodyweight = member?.exercise?.isBodyweight == true,
                                    isAssisted = member?.exercise?.loadMode == com.mygymapp.data.model.LoadMode.ASSISTED,
                                    onUpdateReps = { viewModel.updateReps(listIndex, it) },
                                    onUpdateWeight = { viewModel.updateWeight(listIndex, it) },
                                    onToggleDone = { viewModel.toggleSetDone(listIndex) },
                                    onConfirmReps = { viewModel.confirmReps(listIndex) },
                                    onConfirmWeight = { viewModel.confirmWeight(listIndex) },
                                )
                            }
                        }
                    }
                }

                // No extra spacer before the button: the Column's arrangement already
                // separates it from the last card (same as the single-exercise screen).
                // Coda ridotta a 8dp: il vecchio Spacer(32dp) forzava ~32dp di overflow
                // anche quando tutto stava in una pagina (minuscolo scroll di pochi pixel).
                // Each member closes independently: one with no touched value closes as
                // "skipped" (grey + X, excluded from tonnage), one with any touched value as
                // done. The label reflects the all-untouched case — the whole chain skipped.
                val anyTouched = uiState.sets.any {
                    it.repsTouched || it.weightTouched ||
                        (it.exerciseType == ExerciseType.STRETCH && it.done)
                }
                Button(
                    onClick = { viewModel.completeSuperset() },
                    modifier = Modifier.fillMaxWidth(0.85f).align(Alignment.CenterHorizontally),
                    colors = if (anyTouched) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        ButtonDefaults.buttonColors(
                            containerColor = SkippedColor,
                            contentColor = OnSkipped,
                        )
                    },
                ) {
                    com.mygymapp.ui.components.ActionButtonText(if (anyTouched) "COMPLETE" else "SKIP")
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ExerciseInfoCard(
    exercise: Exercise,
    description: String,
    onDescriptionChange: (String) -> Unit,
    onDescriptionSave: (String) -> Unit,
    switchEligible: Boolean = false,
    onSwitch: () -> Unit = {},
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = exercise.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                // "Switch exercise" — ogni lato del superset è uno slot indipendente
                // (docs/CONVENTIONS.md#switch-exercise).
                if (switchEligible) {
                    val switchTint = when (exercise.type) {
                        ExerciseType.FORZA -> ForzaColor
                        ExerciseType.STRETCH -> StretchColor
                        ExerciseType.CARDIO -> MaterialTheme.colorScheme.primary
                    }
                    IconButton(onClick = onSwitch, modifier = Modifier.size(24.dp)) {
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = "Switch exercise",
                            tint = switchTint,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            if (exercise.link.isNotBlank()) {
                MediaPreview(link = exercise.link)
            }
            // Collassata a una riga quando vuota (un tap: espandi+focus).
            CollapsibleAutoSaveDescription(
                value = description,
                onValueChange = onDescriptionChange,
                onSave = onDescriptionSave,
                label = "Description",
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
        }
    }
}

@Composable
private fun SupersetSetItem(
    setUi: SupersetSetUi,
    repRangeMin: Int,
    repRangeMax: Int,
    prReps: Int = 0,
    prWeight: Double = 0.0,
    // Body weight at the time the PR set was logged (bodyweight members only) — the PR badge
    // shows `reps x prBwBaseWeightKg` ("peso corpo in quel momento") for a bodyweight member.
    prBwBaseWeightKg: Double = 0.0,
    // The set with the highest estimated 1RM (Epley) ever logged for this exercise — shown as
    // an "RM" badge (as `reps x weight`, the set itself) stacked above the tonnage one. reps
    // == 0 ⇒ badge hidden (no eligible set). For a bodyweight member it is also hidden unless
    // [prE1rmBwBaseWeightKg] (body weight at logging time) is known — the stored weight is
    // materialized load otherwise.
    prE1rmReps: Int = 0,
    prE1rmWeight: Double = 0.0,
    prE1rmBwBaseWeightKg: Double = 0.0,
    /** Bodyweight members only: reps at the latest weigh-in to beat the tonnage PR, shown as ` [N]`. Null when unknown. */
    prTargetReps: Int? = null,
    /** Day keys of the sessions the PR sets come from, "" when unknown. Saved but intentionally not shown. */
    prSessionDate: String = "",
    prE1rmSessionDate: String = "",
    /** Day key of the session the grey pre-fill comes from, "" when none. Saved but intentionally not shown. */
    previousSessionDate: String = "",
    // This side's exercise is bodyweight — hide the Kg column / weight picker (load is
    // estimated from body weight at completion, see SupersetViewModel.buildUpdatedSession).
    isBodyweight: Boolean = false,
    // This side's exercise is on an assisted machine — keeps the weight picker (the lifter
    // dials in the assist-machine number) but relabels the column.
    isAssisted: Boolean = false,
    onUpdateReps: (Int) -> Unit,
    onUpdateWeight: (Double) -> Unit,
    onToggleDone: () -> Unit,
    onConfirmReps: () -> Unit = {},
    onConfirmWeight: () -> Unit = {},
) {
    val borderColor = when (setUi.exerciseType) {
        ExerciseType.FORZA -> ForzaColor
        ExerciseType.STRETCH -> StretchColor
        ExerciseType.CARDIO -> error("Cardio exercises cannot be superset members")
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Header: exercise name only
            Text(
                text = setUi.exerciseName,
                style = MaterialTheme.typography.titleSmall,
                color = borderColor,
                modifier = Modifier.fillMaxWidth(),
            )

            // PR badges: shown once above the first set of a FORZA member — the
            // best-estimated-1RM set ("RM") next to the best-tonnage set ("T"), each rendered
            // as `reps x weight` (the set, not the computed 1RM), with a small subscript "PR".
            // Side by side like the single-exercise screen (they fit). Record dates
            // (prSessionDate/prE1rmSessionDate) and the "Ultima volta" date stay saved in the
            // sidecar/ViewModel but are intentionally not shown. For a bodyweight member the
            // weight shown is the body weight at the time the set was logged ("peso corpo in
            // quel momento"), not the materialized bwLoadPercent% of it — and only when that
            // body weight is known.
            // A real barbell weight keeps its fraction ("82.5"); a body weight is rounded to
            // the nearest whole kg — a weigh-in of 79.45 shows as "79", not two decimals.
            fun fmtWeight(w: Double) =
                if (w == w.toLong().toDouble()) w.toLong().toString() else "%.1f".format(w)
            fun fmtSetWeight(w: Double) = if (isBodyweight) Math.round(w).toString() else fmtWeight(w)
            val prBadgeWeight = if (isBodyweight) prBwBaseWeightKg else prWeight
            val rmBadgeWeight = if (isBodyweight) prE1rmBwBaseWeightKg else prE1rmWeight
            val showRmBadge = prE1rmReps > 0 && rmBadgeWeight > 0
            // Same rule as the single-exercise screen: when the best-1RM set and the
            // best-tonnage set coincide (the common case), one "RM/T" badge replaces the
            // two identical ones.
            val rmText: String? =
                if (showRmBadge) "$prE1rmReps x ${fmtSetWeight(rmBadgeWeight)}" else null
            val tText: String? =
                if (prBadgeWeight > 0) "$prReps x ${fmtSetWeight(prBadgeWeight)}" else null
            if (setUi.exerciseType == ExerciseType.FORZA && setUi.setIndex == 0 &&
                (rmText != null || tText != null)
            ) {
                // Bodyweight members append the beat-the-PR target: `10 x 77 [11]` means
                // "11 reps at the latest weigh-in beats this record's tonnage".
                fun withTarget(text: String) =
                    if (isBodyweight && prTargetReps != null) "$text [$prTargetReps]" else text
                if (rmText != null && rmText == tText) {
                    PrBadge(
                        "RM/T", withTarget(rmText),
                        Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.labelMedium,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rmText?.let {
                            PrBadge(
                                "RM", it,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        tText?.let {
                            PrBadge(
                                "T", withTarget(it),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }

            when (setUi.exerciseType) {
                ExerciseType.FORZA -> {
                    // Rep-range header, centered — same as the single-exercise screen. The old
                    // per-column "range | Kg/Assist." labels are gone: the pickers below are
                    // self-evident.
                    val rangeLabel = if (repRangeMin > 0 && repRangeMax > 0) {
                        "$repRangeMin - $repRangeMax"
                    } else "Reps"
                    Text(
                        text = rangeLabel,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Reps picker — tap by 1, long-press by 5 (same repeat behavior as weight).
                        ScrollPickerInput(
                            value = setUi.reps,
                            onValueChange = { onUpdateReps(it.toInt()) },
                            buttonStep = 1.0,
                            isModified = setUi.repsModified,
                            enableScroll = false,
                            longPressRepeatStep = 5.0,
                            onConfirm = onConfirmReps,
                            modifier = Modifier.weight(1f),
                            fieldName = "reps",
                        )
                        if (!isBodyweight) {
                            // Weight picker (tap + long-press +10/-10 per second, no scroll).
                            // Assisted members keep the picker (the lifter dials in the
                            // assist-machine number).
                            ScrollPickerInput(
                                value = setUi.weight,
                                onValueChange = { onUpdateWeight(it.toDouble()) },
                                buttonStep = 1.0,
                                isDecimal = true,
                                isModified = setUi.weightModified,
                                enableScroll = false,
                                longPressRepeatStep = 10.0,
                                onConfirm = onConfirmWeight,
                                modifier = Modifier.weight(1f),
                                fieldName = "weight",
                            )
                        }
                    }
                }

                ExerciseType.STRETCH -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${setUi.timeSeconds}s",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Checkbox(
                            checked = setUi.done,
                            onCheckedChange = { if (!setUi.done) onToggleDone() },
                        )
                    }
                }

                ExerciseType.CARDIO -> error("Cardio exercises cannot be superset members")
            }
        }
    }
}
