package com.example.viewmodel

import com.example.model.ActiveAthlete
import com.example.model.AppTab
import com.example.model.BleScanPurpose
import com.example.model.ExportFeedback
import com.example.model.GattModalState
import com.example.model.HrvUiState
import com.example.model.PastedLogAnalysis
import com.example.model.PersistedAppState
import com.example.model.ScannedBleDevice
import com.example.model.StopwatchState
import com.example.model.TrackPulseConstants

data class PendingFileExport(
    val suggestedName: String,
    val mimeType: String,
    val content: String
)

enum class ProfileSyncStatus {
    IDLE,
    LOADING,
    SAVING,
    SYNCED,
    PENDING,
    ERROR
}

data class PendingCloudRestore(
    val fileName: String,
    val updatedAt: String,
    val profileCount: Int,
    val historyCount: Int,
    val backupJson: String
)

data class TrackPulseUiState(
    val persisted: PersistedAppState = PersistedAppState(),
    val activeTab: AppTab = AppTab.LIVE,
    val activeAthletes: List<ActiveAthlete> = emptyList(),
    val demoModeActive: Boolean = false,
    val stopwatch: StopwatchState = StopwatchState(),
    val sessionTitleInput: String = "",
    val customDistanceInput: String = "400",
    val hrv: HrvUiState = HrvUiState(),

    // Global startup & Sheets sync indicator
    val startupSyncRunning: Boolean = false,
    val startupSyncBannerText: String = "",
    val sheetsSyncBadgeText: String = "Sheets: bereit",
    val sheetsSyncBadgeType: String = "neutral", // neutral, ok, warn
    val sheetsSyncFeedback: ExportFeedback? = null,
    val isSheetsSyncing: Boolean = false,
    val isDirectSending: Boolean = false,

    // History tab controls
    val qualityFilterEnabled: Boolean = true,
    val sheetsSyncSelectedSensor: String = TrackPulseConstants.KNOWN_SENSORS.first(),
    val sheetsPasteInput: String = "",
    val logPasteSelectedSensor: String = TrackPulseConstants.KNOWN_SENSORS.first(),
    val logPasteInput: String = "",
    val pastedLogAnalysis: PastedLogAnalysis? = null,
    val exportSelectedSensor: String = "ALL",
    val exportNoHeader: Boolean = true,
    val exportOnlyNew: Boolean = true,
    val exportFeedback: ExportFeedback? = null,
    val reassignFeedback: ExportFeedback? = null,
    val historyFilterSensor: String = "ALL",

    // Profiles tab controls & Drive auto-sync
    val editingProfileId: String? = null,
    val profileSyncStatus: ProfileSyncStatus = ProfileSyncStatus.IDLE,
    val profileSyncMessage: String = "",
    val profileSyncUsedFallback: Boolean = false,
    val cloudBackupStatus: String = "",
    val isCloudBackupBusy: Boolean = false,
    val pendingCloudRestore: PendingCloudRestore? = null,

    // GATT & CL831 Modal
    val gatt: GattModalState = GattModalState(),

    // BLE Scan Dialog & inline connection status hint
    val isBleScanDialogOpen: Boolean = false,
    val isBleScanning: Boolean = false,
    val bleScanPurpose: BleScanPurpose = BleScanPurpose.LIVE_CONNECT,
    val scannedDevices: List<ScannedBleDevice> = emptyList(),
    val bleConnectionHint: String = "",
    val bleConnectionHintTone: String = "neutral", // neutral, info, ok, warn

    // One-shot UI events
    val toastMessage: String? = null,
    val pendingExport: PendingFileExport? = null,
    val pendingClipboardText: String? = null
) {
    val isSunlight: Boolean get() = persisted.theme == "sunlight"

    val activeTargetBleDevice: com.example.model.KnownBleDevice?
        get() {
            val savedName = persisted.selectedBleSensorName.trim()
            if (savedName.isNotEmpty()) {
                val resolvedAddr = persisted.selectedBleSensorAddress.trim().ifEmpty {
                    activeAthletes.firstOrNull { it.sensorName.equals(savedName, ignoreCase = true) }?.macAddress
                        ?: persisted.knownBleDevices.lastOrNull { it.name.equals(savedName, ignoreCase = true) }?.address
                        ?: ""
                }
                return com.example.model.KnownBleDevice(address = resolvedAddr, name = savedName)
            }
            val live = activeAthletes.lastOrNull { !it.isDemo && it.sensorName.isNotBlank() }
            if (live != null) {
                return com.example.model.KnownBleDevice(address = live.macAddress.orEmpty(), name = live.sensorName)
            }
            val known = persisted.knownBleDevices.lastOrNull { it.name.isNotBlank() }
            if (known != null) return known
            return null
        }

    val stopwatchAthletes: List<StopwatchAthleteItem>
        get() {
            val out = mutableListOf<StopwatchAthleteItem>()
            val matchedProfileIds = mutableSetOf<String>()

            // 1. Connected live athletes first (with live BLE heart rate)
            activeAthletes.forEach { a ->
                val prof = com.example.domain.TrackPulseMath.getAthleteForSensor(persisted, a.sensorName)
                val fullName = prof?.name ?: a.displayName
                val firstName = fullName.trim().substringBefore(" ").ifBlank { fullName }
                val key = prof?.id ?: a.id
                if (prof != null) matchedProfileIds.add(prof.id)
                out.add(
                    StopwatchAthleteItem(
                        key = key,
                        firstName = firstName,
                        fullName = fullName,
                        sensorName = a.sensorName,
                        activeAthleteId = a.id,
                        profileId = prof?.id,
                        liveBpm = a.bpm,
                        maxHr = prof?.maxHr ?: 195,
                        isLiveConnected = true
                    )
                )
            }

            // 2. Saved athlete profiles not yet live-connected (so stopwatch works immediately on track)
            persisted.profiles.forEach { prof ->
                if (prof.id !in matchedProfileIds) {
                    val assignedSensor = persisted.sensorMapping.entries
                        .firstOrNull { it.value == prof.id }?.key.orEmpty()
                    val firstName = prof.name.trim().substringBefore(" ").ifBlank { prof.name }
                    out.add(
                        StopwatchAthleteItem(
                            key = prof.id,
                            firstName = firstName,
                            fullName = prof.name,
                            sensorName = assignedSensor,
                            activeAthleteId = null,
                            profileId = prof.id,
                            liveBpm = 0,
                            maxHr = prof.maxHr,
                            isLiveConnected = false
                        )
                    )
                }
            }
            return out
        }

    val allKnownSensors: List<String>
        get() {
            val set = LinkedHashSet<String>()
            set.addAll(TrackPulseConstants.KNOWN_SENSORS)
            persisted.history.forEach {
                if (it.sensor.isNotBlank() && !com.example.domain.TrackPulseMath.isNonSensorInfoTab(it.sensor)) {
                    set.add(it.sensor)
                }
            }
            activeAthletes.forEach { if (it.sensorName.isNotBlank()) set.add(it.sensorName) }
            gatt.connectedDeviceName?.let { if (it.isNotBlank()) set.add(it) }
            persisted.sheetsRefs.keys.forEach {
                if (it.isNotBlank() && !com.example.domain.TrackPulseMath.isNonSensorInfoTab(it)) {
                    set.add(it)
                }
            }
            return set.toList()
        }
}

data class StopwatchAthleteItem(
    val key: String,
    val firstName: String,
    val fullName: String,
    val sensorName: String,
    val activeAthleteId: String?,
    val profileId: String?,
    val liveBpm: Int,
    val maxHr: Int,
    val isLiveConnected: Boolean
)
