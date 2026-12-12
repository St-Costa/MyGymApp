package com.mygymapp.ui.screen.scale

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.mygymapp.data.scale.ScaleConnectionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScaleDebugScreen(
    onBack: () -> Unit,
    viewModel: ScaleDebugViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var confirmSeed by remember { mutableStateOf(false) }

    if (confirmSeed) {
        AlertDialog(
            onDismissRequest = { confirmSeed = false },
            title = { Text("Replace weigh-in history?") },
            text = { Text("This replaces real weigh-ins for the last 66 days with random test data. Continue only after making a backup.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSeed = false
                    viewModel.seedDebugWeighIns()
                }) { Text("REPLACE") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSeed = false }) { Text("CANCEL") }
            },
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.values.all { it }) {
            viewModel.startScan()
        }
    }

    fun startScanWithPermissionCheck() {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val allGranted = required.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            viewModel.startScan()
        } else {
            permissionLauncher.launch(required)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scale BLE Debug") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Status: ${uiState.connectionState}")

            uiState.lastError?.let { error ->
                Text("Error: $error")
            }

            when (uiState.connectionState) {
                ScaleConnectionState.DISCONNECTED -> {
                    Button(onClick = { startScanWithPermissionCheck() }) {
                        Text(
                            "START",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                }
                ScaleConnectionState.SCANNING -> {
                    Button(onClick = { viewModel.stopScan() }) {
                        Text(
                            "STOP",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                }
                ScaleConnectionState.CONNECTING, ScaleConnectionState.CONNECTED -> {
                    Button(onClick = { viewModel.disconnect() }) {
                        Text(
                            "DISCONNECT",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                }
            }

            uiState.lastReading?.let { reading ->
                Card(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Weight: ${reading.weightKg?.let { "$it kg" } ?: "n/a"} (stable: ${reading.weightStable})")
                        Text("Impedance: ${reading.impedanceOhm?.let { "$it Ω" } ?: "n/a"}")
                        Text("Display unit: ${reading.displayUnit ?: "n/a"}")
                    }
                }
            }

            OutlinedButton(onClick = { viewModel.forgetKnownScale() }) {
                Text(
                    "FORGET",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }

            OutlinedButton(onClick = { confirmSeed = true }) {
                Text(
                    "DEBUG WEIGH-INS",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }

            Text("Found devices:")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(uiState.discoveredDevices, key = { it.address }) { device ->
                    Card(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(12.dp),
                        ) {
                            Text(device.name ?: "(senza nome)")
                            Text(device.address)
                            Button(onClick = { viewModel.connectToDevice(device.address) }) {
                                Text(
                                    "CONNECT",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
