package com.example.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.example.domain.TrackPulseMath
import com.example.model.DeviceInfoRecord
import com.example.model.ScannedBleDevice
import com.example.model.TrackPulseConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

interface BleEventListener {
    fun onDeviceScanned(device: ScannedBleDevice)
    fun onScanStopped()
    fun onLiveConnected(address: String, sensorName: String, devInfo: DeviceInfoRecord)
    fun onLiveDisconnected(address: String, sensorName: String)
    fun onLiveHeartRate(address: String, sensorName: String, rawPacket: ByteArray)
    fun onLiveCadence(address: String, sensorName: String, cadenceSpm: Int)
    fun onLiveBattery(address: String, sensorName: String, batteryPct: Int)
    fun onLiveLog(message: String)
    fun onGattConnected(address: String, sensorName: String, report: String, devInfo: DeviceInfoRecord, hasChileaf: Boolean)
    fun onGattDisconnected(sensorName: String?)
    fun onGattChileafNotify(bytes: ByteArray)
    fun onGattLog(message: String)
}

@SuppressLint("MissingPermission")
class TrackPulseBleManager(
    private val context: Context,
    private val listener: BleEventListener
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val liveConnections = ConcurrentHashMap<String, LiveConnection>()
    private var scanCallback: ScanCallback? = null
    private var isScanning = false

    // Silent single-device targeted scan (no multi-device popup)
    private var targetedScanCallback: ScanCallback? = null
    private var targetedScanActive = false

    // Dedicated GATT Diagnostic & CL831 connection
    private var gattConn: GattDiagnosticConnection? = null

    fun isBluetoothSupported(): Boolean = adapter != null
    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    private fun isRelevantPulseSensor(name: String?, serviceUuids: List<ParcelUuid>): Boolean {
        val hasHrUuid = serviceUuids.any {
            it.uuid.toString().equals(TrackPulseConstants.UUID_HR_SERVICE, ignoreCase = true) ||
                it == ParcelUuid.fromString(TrackPulseConstants.UUID_HR_SERVICE)
        }
        val hasChileaf = serviceUuids.any {
            it.uuid.toString().equals(TrackPulseConstants.UUID_CHILEAF_SERVICE, ignoreCase = true)
        }
        val n = name?.trim().orEmpty()
        val matchesName = n.isNotEmpty() && (
            n.startsWith("sPulse", ignoreCase = true) ||
                n.startsWith("CL831", ignoreCase = true) ||
                n.contains("Chileaf", ignoreCase = true) ||
                n.contains("Pulse", ignoreCase = true) ||
                n.contains("HRM", ignoreCase = true) ||
                n.startsWith("Polar", ignoreCase = true) ||
                n.startsWith("Garmin", ignoreCase = true) ||
                n.startsWith("Wahoo", ignoreCase = true) ||
                n.startsWith("Coospo", ignoreCase = true) ||
                n.startsWith("Magene", ignoreCase = true)
            )
        return hasHrUuid || hasChileaf || matchesName
    }

    private fun normalizeBleName(name: String?): String =
        name?.replace(" ", "")?.trim()?.lowercase(Locale.ROOT).orEmpty()

    fun startScan(durationMs: Long = 10000L): Boolean {
        val btAdapter = adapter ?: return false
        if (!btAdapter.isEnabled) return false
        val scanner = btAdapter.bluetoothLeScanner ?: return false
        stopTargetedSilentScan()
        stopScan()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val addr = dev.address ?: return
                val name = dev.name ?: result.scanRecord?.deviceName
                val serviceUuids = result.scanRecord?.serviceUuids.orEmpty()
                if (isRelevantPulseSensor(name, serviceUuids)) {
                    listener.onDeviceScanned(
                        ScannedBleDevice(
                            address = addr,
                            name = name?.takeIf { it.isNotBlank() } ?: "BLE-${addr.takeLast(5)}",
                            rssi = result.rssi
                        )
                    )
                }
            }
        }
        scanCallback = cb
        isScanning = true
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, cb)

        scope.launch {
            delay(durationMs)
            if (isScanning && scanCallback === cb) {
                stopScan()
            }
        }
        return true
    }

    fun stopScan() {
        val cb = scanCallback ?: return
        scanCallback = null
        isScanning = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
        listener.onScanStopped()
    }

    fun startTargetedSilentScan(
        targetName: String,
        durationMs: Long = 10000L,
        onFound: (ScannedBleDevice) -> Unit,
        onTimeout: () -> Unit
    ): Boolean {
        val btAdapter = adapter ?: return false
        if (!btAdapter.isEnabled) return false
        val scanner = btAdapter.bluetoothLeScanner ?: return false
        val normalizedTarget = normalizeBleName(targetName)
        if (normalizedTarget.isEmpty()) return false

        stopScan()
        stopTargetedSilentScan()

        var matched = false
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (matched || !targetedScanActive) return
                val dev = result.device ?: return
                val addr = dev.address ?: return
                val name = dev.name ?: result.scanRecord?.deviceName ?: return
                if (normalizeBleName(name) == normalizedTarget) {
                    matched = true
                    stopTargetedSilentScan()
                    onFound(
                        ScannedBleDevice(
                            address = addr,
                            name = name.trim(),
                            rssi = result.rssi
                        )
                    )
                }
            }
        }
        targetedScanCallback = cb
        targetedScanActive = true
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, cb)

        scope.launch {
            delay(durationMs)
            if (targetedScanActive && targetedScanCallback === cb && !matched) {
                stopTargetedSilentScan()
                onTimeout()
            }
        }
        return true
    }

    fun stopTargetedSilentScan() {
        val cb = targetedScanCallback ?: return
        targetedScanCallback = null
        targetedScanActive = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
    }

    fun connectLiveSensor(address: String, fallbackName: String) {
        val btAdapter = adapter ?: return
        if (liveConnections.containsKey(address)) return
        val device = try {
            btAdapter.getRemoteDevice(address)
        } catch (_: Exception) {
            return
        }
        val conn = LiveConnection(device, fallbackName)
        liveConnections[address] = conn
        conn.connect()
    }

    fun isLiveSensorConnected(address: String): Boolean = liveConnections.containsKey(address)

    fun disconnectLiveSensor(address: String) {
        val conn = liveConnections.remove(address) ?: return
        conn.close()
    }

    fun connectGattDiagnostic(address: String, fallbackName: String) {
        disconnectGattDiagnostic()
        val btAdapter = adapter ?: return
        val device = try {
            btAdapter.getRemoteDevice(address)
        } catch (_: Exception) {
            return
        }
        val conn = GattDiagnosticConnection(device, fallbackName)
        gattConn = conn
        conn.connect()
    }

    fun isGattConnected(): Boolean = gattConn?.isReady == true
    fun gattDeviceName(): String? = gattConn?.sensorName
    fun gattDeviceAddress(): String? = gattConn?.address

    suspend fun writeChileafFrame(label: String, frame: ByteArray): Boolean {
        val conn = gattConn ?: return false
        listener.onGattLog("TX [$label]: ${TrackPulseMath.bytesToHex(frame)}")
        return conn.writeRx(frame)
    }

    fun disconnectGattDiagnostic() {
        val c = gattConn ?: return
        gattConn = null
        val name = c.sensorName
        c.close()
        listener.onGattDisconnected(name)
    }

    fun releaseAll() {
        stopScan()
        stopTargetedSilentScan()
        liveConnections.values.forEach { it.close() }
        liveConnections.clear()
        gattConn?.close()
        gattConn = null
    }

    /* =========================================================================
       LIVE SENSOR CONNECTION
    ========================================================================= */
    private inner class LiveConnection(
        private val device: BluetoothDevice,
        fallbackName: String
    ) {
        val address: String = device.address
        val sensorName: String = device.name?.takeIf { it.isNotBlank() } ?: fallbackName
        private var gatt: BluetoothGatt? = null
        private val opMutex = Mutex()
        private var readDeferred: CompletableDeferred<ByteArray?>? = null
        private var descriptorDeferred: CompletableDeferred<Boolean>? = null

        fun connect() {
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, callback)
            }
        }

        fun close() {
            try {
                gatt?.disconnect()
                gatt?.close()
            } catch (_: Exception) {
            }
            gatt = null
        }

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    liveConnections.remove(address)
                    g.close()
                    listener.onLiveDisconnected(address, sensorName)
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    close()
                    return
                }
                scope.launch {
                    setupServices(g)
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                val value = if (status == BluetoothGatt.GATT_SUCCESS) characteristic.value else null
                readDeferred?.complete(value)
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                readDeferred?.complete(if (status == BluetoothGatt.GATT_SUCCESS) value else null)
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                descriptorDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                handleNotify(characteristic.uuid.toString(), characteristic.value ?: return)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleNotify(characteristic.uuid.toString(), value)
            }
        }

        private fun handleNotify(uuid: String, value: ByteArray) {
            when {
                uuid.equals(TrackPulseConstants.UUID_HR_CHAR, ignoreCase = true) -> {
                    listener.onLiveHeartRate(address, sensorName, value)
                }
                uuid.equals(TrackPulseConstants.UUID_RSC_CHAR, ignoreCase = true) -> {
                    if (value.size >= 4) {
                        val cad = value[3].toInt() and 0xFF
                        if (cad in 1..249) {
                            listener.onLiveCadence(address, sensorName, cad)
                        }
                    }
                }
                uuid.equals(TrackPulseConstants.UUID_BAT_CHAR, ignoreCase = true) -> {
                    if (value.isNotEmpty()) {
                        listener.onLiveBattery(address, sensorName, value[0].toInt() and 0xFF)
                    }
                }
            }
        }

        private suspend fun setupServices(g: BluetoothGatt) {
            val hrChar = g.getService(UUID.fromString(TrackPulseConstants.UUID_HR_SERVICE))
                ?.getCharacteristic(UUID.fromString(TrackPulseConstants.UUID_HR_CHAR))
            if (hrChar != null) {
                enableNotify(g, hrChar)
            }

            val devInfo = readDeviceInfoInternal(g)
            listener.onLiveConnected(address, sensorName, devInfo)

            val rscChar = g.getService(UUID.fromString(TrackPulseConstants.UUID_RSC_SERVICE))
                ?.getCharacteristic(UUID.fromString(TrackPulseConstants.UUID_RSC_CHAR))
            if (rscChar != null) {
                enableNotify(g, rscChar)
            } else {
                listener.onLiveLog("Kadenz: $sensorName bietet keinen RSC-Dienst (0x1814)")
            }
        }

        private suspend fun readChar(g: BluetoothGatt, ch: BluetoothGattCharacteristic): ByteArray? =
            opMutex.withLock {
                val def = CompletableDeferred<ByteArray?>()
                readDeferred = def
                if (!g.readCharacteristic(ch)) {
                    readDeferred = null
                    return@withLock null
                }
                val res = withTimeoutOrNull(2500L) { def.await() }
                readDeferred = null
                res
            }

        private suspend fun enableNotify(g: BluetoothGatt, ch: BluetoothGattCharacteristic): Boolean =
            opMutex.withLock {
                g.setCharacteristicNotification(ch, true)
                val cccd = ch.getDescriptor(UUID.fromString(TrackPulseConstants.UUID_CCCD))
                    ?: return@withLock true
                val def = CompletableDeferred<Boolean>()
                descriptorDeferred = def
                val ok = writeDescriptorCompat(g, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (!ok) {
                    descriptorDeferred = null
                    return@withLock false
                }
                val res = withTimeoutOrNull(2500L) { def.await() } ?: false
                descriptorDeferred = null
                res
            }

        private suspend fun readDeviceInfoInternal(g: BluetoothGatt): DeviceInfoRecord {
            var model: String? = null
            var hw: String? = null
            var fw: String? = null
            var sw: String? = null
            var battery: Int? = null
            var batteryAt: String? = null

            val devSvc = g.getService(UUID.fromString(TrackPulseConstants.UUID_DEVINFO_SERVICE))
            if (devSvc != null) {
                suspend fun readTxt(uuid: String): String? {
                    val ch = devSvc.getCharacteristic(UUID.fromString(uuid)) ?: return null
                    val bytes = readChar(g, ch) ?: return null
                    return String(bytes, Charsets.UTF_8).replace("\u0000", "").trim().takeIf { it.isNotEmpty() }
                }
                model = readTxt(TrackPulseConstants.UUID_DEVINFO_MODEL)
                hw = readTxt(TrackPulseConstants.UUID_DEVINFO_HW)
                fw = readTxt(TrackPulseConstants.UUID_DEVINFO_FW)
                sw = readTxt(TrackPulseConstants.UUID_DEVINFO_SW)
            }

            val batChar = g.getService(UUID.fromString(TrackPulseConstants.UUID_BAT_SERVICE))
                ?.getCharacteristic(UUID.fromString(TrackPulseConstants.UUID_BAT_CHAR))
            if (batChar != null) {
                val bytes = readChar(g, batChar)
                if (bytes != null && bytes.isNotEmpty()) {
                    battery = bytes[0].toInt() and 0xFF
                    val now = Date()
                    batteryAt = "${TrackPulseMath.formatDateDE(now)} ${TrackPulseMath.formatTimeDE(now)}"
                }
            }
            return DeviceInfoRecord(model, hw, fw, sw, battery, batteryAt)
        }
    }

    /* =========================================================================
       GATT DIAGNOSTIC & CHILEAF CL831 CONNECTION
    ========================================================================= */
    private inner class GattDiagnosticConnection(
        private val device: BluetoothDevice,
        fallbackName: String
    ) {
        val address: String = device.address
        val sensorName: String = device.name?.takeIf { it.isNotBlank() } ?: fallbackName
        private var gatt: BluetoothGatt? = null
        private var rxChar: BluetoothGattCharacteristic? = null
        @Volatile
        var isReady: Boolean = false
            private set

        private val opMutex = Mutex()
        private var readDeferred: CompletableDeferred<ByteArray?>? = null
        private var descriptorDeferred: CompletableDeferred<Boolean>? = null
        private var writeDeferred: CompletableDeferred<Boolean>? = null

        fun connect() {
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, callback)
            }
        }

        fun close() {
            isReady = false
            rxChar = null
            try {
                gatt?.disconnect()
                gatt?.close()
            } catch (_: Exception) {
            }
            gatt = null
        }

        suspend fun writeRx(frame: ByteArray): Boolean {
            val g = gatt ?: return false
            val ch = rxChar ?: return false
            return opMutex.withLock {
                val noResp = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                val writeType = if (noResp) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }
                val def = CompletableDeferred<Boolean>()
                writeDeferred = def
                val started = writeCharacteristicCompat(g, ch, frame, writeType)
                if (!started) {
                    writeDeferred = null
                    return@withLock false
                }
                val res = withTimeoutOrNull(2500L) { def.await() } ?: true
                writeDeferred = null
                res
            }
        }

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    isReady = false
                    rxChar = null
                    g.close()
                    if (gattConn === this@GattDiagnosticConnection) {
                        gattConn = null
                        listener.onGattDisconnected(sensorName)
                    }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    listener.onGattLog("Service-Discovery fehlgeschlagen (Status $status)")
                    close()
                    return
                }
                scope.launch {
                    inspectAndSubscribe(g)
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                readDeferred?.complete(if (status == BluetoothGatt.GATT_SUCCESS) characteristic.value else null)
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                readDeferred?.complete(if (status == BluetoothGatt.GATT_SUCCESS) value else null)
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                descriptorDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                writeDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                listener.onGattChileafNotify(characteristic.value ?: return)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                listener.onGattChileafNotify(value)
            }
        }

        private suspend fun inspectAndSubscribe(g: BluetoothGatt) {
            val services = g.services.orEmpty()
            val dtFmt = SimpleDateFormat("dd.MM.yyyy, HH:mm:ss", Locale.GERMANY)
            val lines = mutableListOf(
                "=== TrackPulse Coach BLE GATT-Diagnose ===",
                "Gerät: $sensorName",
                "ID: $address",
                "Zeitpunkt: ${dtFmt.format(Date())}",
                "Dienste gesamt: ${services.size}",
                ""
            )

            var model: String? = null
            var hw: String? = null
            var fw: String? = null
            var sw: String? = null
            var battery: Int? = null
            var batteryAt: String? = null

            for (svc in services) {
                val svcUuid = svc.uuid.toString().lowercase(Locale.US)
                val isCustom = svcUuid == TrackPulseConstants.UUID_CHILEAF_SERVICE
                lines.add((if (isCustom) "[CUSTOM] Chileaf/sPulse " else "[SERVICE] ") + svcUuid)
                for (ch in svc.characteristics.orEmpty()) {
                    val chUuid = ch.uuid.toString().lowercase(Locale.US)
                    val props = mutableListOf<String>()
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) props.add("read")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) props.add("write")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) props.add("writeNoResp")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) props.add("notify")

                    var extra = ""
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                        val bytes = readChar(g, ch)
                        if (bytes != null) {
                            extra = " | Hex: ${TrackPulseMath.bytesToHex(bytes)}"
                            when (chUuid) {
                                TrackPulseConstants.UUID_DEVINFO_MODEL -> model = String(bytes, Charsets.UTF_8).replace("\u0000", "").trim()
                                TrackPulseConstants.UUID_DEVINFO_HW -> hw = String(bytes, Charsets.UTF_8).replace("\u0000", "").trim()
                                TrackPulseConstants.UUID_DEVINFO_FW -> fw = String(bytes, Charsets.UTF_8).replace("\u0000", "").trim()
                                TrackPulseConstants.UUID_DEVINFO_SW -> sw = String(bytes, Charsets.UTF_8).replace("\u0000", "").trim()
                                TrackPulseConstants.UUID_BAT_CHAR -> if (bytes.isNotEmpty()) {
                                    battery = bytes[0].toInt() and 0xFF
                                    val now = Date()
                                    batteryAt = "${TrackPulseMath.formatDateDE(now)} ${TrackPulseMath.formatTimeDE(now)}"
                                }
                            }
                        }
                    }
                    lines.add("  - $chUuid [${props.joinToString(", ")}]$extra")
                }
            }

            val chService = g.getService(UUID.fromString(TrackPulseConstants.UUID_CHILEAF_SERVICE))
            var hasChileaf = false
            if (chService != null) {
                val tx = chService.getCharacteristic(UUID.fromString(TrackPulseConstants.UUID_CHILEAF_TX))
                val rx = chService.getCharacteristic(UUID.fromString(TrackPulseConstants.UUID_CHILEAF_RX))
                rxChar = rx
                if (tx != null) {
                    enableNotify(g, tx)
                    hasChileaf = rx != null
                    listener.onGattLog("Verbunden mit $sensorName. Notify auf aae28f01 aktiv.")
                }
                for (optUuid in listOf(TrackPulseConstants.UUID_CHILEAF_OPT1, TrackPulseConstants.UUID_CHILEAF_OPT2)) {
                    chService.getCharacteristic(UUID.fromString(optUuid))?.let { enableNotify(g, it) }
                }
            }

            val devInfo = DeviceInfoRecord(model, hw, fw, sw, battery, batteryAt)
            isReady = true
            listener.onGattConnected(address, sensorName, lines.joinToString("\n"), devInfo, hasChileaf)
        }

        private suspend fun readChar(g: BluetoothGatt, ch: BluetoothGattCharacteristic): ByteArray? =
            opMutex.withLock {
                val def = CompletableDeferred<ByteArray?>()
                readDeferred = def
                if (!g.readCharacteristic(ch)) {
                    readDeferred = null
                    return@withLock null
                }
                val res = withTimeoutOrNull(2500L) { def.await() }
                readDeferred = null
                res
            }

        private suspend fun enableNotify(g: BluetoothGatt, ch: BluetoothGattCharacteristic): Boolean =
            opMutex.withLock {
                g.setCharacteristicNotification(ch, true)
                val cccd = ch.getDescriptor(UUID.fromString(TrackPulseConstants.UUID_CCCD))
                    ?: return@withLock true
                val def = CompletableDeferred<Boolean>()
                descriptorDeferred = def
                val ok = writeDescriptorCompat(g, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (!ok) {
                    descriptorDeferred = null
                    return@withLock false
                }
                val res = withTimeoutOrNull(2500L) { def.await() } ?: false
                descriptorDeferred = null
                res
            }
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(
        g: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
        } else {
            descriptor.value = value
            g.writeDescriptor(descriptor)
        }
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristicCompat(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        writeType: Int
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(characteristic, value, writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            characteristic.writeType = writeType
            characteristic.value = value
            g.writeCharacteristic(characteristic)
        }
    }
}
