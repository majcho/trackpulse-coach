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

    // BLE Scan Dialog
    val isBleScanDialogOpen: Boolean = false,
    val isBleScanning: Boolean = false,
    val bleScanPurpose: BleScanPurpose = BleScanPurpose.LIVE_CONNECT,
    val scannedDevices: List<ScannedBleDevice> = emptyList(),

    // One-shot UI events
    val toastMessage: String? = null,
    val pendingExport: PendingFileExport? = null,
    val pendingClipboardText: String? = null
) {
    val isSunlight: Boolean get() = persisted.theme == "sunlight"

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
