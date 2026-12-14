package com.mygymapp.ui.screen.routinelist

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mygymapp.data.model.FIXED_DAILY_ROUTINE_ID
import com.mygymapp.data.model.Routine
import com.mygymapp.ui.components.EmptyStateBox
import com.mygymapp.ui.components.FullscreenLoading
import kotlinx.coroutines.launch

private val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutineListScreen(
    onNavigateToEdit: (String?) -> Unit,
    onNavigateToNew: () -> Unit,
    onBack: () -> Unit,
    viewModel: RoutineListViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Routines") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNavigateToNew,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Text(
                    "NEW",
                    modifier = Modifier.padding(start = 8.dp),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        },
    ) { padding ->
        when {
            uiState.isLoading -> FullscreenLoading(padding)
            uiState.routines.isEmpty() -> EmptyStateBox(
                message = "No routines yet.\nTap + to create one.",
                paddingValues = padding,
            )
            else -> {
                val listState = rememberLazyListState()
                val scope = rememberCoroutineScope()
                // Header bounds in root coordinates, keyed by the LazyColumn item key.
                val sectionBounds = remember { mutableStateMapOf<String, Rect>() }
                var listOrigin by remember { mutableStateOf(Offset.Zero) }
                var draggedRoutine by remember { mutableStateOf<Routine?>(null) }
                // Weekday the dragged routine currently previews in; null = its own day.
                var hoverDay by remember { mutableStateOf<String?>(null) }
                var dragPosition by remember { mutableStateOf(Offset.Zero) }
                var dragGrabOffset by remember { mutableStateOf(Offset.Zero) }
                var draggedCardBounds by remember { mutableStateOf(Rect.Zero) }
                val density = LocalDensity.current
                val active = uiState.routines.filter { it.enabled && it.id != FIXED_DAILY_ROUTINE_ID }
                val inactive = uiState.routines.filter { !it.enabled && it.id != FIXED_DAILY_ROUTINE_ID }
                val fixed = uiState.routines.firstOrNull { it.id == FIXED_DAILY_ROUTINE_ID }
                // Live preview: while dragging, the routine is laid out under the day it hovers.
                fun dayOf(routine: Routine): String {
                    val day = if (routine.id == draggedRoutine?.id) hoverDay ?: routine.day else routine.day
                    return weekdays.firstOrNull { it.equals(day, true) } ?: "Unassigned"
                }
                val byDay = active.groupBy { dayOf(it) }
                val shownDays = weekdays + listOfNotNull("Unassigned".takeIf { byDay.containsKey(it) })
                val sectionKeys = shownDays.map { "day_$it" } +
                    listOfNotNull("fixed_daily".takeIf { fixed != null }, "inactive_header".takeIf { inactive.isNotEmpty() })
                val updateHover by rememberUpdatedState { centerY: Float ->
                    val visibleKeys = listState.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
                    val sections = sectionKeys.map { key ->
                        DropSection(
                            day = key.removePrefix("day_").takeIf { key.startsWith("day_") && it in weekdays },
                            top = sectionBounds[key]?.top?.takeIf { key in visibleKeys },
                        )
                    }
                    hoverDay = dropTargetDay(sections, centerY)
                }
                Box(modifier = Modifier.fillMaxSize().padding(padding).onGloballyPositioned { listOrigin = it.boundsInRoot().topLeft }) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        shownDays.forEach { day ->
                            val dayRoutines = byDay[day].orEmpty()
                            item(key = "day_$day") {
                                Column(
                                    modifier = Modifier.fillMaxWidth()
                                        .onGloballyPositioned { sectionBounds["day_$day"] = it.boundsInRoot() },
                                ) {
                                    Text(
                                        text = day,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.fillMaxWidth()
                                            .heightIn(min = 24.dp)
                                            .padding(top = 4.dp),
                                    )
                                    if (dayRoutines.isEmpty()) {
                                        // Empty day: a card-sized slot, so there is room to drop a routine.
                                        Box(
                                            modifier = Modifier.fillMaxWidth()
                                                .heightIn(min = 56.dp)
                                                .border(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.surfaceVariant,
                                                    MaterialTheme.shapes.medium,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "Rest",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                                            )
                                        }
                                    }
                                }
                            }
                            items(dayRoutines, key = { "active_${it.id}" }) { routine ->
                                var cardBounds by remember { mutableStateOf(Rect.Zero) }
                                var handleBounds by remember { mutableStateOf(Rect.Zero) }
                                // Keeps the item composed if the preview moves it out of view, so the
                                // drag gesture running on its handle is not cancelled.
                                val pinnable = LocalPinnableContainer.current
                                var pinHandle by remember { mutableStateOf<PinnableContainer.PinnedHandle?>(null) }
                                fun endDrag(commit: Boolean) {
                                    val target = hoverDay
                                    if (commit && target != null) viewModel.moveToDay(routine.id, target)
                                    draggedRoutine = null
                                    hoverDay = null
                                    pinHandle?.release()
                                    pinHandle = null
                                }
                                RoutineItem(
                                    routine = routine,
                                    onClick = { onNavigateToEdit(routine.id) },
                                    onToggleEnabled = { viewModel.toggleEnabled(routine) },
                                    showDay = false,
                                    modifier = Modifier
                                        .animateItem()
                                        .alpha(if (draggedRoutine?.id == routine.id) 0f else 1f)
                                        .onGloballyPositioned { cardBounds = it.boundsInRoot() },
                                    dragHandleModifier = Modifier
                                        .onGloballyPositioned { handleBounds = it.boundsInRoot() }
                                        .pointerInput(routine.id) {
                                            detectDragGestures(
                                                onDragStart = { start ->
                                                    pinHandle = pinnable?.pin()
                                                    draggedRoutine = routine
                                                    hoverDay = null
                                                    draggedCardBounds = cardBounds
                                                    dragGrabOffset = handleBounds.topLeft - cardBounds.topLeft + start
                                                    dragPosition = handleBounds.topLeft + start
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    dragPosition += amount
                                                    updateHover(dragPosition.y - dragGrabOffset.y + draggedCardBounds.height / 2f)
                                                    val viewport = listState.layoutInfo.viewportSize.height.toFloat()
                                                    val localY = dragPosition.y - listOrigin.y
                                                    if (localY > viewport - 80.dp.toPx()) {
                                                        scope.launch { listState.scrollBy(24.dp.toPx()) }
                                                    } else if (localY < 80.dp.toPx()) {
                                                        scope.launch { listState.scrollBy(-24.dp.toPx()) }
                                                    }
                                                },
                                                onDragEnd = { endDrag(commit = true) },
                                                onDragCancel = { endDrag(commit = false) },
                                            )
                                        },
                                )
                            }
                        }
                        if (fixed != null) {
                            item(key = "fixed_daily") {
                                RoutineItem(
                                    routine = fixed,
                                    onClick = { onNavigateToEdit(fixed.id) },
                                    onToggleEnabled = {},
                                    modifier = Modifier.onGloballyPositioned { sectionBounds["fixed_daily"] = it.boundsInRoot() },
                                )
                            }
                        }
                        if (inactive.isNotEmpty()) {
                            item(key = "inactive_header") {
                                Text(
                                    "Routine non attive",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier
                                        .onGloballyPositioned { sectionBounds["inactive_header"] = it.boundsInRoot() }
                                        .padding(top = 20.dp, bottom = 4.dp),
                                )
                            }
                            items(inactive, key = { "inactive_${it.id}" }) { routine ->
                                RoutineItem(
                                    routine = routine,
                                    onClick = { onNavigateToEdit(routine.id) },
                                    onToggleEnabled = { viewModel.toggleEnabled(routine) },
                                )
                            }
                        }
                    }
                    draggedRoutine?.let { routine ->
                        RoutineItem(
                            routine = routine,
                            onClick = {},
                            onToggleEnabled = {},
                            showDay = false,
                            dragHandleModifier = Modifier,
                            isDragPreview = true,
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (dragPosition.x - dragGrabOffset.x - listOrigin.x).toInt(),
                                        (dragPosition.y - dragGrabOffset.y - listOrigin.y).toInt(),
                                    )
                                }
                                .width(with(density) { draggedCardBounds.width.toDp() }),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutineItem(
    routine: Routine,
    onClick: () -> Unit,
    onToggleEnabled: () -> Unit,
    modifier: Modifier = Modifier,
    dragHandleModifier: Modifier? = null,
    isDragPreview: Boolean = false,
    // Off under a weekday header: the day is already written above the card.
    showDay: Boolean = true,
) {
    val isFixed = routine.id == FIXED_DAILY_ROUTINE_ID
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragPreview) 10.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (dragHandleModifier != null) 0.dp else 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dragHandleModifier != null) {
                // 56dp wide so the name keeps its position; the icon sits near the card's left edge.
                Box(
                    modifier = Modifier.size(width = 56.dp, height = 48.dp).then(dragHandleModifier),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Icon(
                        Icons.Default.Menu,
                        contentDescription = "Drag routine to another day",
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = routine.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isFixed) {
                    Text(
                        text = "Auto-added to every session",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                } else if (showDay && routine.day.isNotBlank()) {
                    Text(
                        text = routine.day.replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
                Text(
                    text = "${routine.exercises.size} exercises",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                )
            }
            if (isFixed) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Fixed routine",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                )
            } else {
                Switch(
                    checked = routine.enabled,
                    onCheckedChange = { onToggleEnabled() },
                )
            }
        }
    }
}
