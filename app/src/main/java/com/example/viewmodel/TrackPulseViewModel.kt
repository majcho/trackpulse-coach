package com.example.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ble.BleEventListener
import com.example.ble.TrackPulseBleManager
import com.example.data.TrackPulseStorage
import com.example.domain.TrackPulseMath
import com.example.model.ActiveAthlete
import com.example.model.AppTab
import com.example.model.AthleteProfile
import com.example.model.BleScanPurpose
import com.example.model.DeviceInfoRecord
import com.example.model.ExportFeedback
import com.example.model.HistorySession
import com.example.model.HrvSummary
import com.example.model.KnownBleDevice
import com.example.model.PastedLogAnalysis
import com.example.model.PersistedAppState
import com.example.model.RrSensorData
import com.example.model.ScannedBleDevice
import com.example.model.StartMode
import com.example.model.TrackPulseConstants
import com.example.network.GoogleSheetsClient
import com.example.network.RawArchivePayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.random.Random

class TrackPulseViewModel(application: Application) : AndroidViewModel(application), BleEventListener {

    private val storage = TrackPulseStorage(application.applicationContext)
    private val sheetsClient = GoogleSheetsClient()
    private val bleManager = TrackPulseBleManager(application.applicationContext, this)

    private val _uiState = MutableStateFlow(TrackPulseUiState())
    val uiState: StateFlow<TrackPulseUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private var swTickJob: Job? = null
    private var demoJob: Job? = null
    private var hrvJob: Job? = null
    private var profileAutoSyncJob: Job? = null
    private val staggeredJobs = mutableListOf<Job>()

    private val rrStore = ConcurrentHashMap<String, RrSensorData>()
    private var hrvStartMs: Long = 0L
    private var hrvTargetSensor: String? = null
    private val hrvRrBuffer = mutableListOf<Int>()
    private var hrvRejectedCount: Int = 0

    @Volatile
    private var pending0x22Samples: MutableList<Int>? = null
    @Volatile
    private var pending0x22Deferred: CompletableDeferred<List<Int>>? = null
    @Volatile
    private var batchAbortFlag = false
    private var pendingGattAction: (() -> Unit)? = null

    init {
        val rawLoaded = storage.loadState()
        val sanitized = TrackPulseMath.sanitizePersistedState(rawLoaded)
        val histApplied = TrackPulseMath.applyHistoricalHrToProfiles(sanitized)
        val loaded = if (histApplied.changedSummaries.isNotEmpty()) {
            histApplied.updatedState.copy(pendingProfileSync = true)
        } else {
            histApplied.updatedState
        }
        if (loaded != rawLoaded) {
            storage.saveState(loaded)
        }
        val initialStatus = when {
            loaded.pendingProfileSync -> ProfileSyncStatus.PENDING
            loaded.lastProfilesSyncAt.isNotBlank() -> ProfileSyncStatus.SYNCED
            else -> ProfileSyncStatus.IDLE
        }
        val initialMsg = when {
            loaded.pendingProfileSync -> "Lokale Profiländerungen warten auf Drive-Abgleich…"
            loaded.lastProfilesSyncAt.isNotBlank() -> "Zuletzt mit Drive abgeglichen: ${loaded.lastProfilesSyncAt}"
            else -> ""
        }
        _uiState.update {
            it.copy(
                persisted = loaded,
                profileSyncStatus = initialStatus,
                profileSyncMessage = initialMsg
            )
        }
        syncCloudOnStartup()
    }

    private fun updatePersisted(transform: (PersistedAppState) -> PersistedAppState) {
        _uiState.update { cur ->
            val next = transform(cur.persisted)
            storage.saveState(next)
            cur.copy(persisted = next)
        }
    }

    fun showToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

    fun consumeToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun consumePendingExport() {
        _uiState.update { it.copy(pendingExport = null) }
    }

    fun consumePendingClipboard() {
        _uiState.update { it.copy(pendingClipboardText = null) }
    }

    /* =========================================================================
       NAVIGATION & THEME
    ========================================================================= */

    fun switchTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleTheme() {
        updatePersisted { p ->
            p.copy(theme = if (p.theme == "sunlight") "dark" else "sunlight")
        }
    }

    fun setQualityFilterEnabled(enabled: Boolean) {
        _uiState.update { it.copy(qualityFilterEnabled = enabled) }
    }

    /* =========================================================================
       400M STOPWATCH & LIVE ATHLETES
    ========================================================================= */

    fun updateSessionTitle(title: String) {
        _uiState.update { it.copy(sessionTitleInput = title) }
    }

    fun setStartMode(mode: StartMode) {
        _uiState.update { it.copy(stopwatch = it.stopwatch.copy(startMode = mode)) }
    }

    fun setTotalDistance(dist: Int, rawText: String = dist.toString()) {
        val safe = dist.coerceAtLeast(50)
        _uiState.update {
            it.copy(
                stopwatch = it.stopwatch.copy(totalDistance = safe),
                customDistanceInput = rawText
            )
        }
    }

    fun swStart() {
        val cur = _uiState.value
        if (cur.stopwatch.running) return
        val now = SystemClock.elapsedRealtime()
        val startRef = now - cur.stopwatch.elapsedMs

        staggeredJobs.forEach { it.cancel() }
        staggeredJobs.clear()

        val updatedAthletes = cur.activeAthletes.map { a ->
            if (cur.stopwatch.startMode == StartMode.MASS) {
                a.copy(running = true, runStartElapsedRealtimeMs = now - a.elapsedMs)
            } else {
                a
            }
        }

        _uiState.update {
            it.copy(
                stopwatch = it.stopwatch.copy(
                    running = true,
                    startElapsedRealtimeMs = startRef,
                    statusText = "LÄUFT"
                ),
                activeAthletes = updatedAthletes
            )
        }

        if (cur.stopwatch.startMode == StartMode.STAGGERED) {
            cur.activeAthletes.forEachIndexed { idx, athlete ->
                val job = viewModelScope.launch {
                    delay(idx * 3000L)
                    if (_uiState.value.stopwatch.running) {
                        val t = SystemClock.elapsedRealtime()
                        _uiState.update { st ->
                            st.copy(
                                activeAthletes = st.activeAthletes.map { a ->
                                    if (a.id == athlete.id) a.copy(running = true, runStartElapsedRealtimeMs = t) else a
                                }
                            )
                        }
                    }
                }
                staggeredJobs.add(job)
            }
        }

        swTickJob?.cancel()
        swTickJob = viewModelScope.launch {
            while (isActive && _uiState.value.stopwatch.running) {
                val t = SystemClock.elapsedRealtime()
                _uiState.update { st ->
                    if (!st.stopwatch.running) st
                    else st.copy(
                        stopwatch = st.stopwatch.copy(elapsedMs = t - st.stopwatch.startElapsedRealtimeMs),
                        activeAthletes = st.activeAthletes.map { a ->
                            if (a.running) a.copy(elapsedMs = t - a.runStartElapsedRealtimeMs) else a
                        }
                    )
                }
                delay(33L)
            }
        }
    }

    fun swStop() {
        if (!_uiState.value.stopwatch.running) return
        swTickJob?.cancel()
        staggeredJobs.forEach { it.cancel() }
        staggeredJobs.clear()
        val now = SystemClock.elapsedRealtime()
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    running = false,
                    elapsedMs = now - st.stopwatch.startElapsedRealtimeMs,
                    statusText = "GESTOPPT"
                ),
                activeAthletes = st.activeAthletes.map { a ->
                    if (a.running) a.copy(running = false, elapsedMs = now - a.runStartElapsedRealtimeMs) else a
                }
            )
        }
    }

    fun swReset() {
        swTickJob?.cancel()
        staggeredJobs.forEach { it.cancel() }
        staggeredJobs.clear()
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    running = false,
                    elapsedMs = 0L,
                    statusText = "BEREIT"
                ),
                activeAthletes = st.activeAthletes.map { a ->
                    a.copy(
                        running = false,
                        elapsedMs = 0L,
                        splits = emptyList(),
                        hrSamples = emptyList(),
                        cadSamples = emptyList()
                    )
                }
            )
        }
    }

    fun swSplitAll() {
        val now = SystemClock.elapsedRealtime()
        _uiState.update { st ->
            st.copy(
                activeAthletes = st.activeAthletes.map { a ->
                    val curMs = if (a.running) now - a.runStartElapsedRealtimeMs else st.stopwatch.elapsedMs
                    if (curMs > 0L) a.copy(splits = a.splits + curMs) else a
                }
            )
        }
        showToast("Split für alle aktiven Athleten erfasst")
    }

    fun toggleAthleteRun(id: String) {
        val now = SystemClock.elapsedRealtime()
        var shouldStartGlobal = false
        _uiState.update { st ->
            st.copy(
                activeAthletes = st.activeAthletes.map { a ->
                    if (a.id != id) a
                    else if (a.running) {
                        a.copy(running = false, elapsedMs = now - a.runStartElapsedRealtimeMs)
                    } else {
                        if (!st.stopwatch.running) shouldStartGlobal = true
                        a.copy(running = true, runStartElapsedRealtimeMs = now - a.elapsedMs)
                    }
                }
            )
        }
        if (shouldStartGlobal) swStart()
    }

    fun splitSingleAthlete(id: String) {
        val now = SystemClock.elapsedRealtime()
        _uiState.update { st ->
            st.copy(
                activeAthletes = st.activeAthletes.map { a ->
                    if (a.id != id) a
                    else {
                        val curMs = if (a.running) now - a.runStartElapsedRealtimeMs else a.elapsedMs
                        if (curMs > 0L) a.copy(splits = a.splits + curMs) else a
                    }
                }
            )
        }
    }

    fun removeActiveAthlete(id: String) {
        val target = _uiState.value.activeAthletes.find { it.id == id } ?: return
        target.macAddress?.let { bleManager.disconnectLiveSensor(it) }
        _uiState.update { st ->
            st.copy(activeAthletes = st.activeAthletes.filterNot { it.id == id })
        }
        syncHrvSensorSelection()
    }

    fun saveStopwatchSession() {
        val st = _uiState.value
        if (st.activeAthletes.isEmpty()) {
            showToast("Keine aktiven Athleten zum Speichern vorhanden.")
            return
        }
        val baseTitle = st.sessionTitleInput.trim().ifEmpty { "Bahntraining ${st.stopwatch.totalDistance}m" }
        val now = Date()
        val dateStr = TrackPulseMath.formatDateDE(now)
        val timeStr = TrackPulseMath.formatTimeDE(now)
        val rtNow = SystemClock.elapsedRealtime()

        val newEntries = st.activeAthletes.map { a ->
            val mapped = TrackPulseMath.getAthleteForSensor(st.persisted, a.sensorName)
            val durMs = if (a.running) rtNow - a.runStartElapsedRealtimeMs else (if (a.elapsedMs > 0L) a.elapsedMs else st.stopwatch.elapsedMs)
            val samples = a.hrSamples.toList()
            val avgHr = TrackPulseMath.avgInt(samples)
            val maxHr = samples.maxOrNull()
            val minHr = samples.minOrNull()
            val noteParts = mutableListOf<String>()
            if (mapped != null) noteParts.add("Athlet: ${mapped.name}")
            val cadAvg = TrackPulseMath.avgInt(a.cadSamples)
            val cadMax = a.cadSamples.maxOrNull()
            if (cadAvg != null) noteParts.add("Ø Schrittfrequenz $cadAvg spm (Max ${cadMax ?: cadAvg})")
            if (a.splits.isNotEmpty()) {
                noteParts.add("Splits: ${a.splits.joinToString(", ") { TrackPulseMath.formatStopwatchMs(it) }}")
            }
            HistorySession(
                id = "sw_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}",
                sensor = a.sensorName,
                athleteName = mapped?.name ?: a.displayName,
                date = dateStr,
                time = timeStr,
                source = if (a.isDemo) "Demo Stoppuhr" else "TrackPulse Stoppuhr",
                title = baseTitle,
                duration = TrackPulseMath.formatDurationSec(durMs / 1000.0),
                distance = st.stopwatch.totalDistance,
                avgHr = avgHr,
                maxHr = maxHr,
                minHr = minHr,
                samplesCount = samples.size,
                samples = samples,
                avgCadence = cadAvg,
                maxCadence = cadMax,
                notes = noteParts.joinToString(" | ")
            )
        }

        updatePersisted { p -> p.copy(history = newEntries + p.history) }
        val hrChanges = recalculateHistoricalProfileHr(autoSyncToDrive = true)
        val hrHint = if (hrChanges.isNotEmpty()) " · HF aktualisiert (${hrChanges.joinToString(", ")})" else ""
        showToast("✅ ${newEntries.size} Einheit(en) in Historie gespeichert!$hrHint")
    }

    /* =========================================================================
       DEMO MODE
    ========================================================================= */

    fun toggleDemoMode() {
        val st = _uiState.value
        if (st.demoModeActive) {
            demoJob?.cancel()
            demoJob = null
            _uiState.update {
                it.copy(
                    demoModeActive = false,
                    activeAthletes = it.activeAthletes.filterNot { a -> a.isDemo }
                )
            }
            showToast("Demo-Modus beendet")
            return
        }

        val baseBpms = listOf(142, 156, 168)
        val demoRunners = TrackPulseConstants.KNOWN_SENSORS.mapIndexed { idx, sName ->
            val mapped = TrackPulseMath.getAthleteForSensor(st.persisted, sName)
            ActiveAthlete(
                id = "demo_$sName",
                sensorName = sName,
                displayName = mapped?.name ?: "Läufer ${idx + 1}",
                isDemo = true,
                bpm = baseBpms[idx],
                battery = 95 - idx * 4,
                hrSamples = listOf(baseBpms[idx])
            )
        }

        _uiState.update {
            it.copy(
                demoModeActive = true,
                activeAthletes = it.activeAthletes.filterNot { a -> a.isDemo } + demoRunners
            )
        }

        demoJob?.cancel()
        demoJob = viewModelScope.launch {
            while (isActive && _uiState.value.demoModeActive) {
                delay(1000L)
                _uiState.update { cur ->
                    cur.copy(
                        activeAthletes = cur.activeAthletes.map { a ->
                            if (!a.isDemo) a
                            else {
                                val delta = Random.nextInt(-3, 4)
                                val nextBpm = (a.bpm + delta).coerceIn(105, 194)
                                val nextSamples = (a.hrSamples + nextBpm).takeLast(7200)
                                a.copy(bpm = nextBpm, hrSamples = nextSamples)
                            }
                        }
                    )
                }
            }
        }
        showToast("Demo-Modus mit sPulse06261847, sPulse06260291 & sPulse06261825 gestartet")
    }

    /* =========================================================================
       BLUETOOTH LE SCAN & CONNECTIONS
    ========================================================================= */

    fun openBleScanner(purpose: BleScanPurpose) {
        if (!bleManager.isBluetoothSupported()) {
            showToast("Bluetooth LE wird auf diesem Gerät nicht unterstützt (Demo-Modus verfügbar).")
            return
        }
        if (!bleManager.isBluetoothEnabled()) {
            showToast("Bitte Bluetooth in den Systemeinstellungen aktivieren.")
            return
        }
        _uiState.update {
            it.copy(
                isBleScanDialogOpen = true,
                isBleScanning = true,
                bleScanPurpose = purpose,
                scannedDevices = emptyList()
            )
        }
        val started = bleManager.startScan(10000L)
        if (!started) {
            _uiState.update { it.copy(isBleScanning = false) }
            showToast("BLE-Scan konnte nicht gestartet werden.")
        }
    }

    fun closeBleScanner() {
        bleManager.stopScan()
        _uiState.update { it.copy(isBleScanDialogOpen = false, isBleScanning = false) }
    }

    fun selectScannedBleDevice(device: ScannedBleDevice) {
        val purpose = _uiState.value.bleScanPurpose
        closeBleScanner()
        if (purpose == BleScanPurpose.LIVE_CONNECT) {
            if (_uiState.value.activeAthletes.size >= TrackPulseConstants.MAX_ACTIVE_ATHLETES) {
                showToast("Maximal 10 Athleten gleichzeitig unterstützt.")
                return
            }
            if (_uiState.value.activeAthletes.any { it.macAddress == device.address && !it.isDemo }) {
                showToast("${device.name} ist bereits verbunden.")
                return
            }
            showToast("Verbinde mit ${device.name}…")
            bleManager.connectLiveSensor(device.address, device.name)
        } else {
            _uiState.update {
                it.copy(gatt = it.gatt.copy(statusText = "Verbinde mit ${device.name}…"))
            }
            appendCl831Log("Verbinde GATT-Diagnose mit ${device.name} (${device.address})…")
            bleManager.connectGattDiagnostic(device.address, device.name)
        }
    }

    fun reconnectKnownSensors() {
        if (!bleManager.isBluetoothSupported() || !bleManager.isBluetoothEnabled()) {
            showToast("Bluetooth ist nicht verfügbar oder deaktiviert.")
            return
        }
        val known = _uiState.value.persisted.knownBleDevices
        if (known.isEmpty()) {
            showToast("Keine gespeicherten BLE-Sensoren gefunden – bitte \"+ BLE-Sensor verbinden\" nutzen.")
            return
        }
        var attempts = 0
        known.forEach { dev ->
            if (_uiState.value.activeAthletes.none { it.macAddress == dev.address }) {
                bleManager.connectLiveSensor(dev.address, dev.name)
                attempts++
            }
        }
        showToast(if (attempts > 0) "🔄 Verbinde $attempts bekannte(n) Sensor(en)…" else "Alle bekannten Sensoren bereits verbunden.")
    }

    /* =========================================================================
       RESTING HRV (2 MIN.)
    ========================================================================= */

    private fun syncHrvSensorSelection() {
        _uiState.update { st ->
            val liveNames = st.activeAthletes.filterNot { it.isDemo }.map { it.sensorName }
            val current = st.hrv.selectedSensor
            val next = if (current in liveNames) current else liveNames.firstOrNull().orEmpty()
            st.copy(hrv = st.hrv.copy(selectedSensor = next))
        }
    }

    fun selectHrvSensor(sensor: String) {
        _uiState.update { it.copy(hrv = it.hrv.copy(selectedSensor = sensor)) }
    }

    fun startHrvMeasurement() {
        val liveNames = _uiState.value.activeAthletes.filterNot { it.isDemo }.map { it.sensorName }
        val sensor = _uiState.value.hrv.selectedSensor.takeIf { it in liveNames } ?: liveNames.firstOrNull()
        if (sensor.isNullOrBlank()) {
            showToast("Bitte zuerst einen BLE-Sensor live verbinden.")
            return
        }
        stopHrvMeasurement(aborted = false)
        hrvTargetSensor = sensor
        hrvStartMs = System.currentTimeMillis()
        hrvRrBuffer.clear()
        hrvRejectedCount = 0

        _uiState.update {
            it.copy(
                hrv = it.hrv.copy(
                    selectedSensor = sensor,
                    isMeasuring = true,
                    remainingSec = TrackPulseConstants.HRV_DURATION_SEC,
                    validCount = 0,
                    rejectedCount = 0,
                    lastRrMs = null,
                    result = null,
                    warningMessage = null,
                    savedSuccessMessage = null
                )
            )
        }

        hrvJob = viewModelScope.launch {
            while (isActive) {
                val elapsed = ((System.currentTimeMillis() - hrvStartMs) / 1000L).toInt()
                val left = max(0, TrackPulseConstants.HRV_DURATION_SEC - elapsed)
                _uiState.update { st ->
                    st.copy(
                        hrv = st.hrv.copy(
                            remainingSec = left,
                            validCount = hrvRrBuffer.size,
                            rejectedCount = hrvRejectedCount,
                            lastRrMs = hrvRrBuffer.lastOrNull()
                        )
                    )
                }
                if (left == 0) {
                    finishHrvMeasurement()
                    break
                }
                delay(1000L)
            }
        }
    }

    fun stopHrvMeasurement(aborted: Boolean) {
        hrvJob?.cancel()
        hrvJob = null
        val wasRunning = hrvTargetSensor != null
        hrvTargetSensor = null
        _uiState.update { st ->
            st.copy(
                hrv = st.hrv.copy(
                    isMeasuring = false,
                    liveMessage = if (aborted && wasRunning) "Messung abgebrochen." else st.hrv.liveMessage
                )
            )
        }
    }

    private fun finishHrvMeasurement() {
        val sensor = hrvTargetSensor ?: return
        val durationSec = ((System.currentTimeMillis() - hrvStartMs) / 1000L).toInt().coerceAtLeast(1)
        val rrSnapshot = hrvRrBuffer.toList()
        val rejected = hrvRejectedCount
        stopHrvMeasurement(aborted = false)

        val res = TrackPulseMath.computeHrv(rrSnapshot, sensor, rejected, durationSec)
        if (res == null) {
            _uiState.update {
                it.copy(
                    hrv = it.hrv.copy(
                        warningMessage = "Zu wenige gültige RR-Intervalle (${rrSnapshot.size}). Sendet das Band RR? → „RR-Status ins Log“ im CL831-Dialog prüfen."
                    )
                )
            }
            return
        }
        _uiState.update {
            it.copy(hrv = it.hrv.copy(result = res, warningMessage = null))
        }
    }

    fun saveHrvToHistory() {
        val r = _uiState.value.hrv.result ?: return
        val prof = TrackPulseMath.getAthleteForSensor(_uiState.value.persisted, r.sensor)
        val now = Date()
        val entry = HistorySession(
            id = "hrv_${System.currentTimeMillis()}",
            sensor = r.sensor,
            athleteName = prof?.name.orEmpty(),
            date = TrackPulseMath.formatDateDE(now),
            time = TrackPulseMath.formatTimeDE(now),
            source = "HRV-Messung",
            title = "Ruhe-HRV (${max(1, (r.durationSec + 30) / 60)} Min.)",
            duration = TrackPulseMath.formatDurationSec(r.durationSec.toDouble()),
            avgHr = r.restHr,
            samplesCount = r.count,
            hrv = HrvSummary(r.rmssd, r.sdnn, r.pnn50, r.count, r.rejected),
            notes = TrackPulseMath.hrvNote(r)
        )
        updatePersisted { p -> p.copy(history = listOf(entry) + p.history) }
        val hrChanges = recalculateHistoricalProfileHr(autoSyncToDrive = true)
        val hrSuffix = if (hrChanges.isNotEmpty()) " · Profil-HF aktualisiert (${hrChanges.joinToString(", ")})" else ""
        _uiState.update {
            it.copy(
                hrv = it.hrv.copy(
                    result = null,
                    savedSuccessMessage = "✅ HRV in Historie gespeichert – Export überträgt die Werte in Spalte K (Notizen).$hrSuffix"
                )
            )
        }
    }

    /* =========================================================================
       GATT DIAGNOSTIC & CHILEAF CL831 PROTOCOL
    ========================================================================= */

    fun openGattModal() {
        _uiState.update { it.copy(gatt = it.gatt.copy(isOpen = true)) }
    }

    fun closeGattModal() {
        _uiState.update { it.copy(gatt = it.gatt.copy(isOpen = false)) }
    }

    fun goToHistoryFromModal() {
        _uiState.update {
            it.copy(
                gatt = it.gatt.copy(isOpen = false),
                activeTab = AppTab.HISTORY
            )
        }
    }

    fun updateGattExtraUuid(uuid: String) {
        _uiState.update { it.copy(gatt = it.gatt.copy(extraServiceUuid = uuid)) }
    }

    fun setFilter0x15(enabled: Boolean) {
        _uiState.update { it.copy(gatt = it.gatt.copy(filter0x15 = enabled)) }
    }

    fun appendCl831Log(line: String) {
        val stamped = TrackPulseMath.formatLogTimestamp() + line
        _uiState.update { st ->
            val next = (st.gatt.logLines + stamped).takeLast(500)
            st.copy(gatt = st.gatt.copy(logLines = next))
        }
    }

    fun clearCl831Log() {
        _uiState.update {
            it.copy(gatt = it.gatt.copy(logLines = emptyList(), heartbeatFilteredCount = 0))
        }
    }

    fun disconnectGattDevice() {
        bleManager.disconnectGattDiagnostic()
        appendCl831Log("Verbindung manuell getrennt.")
        showToast("Diagnose-Verbindung getrennt")
    }

    fun showDemoGattReport() {
        val demoReport = listOf(
            "=== TrackPulse Coach Demo GATT-Diagnose ===",
            "Gerät: sPulse06261847 (Chileaf CL831, HW T03, FW V2.0.3)",
            "[STANDARD] Heart Rate Service (0x180D) -> 0x2a37 [notify]",
            "[STANDARD] Battery Service (0x180F) -> 0x2a19 [read, notify] | 100 %",
            "[CUSTOM] Chileaf Service (aae28f00-71b5-42a1-8c3c-f9cf6ac969d0)",
            "  - TX (Notify): aae28f01",
            "  - RX (Write): aae28f02"
        ).joinToString("\n")
        _uiState.update {
            it.copy(
                gatt = it.gatt.copy(
                    reportText = demoReport,
                    statusText = "Demo-Diagnose angezeigt."
                )
            )
        }
    }

    fun copyGattReport() {
        val g = _uiState.value.gatt
        val full = buildString {
            if (g.reportText.isNotBlank()) {
                append(g.reportText)
                append("\n\n")
            }
            append("=== CL831 Speicher-Test Log (Chileaf aae28f00) ===\n")
            append(g.logLines.joinToString("\n"))
        }
        _uiState.update { it.copy(pendingClipboardText = full) }
        showToast("📋 Diagnose-Bericht & CL831-Log kopiert!")
    }

    fun showRrStatus() {
        if (rrStore.isEmpty()) {
            showToast("Noch keine Live-Pakete empfangen (Band per Live-Verbindung koppeln).")
            return
        }
        rrStore.forEach { (name, st) ->
            val rmssdTxt = TrackPulseMath.computeRmssdFromRows(st.rows)?.toString() ?: "–"
            val flagsTxt = st.flags.entries.joinToString(", ") { "${it.key}:${it.value}" }
            appendCl831Log("RR $name: ${st.rows.size} Intervalle · RMSSD $rmssdTxt ms · Flags {$flagsTxt} · Roh: ${st.rawSamples.joinToString(" | ")}")
        }
        showToast("RR-Status steht im CL831-Log.")
    }

    fun exportRrCsv() {
        val activeNames = rrStore.filter { it.value.rows.isNotEmpty() }.keys.toList()
        if (activeNames.isEmpty()) {
            showToast("Keine RR-Daten: Band sendet keine RR im Live-Paket (siehe Log) oder keine Live-Verbindung.")
            return
        }
        val sensor = activeNames.first()
        val rows = rrStore[sensor]?.rows.orEmpty()
        val csv = "Zeit_ms;RR_ms\n" + rows.joinToString("\n") { "${it.first};${it.second}" }
        val ts = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        _uiState.update {
            it.copy(pendingExport = PendingFileExport("RR_${sensor}_$ts.csv", "text/csv", csv))
        }
    }

    fun runCl831MemoryQuery() {
        if (!bleManager.isGattConnected()) {
            pendingGattAction = { runCl831MemoryQuery() }
            openBleScanner(BleScanPurpose.GATT_DIAGNOSTIC)
            return
        }
        viewModelScope.launch {
            runCl831MemoryQuerySuspend()
        }
    }

    private suspend fun runCl831MemoryQuerySuspend() {
        _uiState.update {
            it.copy(gatt = it.gatt.copy(foundTimestamps = emptyList(), days16 = emptyList()))
        }
        appendCl831Log("--- Starte CL831 Speicher-Test (Read-Only) ---")
        bleManager.writeChileafFrame("HR-Liste 0x21", TrackPulseMath.chileafBuildFrame(0x21, byteArrayOf(0x00)))
        delay(700L)
        bleManager.writeChileafFrame("7-Tage 0x16", TrackPulseMath.chileafBuildFrame(0x16, byteArrayOf(0x00)))
        delay(700L)
        bleManager.writeChileafFrame("RR/HRV 0x24", TrackPulseMath.chileafBuildFrame(0x24, byteArrayOf(0x00)))
        delay(1500L)
        val count = _uiState.value.gatt.foundTimestamps.size
        appendCl831Log("✅ Fertig: $count Zeitstempel gefunden.")
    }

    fun setCl831UtcTime() {
        if (!bleManager.isGattConnected()) {
            pendingGattAction = { setCl831UtcTime() }
            openBleScanner(BleScanPurpose.GATT_DIAGNOSTIC)
            return
        }
        viewModelScope.launch {
            val utcSec = System.currentTimeMillis() / 1000L
            val payload = byteArrayOf(
                ((utcSec ushr 24) and 0xFF).toByte(),
                ((utcSec ushr 16) and 0xFF).toByte(),
                ((utcSec ushr 8) and 0xFF).toByte(),
                (utcSec and 0xFF).toByte()
            )
            bleManager.writeChileafFrame("UTC-Zeit 0x08 ($utcSec)", TrackPulseMath.chileafBuildFrame(0x08, payload))
            showToast("🕒 Aktuelle UTC-Uhrzeit an CL831 gesendet!")
        }
    }

    private suspend fun request0x22Samples(tsSec: Long): List<Int> {
        val payload = byteArrayOf(
            0x01,
            ((tsSec ushr 24) and 0xFF).toByte(),
            ((tsSec ushr 16) and 0xFF).toByte(),
            ((tsSec ushr 8) and 0xFF).toByte(),
            (tsSec and 0xFF).toByte()
        )
        val buffer = mutableListOf<Int>()
        val deferred = CompletableDeferred<List<Int>>()
        pending0x22Samples = buffer
        pending0x22Deferred = deferred

        val written = bleManager.writeChileafFrame("Abruf 0x22 ($tsSec)", TrackPulseMath.chileafBuildFrame(0x22, payload))
        if (!written) {
            pending0x22Samples = null
            pending0x22Deferred = null
            return emptyList()
        }
        val result = withTimeoutOrNull(3500L) { deferred.await() } ?: buffer.toList()
        pending0x22Samples = null
        pending0x22Deferred = null
        return result
    }

    private fun saveCl831SessionToHistory(sensorName: String, tsSec: Long, samples: List<Int>, sourceLabel: String) {
        val d = Date(tsSec * 1000L)
        val dateStr = TrackPulseMath.formatDateDE(d)
        val timeStr = TrackPulseMath.formatTimeDE(d)
        val key = TrackPulseMath.makeDateTimeKey(dateStr, timeStr)
        val mapped = TrackPulseMath.getAthleteForSensor(_uiState.value.persisted, sensorName)
        val hasSamples = samples.isNotEmpty()
        val entry = HistorySession(
            id = "cl831_${sensorName}_$tsSec",
            sensor = sensorName,
            athleteName = mapped?.name.orEmpty(),
            date = dateStr,
            time = timeStr,
            source = sourceLabel,
            title = if (mapped != null) "CL831 Einheit – ${mapped.name}" else "CL831 Speicher-Einheit",
            duration = if (hasSamples) TrackPulseMath.formatDurationSec(samples.size.toDouble()) else "",
            avgHr = TrackPulseMath.avgInt(samples),
            maxHr = samples.maxOrNull(),
            minHr = samples.minOrNull(),
            samplesCount = samples.size,
            samples = samples,
            notes = if (mapped != null) "Athlet: ${mapped.name}" else ""
        )
        updatePersisted { p ->
            val idx = p.history.indexOfFirst { it.sensor == sensorName && TrackPulseMath.makeDateTimeKey(it.date, it.time) == key }
            val updated = if (idx >= 0) {
                p.history.toMutableList().apply { this[idx] = entry }
            } else {
                listOf(entry) + p.history
            }
            p.copy(history = updated)
        }
        recalculateHistoricalProfileHr(autoSyncToDrive = true)
    }

    fun fetchSingleCl831Session(tsSec: Long) {
        if (!bleManager.isGattConnected()) {
            openBleScanner(BleScanPurpose.GATT_DIAGNOSTIC)
            return
        }
        viewModelScope.launch {
            val sensorName = bleManager.gattDeviceName() ?: TrackPulseConstants.KNOWN_SENSORS.first()
            val samples = request0x22Samples(tsSec)
            if (samples.isEmpty()) {
                appendCl831Log("⚠️ Leerer Puffer (0 Puls-Bytes) für TS $tsSec")
                showToast("⚠️ Leerer Puffer (0 Puls-Bytes) für diese Einheit.")
            } else {
                val avgHr = TrackPulseMath.avgInt(samples)
                val check = if (_uiState.value.qualityFilterEnabled) {
                    TrackPulseMath.checkSessionQualityFilter(samplesCount = samples.size, avgHr = avgHr)
                } else {
                    TrackPulseMath.QualityFilterResult(ok = true)
                }
                if (!check.ok) {
                    appendCl831Log("⏭ Übersprungen (Filter: ${check.detail}) für TS $tsSec")
                    showToast("⏭ Übersprungen: ${check.detail}")
                } else {
                    saveCl831SessionToHistory(sensorName, tsSec, samples, "CL831 Speicher (0x22)")
                    appendCl831Log("✅ Importiert: ${samples.size} Puls-Bytes (Ø ${avgHr ?: "–"} BPM) für TS $tsSec")
                    showToast("✅ Einheit mit ${samples.size} Messpunkten (Ø ${avgHr ?: "–"} BPM) importiert!")
                }
            }
        }
    }

    fun abortCl831Batch() {
        batchAbortFlag = true
    }

    fun batchImportCl831Sessions(onlyNew: Boolean) {
        if (_uiState.value.gatt.batchRunning) return
        if (!bleManager.isGattConnected()) {
            openBleScanner(BleScanPurpose.GATT_DIAGNOSTIC)
            return
        }
        viewModelScope.launch {
            batchImportCl831SessionsSuspend(onlyNew)
        }
    }

    private suspend fun batchImportCl831SessionsSuspend(onlyNew: Boolean) {
        val sensorName = bleManager.gattDeviceName() ?: TrackPulseConstants.KNOWN_SENSORS.first()
        val persisted = _uiState.value.persisted
        val targets = _uiState.value.gatt.foundTimestamps.filter { item ->
            if (!onlyNew) true
            else !TrackPulseMath.isKeyInSheets(persisted, sensorName, item.dateStr, item.timeStr) &&
                !TrackPulseMath.isKeyInHistory(persisted, sensorName, item.dateStr, item.timeStr)
        }
        if (targets.isEmpty()) {
            showToast("Keine neuen Einheiten zum Importieren vorhanden.")
            return
        }

        batchAbortFlag = false
        _uiState.update {
            it.copy(gatt = it.gatt.copy(batchRunning = true, batchProgressPct = 0, batchProgressText = "0 %"))
        }

        var imported = 0
        var skippedDur = 0
        var skippedHr = 0
        var emptySlots = 0
        val useFilter = _uiState.value.qualityFilterEnabled

        for ((i, item) in targets.withIndex()) {
            if (batchAbortFlag) break
            val pct = ((i + 1) * 100) / targets.size
            _uiState.update {
                it.copy(
                    gatt = it.gatt.copy(
                        batchProgressPct = pct,
                        batchProgressText = "Lade ${i + 1} / ${targets.size} (${item.dateStr} ${item.timeStr})…"
                    )
                )
            }
            val samples = request0x22Samples(item.tsSec)
            if (samples.isNotEmpty()) {
                val avgHr = TrackPulseMath.avgInt(samples)
                val check = if (useFilter) {
                    TrackPulseMath.checkSessionQualityFilter(samplesCount = samples.size, avgHr = avgHr)
                } else {
                    TrackPulseMath.QualityFilterResult(ok = true)
                }
                if (!check.ok) {
                    if (check.reason == "duration") skippedDur++ else skippedHr++
                    appendCl831Log("⏭ Übersprungen (${check.detail}) für ${item.dateStr} ${item.timeStr}")
                } else {
                    saveCl831SessionToHistory(sensorName, item.tsSec, samples, "CL831 Speicher (0x22)")
                    imported++
                }
            } else {
                emptySlots++
                appendCl831Log("⚠️ Leerer Puffer (0 Puls-Bytes) für ${item.dateStr} ${item.timeStr}")
            }
            delay(150L)
        }

        val skippedTotal = skippedDur + skippedHr
        val summary = "Fertig: $imported importiert · $skippedTotal gefiltert (<1 Min.: $skippedDur, Ø <120: $skippedHr) · $emptySlots leer."
        _uiState.update {
            it.copy(gatt = it.gatt.copy(batchRunning = false, batchProgressText = summary))
        }
        showToast("✅ $summary")
    }

    fun cl831ImportAndSend() {
        if (!bleManager.isGattConnected()) {
            pendingGattAction = { cl831ImportAndSend() }
            openBleScanner(BleScanPurpose.GATT_DIAGNOSTIC)
            return
        }
        viewModelScope.launch {
            runCl831MemoryQuerySuspend()
            if (_uiState.value.gatt.foundTimestamps.isEmpty()) {
                showToast("Keine Einheiten im Sensor gefunden.")
                return@launch
            }
            val sensorName = bleManager.gattDeviceName() ?: TrackPulseConstants.KNOWN_SENSORS.first()
            batchImportCl831SessionsSuspend(onlyNew = true)
            if (batchAbortFlag) return@launch
            _uiState.update {
                it.copy(
                    gatt = it.gatt.copy(isOpen = false),
                    activeTab = AppTab.HISTORY,
                    exportSelectedSensor = sensorName
                )
            }
            sendDirectToGoogleSheetsSuspend()
            disconnectGattDevice()
        }
    }

    /* =========================================================================
       HISTORY, GOOGLE SHEETS SYNC & LOG-PASTE IMPORTER
    ========================================================================= */

    fun setSheetsSyncSensor(sensor: String) {
        _uiState.update { it.copy(sheetsSyncSelectedSensor = sensor) }
    }

    fun setSheetsPasteInput(text: String) {
        _uiState.update { it.copy(sheetsPasteInput = text) }
    }

    fun importSheetsReferenceFromTextarea() {
        val sensor = _uiState.value.sheetsSyncSelectedSensor
        val txt = _uiState.value.sheetsPasteInput.trim()
        if (txt.isEmpty()) {
            showToast("Bitte zuerst Zeilen aus Google Sheets einfügen.")
            return
        }
        val parsedKeys = TrackPulseMath.parseSheetsReferenceText(txt)
        var added = 0
        var total = 0
        updatePersisted { p ->
            val current = p.sheetsRefs[sensor].orEmpty().toMutableSet()
            parsedKeys.forEach { k -> if (current.add(k)) added++ }
            total = current.size
            p.copy(sheetsRefs = p.sheetsRefs + (sensor to current.toList()))
        }
        showToast("📊 Abgleich gespeichert: $added neue Referenz(en), gesamt $total für $sensor")
    }

    fun clearSheetsReferenceForSelected() {
        val sensor = _uiState.value.sheetsSyncSelectedSensor
        updatePersisted { p -> p.copy(sheetsRefs = p.sheetsRefs + (sensor to emptyList())) }
        showToast("Abgleichsdaten für $sensor geleert.")
    }

    fun setLogPasteSensor(sensor: String) {
        _uiState.update { it.copy(logPasteSelectedSensor = sensor) }
    }

    fun setLogPasteInput(text: String) {
        _uiState.update { it.copy(logPasteInput = text) }
    }

    fun analyzePastedCl831Log() {
        val txt = _uiState.value.logPasteInput.trim()
        val sensor = _uiState.value.logPasteSelectedSensor
        if (txt.isEmpty()) {
            showToast("Bitte zuerst ein CL831-Log einfügen.")
            return
        }
        val (items, days16) = TrackPulseMath.parsePastedCl831Text(txt)
        _uiState.update {
            it.copy(pastedLogAnalysis = PastedLogAnalysis(sensor = sensor, items = items, days16 = days16))
        }
    }

    fun importPastedCl831Log(onlyNew: Boolean) {
        val txt = _uiState.value.logPasteInput.trim()
        val sensor = _uiState.value.logPasteSelectedSensor
        if (txt.isEmpty()) {
            showToast("Bitte zuerst ein CL831-Log einfügen.")
            return
        }
        val (items, days16) = TrackPulseMath.parsePastedCl831Text(txt)
        if (items.isEmpty()) {
            showToast("Keine gültigen CL831-Pakete gefunden.")
            return
        }
        var imported = 0
        var skippedDur = 0
        var skippedHr = 0
        val useFilter = _uiState.value.qualityFilterEnabled

        for (it in items) {
            val persisted = _uiState.value.persisted
            val alreadyThere = TrackPulseMath.isKeyInSheets(persisted, sensor, it.dateStr, it.timeStr) ||
                TrackPulseMath.isKeyInHistory(persisted, sensor, it.dateStr, it.timeStr)
            if (onlyNew && alreadyThere) continue
            if (useFilter) {
                val avgHr = TrackPulseMath.avgInt(it.samples) ?: 0
                val chk = TrackPulseMath.checkSessionQualityFilter(samplesCount = it.samples.size, avgHr = avgHr)
                if (!chk.ok) {
                    if (chk.reason == "duration") skippedDur++ else skippedHr++
                    continue
                }
            }
            val srcLabel = if (it.samples.isNotEmpty()) "CL831 Speicher (0x22)" else "CL831 Speicher (0x21)"
            saveCl831SessionToHistory(sensor, it.tsSec, it.samples, srcLabel)
            imported++
        }
        _uiState.update { it.copy(pastedLogAnalysis = PastedLogAnalysis(sensor, items, days16)) }
        val skipTxt = if (skippedDur + skippedHr > 0) " · ${skippedDur + skippedHr} gefiltert (<1 Min.: $skippedDur, Ø <120: $skippedHr)" else ""
        showToast("📥 $imported Einheit(en) importiert$skipTxt")
    }

    fun setExportSensor(sensor: String) {
        _uiState.update { it.copy(exportSelectedSensor = sensor) }
    }

    fun setExportNoHeader(v: Boolean) {
        _uiState.update { it.copy(exportNoHeader = v) }
    }

    fun setExportOnlyNew(v: Boolean) {
        _uiState.update { it.copy(exportOnlyNew = v) }
    }

    fun setHistoryFilterSensor(sensor: String) {
        _uiState.update { it.copy(historyFilterSensor = sensor) }
    }

    private fun normalizeWebAppUrl(raw: String): String {
        val cleaned = raw.replace(Regex("""\s+"""), "")
        return if (cleaned.startsWith("script.google.com/")) "https://$cleaned" else cleaned
    }

    fun saveSheetsWebAppUrl(url: String) {
        val cleaned = normalizeWebAppUrl(url)
        updatePersisted { it.copy(sheetsWebAppUrl = cleaned) }
    }

    fun saveDriveFolderId(rawInput: String) {
        val extracted = TrackPulseStorage.extractDriveFolderId(rawInput)
        updatePersisted { it.copy(driveFolderId = extracted) }
    }

    fun resetDriveFolderIdToDefault() {
        updatePersisted { it.copy(driveFolderId = TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID) }
        showToast("Standard-Drive-Ordner wiederhergestellt.")
    }

    fun copyAppsScriptProfilesSnippet() {
        _uiState.update { it.copy(pendingClipboardText = GoogleSheetsClient.APPS_SCRIPT_PROFILES_SNIPPET) }
        showToast("📋 Apps-Script-Code für Drive-Ordner & Übersicht kopiert!")
    }

    fun updateHistoryNote(id: String, newNote: String) {
        updatePersisted { p ->
            p.copy(history = p.history.map { if (it.id == id) it.copy(notes = newNote) else it })
        }
    }

    fun deleteHistoryItem(id: String) {
        updatePersisted { p -> p.copy(history = p.history.filterNot { it.id == id }) }
        recalculateHistoricalProfileHr(autoSyncToDrive = true)
    }

    fun clearAllHistory() {
        updatePersisted { p -> p.copy(history = emptyList()) }
        showToast("Historie geleert.")
    }

    private fun recalculateHistoricalProfileHr(
        autoSyncToDrive: Boolean,
        notifyOnChange: Boolean = false
    ): List<String> {
        var changes: List<String> = emptyList()
        updatePersisted { cur ->
            val res = TrackPulseMath.applyHistoricalHrToProfiles(cur)
            changes = res.changedSummaries
            res.updatedState
        }
        if (changes.isNotEmpty()) {
            if (autoSyncToDrive) {
                scheduleAutoSaveProfilesToDrive()
            }
            if (notifyOnChange) {
                showToast("❤️ Historische HF aktualisiert: ${changes.joinToString(" · ")}")
            }
        }
        return changes
    }

    /**
     * Cloud-First startup sequence:
     * 1) Push any pending offline profile edits first so no local changes are lost.
     * 2) Load full athlete profiles + sensor mappings from Google Drive target folder.
     * 3) Load History + Übersicht from Google Sheets first (preserving unsynced local sessions)
     *    and automatically recalculate/save historical Min-HF & Max-HF per athlete.
     */
    fun syncCloudOnStartup() {
        val st = _uiState.value.persisted
        val url = normalizeWebAppUrl(st.sheetsWebAppUrl)
        if (!url.startsWith("https://script.google.com/")) {
            _uiState.update {
                it.copy(
                    startupSyncRunning = false,
                    startupSyncBannerText = "",
                    sheetsSyncBadgeText = "Sheets: keine URL",
                    sheetsSyncBadgeType = "warn",
                    profileSyncStatus = if (st.pendingProfileSync) ProfileSyncStatus.PENDING else ProfileSyncStatus.IDLE,
                    profileSyncMessage = if (st.pendingProfileSync) {
                        "Lokale Änderungen vorgemerkt – Web-App-URL für Drive-Sync eintragen."
                    } else {
                        "Web-App-URL eintragen für automatischen Start-Abgleich mit Drive & Sheets."
                    }
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    startupSyncRunning = true,
                    startupSyncBannerText = "Cloud-Startabgleich: Lade Profile aus Google Drive & Historie aus Google Sheets…"
                )
            }

            // 1. Flush offline-pending profile changes before pulling from Drive
            if (_uiState.value.persisted.pendingProfileSync) {
                pushProfilesToCloudSuspend(silent = true)
            }

            // 2. Load full profiles & sensor mapping from Google Drive folder
            val driveOutcome = loadProfilesFromDriveSuspend(isAuto = true)

            // 3. Load History & Übersicht from Google Sheets first (+ auto-update historical Min/Max HR)
            val sheetsOutcome = syncFromGoogleSheetsSuspend(
                isAuto = true,
                preferDriveProfiles = driveOutcome.loadedProfiles,
                triggerAutoDrivePushOnHrChange = false
            )

            // Push updated profiles to Drive if Drive had no profile file yet OR historical Min/Max HR changed
            val shouldSeedOrUpdateDrive = _uiState.value.persisted.profiles.isNotEmpty() &&
                ((driveOutcome.notFound && sheetsOutcome.athletesSynced > 0) || sheetsOutcome.hrUpdatedProfiles.isNotEmpty())
            if (shouldSeedOrUpdateDrive) {
                pushProfilesToCloudSuspend(silent = true)
            }

            refreshActiveAthleteDisplayNames()

            _uiState.update {
                it.copy(
                    startupSyncRunning = false,
                    startupSyncBannerText = ""
                )
            }
        }
    }

    private data class DriveLoadOutcome(
        val loadedProfiles: Boolean,
        val notFound: Boolean
    )

    fun syncProfilesFromDriveNow() {
        viewModelScope.launch {
            val outcome = loadProfilesFromDriveSuspend(isAuto = false)
            if (outcome.loadedProfiles) {
                refreshActiveAthleteDisplayNames()
            }
        }
    }

    fun pushProfilesToDriveNow() {
        profileAutoSyncJob?.cancel()
        viewModelScope.launch {
            pushProfilesToCloudSuspend(silent = false)
        }
    }

    private suspend fun loadProfilesFromDriveSuspend(isAuto: Boolean): DriveLoadOutcome {
        val persisted = _uiState.value.persisted
        val url = normalizeWebAppUrl(persisted.sheetsWebAppUrl)
        val folderId = persisted.driveFolderId.ifBlank { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
        if (!url.startsWith("https://script.google.com/")) {
            if (!isAuto) showToast("⚠️ Bitte zuerst eine gültige Apps-Script-Web-App-URL eintragen.")
            return DriveLoadOutcome(loadedProfiles = false, notFound = false)
        }

        _uiState.update {
            it.copy(
                profileSyncStatus = ProfileSyncStatus.LOADING,
                profileSyncMessage = "Lade Profile aus Drive-Ordner $folderId…"
            )
        }

        return try {
            val res = sheetsClient.fetchProfilesFromDrive(url, folderId)
            if (!res.ok) throw IllegalStateException(res.error ?: "Unbekannte Antwort")

            if (res.notFound) {
                _uiState.update {
                    it.copy(
                        profileSyncStatus = ProfileSyncStatus.IDLE,
                        profileSyncUsedFallback = res.usedFallback,
                        profileSyncMessage = "Noch keine Profildatei im Drive-Ordner – wird bei der nächsten Änderung automatisch erstellt."
                    )
                }
                if (!isAuto) showToast("Noch keine trackpulse_profiles.json im Zielordner vorhanden.")
                return DriveLoadOutcome(loadedProfiles = false, notFound = true)
            }

            val parsed = storage.parseProfilesJson(res.profilesJson)
            if (parsed.profiles.isEmpty()) {
                _uiState.update {
                    it.copy(
                        profileSyncStatus = ProfileSyncStatus.IDLE,
                        profileSyncUsedFallback = res.usedFallback,
                        profileSyncMessage = "Drive-Datei enthält noch keine Profile."
                    )
                }
                return DriveLoadOutcome(loadedProfiles = false, notFound = true)
            }

            val nowStr = TrackPulseMath.formatTimeDE(Date())
            updatePersisted { cur ->
                val mergedMapping = cur.sensorMapping.toMutableMap()
                parsed.sensorMapping.forEach { (sensor, profId) ->
                    mergedMapping[sensor] = profId
                }
                // Also honor athletesBySensor if sensorMapping was blank for a sensor
                parsed.athletesBySensor.forEach { (sensor, athName) ->
                    if (mergedMapping[sensor].isNullOrEmpty() && athName.isNotBlank()) {
                        val match = parsed.profiles.find { it.name.trim().equals(athName.trim(), ignoreCase = true) }
                        if (match != null) mergedMapping[sensor] = match.id
                    }
                }
                TrackPulseConstants.KNOWN_SENSORS.forEach { s -> mergedMapping.putIfAbsent(s, "") }

                cur.copy(
                    profiles = parsed.profiles,
                    sensorMapping = mergedMapping,
                    pendingProfileSync = false,
                    lastProfilesSyncAt = nowStr
                )
            }

            val fallbackHint = if (res.usedFallback) " (Fallback: getBackup)" else ""
            _uiState.update {
                it.copy(
                    profileSyncStatus = ProfileSyncStatus.SYNCED,
                    profileSyncUsedFallback = res.usedFallback,
                    profileSyncMessage = "Aus Drive geladen ($nowStr) · ${parsed.profiles.size} Profile$fallbackHint"
                )
            }
            if (!isAuto) {
                showToast("☁️ ${parsed.profiles.size} Profil(e) aus Google Drive geladen.")
            }
            DriveLoadOutcome(loadedProfiles = true, notFound = false)
        } catch (e: Exception) {
            val msg = e.message ?: e::class.java.simpleName
            _uiState.update {
                it.copy(
                    profileSyncStatus = if (it.persisted.pendingProfileSync) ProfileSyncStatus.PENDING else ProfileSyncStatus.ERROR,
                    profileSyncMessage = "Drive-Laden fehlgeschlagen: $msg"
                )
            }
            if (!isAuto) showToast("⚠️ Drive-Profile laden fehlgeschlagen: $msg")
            DriveLoadOutcome(loadedProfiles = false, notFound = false)
        }
    }

    private fun scheduleAutoSaveProfilesToDrive() {
        updatePersisted { it.copy(pendingProfileSync = true) }
        profileAutoSyncJob?.cancel()

        val url = normalizeWebAppUrl(_uiState.value.persisted.sheetsWebAppUrl)
        if (!url.startsWith("https://script.google.com/")) {
            _uiState.update {
                it.copy(
                    profileSyncStatus = ProfileSyncStatus.PENDING,
                    profileSyncMessage = "Lokal gespeichert – Web-App-URL eintragen für automatisches Speichern in Drive."
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                profileSyncStatus = ProfileSyncStatus.SAVING,
                profileSyncMessage = "Speichere Änderungen automatisch in Drive & Sheets…"
            )
        }

        profileAutoSyncJob = viewModelScope.launch {
            delay(800L)
            pushProfilesToCloudSuspend(silent = false)
        }
    }

    private suspend fun pushProfilesToCloudSuspend(silent: Boolean): Boolean {
        val persisted = _uiState.value.persisted
        val url = normalizeWebAppUrl(persisted.sheetsWebAppUrl)
        val folderId = persisted.driveFolderId.ifBlank { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
        if (!url.startsWith("https://script.google.com/")) {
            _uiState.update {
                it.copy(
                    profileSyncStatus = ProfileSyncStatus.PENDING,
                    profileSyncMessage = "Ausstehend – bitte gültige Apps-Script-Web-App-URL eintragen."
                )
            }
            if (!silent) showToast("⚠️ Web-App-URL fehlt – lokal gespeichert.")
            return false
        }

        _uiState.update {
            it.copy(
                profileSyncStatus = ProfileSyncStatus.SAVING,
                profileSyncMessage = "Speichere Profile im Drive-Ordner & aktualisiere Übersicht…"
            )
        }

        val athletesBySensor = LinkedHashMap<String, String>()
        val sensorsToMap = (TrackPulseConstants.KNOWN_SENSORS + persisted.sensorMapping.keys).distinct()
        sensorsToMap.forEach { sensor ->
            val prof = TrackPulseMath.getAthleteForSensor(persisted, sensor)
            athletesBySensor[sensor] = prof?.name.orEmpty()
        }

        val nowStamp = "${TrackPulseMath.formatDateDE(Date())} ${TrackPulseMath.formatTimeDE(Date())}"
        val nowTimeOnly = TrackPulseMath.formatTimeDE(Date())
        val fallbackBackupJson = storage.exportBackupJson(persisted, stripWebAppUrl = true)

        return try {
            val res = sheetsClient.saveProfilesToDriveAndSheets(
                webAppUrl = url,
                folderId = folderId,
                profiles = persisted.profiles,
                sensorMapping = persisted.sensorMapping,
                athletesBySensor = athletesBySensor,
                updatedAt = nowStamp,
                fallbackFullBackupJson = fallbackBackupJson
            )
            if (!res.ok) throw IllegalStateException(res.error ?: "Unbekannte Antwort")

            updatePersisted { cur ->
                cur.copy(
                    pendingProfileSync = false,
                    lastProfilesSyncAt = nowTimeOnly
                )
            }

            val overviewHint = if (res.overviewUpdated > 0) " · Übersicht (${res.overviewUpdated}) aktualisiert" else ""
            val fallbackHint = if (res.usedFallback) " (Fallback: saveBackup – Apps Script ggf. erweitern)" else ""
            _uiState.update {
                it.copy(
                    profileSyncStatus = ProfileSyncStatus.SYNCED,
                    profileSyncUsedFallback = res.usedFallback,
                    profileSyncMessage = "Automatisch gespeichert ($nowTimeOnly) · ${persisted.profiles.size} Profile$overviewHint$fallbackHint"
                )
            }
            if (!silent) {
                showToast(
                    if (res.usedFallback) "☁️ Profile per Backup-Fallback in Drive gespeichert."
                    else "☁️ Profile in Drive & Übersicht gespeichert."
                )
            }
            true
        } catch (e: Exception) {
            val msg = e.message ?: e::class.java.simpleName
            updatePersisted { it.copy(pendingProfileSync = true) }
            _uiState.update {
                it.copy(
                    profileSyncStatus = ProfileSyncStatus.PENDING,
                    profileSyncMessage = "Offline/Fehler – Änderung vorgemerkt: $msg"
                )
            }
            if (!silent) showToast("⚠️ Drive-Auto-Sync fehlgeschlagen (vorgemerkt): $msg")
            false
        }
    }

    private fun refreshActiveAthleteDisplayNames() {
        val persisted = _uiState.value.persisted
        _uiState.update { st ->
            if (st.activeAthletes.isEmpty()) st
            else st.copy(
                activeAthletes = st.activeAthletes.map { a ->
                    val mapped = TrackPulseMath.getAthleteForSensor(persisted, a.sensorName)
                    if (mapped != null) a.copy(displayName = mapped.name) else a
                }
            )
        }
    }

    private data class SheetsSyncOutcome(
        val athletesSynced: Int = 0,
        val hrUpdatedProfiles: List<String> = emptyList()
    )

    fun syncFromGoogleSheets(isAuto: Boolean) {
        viewModelScope.launch {
            syncFromGoogleSheetsSuspend(
                isAuto = isAuto,
                preferDriveProfiles = false,
                triggerAutoDrivePushOnHrChange = true
            )
            refreshActiveAthleteDisplayNames()
        }
    }

    private suspend fun syncFromGoogleSheetsSuspend(
        isAuto: Boolean,
        preferDriveProfiles: Boolean,
        triggerAutoDrivePushOnHrChange: Boolean
    ): SheetsSyncOutcome {
        val url = normalizeWebAppUrl(_uiState.value.persisted.sheetsWebAppUrl)
        if (!url.startsWith("https://script.google.com/")) {
            _uiState.update {
                it.copy(
                    sheetsSyncBadgeText = "Sheets: keine URL",
                    sheetsSyncBadgeType = "warn",
                    sheetsSyncFeedback = if (!isAuto) {
                        ExportFeedback(
                            isWarning = true,
                            title = "Keine gültige Google Apps Script Web-App-URL",
                            detail = "Bitte trage oben deine Web-App-URL ein (https://script.google.com/macros/s/.../exec?token=...) und tippe erneut auf „Live aus Sheets abrufen“."
                        )
                    } else it.sheetsSyncFeedback
                )
            }
            if (!isAuto) showToast("⚠️ Bitte zuerst die Google Apps Script Web-App-URL eintragen.")
            return SheetsSyncOutcome()
        }

        _uiState.update {
            it.copy(
                isSheetsSyncing = true,
                sheetsSyncBadgeText = "Sheets lädt…",
                sheetsSyncBadgeType = "neutral",
                sheetsSyncFeedback = if (!isAuto) {
                    ExportFeedback(
                        title = "⏳ Verbindung zu Google Sheets…",
                        detail = "Rufe Einheiten und Athleten-Zuordnungen ab."
                    )
                } else it.sheetsSyncFeedback
            )
        }

        return try {
            val data = sheetsClient.fetchFromSheets(url)
            if (!data.ok) throw IllegalStateException(data.error ?: "Unbekannter Fehler")

            var athletesSynced = 0
            var totalRows = 0
            var skippedOldRows = 0
            var localUnsyncedCount = 0
            var hrChangedSummaries: List<String> = emptyList()
            val syncedSensorNames = LinkedHashSet<String>()
            val nowStr = TrackPulseMath.formatTimeDE(Date())

            updatePersisted { rawCur ->
                val cur = TrackPulseMath.sanitizePersistedState(rawCur)
                val profiles = cur.profiles.toMutableList()
                val mapping = cur.sensorMapping.toMutableMap()

                data.athletes.forEach { (sensorName, rawName) ->
                    if (TrackPulseMath.isNonSensorInfoTab(sensorName)) return@forEach
                    val athName = rawName.trim()
                    if (athName.isEmpty() || athName == "-" || athName == "–") return@forEach
                    var prof = profiles.find { it.name.trim().equals(athName, ignoreCase = true) }
                    if (prof == null) {
                        prof = AthleteProfile(
                            id = "prof_sheets_${sensorName}_${UUID.randomUUID().toString().take(4)}",
                            name = athName,
                            maxHr = 195,
                            restHr = 55,
                            note = "Aus Google Sheets Übersicht"
                        )
                        profiles.add(prof)
                    }
                    // If Drive already provided an explicit sensor mapping for this sensor, keep Drive's choice
                    if (!preferDriveProfiles || mapping[sensorName].isNullOrEmpty()) {
                        mapping[sensorName] = prof.id
                    }
                    athletesSynced++
                }

                if (cur.autoAssignLast3 && profiles.isNotEmpty()) {
                    val lastThree = profiles.takeLast(3)
                    TrackPulseConstants.KNOWN_SENSORS.forEachIndexed { idx, sensor ->
                        if (mapping[sensor].isNullOrEmpty() && idx < lastThree.size) {
                            mapping[sensor] = lastThree[idx].id
                        }
                    }
                }

                // Cloud-First History Merge:
                // 1) Start with existing local history indexed by (sensor + date/time key) to preserve local raw 0x22 samples
                // 2) Replace/add all rows returned by Google Sheets first (strictly ignoring non-sensor info tabs)
                // 3) Keep any local sessions that are NOT in Google Sheets yet (unsynced local workouts)
                val existingByKey = LinkedHashMap<String, HistorySession>()
                cur.history.forEach { h ->
                    val composite = "${h.sensor}|${TrackPulseMath.makeDateTimeKey(h.date, h.time)}"
                    existingByKey.putIfAbsent(composite, h)
                }

                val mergedHistory = mutableListOf<HistorySession>()
                val remoteCompositeKeys = HashSet<String>()
                val refs = cur.sheetsRefs.toMutableMap()
                val incRefs = cur.sheetsIncompleteRefs.toMutableMap()

                data.sessions.forEach { (sensorName, rows) ->
                    if (TrackPulseMath.isNonSensorInfoTab(sensorName)) {
                        refs.remove(sensorName)
                        incRefs.remove(sensorName)
                        return@forEach
                    }
                    val datedRows = rows.filter { TrackPulseMath.isValidGermanDate(it.date) }
                    val isKnownOrMappedSensor = sensorName in TrackPulseConstants.KNOWN_SENSORS ||
                        data.athletes.containsKey(sensorName)
                    if (datedRows.isEmpty() && !isKnownOrMappedSensor) {
                        // Ignore documentation/info tabs such as "Chileaf Synopse"
                        refs.remove(sensorName)
                        incRefs.remove(sensorName)
                        return@forEach
                    }

                    syncedSensorNames.add(sensorName)
                    val completeSet = LinkedHashSet<String>()
                    val incompleteSet = LinkedHashSet<String>()
                    val mappedProf = profiles.find { it.id == mapping[sensorName] }

                    datedRows.forEach { r ->
                        val dateStr = r.date.trim()
                        if (TrackPulseMath.isBeforeSyncStart(dateStr)) {
                            skippedOldRows++
                            return@forEach
                        }
                        val timeStr = r.time.trim().take(5)
                        val key = TrackPulseMath.makeDateTimeKey(dateStr, timeStr)
                        val composite = "$sensorName|$key"
                        val hasSheetHrData = ((r.avgHr ?: 0) > 0) || (r.samplesCount > 0)
                        if (hasSheetHrData) completeSet.add(key) else incompleteSet.add(key)
                        totalRows++
                        remoteCompositeKeys.add(composite)

                        val existing = existingByKey[composite]
                        if (existing != null && !hasSheetHrData && ((existing.avgHr ?: 0) > 0 || existing.samplesCount > 0)) {
                            // Keep richer local 0x22 session rather than overwriting with an empty 0x21 Sheets placeholder
                            mergedHistory.add(existing)
                        } else {
                            mergedHistory.add(
                                HistorySession(
                                    id = existing?.id ?: "gs_${sensorName}_${dateStr}_$timeStr",
                                    sensor = sensorName,
                                    athleteName = mappedProf?.name ?: existing?.athleteName.orEmpty(),
                                    date = dateStr,
                                    time = timeStr,
                                    source = r.source.ifBlank { "Google Sheets" },
                                    title = r.title.ifBlank { if (mappedProf != null) "Einheit – ${mappedProf.name}" else "Einheit" },
                                    duration = r.duration,
                                    distance = r.distance,
                                    avgHr = r.avgHr,
                                    maxHr = r.maxHr,
                                    minHr = r.minHr,
                                    samplesCount = r.samplesCount,
                                    samples = existing?.samples.orEmpty(),
                                    avgCadence = existing?.avgCadence,
                                    maxCadence = existing?.maxCadence,
                                    hrv = existing?.hrv,
                                    notes = r.notes
                                )
                            )
                        }
                    }
                    refs[sensorName] = completeSet.toList()
                    incRefs[sensorName] = incompleteSet.toList()
                }

                // Preserve local unsynced sessions (not yet present in Google Sheets)
                cur.history.forEach { localItem ->
                    val key = TrackPulseMath.makeDateTimeKey(localItem.date, localItem.time)
                    val composite = "${localItem.sensor}|$key"
                    if (composite !in remoteCompositeKeys) {
                        val wasPreviouslyInSheets = localItem.id.startsWith("gs_")
                        if (!wasPreviouslyInSheets &&
                            TrackPulseMath.isValidGermanDate(localItem.date) &&
                            !TrackPulseMath.isNonSensorInfoTab(localItem.sensor)
                        ) {
                            mergedHistory.add(localItem)
                            localUnsyncedCount++
                        }
                    }
                }

                mergedHistory.sortByDescending { TrackPulseMath.parseGermanDateTimeToMs(it.date, it.time) }
                val mergedState = TrackPulseMath.sanitizePersistedState(
                    cur.copy(
                        profiles = profiles,
                        sensorMapping = mapping,
                        history = mergedHistory,
                        sheetsRefs = refs,
                        sheetsIncompleteRefs = incRefs,
                        lastHistorySyncAt = nowStr
                    )
                )
                val histResult = TrackPulseMath.applyHistoricalHrToProfiles(mergedState)
                hrChangedSummaries = histResult.changedSummaries
                histResult.updatedState
            }

            if (triggerAutoDrivePushOnHrChange && hrChangedSummaries.isNotEmpty()) {
                scheduleAutoSaveProfilesToDrive()
            }

            val oldHint = if (skippedOldRows > 0) " ($skippedOldRows vor ${TrackPulseConstants.SYNC_START_DATE} ignoriert)" else ""
            val localHint = if (localUnsyncedCount > 0) " · $localUnsyncedCount lokale neue Einheit(en) behalten" else ""
            val hrHint = if (hrChangedSummaries.isNotEmpty()) " · Historische HF aktualisiert (${hrChangedSummaries.joinToString(", ")})" else ""
            val sensorKeysTxt = syncedSensorNames.joinToString(", ").ifBlank { "keine Sensor-Tabs" }
            _uiState.update {
                it.copy(
                    isSheetsSyncing = false,
                    sheetsSyncBadgeText = "Sheets Sync $nowStr ($totalRows)",
                    sheetsSyncBadgeType = "ok",
                    sheetsSyncFeedback = ExportFeedback(
                        title = "✅ Google Sheets abgeglichen ($nowStr)",
                        detail = "$totalRows Cloud-Einheiten · $athletesSynced Athlet(en) geladen ($sensorKeysTxt)$localHint$hrHint$oldHint."
                    )
                )
            }
            if (!isAuto) showToast("☁️ Google Sheets geladen: $totalRows Einheiten · $athletesSynced Athlet(en)$hrHint")
            SheetsSyncOutcome(athletesSynced = athletesSynced, hrUpdatedProfiles = hrChangedSummaries)
        } catch (e: Exception) {
            val msg = e.message ?: e::class.java.simpleName
            _uiState.update {
                it.copy(
                    isSheetsSyncing = false,
                    sheetsSyncBadgeText = "Sync offline",
                    sheetsSyncBadgeType = "warn",
                    sheetsSyncFeedback = ExportFeedback(
                        isError = true,
                        title = "❌ Sheets-Abruf fehlgeschlagen",
                        detail = msg
                    )
                )
            }
            if (!isAuto) showToast("⚠️ Sheets-Abruf fehlgeschlagen: $msg")
            SheetsSyncOutcome()
        }
    }

    fun sendDirectToGoogleSheets() {
        viewModelScope.launch { sendDirectToGoogleSheetsSuspend() }
    }

    private suspend fun sendDirectToGoogleSheetsSuspend() {
        val st = _uiState.value
        val url = st.persisted.sheetsWebAppUrl.trim()
        if (!url.startsWith("https://script.google.com/")) {
            showToast("⚠️ Bitte zuerst die Google Apps Script Web-App-URL eintragen.")
            _uiState.update {
                it.copy(
                    exportFeedback = ExportFeedback(
                        isWarning = true,
                        title = "Keine gültige Web-App-URL hinterlegt",
                        detail = "Füge oben deine https://script.google.com/macros/s/.../exec URL aus Google Sheets (Erweiterungen → Apps Script → Bereitstellen) ein."
                    )
                )
            }
            return
        }

        val bundle = TrackPulseMath.buildSheetsRowsForSensor(
            state = st.persisted,
            sensorFilter = st.exportSelectedSensor,
            onlyNew = st.exportOnlyNew,
            useFilter = st.qualityFilterEnabled
        )
        val skippedFilterLocal = bundle.skippedDur + bundle.skippedHr
        if (bundle.entries.isEmpty() && st.persisted.deviceInfo.isEmpty()) {
            val detailMsg = if (skippedFilterLocal > 0) {
                "$skippedFilterLocal Einheit(en) wurden wegen der Filterregeln übersprungen (Dauer < 1 Min.: ${bundle.skippedDur} · Ø Puls < 120 BPM: ${bundle.skippedHr})."
            } else {
                "Prüfe die Sensor-Auswahl oder deaktiviere „Nur neue Einheiten exportieren“."
            }
            showToast("⚠️ 0 Einheiten gesendet")
            _uiState.update {
                it.copy(exportFeedback = ExportFeedback(isWarning = true, title = "0 Einheiten zum Senden übrig", detail = detailMsg))
            }
            return
        }

        val bySensor = LinkedHashMap<String, MutableList<List<String>>>()
        val rawArchives = mutableListOf<RawArchivePayload>()
        bundle.entries.forEachIndexed { idx, h ->
            val sName = h.sensor.ifBlank { TrackPulseConstants.KNOWN_SENSORS.first() }
            bySensor.getOrPut(sName) { mutableListOf() }.add(bundle.rows[idx])
            if (h.samples.isNotEmpty()) {
                rawArchives.add(
                    RawArchivePayload(
                        sensor = sName,
                        athlete = TrackPulseMath.getEntryAthleteName(st.persisted, h).ifBlank { "Athlet" },
                        date = h.date,
                        time = h.time,
                        samples = h.samples
                    )
                )
            }
        }

        _uiState.update { it.copy(isDirectSending = true) }
        try {
            val result = sheetsClient.sendToSheets(
                webAppUrl = url,
                bySensor = bySensor,
                rawArchives = rawArchives,
                applyFilters = st.qualityFilterEnabled,
                deviceInfo = st.persisted.deviceInfo
            )
            if (!result.ok) throw IllegalStateException(result.error ?: "Unbekannte Antwort vom Skript")

            updatePersisted { cur ->
                val refs = cur.sheetsRefs.toMutableMap()
                val incRefs = cur.sheetsIncompleteRefs.toMutableMap()
                bySensor.forEach { (sName, rows) ->
                    val set = refs[sName].orEmpty().toMutableSet()
                    val incSet = incRefs[sName].orEmpty().toMutableSet()
                    rows.forEach { r ->
                        val k = TrackPulseMath.makeDateTimeKey(r[0], r[1])
                        set.add(k)
                        incSet.remove(k)
                    }
                    refs[sName] = set.toList()
                    incRefs[sName] = incSet.toList()
                }
                cur.copy(sheetsRefs = refs, sheetsIncompleteRefs = incRefs)
            }

            val totalFilterDur = bundle.skippedDur + result.filteredDuration
            val totalFilterHr = bundle.skippedHr + result.filteredHr
            val totalFiltered = totalFilterDur + totalFilterHr
            val extraParts = buildString {
                if (result.driveFilesCreated > 0) append(" · ${result.driveFilesCreated} CSV-Datei(en) in Google Drive archiviert")
                if (result.deviceUpdated > 0) append(" · Gerätedaten/Akku für ${result.deviceUpdated} Sensor(en) aktualisiert")
                if (totalFiltered > 0) append(" · $totalFiltered durch Filter übersprungen (< 1 Min.: $totalFilterDur, Ø < 120 BPM: $totalFilterHr)")
            }
            showToast("✅ ${result.added} neu · ${result.updated} aktualisiert!")
            _uiState.update {
                it.copy(
                    isDirectSending = false,
                    exportFeedback = ExportFeedback(
                        title = "✅ Direkt-Übertragung erfolgreich!",
                        detail = "${result.added} neu eingetragen · ${result.updated} leere 0x21-Zeilen aktualisiert · ${result.skipped} bereits vollständige übersprungen$extraParts."
                    )
                )
            }
        } catch (e: Exception) {
            showToast("❌ Direkt-Senden fehlgeschlagen: ${e.message}")
            _uiState.update {
                it.copy(
                    isDirectSending = false,
                    exportFeedback = ExportFeedback(
                        isError = true,
                        title = "Fehler bei der Direkt-Übertragung",
                        detail = "${e.message} – Prüfe, ob die Web-App auf „Zugriff: Jeder“ bereitgestellt wurde."
                    )
                )
            }
        }
    }

    fun copyGoogleSheetsTsv() {
        val st = _uiState.value
        val bundle = TrackPulseMath.buildSheetsRowsForSensor(
            state = st.persisted,
            sensorFilter = st.exportSelectedSensor,
            onlyNew = st.exportOnlyNew,
            useFilter = st.qualityFilterEnabled
        )
        if (bundle.rows.isEmpty()) {
            val allBundle = TrackPulseMath.buildSheetsRowsForSensor(
                state = st.persisted,
                sensorFilter = st.exportSelectedSensor,
                onlyNew = false,
                useFilter = st.qualityFilterEnabled
            )
            val sensorLabel = if (st.exportSelectedSensor == "ALL") "Alle Sensoren" else st.exportSelectedSensor
            val detail = if (st.exportOnlyNew && allBundle.rows.isNotEmpty()) {
                "Es gibt zwar ${allBundle.rows.size} gespeicherte Einheit(en), aber alle sind bereits über den Google-Sheets-Abgleich als vorhanden markiert. Entferne das Häkchen bei „Nur neue Einheiten exportieren“."
            } else {
                "Importiere zuerst Einheiten aus dem CL831-Speicher / Log oder speichere eine Stoppuhr-Einheit."
            }
            _uiState.update {
                it.copy(exportFeedback = ExportFeedback(isWarning = true, title = "0 neue Einheiten für $sensorLabel", detail = detail))
            }
            showToast("Keine passenden Einheiten zum Kopieren.")
            return
        }

        val tsv = TrackPulseMath.buildTsv(bundle, st.exportNoHeader)
        val sensorLabel = if (st.exportSelectedSensor == "ALL") "Alle Sensoren" else st.exportSelectedSensor
        val targetCell = if (st.exportNoHeader) "Zelle A12 (oder erste freie Zeile)" else "Zelle A11 (inkl. Kopfzeile)"
        _uiState.update {
            it.copy(
                pendingClipboardText = tsv,
                exportFeedback = ExportFeedback(
                    title = "✅ ${bundle.rows.size} Zeile(n) für $sensorLabel in die Zwischenablage kopiert!",
                    detail = "Öffne deine Google-Tabelle TrackPulseCoach im passenden Sensor-Blatt, tippe auf $targetCell und füge die Daten ein.",
                    previewTsv = tsv
                )
            )
        }
        showToast("✅ ${bundle.rows.size} Zeile(n) kopiert – in Google Sheets ab A12 einfügen!")
    }

    fun exportSensorCsv(allSensors: Boolean) {
        val st = _uiState.value
        val sensor = if (allSensors) "ALL" else st.exportSelectedSensor
        val bundle = TrackPulseMath.buildSheetsRowsForSensor(
            state = st.persisted,
            sensorFilter = sensor,
            onlyNew = st.exportOnlyNew,
            useFilter = st.qualityFilterEnabled
        )
        if (bundle.rows.isEmpty()) {
            showToast("Keine passenden Einheiten für CSV-Export.")
            return
        }
        val csv = TrackPulseMath.buildCsv(bundle)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        _uiState.update {
            it.copy(
                pendingExport = PendingFileExport(
                    suggestedName = "TrackPulseCoach_${sensor}_$today.csv",
                    mimeType = "text/csv",
                    content = csv
                )
            )
        }
    }

    /* =========================================================================
       ATHLETE PROFILES, SENSOR MAPPING & JSON BACKUP
    ========================================================================= */

    fun autoAssignLastThreeAthletes(showFeedback: Boolean) {
        val profiles = _uiState.value.persisted.profiles
        val lastThree = profiles.takeLast(3)
        updatePersisted { p ->
            val nextMap = p.sensorMapping.toMutableMap()
            TrackPulseConstants.KNOWN_SENSORS.forEachIndexed { idx, sensor ->
                if (idx < lastThree.size) nextMap[sensor] = lastThree[idx].id
            }
            TrackPulseMath.applyHistoricalHrToProfiles(p.copy(sensorMapping = nextMap)).updatedState
        }
        refreshActiveAthleteDisplayNames()
        if (lastThree.isNotEmpty()) {
            scheduleAutoSaveProfilesToDrive()
        }
        if (showFeedback) {
            showToast(if (lastThree.isNotEmpty()) "⚡ Letzte ${lastThree.size} Athleten zugeordnet!" else "Bitte zuerst Athleten-Profile anlegen.")
        }
    }

    fun toggleAutoAssignSetting(enabled: Boolean) {
        updatePersisted { it.copy(autoAssignLast3 = enabled) }
    }

    fun setManualSensorMapping(sensor: String, profileId: String) {
        updatePersisted { p ->
            val mapped = p.copy(sensorMapping = p.sensorMapping + (sensor to profileId))
            TrackPulseMath.applyHistoricalHrToProfiles(mapped).updatedState
        }
        refreshActiveAthleteDisplayNames()
        scheduleAutoSaveProfilesToDrive()
        showToast("Zuordnung für $sensor gespeichert – historische HF, Drive & Übersicht werden aktualisiert.")
    }

    fun addAthleteProfile(
        name: String,
        maxHr: Int,
        restHr: Int,
        note: String,
        sex: String,
        weight: Double,
        age: Int
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            showToast("Bitte einen Athleten-Namen eingeben.")
            return
        }
        val newProf = AthleteProfile(
            id = "prof_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
            name = trimmed,
            maxHr = maxHr.coerceIn(120, 230),
            restHr = restHr.coerceIn(30, 110),
            note = note.trim(),
            sex = if (sex == "w") "w" else "m",
            weight = weight.coerceIn(25.0, 200.0),
            age = age.coerceIn(8, 99)
        )
        updatePersisted { p ->
            val updatedProfiles = p.profiles + newProf
            val nextMap = p.sensorMapping.toMutableMap()
            if (p.autoAssignLast3) {
                val lastThree = updatedProfiles.takeLast(3)
                TrackPulseConstants.KNOWN_SENSORS.forEachIndexed { idx, sensor ->
                    if (idx < lastThree.size) nextMap[sensor] = lastThree[idx].id
                }
            }
            p.copy(profiles = updatedProfiles, sensorMapping = nextMap)
        }
        refreshActiveAthleteDisplayNames()
        scheduleAutoSaveProfilesToDrive()
        showToast("👤 Profil \"$trimmed\" gespeichert – Drive-Sync gestartet.")
    }

    fun startEditProfile(id: String?) {
        _uiState.update { it.copy(editingProfileId = id) }
    }

    fun saveProfileFull(
        id: String,
        name: String,
        maxHr: Int,
        restHr: Int,
        note: String,
        sex: String,
        weight: Double,
        age: Int
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            showToast("Bitte einen gültigen Athleten-Namen eingeben.")
            return
        }
        val safeMaxHr = maxHr.coerceIn(120, 230)
        val safeRestHr = restHr.coerceIn(30, 110)
        val safeSex = if (sex == "w") "w" else "m"
        val safeWeight = weight.coerceIn(25.0, 200.0)
        val safeAge = age.coerceIn(8, 99)
        val safeNote = note.trim()

        updatePersisted { p ->
            val oldProf = p.profiles.find { it.id == id }
            val mappedSensors = p.sensorMapping.filterValues { it == id }.keys
            val updatedProfiles = p.profiles.map { prof ->
                if (prof.id == id) {
                    prof.copy(
                        name = trimmed,
                        maxHr = safeMaxHr,
                        restHr = safeRestHr,
                        note = safeNote,
                        sex = safeSex,
                        weight = safeWeight,
                        age = safeAge
                    )
                } else prof
            }
            val updatedHistory = if (oldProf != null && oldProf.name != trimmed) {
                p.history.map { h ->
                    if (h.sensor in mappedSensors || h.athleteName.equals(oldProf.name, ignoreCase = true)) {
                        h.copy(athleteName = trimmed)
                    } else h
                }
            } else p.history

            p.copy(profiles = updatedProfiles, history = updatedHistory)
        }
        _uiState.update { it.copy(editingProfileId = null) }
        refreshActiveAthleteDisplayNames()
        scheduleAutoSaveProfilesToDrive()
        showToast("✏️ $trimmed aktualisiert (Max $safeMaxHr · $safeSex · ${safeWeight.toInt()} kg · $safeAge J.) – Drive-Sync läuft.")
    }

    fun saveProfileBody(id: String, sex: String, weight: Double, age: Int) {
        val existing = _uiState.value.persisted.profiles.find { it.id == id } ?: return
        saveProfileFull(
            id = id,
            name = existing.name,
            maxHr = existing.maxHr,
            restHr = existing.restHr,
            note = existing.note,
            sex = sex,
            weight = weight,
            age = age
        )
    }

    fun deleteAthleteProfile(id: String) {
        updatePersisted { p ->
            p.copy(
                profiles = p.profiles.filterNot { it.id == id },
                sensorMapping = p.sensorMapping.mapValues { (_, v) -> if (v == id) "" else v }
            )
        }
        refreshActiveAthleteDisplayNames()
        scheduleAutoSaveProfilesToDrive()
        showToast("Profil gelöscht – Änderung wird in Drive gespeichert.")
    }

    fun exportJsonBackup() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val content = storage.exportBackupJson(_uiState.value.persisted, stripWebAppUrl = false)
        _uiState.update {
            it.copy(
                pendingExport = PendingFileExport(
                    suggestedName = "TrackPulseCoach_Backup_$today.json",
                    mimeType = "application/json",
                    content = content
                )
            )
        }
    }

    fun importJsonBackupText(rawJson: String) {
        try {
            val restored = storage.parseBackupJson(rawJson, _uiState.value.persisted)
            val cleaned = TrackPulseMath.sanitizePersistedState(restored)
            val hist = TrackPulseMath.applyHistoricalHrToProfiles(cleaned)
            updatePersisted { hist.updatedState }
            if (hist.changedSummaries.isNotEmpty()) scheduleAutoSaveProfilesToDrive()
            showToast("✅ JSON-Backup erfolgreich importiert!")
        } catch (e: Exception) {
            showToast("Ungültige Backup-Datei: ${e.message}")
        }
    }

    fun saveBackupToDrive() {
        val url = _uiState.value.persisted.sheetsWebAppUrl.trim()
        if (!url.startsWith("https://script.google.com/")) {
            showToast("⚠️ Erst die Web-App-URL (mit ?token=) im Tab Historie eintragen.")
            return
        }
        val backupStr = storage.exportBackupJson(_uiState.value.persisted, stripWebAppUrl = true)
        _uiState.update { it.copy(isCloudBackupBusy = true, cloudBackupStatus = "⏳ Speichere Backup in Google Drive…") }
        viewModelScope.launch {
            try {
                val res = sheetsClient.saveBackupToDrive(url, backupStr)
                if (!res.ok) throw IllegalStateException(res.error ?: "Unerwartete Antwort")
                val p = _uiState.value.persisted
                val snap = if (res.snapshotName.isNotBlank()) " + ${res.snapshotName}" else ""
                _uiState.update {
                    it.copy(
                        isCloudBackupBusy = false,
                        cloudBackupStatus = "✅ Gespeichert: ${res.fileName}$snap · ${res.savedAt} · ${p.profiles.size} Profile · ${p.history.size} Einheiten"
                    )
                }
                showToast("☁️ Backup in Google Drive gespeichert.")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCloudBackupBusy = false,
                        cloudBackupStatus = "❌ Speichern fehlgeschlagen: ${e.message}"
                    )
                }
                showToast("❌ Cloud-Backup fehlgeschlagen: ${e.message}")
            }
        }
    }

    fun loadBackupFromDrive() {
        val url = _uiState.value.persisted.sheetsWebAppUrl.trim()
        if (!url.startsWith("https://script.google.com/")) {
            showToast("⚠️ Erst die Web-App-URL (mit ?token=) im Tab Historie eintragen.")
            return
        }
        _uiState.update { it.copy(isCloudBackupBusy = true, cloudBackupStatus = "⏳ Lade Backup aus Google Drive…") }
        viewModelScope.launch {
            try {
                val res = sheetsClient.loadBackupFromDrive(url)
                if (!res.ok) throw IllegalStateException(res.error ?: "Unerwartete Antwort")
                val preview = TrackPulseMath.sanitizePersistedState(
                    storage.parseBackupJson(res.backupJson, PersistedAppState())
                )
                _uiState.update {
                    it.copy(
                        isCloudBackupBusy = false,
                        pendingCloudRestore = PendingCloudRestore(
                            fileName = res.fileName,
                            updatedAt = res.updatedAt,
                            profileCount = preview.profiles.size,
                            historyCount = preview.history.size,
                            backupJson = res.backupJson
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isCloudBackupBusy = false, cloudBackupStatus = "❌ Laden fehlgeschlagen: ${e.message}")
                }
                showToast("❌ Cloud-Backup laden fehlgeschlagen: ${e.message}")
            }
        }
    }

    fun confirmCloudRestore() {
        val pending = _uiState.value.pendingCloudRestore ?: return
        try {
            val restored = storage.parseBackupJson(pending.backupJson, _uiState.value.persisted)
            val cleaned = TrackPulseMath.sanitizePersistedState(restored)
            val hist = TrackPulseMath.applyHistoricalHrToProfiles(cleaned)
            updatePersisted { hist.updatedState }
            if (hist.changedSummaries.isNotEmpty()) scheduleAutoSaveProfilesToDrive()
            _uiState.update {
                it.copy(
                    pendingCloudRestore = null,
                    cloudBackupStatus = "✅ Geladen: ${pending.fileName} · Stand ${pending.updatedAt} · ${pending.profileCount} Profile · ${pending.historyCount} Einheiten"
                )
            }
            showToast("☁️ Backup aus Google Drive geladen.")
        } catch (e: Exception) {
            _uiState.update { it.copy(pendingCloudRestore = null) }
            showToast("❌ Fehler beim Wiederherstellen: ${e.message}")
        }
    }

    fun dismissCloudRestore() {
        _uiState.update {
            it.copy(
                pendingCloudRestore = null,
                cloudBackupStatus = "Laden abgebrochen – lokale Daten unverändert."
            )
        }
    }

    /* =========================================================================
       BLE CALLBACKS
    ========================================================================= */

    override fun onDeviceScanned(device: ScannedBleDevice) {
        _uiState.update { st ->
            val map = st.scannedDevices.associateBy { it.address }.toMutableMap()
            map[device.address] = device
            st.copy(scannedDevices = map.values.sortedByDescending { it.rssi })
        }
    }

    override fun onScanStopped() {
        _uiState.update { it.copy(isBleScanning = false) }
    }

    override fun onLiveConnected(address: String, sensorName: String, devInfo: DeviceInfoRecord) {
        updatePersisted { p ->
            val known = (p.knownBleDevices.filterNot { it.address == address } + KnownBleDevice(address, sensorName)).takeLast(12)
            val prevInfo = p.deviceInfo[sensorName]
            val merged = DeviceInfoRecord(
                model = devInfo.model ?: prevInfo?.model,
                hw = devInfo.hw ?: prevInfo?.hw,
                fw = devInfo.fw ?: prevInfo?.fw,
                sw = devInfo.sw ?: prevInfo?.sw,
                battery = devInfo.battery ?: prevInfo?.battery,
                batteryAt = devInfo.batteryAt ?: prevInfo?.batteryAt
            )
            p.copy(
                deviceInfo = p.deviceInfo + (sensorName to merged),
                knownBleDevices = known
            )
        }
        val mapped = TrackPulseMath.getAthleteForSensor(_uiState.value.persisted, sensorName)
        val newAthlete = ActiveAthlete(
            id = "ble_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
            sensorName = sensorName,
            displayName = mapped?.name ?: sensorName,
            macAddress = address,
            isDemo = false,
            battery = devInfo.battery
        )
        _uiState.update { st ->
            if (st.activeAthletes.any { it.macAddress == address }) st
            else st.copy(activeAthletes = st.activeAthletes + newAthlete)
        }
        syncHrvSensorSelection()
        showToast("🟢 Verbunden mit $sensorName")
    }

    override fun onLiveDisconnected(address: String, sensorName: String) {
        _uiState.update { st ->
            st.copy(activeAthletes = st.activeAthletes.filterNot { it.macAddress == address })
        }
        syncHrvSensorSelection()
        showToast("Verbindung zu $sensorName getrennt.")
    }

    override fun onLiveHeartRate(address: String, sensorName: String, rawPacket: ByteArray) {
        val bpm = TrackPulseMath.parseHeartRateValue(rawPacket)
        recordRr(sensorName, rawPacket)
        if (bpm in 26..239) {
            _uiState.update { st ->
                st.copy(
                    activeAthletes = st.activeAthletes.map { a ->
                        if (a.macAddress != address) a
                        else a.copy(bpm = bpm, hrSamples = (a.hrSamples + bpm).takeLast(7200))
                    }
                )
            }
        }
    }

    override fun onLiveCadence(address: String, sensorName: String, cadenceSpm: Int) {
        _uiState.update { st ->
            st.copy(
                activeAthletes = st.activeAthletes.map { a ->
                    if (a.macAddress != address) a
                    else a.copy(cadence = cadenceSpm, cadSamples = (a.cadSamples + cadenceSpm).takeLast(7200))
                }
            )
        }
    }

    override fun onLiveBattery(address: String, sensorName: String, batteryPct: Int) {
        _uiState.update { st ->
            st.copy(
                activeAthletes = st.activeAthletes.map { a ->
                    if (a.macAddress != address) a else a.copy(battery = batteryPct)
                }
            )
        }
    }

    override fun onLiveLog(message: String) {
        appendCl831Log(message)
    }

    override fun onGattConnected(
        address: String,
        sensorName: String,
        report: String,
        devInfo: DeviceInfoRecord,
        hasChileaf: Boolean
    ) {
        updatePersisted { p ->
            val prevInfo = p.deviceInfo[sensorName]
            val merged = DeviceInfoRecord(
                model = devInfo.model ?: prevInfo?.model,
                hw = devInfo.hw ?: prevInfo?.hw,
                fw = devInfo.fw ?: prevInfo?.fw,
                sw = devInfo.sw ?: prevInfo?.sw,
                battery = devInfo.battery ?: prevInfo?.battery,
                batteryAt = devInfo.batteryAt ?: prevInfo?.batteryAt
            )
            p.copy(deviceInfo = p.deviceInfo + (sensorName to merged))
        }
        _uiState.update {
            it.copy(
                gatt = it.gatt.copy(
                    connectedDeviceName = sensorName,
                    connectedDeviceAddress = address,
                    reportText = report,
                    statusText = "Verbunden mit $sensorName" + if (hasChileaf) " (Chileaf aae28f00 aktiv)." else " (kein Chileaf-Dienst)."
                )
            )
        }
        val pending = pendingGattAction
        pendingGattAction = null
        if (pending != null && hasChileaf) {
            pending.invoke()
        }
    }

    override fun onGattDisconnected(sensorName: String?) {
        _uiState.update {
            it.copy(
                gatt = it.gatt.copy(
                    connectedDeviceName = null,
                    connectedDeviceAddress = null,
                    statusText = "Verbindung getrennt."
                )
            )
        }
    }

    override fun onGattChileafNotify(bytes: ByteArray) {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF) return
        val cmd = bytes[2].toInt() and 0xFF

        if (cmd == 0x15 && _uiState.value.gatt.filter0x15) {
            _uiState.update {
                it.copy(gatt = it.gatt.copy(heartbeatFilteredCount = it.gatt.heartbeatFilteredCount + 1))
            }
            return
        }

        val hexStr = TrackPulseMath.bytesToHex(bytes)
        val isEnd = bytes.size == 8 && (bytes[3].toInt() and 0xFF) == 0xFF && (bytes[4].toInt() and 0xFF) == 0xFF
        val cmdHex = cmd.toString(16).padStart(2, '0')
        appendCl831Log(
            "RX (aae28f01): $hexStr | cmd=0x$cmdHex" +
                (if (isEnd) " [END]" else "") +
                (if (cmd == 0x24) " [RR/HRV-Antwort, Rohframe]" else "")
        )

        when (cmd) {
            0x16 -> {
                val parsed = TrackPulseMath.parse0x16Records(bytes)
                if (parsed.isNotEmpty()) {
                    _uiState.update { st ->
                        val merged = (st.gatt.days16 + parsed).associateBy { it.tsSec }.values.sortedByDescending { it.tsSec }
                        st.copy(gatt = st.gatt.copy(days16 = merged))
                    }
                }
            }
            0x21 -> if (!isEnd) {
                val found = TrackPulseMath.parse0x21FrameTimestamps(bytes).filterNot { TrackPulseMath.isBeforeSyncStart(it.dateStr) }
                if (found.isNotEmpty()) {
                    _uiState.update { st ->
                        val merged = (st.gatt.foundTimestamps + found).associateBy { it.tsSec }.values.sortedByDescending { it.tsSec }
                        st.copy(gatt = st.gatt.copy(foundTimestamps = merged))
                    }
                }
            }
            0x22 -> {
                val buf = pending0x22Samples
                if (buf != null) {
                    buf.addAll(TrackPulseMath.parseCl831Frame0x22Bytes(bytes))
                }
            }
            0x23 -> {
                val def = pending0x22Deferred
                val buf = pending0x22Samples
                if (def != null && buf != null) {
                    def.complete(buf.toList())
                }
            }
        }
    }

    override fun onGattLog(message: String) {
        appendCl831Log(message)
    }

    private fun recordRr(sensorName: String, packet: ByteArray) {
        if (packet.isEmpty()) return
        val st = rrStore.getOrPut(sensorName) { RrSensorData() }
        val fk = "0x" + (packet[0].toInt() and 0xFF).toString(16).padStart(2, '0')
        st.flags[fk] = (st.flags[fk] ?: 0) + 1
        if (st.rawSamples.size < 5) st.rawSamples.add(TrackPulseMath.bytesToHex(packet))
        val now = System.currentTimeMillis()
        for (rr in TrackPulseMath.parseRrMs(packet)) {
            val ok = TrackPulseMath.isValidRr(rr, st.prevRaw)
            st.prevRaw = rr
            if (ok) {
                st.rows.add(now to rr)
                if (st.rows.size > 50000) st.rows.removeAt(0)
            }
            if (hrvTargetSensor == sensorName) {
                if (ok) hrvRrBuffer.add(rr) else hrvRejectedCount++
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        bleManager.releaseAll()
    }
}
