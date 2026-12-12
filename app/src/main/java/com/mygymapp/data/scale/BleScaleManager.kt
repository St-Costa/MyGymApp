package com.mygymapp.data.scale

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.mygymapp.BuildConfig
import com.mygymapp.data.polar.UserProfileRepository
import com.mygymapp.data.repository.ScaleHistoryRepository
import com.mygymapp.data.sync.ScaleWeighInLedgerRepository
import com.mygymapp.data.sync.ScaleWeighInSyncWorker
import com.mygymapp.data.sync.SyncConfigRepository
import com.mygymapp.data.util.Breadcrumbs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

enum class ScaleConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
}

data class ScaleDeviceInfo(
    val address: String,
    val name: String?,
)

/**
 * Facade for the VitaFit VT701 (VTrump "SenHe" scale protocol) BLE smart scale.
 *
 * Phase 1: scan, connect, subscribe, parse raw weight/impedance. No reconnect
 * watchdog or foreground service yet — those are added once the protocol is
 * confirmed against the real device. Mirrors [com.mygymapp.data.polar.PolarManager]'s
 * facade-over-StateFlow shape, but talks directly to Android's BLE stack since
 * there is no vendor SDK for this device.
 *
 * Weight and body-composition (impedance) arrive in separate notify packets
 * (commands 0x10 and 0x11) — [lastReading] merges the latest of each so
 * consumers see both once available.
 */
@Singleton
class BleScaleManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val knownScaleRepository: KnownScaleRepository,
    private val userProfileRepository: UserProfileRepository,
    private val scaleHistoryRepository: ScaleHistoryRepository,
    private val scaleWeighInLedgerRepository: ScaleWeighInLedgerRepository,
    private val syncConfigRepository: SyncConfigRepository,
) {
    companion object {
        private const val TAG = "BleScaleManager"
        private const val SCAN_TIMEOUT_MS = 30_000L
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val AUTO_DISCONNECT_MS = 1_500L
        // Caps a pathological notify storm: the average only needs recent samples.
        private const val MAX_WEIGHT_SAMPLES = 600
    }

    private var autoConnectAttempted = false
    // Written on the mainHandler thread (notify path), cleared from connectToDevice
    // (UI/scan-callback thread) and averaged on mainHandler — guard all three.
    // Every sample ever received this connection is kept (capped): the saved weight is
    // the average of only the tail (see ScaleWeightAverager), so early ramp-up/movement
    // never pollutes a later re-weigh in the same connection.
    private val weightSamples = mutableListOf<Double>()
    // App-lifetime @Singleton: this scope is intentionally never cancelled.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val connectionTimeout = Runnable {
        gatt?.let { failConnection(it, "Scale connection timed out") }
    }
    private val scanTimeout = Runnable { stopScan() }
    private val autoDisconnect = Runnable { disconnect() }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null
    private var scanCallback: ScanCallback? = null

    private val _connectionState = MutableStateFlow(ScaleConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ScaleConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<ScaleDeviceInfo>>(emptyList())
    val discoveredDevices: StateFlow<List<ScaleDeviceInfo>> = _discoveredDevices.asStateFlow()

    private val _lastReading = MutableStateFlow<ScaleReading?>(null)
    val lastReading: StateFlow<ScaleReading?> = _lastReading.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @SuppressLint("MissingPermission")
    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: run {
            _lastError.value = "Bluetooth unavailable or turned off"
            return
        }
        if (_connectionState.value != ScaleConnectionState.DISCONNECTED) return

        _discoveredDevices.value = emptyList()
        _lastError.value = null
        _connectionState.value = reduceScaleLink(_connectionState.value, ScaleLinkEvent.START_SCAN)
        autoConnectAttempted = false

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val knownAddress = knownScaleRepository.getKnownAddress()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val info = ScaleDeviceInfo(address = device.address, name = device.name)
                val current = _discoveredDevices.value
                if (current.none { it.address == info.address }) {
                    _discoveredDevices.value = current + info
                }
                if (!autoConnectAttempted && knownAddress != null && device.address == knownAddress) {
                    autoConnectAttempted = true
                    connectToDevice(device.address)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                _lastError.value = "BLE scan failed (code $errorCode)"
                _connectionState.value = reduceScaleLink(_connectionState.value, ScaleLinkEvent.SCAN_FAILED)
            }
        }
        scanCallback = callback

        // No ScanFilter: the VT701 doesn't reliably advertise the fff0
        // service UUID in its primary advertising payload (confirmed by
        // empty results with a service-UUID filter against the real device).
        // Phase-1 validation scans everything and lets the UI show names.
        scanner.startScan(emptyList(), settings, callback)
        // Unfiltered scans are expensive — never run one open-ended.
        mainHandler.removeCallbacks(scanTimeout)
        mainHandler.postDelayed(scanTimeout, SCAN_TIMEOUT_MS)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        mainHandler.removeCallbacks(scanTimeout)
        val scanner = adapter?.bluetoothLeScanner ?: return
        scanCallback?.let { scanner.stopScan(it) }
        scanCallback = null
        _connectionState.value = reduceScaleLink(_connectionState.value, ScaleLinkEvent.STOP_SCAN)
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(address: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { connectToDevice(address) }
            return
        }
        if (!acceptsScaleConnect(_connectionState.value)) return
        stopScan()
        val device: BluetoothDevice = adapter?.getRemoteDevice(address) ?: run {
            _lastError.value = "Invalid device address"
            return
        }
        _connectionState.value = reduceScaleLink(_connectionState.value, ScaleLinkEvent.CONNECT_REQUEST)
        if (_connectionState.value != ScaleConnectionState.CONNECTING) {
            // Refused by the reducer (already connected/connecting): do NOT tear
            // down the live link — the old code fell through and leaked it.
            return
        }
        _lastReading.value = null
        _lastError.value = null
        synchronized(weightSamples) { weightSamples.clear() }
        // Cancel any pending auto-disconnect from a previous weigh-in (maybeSaveWeighIn's
        // postDelayed) — otherwise a reconnect within that window would have the stale
        // callback tear down this new connection instead of the old one. Only our own
        // runnable is removed, never the whole handler queue.
        mainHandler.removeCallbacks(autoDisconnect)
        gatt = device.connectGatt(context, false, gattCallback)
        if (gatt == null) {
            _lastError.value = "Could not open scale connection"
            _connectionState.value = ScaleConnectionState.DISCONNECTED
        } else mainHandler.postDelayed(connectionTimeout, CONNECT_TIMEOUT_MS)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { disconnect() }
            return
        }
        gatt?.let { closeConnection(it) }
    }

    @SuppressLint("MissingPermission")
    private fun closeConnection(g: BluetoothGatt) {
        if (gatt !== g) { g.close(); return }
        mainHandler.removeCallbacks(connectionTimeout)
        mainHandler.removeCallbacks(autoDisconnect)
        gatt = null
        g.disconnect()
        g.close()
        _connectionState.value = reduceScaleLink(_connectionState.value, ScaleLinkEvent.GATT_DISCONNECTED)
    }

    private fun failConnection(g: BluetoothGatt, message: String) {
        if (gatt !== g) return
        _lastError.value = message
        closeConnection(g)
    }

    /**
     * Persists the weigh-in, triggered by every impedance reading (the scale sends one
     * near the end of each BIA measurement). Last-wins: each new impedance re-saves,
     * overwriting the same-day file, so the last weigh-in of the day (weight + impedance)
     * is what stays on disk. Weight is the tail average of the weight samples seen so
     * far (see [ScaleWeightAverager]) — the full-session average it replaced dragged in
     * ramp-up/movement samples from the start of the session (observed up to 0.4 kg off
     * the scale's displayed value), while a single "last stable" sample proved too noisy
     * (the scale's own stability flag doesn't reliably line up with impedance arrival).
     */
    private fun maybeSaveWeighIn(impedanceOhm: Int) {
        // Non-positive impedance is partial contact, not a measurement (the sentinels
        // never reach here — they parse to null upstream). Wait for a real reading
        // instead of persisting a clamped floor value; see BodyCompositionCalculator.
        // Without a tail-averaged weight there is nothing to persist either.
        val weightKg = synchronized(weightSamples) {
            ScaleWeightAverager.average(weightSamples)
        } ?: return
        if (!shouldSaveWeighIn(impedanceOhm, weightKg)) return

        val profile = userProfileRepository.get()
        val composition = BodyCompositionCalculator.calculate(
            weightKg = weightKg,
            heightCm = profile.heightCm,
            age = profile.effectiveAge,
            isMale = profile.isMale,
            impedanceOhm = impedanceOhm,
        ) ?: return
        // Keep UserProfile.weightKg in sync with the scale — it's the only
        // source of body weight now (no manual entry), and PolarManager reads
        // it for calorie-burn calculations during heart-rate sessions.
        scope.launch {
            userProfileRepository.save(profile.copy(weightKg = weightKg))
            val weighIn = scaleHistoryRepository.save(
                weightKg = weightKg,
                bmi = composition.bmi,
                bodyFatPercent = composition.bodyFatPercent,
                leanMassPercent = composition.leanMassPercent,
            )
            // docs/SYNC.md §1.5: always queue in the ledger when a server is configured
            // (so nothing is lost and end-of-session / "Invia" can flush it),
            // but only kick an immediate upload when the "Sincronizzazione attiva" toggle
            // is on. Never blocks the save, never inline on the network.
            if (syncConfigRepository.isConfigured()) {
                val file = scaleHistoryRepository.fileFor(weighIn.id)
                if (file.exists()) {
                    scaleWeighInLedgerRepository.enqueue(
                        weighIn.id,
                        scaleHistoryRepository.relPathFor(weighIn.id),
                        file,
                    )
                    if (syncConfigRepository.isEnabled()) {
                        ScaleWeighInSyncWorker.Scheduler.runExpedited(context)
                    }
                }
            }
        }

        // Each (re-)save pushes the disconnect out: no need to keep the connection
        // open once weighing is done, but a re-weigh within the window must not have
        // the stale callback tear down its session. Brief delay so the UI has a moment
        // to show the "complete" state before it flips back to disconnected.
        mainHandler.removeCallbacks(autoDisconnect)
        mainHandler.postDelayed(autoDisconnect, AUTO_DISCONNECT_MS)
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.d(TAG, "onConnectionStateChange status=$status newState=$newState")
            Breadcrumbs.add("scale", "connection status=$status newState=$newState")
            mainHandler.post {
                if (gatt !== g) { g.close(); return@post }
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failConnection(g, "GATT connection failed (status $status)")
                    return@post
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        if (!g.discoverServices()) failConnection(g, "Could not start service discovery")
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        closeConnection(g)
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            mainHandler.post {
                if (gatt !== g) return@post
                Log.d(TAG, "onServicesDiscovered status=$status services=${g.services.map { it.uuid }}")
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failConnection(g, "GATT service discovery failed (status $status)")
                    return@post
                }
                val service = g.getService(VtrumpSenheProtocol.SERVICE_UUID)
                Log.d(TAG, "fff0 service=${service?.uuid} chars=${service?.characteristics?.map { it.uuid }}")
                val notifyChar = service?.getCharacteristic(VtrumpSenheProtocol.NOTIFY_CHARACTERISTIC_UUID)
                if (notifyChar == null) {
                    failConnection(g, "Expected service/characteristic not found on the device")
                    return@post
                }
                val setNotifOk = g.setCharacteristicNotification(notifyChar, true)
                Log.d(TAG, "setCharacteristicNotification ok=$setNotifOk")
                if (!setNotifOk) {
                    failConnection(g, "Could not enable scale notifications")
                    return@post
                }
                val cccd = notifyChar.getDescriptor(VtrumpSenheProtocol.CLIENT_CHARACTERISTIC_CONFIG_UUID)
                Log.d(TAG, "cccd=${cccd?.uuid}")
                if (cccd != null) {
                    val writeOk: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(cccd, BluetoothGattDescriptorCompat.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptorCompat.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        g.writeDescriptor(cccd)
                    }
                    if (!writeOk) failConnection(g, "Could not subscribe to scale measurements")
                } else failConnection(g, "Scale notification descriptor is missing")
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: android.bluetooth.BluetoothGattDescriptor, status: Int) {
            mainHandler.post {
                if (gatt !== g || descriptor.uuid != VtrumpSenheProtocol.CLIENT_CHARACTERISTIC_CONFIG_UUID) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failConnection(g, "Scale subscription failed (status $status)")
                } else {
                    mainHandler.removeCallbacks(connectionTimeout)
                    knownScaleRepository.setKnownAddress(g.device.address)
                    _connectionState.value = reduceScaleLink(_connectionState.value, ScaleLinkEvent.SERVICES_READY)
                }
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            // Raw packet hex + parsed weight/impedance are health data: debug builds only.
            // (Also avoids per-packet String.format + handler hop cost in release.)
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onCharacteristicChanged ${characteristic.uuid} hex=${value.joinToString("") { "%02x".format(it) }}")
            }
            if (characteristic.uuid != VtrumpSenheProtocol.NOTIFY_CHARACTERISTIC_UUID) return
            val reading = VtrumpSenheProtocol.parse(value)
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parsed=$reading")
            }
            if (reading == null) return
            mainHandler.post {
                if (gatt !== g) return@post
                reading.weightKg?.let {
                    synchronized(weightSamples) {
                        if (weightSamples.size >= MAX_WEIGHT_SAMPLES) weightSamples.removeAt(0)
                        weightSamples.add(it)
                    }
                }

                val previous = _lastReading.value
                _lastReading.value = reading.mergedWith(previous)

                // The scale's own stability flag isn't reliable timing-wise —
                // what matters is the impedance reading itself: as soon as a
                // real (non-sentinel) impedance arrives, the weigh-in is done.
                if (reading.impedanceOhm != null) {
                    maybeSaveWeighIn(reading.impedanceOhm)
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            onCharacteristicChanged(g, characteristic, value)
        }
    }
}

private object BluetoothGattDescriptorCompat {
    val ENABLE_NOTIFICATION_VALUE: ByteArray =
        android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
}
