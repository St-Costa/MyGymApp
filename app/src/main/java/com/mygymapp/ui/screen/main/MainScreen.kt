package com.mygymapp.ui.screen.main

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.mygymapp.ui.components.GitgraphView
import com.mygymapp.ui.components.AbsenceSymbol
import com.mygymapp.ui.theme.AbsenceSymbolPurple
import com.mygymapp.ui.components.RoutineChoice
import com.mygymapp.ui.components.rememberHapticTick
import com.mygymapp.data.model.AbsenceReason

@Composable
fun MainScreen(
    onNavigateToExercises: () -> Unit,
    onNavigateToRoutines: () -> Unit,
    onNavigateToHeartRate: () -> Unit,
    onNavigateToOptions: () -> Unit,
    onNavigateToSessionProgress: (sessionId: String, date: String) -> Unit,
    onNavigateToRoutine: (routineId: String) -> Unit,
    viewModel: MainViewModel = hiltViewModel(),
    permissionsViewModel: PermissionsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    var absenceDate by remember { mutableStateOf<String?>(null) }
    var routineChoices by remember { mutableStateOf<List<RoutineChoice>?>(null) }
    // Shrinks the 2x2 home-tile block (not each tile individually — that would space the
    // pairs apart instead of shrinking them, since each tile centers within its own half).
    val menuTileScale = 0.92f

    // Scan Polar globale anche dalla home: se esiste uno strap noto, parte qui senza
    // dover aprire la pagina Heart (vedi GlobalPolarViewModel / AppNavigation).
    val globalPolar: com.mygymapp.ui.navigation.GlobalPolarViewModel = hiltViewModel()
    LaunchedEffect(Unit) {
        viewModel.loadGitgraph()
        globalPolar.ensureScanningIfNeeded()
    }

    RequestAllRuntimePermissions(permissionsViewModel, onBlePermissionsReady = {
        globalPolar.ensureScanningIfNeeded()
    })

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Gitgraph
            GitgraphView(
                days = uiState.gitgraphDays,
                historyAbsences = uiState.historyAbsences,
                historyRestDays = uiState.historyRestDays,
                tonnageChanges = uiState.gitgraphTonnageChanges,
                stretchMinutes = uiState.gitgraphStretchMinutes,
                cardioMinutes = uiState.gitgraphCardioMinutes,
                routineNames = uiState.routineNames,
                sessionIds = uiState.sessionIds,
                sessionDates = uiState.sessionDates,
                powerliftingWeeks = uiState.powerliftingWeeks,
                onCellClick = { sessionId, date -> onNavigateToSessionProgress(sessionId, date) },
                scheduleCells = uiState.scheduleCells,
                todayDowIndex = uiState.todayDowIndex,
                todayStatus = uiState.todayStatus,
                todayTonnageChange = uiState.todayTonnageChange,
                todayStretchMinutes = uiState.todayStretchMinutes,
                todayCardioMinutes = uiState.todayCardioMinutes,
                todayRoutineName = uiState.todayRoutineName,
                todaySessionId = uiState.todaySessionId,
                todaySessionDate = uiState.todaySessionDate,
                onScheduleCellClick = { options ->
                    if (options.size == 1) onNavigateToRoutine(options.single().routineId)
                    else if (options.isNotEmpty()) routineChoices = options
                },
                onAbsenceLongPress = { date -> absenceDate = date },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.weight(1f))

            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth(menuTileScale).align(Alignment.CenterHorizontally),
                ) {
                    MainMenuTile(
                        label = "Exercises",
                        icon = Icons.Default.FitnessCenter,
                        onClick = onNavigateToExercises,
                        modifier = Modifier.weight(1f),
                    )
                    MainMenuTile(
                        label = "Routines",
                        icon = Icons.AutoMirrored.Filled.ListAlt,
                        onClick = onNavigateToRoutines,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth(menuTileScale).align(Alignment.CenterHorizontally),
                ) {
                    MainMenuTile(
                        label = "HR & Scale",
                        icon = Icons.Default.Bluetooth,
                        onClick = onNavigateToHeartRate,
                        modifier = Modifier.weight(1f),
                    )
                    MainMenuTile(
                        label = "Options",
                        icon = Icons.Default.Settings,
                        onClick = onNavigateToOptions,
                        isLoading = uiState.isSeedingData,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    absenceDate?.let { date ->
        AbsenceReasonDialog(
            onDismiss = { absenceDate = null },
            onReason = { reason ->
                absenceDate = null
                viewModel.saveAbsence(date, reason)
            },
        )
    }
    routineChoices?.let { choices ->
        RoutineCatchUpDialog(
            choices = choices,
            onDismiss = { routineChoices = null },
            onSelect = { routineId ->
                routineChoices = null
                onNavigateToRoutine(routineId)
            },
        )
    }
}

@Composable
private fun AbsenceReasonDialog(
    onDismiss: () -> Unit,
    onReason: (AbsenceReason) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
    ) {
        androidx.compose.material3.Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Skipped because…",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AbsenceReason.entries.forEach { reason ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(64.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable { onReason(reason) },
                            ) {
                            AbsenceSymbol(
                                reason = reason,
                                color = AbsenceSymbolPurple,
                                size = 40.dp,
                            )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutineCatchUpDialog(
    choices: List<RoutineChoice>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a routine", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { choice ->
                    androidx.compose.material3.Surface(
                        onClick = { onSelect(choice.routineId) },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    ) {
                        Text(
                            text = choice.routineName,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


@Composable
private fun MainMenuTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
) {
    val hapticTick = rememberHapticTick()
    Card(
        onClick = {
            hapticTick()
            onClick()
        },
        modifier = modifier.aspectRatio(1.25f),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = label,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * Fire-and-forget: requests every runtime permission the app can need, once, whenever Home
 * appears — including on every return to Home, not just the first launch, so a permission
 * revoked later (Settings, or the user changing their mind) gets re-prompted here rather
 * than silently staying missing until the user happens to open the one screen that needs
 * it. Neither request is gated behind a button click, since there's no specific user action
 * to hang either off from this screen — BLE scanning and Health Connect steps both start
 * lazily elsewhere (HeartRateScreen's own scan buttons, PolarManager's readiness flow)
 * whenever their permission is actually granted, whenever that ends up being.
 */
@Composable
private fun RequestAllRuntimePermissions(
    viewModel: PermissionsViewModel,
    onBlePermissionsReady: () -> Unit = {},
) {
    val context = LocalContext.current

    fun blePermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun hasBlePermissions(): Boolean = blePermissions().all {
        ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        // La scan globale parte solo con i permessi BLE: se l'utente li concede ora,
        // farla partire subito senza aspettare il prossimo ON_RESUME.
        if (permissions.values.all { it }) onBlePermissionsReady()
    }

    val stepPermissionLauncher = rememberLauncherForActivityResult(
        viewModel.stepPermissionContract
    ) { /* no-op: PolarManager/OptionsViewModel check the permission fresh whenever they next read */ }

    LaunchedEffect(Unit) {
        if (!hasBlePermissions()) {
            blePermissionLauncher.launch(blePermissions())
        }
        if (viewModel.isHealthConnectAvailable() && !viewModel.hasStepsPermission()) {
            stepPermissionLauncher.launch(setOf(viewModel.stepsReadPermission))
        }
    }
}
