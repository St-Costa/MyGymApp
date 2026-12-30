package com.mygymapp.ui.screen.strengthexercise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mygymapp.ui.components.CollapsibleAutoSaveDescription
import com.mygymapp.ui.components.FullscreenLoading
import com.mygymapp.ui.components.HeartRateBar
import com.mygymapp.ui.components.MediaPreview
import com.mygymapp.ui.components.PrBadge
import com.mygymapp.ui.components.ScrollPickerInput
import com.mygymapp.ui.components.TempoAnimation
import com.mygymapp.ui.theme.OnSkipped
import com.mygymapp.ui.theme.SkippedColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrengthExerciseScreen(
    onBack: () -> Unit,
    onComplete: () -> Unit,
    onSwitchExercise: (bodypart: String, type: String, excludeIds: Set<String>) -> Unit = { _, _, _ -> },
    onSwitched: (newExerciseId: String) -> Unit = {},
    viewModel: StrengthExerciseViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val savePending by viewModel.savePending.collectAsState()
    val saveError by viewModel.saveError.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    BackHandler { viewModel.requestExit() }
    LaunchedEffect(Unit) { viewModel.exitSavedEvent.collect { onBack() } }
    LaunchedEffect(saveError) { saveError?.let { snackbar.showSnackbar(it) } }
    // One-shot: collect the completion event, don't observe the boolean flag (a
    // LaunchedEffect(flag) can re-fire navigation on recompositions with flag=true).
    LaunchedEffect(Unit) {
        viewModel.completionEvent.collect { onComplete() }
    }
    val switchedExerciseId by viewModel.switchedExerciseId.collectAsState()
    LaunchedEffect(switchedExerciseId) {
        switchedExerciseId?.let { onSwitched(it) }
    }
    // The swap icon mirrors the Complete button: offered only while nothing was touched
    // (the button still reads "Salta"). Touching any value starts real
    // work in this slot, so the icon hides rather than silently discarding it via a swap.
    val anyTouched = uiState.sets.any { it.repsTouched || it.weightTouched }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(uiState.exercise?.name ?: "Exercise") },
                navigationIcon = {
                    IconButton(onClick = viewModel::requestExit) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (!savePending && uiState.switchEligible && !anyTouched) {
                        IconButton(onClick = {
                            val exercise = uiState.exercise ?: return@IconButton
                            onSwitchExercise(
                                exercise.bodypart,
                                exercise.type.toFileString(),
                                uiState.excludeIds,
                            )
                        }) {
                            Icon(Icons.Filled.SwapHoriz, contentDescription = "Switch exercise")
                        }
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Spacer(modifier = Modifier.height(8.dp))

                // Media (image or YouTube thumbnail)
                MediaPreview(link = uiState.exercise?.link ?: "")

                // Description (auto-save) — collassata a una riga quando vuota, resta
                // visibile: un tap la espande con focus+tastiera subito pronti.
                CollapsibleAutoSaveDescription(
                    value = uiState.description,
                    onValueChange = viewModel::updateDescription,
                    onSave = viewModel::saveDescription,
                    label = "Description",
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )

                // Heart rate + recovery semaphore
                HeartRateBar()

                // Poliquin tempo loop (FORZA only): infinite bottom-to-top fill, one phase
                // at a time over its real duration (X = 0.35s). Hidden when disabled
                // (0-0-0-0, e.g. legacy exercises without the key). No "Tempo X-X-X-X"
                // caption here — the squares themselves already show the tokens.
                val tempo = uiState.exercise?.tempo
                if (tempo != null && !tempo.isDisabled) {
                    TempoAnimation(tempo = tempo, showLabel = false)
                }

                // Bodyweight exercises carry no user-entered weight — the load is estimated from
                // body weight at completion (see StrengthExerciseViewModel.buildStrengthSets).
                // The per-set weight picker is hidden entirely. Assisted exercises keep the
                // picker (the lifter dials in the assist-machine number) and read PRs/previous
                // from the raw assist offset.
                val isBodyweight = uiState.exercise?.isBodyweight == true

                // All-time PRs, centered: the best-estimated-1RM set ("RM") stacked 2dp above
                // the best-tonnage set ("T"), each with a small subscript "PR". Each badge
                // shows that set's `reps x weight` (not the computed 1RM). Record dates
                // (prSessionDate/rmPrSessionDate) and the "Ultima volta" date stay saved in
                // the sidecar/ViewModel but are intentionally not shown. For a bodyweight
                // exercise the weight shown is the lifter's body weight at the time the set was
                // logged ("peso corpo in quel momento"), not the materialized bwLoadPercent% of
                // it; if that body weight is unknown (legacy set, no weigh-in) the T badge
                // shows reps only and the RM badge is hidden.
                if (uiState.rmPr != null || uiState.tonnagePr != null) {
                    // Both badges show their set's `reps x weight`. When the best-1RM set and
                    // the best-tonnage set coincide (the common case), a single "RM/T" badge
                    // replaces the two identical ones.
                    val rmValue: String? = uiState.rmPr
                        ?.takeIf { !isBodyweight || it.bwBaseWeightKg > 0.0 }
                        ?.let { rm ->
                            when {
                                isBodyweight -> "${rm.reps} x ${formatBodyWeight(rm.bwBaseWeightKg)}"
                                // Assisted PR is shown as the net load lifted (weight), not
                                // the machine's assist number — the badge answers "how much
                                // did I lift", same meaning as a manual-load PR.
                                else -> "${rm.reps} x ${formatWeight(rm.weight)}"
                            }
                        }
                    val tValue: String? = uiState.tonnagePr?.let { pr ->
                        if (isBodyweight) {
                            if (pr.bwBaseWeightKg > 0.0) "${pr.reps} x ${formatBodyWeight(pr.bwBaseWeightKg)}"
                            else "${pr.reps}"
                        } else {
                            "${pr.reps} x ${formatWeight(pr.weight)}"
                        }
                    }
                    if (rmValue != null && rmValue == tValue) {
                        PrBadge(
                            "RM/T",
                            if (isBodyweight && uiState.tonnagePrTargetReps != null) {
                                "$rmValue [${uiState.tonnagePrTargetReps}]"
                            } else {
                                rmValue
                            },
                            Modifier.fillMaxWidth(),
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rmValue?.let { PrBadge("RM", it, Modifier.weight(1f)) }
                            tValue?.let {
                                PrBadge(
                                    "T",
                                    if (isBodyweight && uiState.tonnagePrTargetReps != null) {
                                        "$it [${uiState.tonnagePrTargetReps}]"
                                    } else {
                                        it
                                    },
                                    Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // Rep-range header, centered.
                val repRangeText = remember(uiState.repRangeMin, uiState.repRangeMax) {
                    if (uiState.repRangeMin > 0 && uiState.repRangeMax > 0) {
                        "${uiState.repRangeMin} - ${uiState.repRangeMax}"
                    } else "Reps"
                }
                Text(
                    repRangeText,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )

                // Post-switch equivalence: the per-set load matching the replaced
                // exercise's previous tonnage (see StrengthExerciseViewModel).
                uiState.equivalenceHint?.let { hint ->
                    Text(
                        text = if (hint.suggestedWeightKg != null) {
                            "Match ${hint.oldExerciseName}: " +
                                "${hint.setCount} x ${hint.repsMid} @ " +
                                "${formatWeight(hint.suggestedWeightKg)} kg " +
                                "= ${formatTonnage(hint.targetPerSetTonnage)} kg/set"
                        } else {
                            "To match ${hint.oldExerciseName}: " +
                                "${hint.setCount} x ${hint.suggestedReps ?: hint.repsMid} = " +
                                "${formatTonnage(hint.targetPerSetTonnage)} kg/set"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }

                // Discrete column labels keep the two pickers readable without adding
                // another visual separator below the rep range.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "REPS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                    )
                    if (!isBodyweight) {
                        Text(
                            text = "KG",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                // Set rows
                uiState.sets.forEachIndexed { index, set ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Reps picker — tap by 1, long-press by 5 (same repeat behavior as weight).
                        ScrollPickerInput(
                            value = set.reps,
                            onValueChange = { viewModel.updateReps(index, it.toInt()) },
                            buttonStep = 1.0,
                            isModified = set.repsModified,
                            enableScroll = false,
                            longPressRepeatStep = 5.0,
                            onConfirm = { viewModel.confirmReps(index) },
                            modifier = Modifier.weight(1f),
                            fieldName = "reps",
                        )

                        // Weight picker — hidden for bodyweight exercises (load is estimated).
                        if (!isBodyweight) {
                            // Weight picker (tap + long-press +10/-10 per second, no scroll)
                            ScrollPickerInput(
                                value = set.weight,
                                onValueChange = { viewModel.updateWeight(index, it.toDouble()) },
                                buttonStep = 1.0,
                                isDecimal = true,
                                isModified = set.weightModified,
                                enableScroll = false,
                                longPressRepeatStep = 10.0,
                                onConfirm = { viewModel.confirmWeight(index) },
                                modifier = Modifier.weight(1f),
                                fieldName = "weight",
                            )
                        }
                    }
                }

                // No extra spacer before the button: the Column's 16dp arrangement already
                // separates it from the last set. Il vecchio Spacer(32dp) in coda forzava
                // ~32dp di overflow anche quando tutto stava in una pagina (minuscolo
                // scroll di pochi pixel): resta solo 8dp di respiro.
                // Set add/remove: the added row inherits the last set as a grey proposal
                // (it counts once touched); only a still-untouched trailing row can go.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    // Grey: secondary actions, they must not compete with COMPLETE.
                    val setActionColors = ButtonDefaults.textButtonColors(contentColor = SkippedColor)
                    TextButton(onClick = { viewModel.addSet() }, colors = setActionColors) {
                        Text("+ Add set")
                    }
                    val removable = uiState.sets.size > 1 &&
                        uiState.sets.lastOrNull()?.let { !it.repsTouched && !it.weightTouched } == true
                    TextButton(
                        onClick = { viewModel.removeLastSet() },
                        enabled = removable,
                        colors = setActionColors,
                    ) {
                        Text("- Remove")
                    }
                }
                Button(
                    onClick = { viewModel.completeExercise() },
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

/** "80" for whole kilos, "82.5" for fractional — avoids a redundant ".0". */
private fun formatWeight(weight: Double): String =
    if (weight == weight.toLong().toDouble()) weight.toLong().toString() else weight.toString()

/**
 * Whole-kg display for the post-switch per-set tonnage target: the average over the
 * replaced exercise's previous sets is often a repeating decimal (e.g. 555.8333…),
 * useless on the gym floor — round to the nearest kilo.
 */
private fun formatTonnage(tonnage: Double): String = Math.round(tonnage).toString()

/**
 * Body weight for a bodyweight-exercise PR badge, rounded to the nearest whole kg — a
 * weigh-in reading like 79.45 shows as "79", not a spurious two-decimal number.
 */
private fun formatBodyWeight(kg: Double): String = Math.round(kg).toString()
