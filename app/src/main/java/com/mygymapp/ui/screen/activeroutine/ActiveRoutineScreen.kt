package com.mygymapp.ui.screen.activeroutine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.selection.selectable
import com.mygymapp.ui.theme.JetBrainsMono
import androidx.hilt.navigation.compose.hiltViewModel
import com.mygymapp.data.model.ExerciseType
import com.mygymapp.ui.components.FullscreenLoading
import com.mygymapp.ui.components.HeartRateBar
import com.mygymapp.ui.components.HrZoneTraceChart
import com.mygymapp.ui.components.LiveEcgCard
import com.mygymapp.ui.components.TonnageLineChart
import com.mygymapp.ui.components.trimpColor
import com.mygymapp.ui.theme.accentColor
import com.mygymapp.ui.theme.GitgraphGreen
import com.mygymapp.ui.theme.GitgraphRed
import com.mygymapp.ui.theme.SignalOrange
import com.mygymapp.ui.theme.SkippedColor
import com.mygymapp.ui.util.groupSupersets

// ---------------------------------------------------------------------------
// Exercise grouping (mirrors RoutineEditViewModel's segment model)
// ---------------------------------------------------------------------------

private sealed class ExerciseGroup {
    data class Single(val exercise: ActiveExerciseUi) : ExerciseGroup()
    data class Superset(val exercises: List<ActiveExerciseUi>) : ExerciseGroup()
}

private fun buildExerciseGroups(exercises: List<ActiveExerciseUi>): List<ExerciseGroup> =
    groupSupersets(
        items = exercises,
        isPairedWithNext = { it.supersetWithNext },
        single = { i -> ExerciseGroup.Single(exercises[i]) },
        group = { idxs -> ExerciseGroup.Superset(idxs.map { exercises[it] }) },
    )

// A superset chain never spans a category boundary, so the first exercise's category is the group's.
private fun ExerciseGroup.category(): SessionExerciseCategory = when (this) {
    is ExerciseGroup.Single -> exercise.category
    is ExerciseGroup.Superset -> exercises.first().category
}

@Composable
private fun SessionSectionHeader(
    category: SessionExerciseCategory,
    estimateSeconds: Int?,
    modifier: Modifier = Modifier,
) {
    // Excluded sections (warmup/daily) are muted; the counted workout section is highlighted.
    val label: String
    val color: androidx.compose.ui.graphics.Color
    when (category) {
        SessionExerciseCategory.WARMUP -> {
            label = "WARMUP"; color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
        }
        SessionExerciseCategory.DAILY -> {
            label = "DAILY"; color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
        }
        SessionExerciseCategory.NORMAL -> {
            label = "WORKOUT"; color = MaterialTheme.colorScheme.primary
        }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = color)
        if (estimateSeconds != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = formatSectionEstimate(estimateSeconds),
                style = MaterialTheme.typography.labelMedium,
                color = color.copy(alpha = 0.75f),
            )
        }
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(color = color.copy(alpha = 0.4f), modifier = Modifier.weight(1f))
    }
}

/**
 * Compact header estimate: `~7m`, `~1h 05m`. Rounds to the nearest minute but never shows a
 * discouraging `~0m` for a short section.
 */
private fun formatSectionEstimate(totalSeconds: Int): String {
    val minutes = ((totalSeconds + 30) / 60).coerceAtLeast(1)
    return if (minutes >= 60) {
        "~${minutes / 60}h ${(minutes % 60).toString().padStart(2, '0')}m"
    } else {
        "~${minutes}m"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveRoutineScreen(
    onNavigateToExercise: (sessionId: String, exerciseId: String, type: ExerciseType) -> Unit,
    onNavigateToSuperset: (sessionId: String, exerciseIds: List<String>) -> Unit,
    onBack: () -> Unit,
    onSessionRegistered: (sessionId: String, date: String) -> Unit,
    viewModel: ActiveRoutineViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()

    // One-shot: collect the registration event, don't observe the boolean flag (a
    // LaunchedEffect(flag) can re-fire navigation on recompositions with flag=true).
    LaunchedEffect(Unit) {
        viewModel.sessionRegisteredEvent.collect { (sessionId, date) ->
            onSessionRegistered(sessionId, date)
        }
    }

    // Disabled while the mandatory RPE prompt is up — back must not be a way to bypass it.
    BackHandler(enabled = !uiState.showRpePrompt) {
        if (!uiState.isRegistering) {
            viewModel.abandonSession()
            onBack()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    // Same guard as the BackHandler above: while the mandatory RPE prompt
                    // is up, neither the gesture nor the toolbar button may bypass it.
                    IconButton(onClick = {
                        if (!uiState.showRpePrompt && !uiState.isRegistering) {
                            viewModel.abandonSession()
                            onBack()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.isLoading) {
            FullscreenLoading(padding)
        } else {
            val groups = remember(uiState.exercises) { buildExerciseGroups(uiState.exercises) }

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Routine title shown prominently at the top of the session content.
                item(key = "routine-title") {
                    Text(
                        text = uiState.routineName.ifBlank { "Workout" },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontSize = MaterialTheme.typography.headlineLarge.fontSize * 1.2f,
                        ),
                        textAlign = TextAlign.Center,
                    )
                }

                // Exercise groups (singles and supersets), with section headers when the
                // session mixes warmup / daily / workout exercises.
                val hasSections = groups.any { it.category() != SessionExerciseCategory.NORMAL }
                itemsIndexed(
                    items = groups,
                    key = { _, group ->
                        when (group) {
                            is ExerciseGroup.Single -> group.exercise.exerciseId
                            is ExerciseGroup.Superset ->
                                "ss_" + group.exercises.joinToString("_") { it.exerciseId }
                        }
                    },
                ) { index, group ->
                    // Mixed routines always show the section headers. A single-section routine
                    // also gets its header once an estimate is available: otherwise the WORKOUT
                    // estimate would be invisible for the (very common) all-strength routines.
                    val showHeader = (hasSections || uiState.sectionEstimates[group.category()] != null) &&
                        (index == 0 || groups[index - 1].category() != group.category())
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showHeader) {
                            SessionSectionHeader(
                                category = group.category(),
                                estimateSeconds = uiState.sectionEstimates[group.category()],
                                modifier = if (index == 0) Modifier else Modifier.padding(top = 8.dp),
                            )
                        }
                        when (group) {
                            is ExerciseGroup.Single -> {
                                ExerciseRow(
                                    exercise = group.exercise,
                                    onClick = {
                                        if (!uiState.isRegistering && group.exercise.isReopenable()) {
                                            onNavigateToExercise(
                                                uiState.sessionId,
                                                group.exercise.exerciseId,
                                                group.exercise.type,
                                            )
                                        }
                                    },
                                )
                            }
                            is ExerciseGroup.Superset -> {
                                SupersetGroupRow(
                                    exercises = group.exercises,
                                    onClick = {
                                        if (!uiState.isRegistering && group.exercises.any { it.isReopenable() }) {
                                            onNavigateToSuperset(
                                                uiState.sessionId,
                                                group.exercises.map { it.exerciseId },
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // Heart rate bar (live BPM + TRIMP)
                item(key = "hr_bar") {
                    HeartRateBar()
                }

                // Live %HRR trace over the coloured zone bands
                item(key = "hr_zone_trace") {
                    HrZoneTraceChart()
                }

                // Live ECG card (between HR bar and register button, per user spec)
                item(key = "live_ecg") {
                    LiveEcgCard()
                }

                // Register button — shown before progress chart
                item(key = "register_button") {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Button(
                            onClick = { viewModel.requestRegisterRoutine() },
                            enabled = !uiState.isRegistering,
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .padding(top = 8.dp, bottom = 8.dp),
                        ) {
                            com.mygymapp.ui.components.ActionButtonText("FINISH")
                        }
                    }
                }

                uiState.registrationError?.let { error ->
                    item(key = "registration_error") {
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                }

                // Progress section (shown when all completed)
                if (uiState.allCompleted) {
                    item(key = "progress") {
                        ProgressSection(
                            totalTonnage = uiState.totalTonnage,
                            previousTonnage = uiState.previousTonnage,
                            sessionCalories = uiState.sessionCalories,
                            sessionTrimp = uiState.sessionTrimp,
                            vo2max = uiState.vo2max,
                            sessionTonnage = uiState.sessionTonnage,
                            sessionBestE1RM = uiState.sessionBestE1RM,
                            sessionTonnageByBodypart = uiState.sessionTonnageByBodypart,
                            sessionLabels = uiState.sessionLabels,
                            allSessionCalories = uiState.allSessionCalories,
                            allSessionTrimp = uiState.allSessionTrimp,
                            allSessionVo2max = uiState.allSessionVo2max,
                            allSessionLabels = uiState.allSessionLabels,
                            selectedFilter = uiState.selectedChartFilter,
                            isLoadingChart = uiState.isLoadingChart,
                            onFilterSelected = { viewModel.selectChartFilter(it) },
                        )
                    }
                }
            }
        }
    }

    // Only after the session has finished loading, so the popup appears on top of
    // the loaded session and isn't flashed-then-closed while loading completes.
    if (!uiState.isLoading && uiState.isPowerliftingWeek && !uiState.powerliftingDismissed) {
        PowerliftingWeekOverlay(onDismiss = { viewModel.dismissPowerliftingOverlay() })
    }

    if (uiState.showRpePrompt) {
        SessionRpeDialog(
            selected = uiState.selectedRpe,
            onSelect = viewModel::onRpeSelected,
            onSubmit = { rpe -> viewModel.submitSessionRpe(rpe) },
        )
    }

    } // Box
}

/**
 * Mandatory session-effort prompt ("how hard was this session"), shown right after
 * "Registra" is tapped. Not dismissible/skippable — a rating is required before the
 * session can be registered. See docs/SYNC.md — internal-load signal that complements
 * tonnage server-side.
 *
 * Five text faces on one row, no words — same idea as the sleep selector, different
 * colour logic: here colour is *intensity* (cool → hot), not good → bad, since a hard
 * session isn't a bad one. Colour only shows on the selected face; each face stores the
 * Foster 0-9 value from [SESSION_EFFORT_LEVELS].
 */
@Composable
private fun SessionRpeDialog(
    selected: Int?,
    onSelect: (Int) -> Unit,
    onSubmit: (Int) -> Boolean,
) {
    val selectedIndex = sessionEffortIndexOf(selected)
    val idleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    // Easiest → hardest, five clearly separate hues: blue, green, yellow, red, magenta.
    // (Amber next to orange read as the same colour on the phone.)
    val effortColors = listOf(
        Color(0xFF4FC3F7),
        com.mygymapp.ui.theme.SignalGreen,
        Color(0xFFFFEB3B),
        com.mygymapp.ui.theme.SignalRed,
        Color(0xFFE040FB),
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = {}, // mandatory — no dismiss via outside tap or back press
        title = { Text("How hard was this session?") },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SESSION_EFFORT_LEVELS.forEachIndexed { index, level ->
                    val isSelected = index == selectedIndex
                    val color = if (isSelected) effortColors[index] else idleColor
                    // Like the sleep faces: no box, the chosen face itself lights up —
                    // coloured, bold, a bit larger and with a soft glow of its colour.
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .selectable(
                                selected = isSelected,
                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                indication = null,
                                interactionSource = remember {
                                    androidx.compose.foundation.interaction.MutableInteractionSource()
                                },
                                onClick = { onSelect(level.rpe) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            level.face,
                            modifier = Modifier
                                .wrapContentWidth(unbounded = true)
                                .graphicsLayer {
                                    val s = if (isSelected) 1.2f else 1f
                                    scaleX = s
                                    scaleY = s
                                },
                            style = MaterialTheme.typography.bodyLarge.copy(
                                shadow = if (isSelected) {
                                    androidx.compose.ui.graphics.Shadow(
                                        color = color.copy(alpha = 0.9f),
                                        blurRadius = 18f,
                                    )
                                } else {
                                    null
                                },
                            ),
                            color = color,
                            fontFamily = JetBrainsMono,
                            fontWeight = if (isSelected) {
                                androidx.compose.ui.text.font.FontWeight.Bold
                            } else {
                                androidx.compose.ui.text.font.FontWeight.Normal
                            },
                            // ロ comes from a fallback font and renders smaller than the
                            // mono glyphs around it, so that face gets a size bump.
                            fontSize = if (level.face.contains('ロ')) 17.sp else 15.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = selectedIndex != null,
                onClick = { selected?.takeIf { selectedIndex != null }?.let { onSubmit(it) } },
            ) {
                Text(
                    "OK",
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        },
    )
}

@Composable
private fun PowerliftingWeekOverlay(onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.75f))
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primary,
            ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Text(
                    "POWERLIFTING WEEK",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Button(
                    onClick = onDismiss,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Text(
                        "OK",
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

// Timed exercises are not represented by a set count in the active list. For stretching,
// show the total configured duration (all repetitions × duration per repetition).
private fun ActiveExerciseUi.setsOrDurationLabel(): String =
    when (type) {
        ExerciseType.CARDIO ->
            "%d:%02d".format(timePerSetSeconds / 60, timePerSetSeconds % 60)
        ExerciseType.STRETCH -> formatStretchDuration(setCount * timePerSetSeconds)
        else -> "$setCount sets"
    }

@Composable
private fun ExerciseRow(
    exercise: ActiveExerciseUi,
    onClick: () -> Unit,
) {
    val baseBorderColor = if (exercise.completedEmpty) SkippedColor else exercise.type.accentColor()
    // Completed exercises get a less opaque border instead of a strikethrough — dimming the
    // border (not the text) is what reads as "done".
    val borderColor = if (exercise.completed) baseBorderColor.copy(alpha = 0.4f) else baseBorderColor

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(2.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left side: name only — dimmed when completed.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (exercise.completed) 0.4f else 1f),
            ) {
                Text(
                    text = exercise.exerciseName,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (exercise.substitutedForName != null) {
                    Text(
                        text = "Switched: ${exercise.substitutedForName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            // Right side: sets/duration when not completed; once completed, the badge
            // (skipped X > tonnage% / stretch seconds > "primo dato") takes that spot instead.
            ExerciseTrailingBadge(exercise)
        }
    }
}

/**
 * The right-hand status shown for one exercise in the active list. Priority:
 * skipped X  >  tonnage/1RM change (strength)  >  seconds performed (stretch)  >  "primo dato"
 * (strength, first time ever)  >  plain set count / block duration (not yet completed).
 * Extracted so [ExerciseRow] and [SupersetExerciseEntry] can't drift.
 */
@Composable
private fun ExerciseTrailingBadge(exercise: ActiveExerciseUi) {
    if (exercise.completedEmpty) {
        Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = "Skipped",
            tint = SkippedColor,
        )
    } else if (exercise.completed && exercise.tonnageChangePct != null) {
        TonnageAndRmChange(
            tonnageChangePct = exercise.tonnageChangePct,
            rmChangePct = exercise.rmChangePct,
            style = MaterialTheme.typography.bodySmall,
        )
    } else if (exercise.completed && exercise.stretchTotalSeconds != null) {
        Text(
            text = formatStretchDuration(exercise.stretchTotalSeconds),
            style = MaterialTheme.typography.titleSmall,
            fontFamily = JetBrainsMono,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        )
    } else if (exercise.completed && exercise.isFirstTimeTonnage) {
        Text(
            text = "first data",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
        )
    } else {
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = exercise.setsOrDurationLabel(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            )
            if (exercise.estimatedSeconds != null) {
                Text(
                    text = formatSectionEstimate(exercise.estimatedSeconds),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = JetBrainsMono,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                )
            }
        }
    }
}

/** "45s" under a minute, "3:00" / "3:30" at or above one. */
private fun formatStretchDuration(totalSeconds: Int): String =
    if (totalSeconds < 60) "${totalSeconds}s"
    else "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)

@Composable
private fun SupersetGroupRow(
    exercises: List<ActiveExerciseUi>,
    onClick: () -> Unit,
) {
    val allCompleted = exercises.all { it.completed }
    // A superset chain can mix exercise types (FORZA + STRETCH, …), so the border is a
    // gradient from the first member's accent color (top) to the last member's (bottom).
    // When they're the same type it just reads as a solid color, exactly like ExerciseRow.
    fun accentFor(ex: ActiveExerciseUi) =
        if (ex.completedEmpty) SkippedColor else ex.type.accentColor()
    // Less opaque border once every exercise in the chain is done — mirrors ExerciseRow.
    val alpha = if (allCompleted) 0.4f else 1f
    val colors = exercises.map { accentFor(it).copy(alpha = alpha) }
    val borderBrush = Brush.verticalGradient(colors)

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(2.dp, borderBrush),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            exercises.forEachIndexed { i, ex ->
                if (i > 0) {
                    HorizontalDivider(
                        color = Color.Transparent,
                        thickness = 1.dp,
                        modifier = Modifier.background(
                            Brush.horizontalGradient(
                                listOf(
                                    colors[i - 1].copy(alpha = 0.3f),
                                    colors[i].copy(alpha = 0.3f),
                                ),
                            ),
                        ),
                    )
                }
                SupersetExerciseEntry(exercise = ex)
            }
        }
    }
}

@Composable
private fun SupersetExerciseEntry(exercise: ActiveExerciseUi) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left side: name only — dimmed when completed (mirrors ExerciseRow).
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (exercise.completed) 0.4f else 1f),
        ) {
            Text(
                text = exercise.exerciseName,
                style = MaterialTheme.typography.titleMedium,
            )
            if (exercise.substitutedForName != null) {
                Text(
                    text = "Switched: ${exercise.substitutedForName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        // Right side: sets/duration when not completed; once completed, the badge
        // (skipped X > tonnage% / stretch seconds > "primo dato") takes that spot instead.
        ExerciseTrailingBadge(exercise)
    }
}

/** "+14%T +3%RM" — tonnage and 1RM change, each rounded to whole percent, each colored by its own sign (grey at 0%). */
@Composable
private fun TonnageAndRmChange(
    tonnageChangePct: Double,
    rmChangePct: Double?,
    style: androidx.compose.ui.text.TextStyle,
) {
    // Stacked, no +/- sign — color alone carries the direction of the change. Each row is split
    // into a fixed-width number column (right-aligned) and a fixed-width label column
    // (left-aligned), both in JetBrainsMono, so "T"/"RM" line up regardless of digit count
    // (e.g. "11% T" / " 2% RM" — the "T" and "RM" start at the same x).
    val numberWidth = 34.dp
    val labelWidth = 18.dp
    // A change this large is almost always a config/data artefact (e.g. an exercise switched
    // manual↔bodyweight against a legacy 1 kg placeholder), not a real jump. The like-with-like
    // seeding in ActiveRoutineViewModel should already suppress those, but clamp the display so
    // a stray 4-digit value can never wrap the fixed-width column into an unreadable smear.
    fun pctText(pct: Double): String =
        if (kotlin.math.abs(pct) >= 1000.0) ">999% " else "%.0f%% ".format(kotlin.math.abs(pct))
    val unchangedColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
    fun changeColor(pct: Double): Color = when (displayedChangeSign(pct)) {
        1 -> GitgraphGreen
        -1 -> GitgraphRed
        else -> unchangedColor
    }
    Column(horizontalAlignment = Alignment.End) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = pctText(tonnageChangePct),
                style = style,
                fontFamily = JetBrainsMono,
                textAlign = TextAlign.End,
                color = changeColor(tonnageChangePct),
                modifier = Modifier.width(numberWidth),
            )
            Text(
                text = "T",
                style = style,
                fontFamily = JetBrainsMono,
                textAlign = TextAlign.Start,
                color = changeColor(tonnageChangePct),
                modifier = Modifier.width(labelWidth),
            )
        }
        if (rmChangePct != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = pctText(rmChangePct),
                    style = style,
                    fontFamily = JetBrainsMono,
                    textAlign = TextAlign.End,
                    color = changeColor(rmChangePct),
                    modifier = Modifier.width(numberWidth),
                )
                Text(
                    text = "RM",
                    style = style,
                    fontFamily = JetBrainsMono,
                    textAlign = TextAlign.Start,
                    color = changeColor(rmChangePct),
                    modifier = Modifier.width(labelWidth),
                )
            }
        }
    }
}

@Composable
private fun ProgressSection(
    totalTonnage: Double,
    previousTonnage: Double?,
    sessionCalories: Double,
    sessionTrimp: Double,
    vo2max: Double,
    sessionTonnage: List<Double>,
    sessionBestE1RM: List<Double>,
    sessionTonnageByBodypart: Map<String, List<Double>>,
    sessionLabels: List<String>,
    allSessionCalories: List<Double>,
    allSessionTrimp: List<Double>,
    allSessionVo2max: List<Double>,
    allSessionLabels: List<String>,
    selectedFilter: String,
    isLoadingChart: Boolean,
    onFilterSelected: (String) -> Unit,
) {
    // Calories + TRIMP + VO2max summary
    if (sessionCalories > 0 || sessionTrimp > 0) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "${sessionCalories.toInt()}",
                        style = MaterialTheme.typography.headlineMedium,
                        color = SignalOrange,
                    )
                    Text("kcal", style = MaterialTheme.typography.bodySmall)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "${sessionTrimp.toInt()}",
                        style = MaterialTheme.typography.headlineMedium,
                        color = trimpColor(sessionTrimp),
                    )
                    Text("TRIMP", style = MaterialTheme.typography.bodySmall)
                }
                if (vo2max > 0) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "%.1f".format(vo2max),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text("VO2max", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isLoadingChart) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else if (sessionTonnage.isNotEmpty()) {
                val crossRoutineFilters = listOf("kcal", "TRIMP", "VO2max")
                // Filter chips: routine-specific tonnage + cross-routine metrics
                val filters = listOf("Totale") + sessionTonnageByBodypart.keys.toList() + crossRoutineFilters
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filters, key = { it }) { filter ->
                        FilterChip(
                            selected = filter == selectedFilter,
                            onClick = { onFilterSelected(filter) },
                            label = { Text(filter) },
                        )
                    }
                }

                val isCrossRoutine = selectedFilter in crossRoutineFilters
                // Computed once per input change, not on every recomposition (this section
                // recomposes with the whole screen — zip/filter/format on every pass is
                // pure waste when nothing it reads changed).
                val (chartData, chartLabels, chartTitle) = remember(
                    selectedFilter,
                    allSessionCalories,
                    allSessionLabels,
                    allSessionTrimp,
                    allSessionVo2max,
                    sessionTonnage,
                    sessionLabels,
                    sessionTonnageByBodypart,
                ) {
                    val data: List<Double>
                    val labels: List<String>
                    val title: String
                    when (selectedFilter) {
                        "kcal" -> {
                            data = allSessionCalories
                            labels = allSessionLabels
                            val current = data.lastOrNull() ?: 0.0
                            title = "kcal: ${current.toInt()} (all routines)"
                        }
                        "TRIMP" -> {
                            data = allSessionTrimp
                            labels = allSessionLabels
                            val current = data.lastOrNull() ?: 0.0
                            title = "TRIMP: ${current.toInt()} (all routines)"
                        }
                        "VO2max" -> {
                            data = allSessionVo2max.filter { it > 0 }
                            labels = allSessionLabels.zip(allSessionVo2max)
                                .filter { it.second > 0 }.map { it.first }
                            val current = data.lastOrNull() ?: 0.0
                            title = "VO2max: %.1f (all routines)".format(current)
                        }
                        "Totale" -> {
                            data = sessionTonnage
                            labels = sessionLabels
                            val current = data.lastOrNull() ?: 0.0
                            title = "Totale: %.1f kg".format(current)
                        }
                        else -> {
                            data = sessionTonnageByBodypart[selectedFilter] ?: sessionTonnage
                            labels = sessionLabels
                            val current = data.lastOrNull() ?: 0.0
                            title = "$selectedFilter: %.1f kg".format(current)
                        }
                    }
                    Triple(data, labels, title)
                }

                Text(
                    text = chartTitle,
                    style = MaterialTheme.typography.titleMedium,
                )

                if (chartData.isNotEmpty()) {
                    TonnageLineChart(
                        data = chartData,
                        labels = chartLabels,
                        modifier = Modifier.fillMaxWidth(),
                        // 1RM only lines up point-for-point with tonnage on the "Totale" view —
                        // per-bodypart/cross-routine views don't have a matching e1RM series.
                        secondaryData = if (selectedFilter == "Totale" && sessionBestE1RM.size == chartData.size) {
                            sessionBestE1RM
                        } else null,
                    )
                }
            }
        }
    }
}
