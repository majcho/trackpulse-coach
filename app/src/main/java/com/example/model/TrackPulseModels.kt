package com.example.model

import kotlinx.serialization.Serializable

object TrackPulseConstants {
    val KNOWN_SENSORS = listOf("sPulse06261847", "sPulse06260291", "sPulse06261825")
    const val DEFAULT_DRIVE_FOLDER_ID = "1EQ_1u6Z9udW73ZvBPJ-RAxGy6YBObHxy"
    const val DEFAULT_DRIVE_FOLDER_URL = "https://drive.google.com/drive/folders/1EQ_1u6Z9udW73ZvBPJ-RAxGy6YBObHxy"
    const val PROFILES_DRIVE_FILENAME = "trackpulse_profiles.json"

    const val MIN_SESSION_DURATION_SEC = 60
    const val MIN_SESSION_AVG_HR_BPM = 120
    const val SYNC_START_DATE = "03.12.2026"
    const val HRV_DURATION_SEC = 120
    const val MAX_ACTIVE_ATHLETES = 10
    const val MAX_RECENT_INTERVAL_PROGRAMS = 20
    val DEFAULT_TARGET_COLUMNS = listOf("", "", "")

    val DEFAULT_INTERVAL_PROGRAMS: List<SavedIntervalProgram> = listOf(
        SavedIntervalProgram(
            id = "preset_5x1000",
            name = "5×1000m",
            distanceUnit = IntervalUnit.M,
            trabPauseUnit = IntervalUnit.M,
            targetColumns = DEFAULT_TARGET_COLUMNS,
            steps = (1..5).map { idx ->
                IntervalStep(
                    id = "def_5x1000_$idx",
                    distanceM = "1000",
                    trabPauseM = "400",
                    targetPace = if (idx == 1) "3:50" else "",
                    targetValues = listOf(if (idx == 1) "3:50" else "", "", ""),
                    distanceUnit = IntervalUnit.M,
                    trabPauseUnit = IntervalUnit.M
                )
            }
        ),
        SavedIntervalProgram(
            id = "preset_pyramid_400_800",
            name = "Pyramide 400–800",
            distanceUnit = IntervalUnit.M,
            trabPauseUnit = IntervalUnit.M,
            targetColumns = DEFAULT_TARGET_COLUMNS,
            steps = listOf(
                IntervalStep("def_pyr_1", "400", "200", "80s", listOf("80s", "", ""), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("def_pyr_2", "600", "200", "", listOf("", "", ""), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("def_pyr_3", "800", "400", "2:50", listOf("2:50", "", ""), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("def_pyr_4", "600", "200", "", listOf("", "", ""), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("def_pyr_5", "400", "200", "", listOf("", "", ""), IntervalUnit.M, IntervalUnit.M)
            )
        ),
        SavedIntervalProgram(
            id = "preset_4x400",
            name = "4×400m",
            distanceUnit = IntervalUnit.M,
            trabPauseUnit = IntervalUnit.M,
            targetColumns = DEFAULT_TARGET_COLUMNS,
            steps = (1..4).map { idx ->
                IntervalStep(
                    id = "def_4x400_$idx",
                    distanceM = "400",
                    trabPauseM = "200",
                    targetPace = if (idx == 1) "75s" else "",
                    targetValues = listOf(if (idx == 1) "75s" else "", "", ""),
                    distanceUnit = IntervalUnit.M,
                    trabPauseUnit = IntervalUnit.M
                )
            }
        ),
        SavedIntervalProgram(
            id = "preset_6x90s",
            name = "6×90sec",
            distanceUnit = IntervalUnit.SEC,
            trabPauseUnit = IntervalUnit.SEC,
            targetColumns = DEFAULT_TARGET_COLUMNS,
            steps = (1..6).map { idx ->
                IntervalStep(
                    id = "def_6x90s_$idx",
                    distanceM = "90",
                    trabPauseM = "60",
                    targetPace = if (idx == 1) "400m" else "",
                    targetValues = listOf(if (idx == 1) "400m" else "", "", ""),
                    distanceUnit = IntervalUnit.SEC,
                    trabPauseUnit = IntervalUnit.SEC
                )
            }
        )
    )

    const val UUID_HR_SERVICE = "0000180d-0000-1000-8000-00805f9b34fb"
    const val UUID_HR_CHAR = "00002a37-0000-1000-8000-00805f9b34fb"
    const val UUID_RSC_SERVICE = "00001814-0000-1000-8000-00805f9b34fb"
    const val UUID_RSC_CHAR = "00002a53-0000-1000-8000-00805f9b34fb"
    const val UUID_BAT_SERVICE = "0000180f-0000-1000-8000-00805f9b34fb"
    const val UUID_BAT_CHAR = "00002a19-0000-1000-8000-00805f9b34fb"
    const val UUID_DEVINFO_SERVICE = "0000180a-0000-1000-8000-00805f9b34fb"
    const val UUID_DEVINFO_MODEL = "00002a24-0000-1000-8000-00805f9b34fb"
    const val UUID_DEVINFO_HW = "00002a27-0000-1000-8000-00805f9b34fb"
    const val UUID_DEVINFO_FW = "00002a26-0000-1000-8000-00805f9b34fb"
    const val UUID_DEVINFO_SW = "00002a28-0000-1000-8000-00805f9b34fb"
    const val UUID_CCCD = "00002902-0000-1000-8000-00805f9b34fb"

    const val UUID_CHILEAF_SERVICE = "aae28f00-71b5-42a1-8c3c-f9cf6ac969d0"
    const val UUID_CHILEAF_TX = "aae28f01-71b5-42a1-8c3c-f9cf6ac969d0"
    const val UUID_CHILEAF_RX = "aae28f02-71b5-42a1-8c3c-f9cf6ac969d0"
    const val UUID_CHILEAF_OPT1 = "aae21541-71b5-42a1-8c3c-f9cf6ac969d0"
    const val UUID_CHILEAF_OPT2 = "aae21542-71b5-42a1-8c3c-f9cf6ac969d0"
}

@Serializable
data class AthleteProfile(
    val id: String,
    val name: String,
    val maxHr: Int = 195,
    val restHr: Int = 55,
    val note: String = "",
    val sex: String = "m",
    val weight: Double = 70.0,
    val age: Int = 25
)

@Serializable
data class SensorAthleteRule(
    val sensor: String,
    val fromDate: String,
    val athleteName: String
)

@Serializable
data class DriveProfilesPayload(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val folderId: String = TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID,
    val profiles: List<AthleteProfile> = emptyList(),
    val sensorMapping: Map<String, String> = emptyMap(),
    val athletesBySensor: Map<String, String> = emptyMap(),
    val athleteReassignmentRules: List<SensorAthleteRule> = emptyList(),
    val sessionAthleteOverrides: Map<String, String> = emptyMap()
)

@Serializable
data class HrvSummary(
    val rmssd: Double,
    val sdnn: Double,
    val pnn50: Double,
    val count: Int,
    val rejected: Int
)

@Serializable
data class HistorySession(
    val id: String,
    val sensor: String,
    val athleteName: String = "",
    val date: String = "",
    val time: String = "",
    val source: String = "",
    val title: String = "",
    val duration: String = "",
    val distance: Int? = null,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    val minHr: Int? = null,
    val samplesCount: Int = 0,
    val samples: List<Int> = emptyList(),
    val avgCadence: Int? = null,
    val maxCadence: Int? = null,
    val hrv: HrvSummary? = null,
    val notes: String = ""
)

@Serializable
data class DeviceInfoRecord(
    val model: String? = null,
    val hw: String? = null,
    val fw: String? = null,
    val sw: String? = null,
    val battery: Int? = null,
    val batteryAt: String? = null
)

@Serializable
data class KnownBleDevice(
    val address: String,
    val name: String
)

@Serializable
data class PersistedAppState(
    val theme: String = "dark",
    val profiles: List<AthleteProfile> = emptyList(),
    val sensorMapping: Map<String, String> = TrackPulseConstants.KNOWN_SENSORS.associateWith { "" },
    val autoAssignLast3: Boolean = true,
    val history: List<HistorySession> = emptyList(),
    val sheetsRefs: Map<String, List<String>> = TrackPulseConstants.KNOWN_SENSORS.associateWith { emptyList() },
    val sheetsIncompleteRefs: Map<String, List<String>> = TrackPulseConstants.KNOWN_SENSORS.associateWith { emptyList() },
    val sheetsWebAppUrl: String = "",
    val driveFolderId: String = TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID,
    val pendingProfileSync: Boolean = false,
    val lastProfilesSyncAt: String = "",
    val lastHistorySyncAt: String = "",
    val deviceInfo: Map<String, DeviceInfoRecord> = emptyMap(),
    val knownBleDevices: List<KnownBleDevice> = emptyList(),
    val selectedBleSensorName: String = "",
    val selectedBleSensorAddress: String = "",
    val recentIntervalPrograms: List<SavedIntervalProgram> = TrackPulseConstants.DEFAULT_INTERVAL_PROGRAMS,
    val athleteReassignmentRules: List<SensorAthleteRule> = emptyList(),
    val sessionAthleteOverrides: Map<String, String> = emptyMap()
)

enum class AppTab { LIVE, HISTORY, PROFILES }

enum class StartMode(val label: String) {
    MASS("Massenstart"),
    INDIVIDUAL("Einzelstart")
}

@Serializable
enum class IntervalUnit(val label: String) {
    M("m"),
    SEC("sec")
}

@Serializable
data class IntervalStep(
    val id: String,
    val distanceM: String = "400",
    val trabPauseM: String = "200",
    val targetPace: String = "",
    val targetValues: List<String> = emptyList(),
    val distanceUnit: IntervalUnit = IntervalUnit.M,
    val trabPauseUnit: IntervalUnit = IntervalUnit.M
) {
    fun normalizedTargets(columnCount: Int): List<String> {
        val count = columnCount.coerceAtLeast(1)
        val base = if (targetValues.isNotEmpty()) {
            targetValues
        } else if (targetPace.isNotBlank()) {
            listOf(targetPace)
        } else {
            emptyList()
        }
        return List(count) { idx -> base.getOrElse(idx) { "" } }
    }
}

@Serializable
data class SavedIntervalProgram(
    val id: String,
    val name: String,
    val steps: List<IntervalStep>,
    val distanceUnit: IntervalUnit = IntervalUnit.M,
    val trabPauseUnit: IntervalUnit = IntervalUnit.M,
    val targetColumns: List<String> = TrackPulseConstants.DEFAULT_TARGET_COLUMNS,
    val savedAt: String = ""
)

enum class IntervalPreset(val label: String) {
    FIVE_X_1000("5×1000m"),
    PYRAMID_400_800("Pyramide 400–800"),
    FOUR_X_400("4×400m")
}

data class StopwatchRunnerState(
    val running: Boolean = false,
    val runStartElapsedRealtimeMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val splits: List<Long> = emptyList(),
    val lastSplitBpm: Int? = null
)

data class CustomDistanceSlot(
    val id: String,
    val label: String,
    val distanceText: String = "400"
)

enum class HrZone(val label: String) {
    Z1("Z1"), Z2("Z2"), Z3("Z3"), Z4("Z4"), Z5("Z5")
}

data class ActiveAthlete(
    val id: String,
    val sensorName: String,
    val displayName: String,
    val macAddress: String? = null,
    val isDemo: Boolean = false,
    val bpm: Int = 0,
    val battery: Int? = null,
    val hrSamples: List<Int> = emptyList(),
    val running: Boolean = false,
    val runStartElapsedRealtimeMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val splits: List<Long> = emptyList(),
    val cadence: Int = 0,
    val cadSamples: List<Int> = emptyList()
)

data class StopwatchState(
    val running: Boolean = false,
    val startElapsedRealtimeMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val statusText: String = "BEREIT",
    val startMode: StartMode = StartMode.MASS,
    val totalDistance: Int = 400,
    val selectedAthleteKey: String? = null,
    val runnerStates: Map<String, StopwatchRunnerState> = emptyMap(),
    val individualDistances: Map<String, String> = emptyMap(),
    val extraDistanceSlots: List<CustomDistanceSlot> = emptyList(),
    val distanceUnit: IntervalUnit = IntervalUnit.M,
    val trabPauseUnit: IntervalUnit = IntervalUnit.M,
    val activeProgramId: String? = "preset_5x1000",
    val targetColumns: List<String> = TrackPulseConstants.DEFAULT_TARGET_COLUMNS,
    val intervalSteps: List<IntervalStep> = listOf(
        IntervalStep(id = "step_1", distanceM = "1000", trabPauseM = "400", targetPace = "3:50", targetValues = listOf("3:50", "", "")),
        IntervalStep(id = "step_2", distanceM = "1000", trabPauseM = "400", targetPace = "", targetValues = listOf("", "", "")),
        IntervalStep(id = "step_3", distanceM = "1000", trabPauseM = "400", targetPace = "", targetValues = listOf("", "", ""))
    )
) {
    val totalIntervalDistanceM: Int
        get() = intervalSteps.sumOf {
            if (it.distanceUnit == IntervalUnit.M) it.distanceM.toIntOrNull() ?: 0 else 0
        }

    val totalIntervalRunValue: Int
        get() = intervalSteps.sumOf { it.distanceM.toIntOrNull() ?: 0 }

    val totalTrabPauseValue: Int
        get() = intervalSteps.sumOf { it.trabPauseM.toIntOrNull() ?: 0 }
}

data class HrvMeasurementResult(
    val sensor: String,
    val rmssd: Double,
    val sdnn: Double,
    val pnn50: Double,
    val restHr: Int,
    val count: Int,
    val rejected: Int,
    val durationSec: Int
)

data class HrvUiState(
    val selectedSensor: String = "",
    val isMeasuring: Boolean = false,
    val remainingSec: Int = TrackPulseConstants.HRV_DURATION_SEC,
    val validCount: Int = 0,
    val rejectedCount: Int = 0,
    val lastRrMs: Int? = null,
    val liveMessage: String = "",
    val result: HrvMeasurementResult? = null,
    val warningMessage: String? = null,
    val savedSuccessMessage: String? = null
)

data class Cl831TimestampItem(
    val tsSec: Long,
    val hexTs: String,
    val dateStr: String,
    val timeStr: String,
    val key: String,
    val samples: List<Int> = emptyList()
)

data class Cl831DayRecord(
    val tsSec: Long,
    val dateStr: String,
    val timeStr: String,
    val steps: Int,
    val kcal: Double
)

data class ScannedBleDevice(
    val address: String,
    val name: String,
    val rssi: Int
)

enum class BleScanPurpose { LIVE_CONNECT, GATT_DIAGNOSTIC }

data class GattModalState(
    val isOpen: Boolean = false,
    val isAutoConnecting: Boolean = false,
    val extraServiceUuid: String = "",
    val connectedDeviceName: String? = null,
    val connectedDeviceAddress: String? = null,
    val statusText: String = "Bereit – verbindet automatisch mit dem auf der Eingangsseite gewählten BLE-Sensor.",
    val reportText: String = "",
    val logLines: List<String> = emptyList(),
    val filter0x15: Boolean = true,
    val heartbeatFilteredCount: Int = 0,
    val days16: List<Cl831DayRecord> = emptyList(),
    val foundTimestamps: List<Cl831TimestampItem> = emptyList(),
    val batchRunning: Boolean = false,
    val batchProgressPct: Int = 0,
    val batchProgressText: String = ""
)

data class PastedLogAnalysis(
    val sensor: String,
    val items: List<Cl831TimestampItem>,
    val days16: List<Cl831DayRecord>
)

data class ExportFeedback(
    val isError: Boolean = false,
    val isWarning: Boolean = false,
    val title: String,
    val detail: String,
    val previewTsv: String? = null
)

data class RrSensorData(
    val rows: MutableList<Pair<Long, Int>> = mutableListOf(),
    val flags: MutableMap<String, Int> = mutableMapOf(),
    val rawSamples: MutableList<String> = mutableListOf(),
    var prevRaw: Int = 0
)
