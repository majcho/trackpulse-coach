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
import com.example.model.CustomDistanceSlot
import com.example.model.DeviceInfoRecord
import com.example.model.ExportFeedback
import com.example.model.HistorySession
import com.example.model.HrvSummary
import com.example.model.IntervalPreset
import com.example.model.IntervalStep
import com.example.model.IntervalUnit
import com.example.model.KnownBleDevice
import com.example.model.PastedLogAnalysis
import com.example.model.PersistedAppState
import com.example.model.RrSensorData
import com.example.model.SavedIntervalProgram
import com.example.model.ScannedBleDevice
import com.example.model.SensorAthleteRule
import com.example.model.StartMode
import com.example.model.StopwatchRunnerState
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
    private var gattAutoConnectJob: Job? = null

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
        val initialSensor = loaded.selectedBleSensorName.trim()
            .ifEmpty { loaded.knownBleDevices.lastOrNull()?.name.orEmpty() }
            .ifEmpty { TrackPulseConstants.KNOWN_SENSORS.first() }
        val firstProg = loaded.recentIntervalPrograms.firstOrNull()
        _uiState.update {
            val initSw = if (firstProg != null) {
                val cols = firstProg.targetColumns.takeIf { c -> c.isNotEmpty() } ?: TrackPulseConstants.DEFAULT_TARGET_COLUMNS
                val normSteps = firstProg.steps.map { s ->
                    val vals = s.normalizedTargets(cols.size)
                    s.copy(
                        targetPace = vals.firstOrNull().orEmpty(),
                        targetValues = vals,
                        distanceUnit = firstProg.distanceUnit,
                        trabPauseUnit = firstProg.trabPauseUnit
                    )
                }
                val totalM = normSteps.sumOf { s ->
                    if (s.distanceUnit == IntervalUnit.M) s.distanceM.toIntOrNull() ?: 0 else 0
                }
                it.stopwatch.copy(
                    distanceUnit = firstProg.distanceUnit,
                    trabPauseUnit = firstProg.trabPauseUnit,
                    activeProgramId = firstProg.id,
                    targetColumns = cols,
                    intervalSteps = normSteps,
                    totalDistance = if (totalM > 0) totalM else it.stopwatch.totalDistance
                )
            } else it.stopwatch
            it.copy(
                persisted = loaded,
                stopwatch = initSw,
                sheetsSyncSelectedSensor = initialSensor,
                logPasteSelectedSensor = initialSensor,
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
       400M STOPWATCH, INTERVAL PROGRAM & LIVE ATHLETES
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

    fun setIndividualDistance(athleteKey: String, rawText: String) {
        val cleaned = rawText.filter { it.isDigit() }.take(5)
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    individualDistances = st.stopwatch.individualDistances + (athleteKey to cleaned)
                )
            )
        }
    }

    fun addExtraDistanceSlot() {
        _uiState.update { st ->
            val nextIdx = st.stopwatch.extraDistanceSlots.size + 1
            val slot = CustomDistanceSlot(
                id = "slot_${System.currentTimeMillis()}_$nextIdx",
                label = "Distanz $nextIdx",
                distanceText = "400"
            )
            st.copy(
                stopwatch = st.stopwatch.copy(
                    extraDistanceSlots = st.stopwatch.extraDistanceSlots + slot
                )
            )
        }
    }

    fun updateExtraDistanceSlot(slotId: String, label: String, distanceText: String) {
        val digits = distanceText.filter { it.isDigit() }.take(5)
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    extraDistanceSlots = st.stopwatch.extraDistanceSlots.map { slot ->
                        if (slot.id == slotId) slot.copy(label = label, distanceText = digits) else slot
                    }
                )
            )
        }
    }

    fun removeExtraDistanceSlot(slotId: String) {
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    extraDistanceSlots = st.stopwatch.extraDistanceSlots.filterNot { it.id == slotId }
                )
            )
        }
    }

    fun setIntervalDistanceUnit(unit: IntervalUnit) {
        _uiState.update { st ->
            val updated = st.stopwatch.intervalSteps.map { it.copy(distanceUnit = unit) }
            val totalM = if (unit == IntervalUnit.M) updated.sumOf { it.distanceM.toIntOrNull() ?: 0 } else 0
            st.copy(
                stopwatch = st.stopwatch.copy(
                    distanceUnit = unit,
                    activeProgramId = null,
                    intervalSteps = updated,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
    }

    fun setIntervalTrabPauseUnit(unit: IntervalUnit) {
        _uiState.update { st ->
            val updated = st.stopwatch.intervalSteps.map { it.copy(trabPauseUnit = unit) }
            st.copy(
                stopwatch = st.stopwatch.copy(
                    trabPauseUnit = unit,
                    activeProgramId = null,
                    intervalSteps = updated
                )
            )
        }
    }

    fun selectSavedIntervalProgram(program: SavedIntervalProgram) {
        val ts = System.currentTimeMillis()
        val cols = program.targetColumns.takeIf { it.isNotEmpty() } ?: TrackPulseConstants.DEFAULT_TARGET_COLUMNS
        val copiedSteps = program.steps.mapIndexed { idx, s ->
            val vals = s.normalizedTargets(cols.size)
            s.copy(
                id = "step_${ts}_$idx",
                targetPace = vals.firstOrNull().orEmpty(),
                targetValues = vals,
                distanceUnit = program.distanceUnit,
                trabPauseUnit = program.trabPauseUnit
            )
        }
        val totalM = if (program.distanceUnit == IntervalUnit.M) {
            copiedSteps.sumOf { it.distanceM.toIntOrNull() ?: 0 }
        } else 0
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    distanceUnit = program.distanceUnit,
                    trabPauseUnit = program.trabPauseUnit,
                    activeProgramId = program.id,
                    targetColumns = cols,
                    intervalSteps = copiedSteps,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
        showToast("Programm geladen: ${program.name}")
    }

    private fun programSignature(
        steps: List<IntervalStep>,
        distUnit: IntervalUnit,
        tpUnit: IntervalUnit,
        targetColumns: List<String>
    ): String {
        val colPart = targetColumns.joinToString(",") { it.trim() }
        val parts = steps.joinToString(";") { s ->
            val vals = s.normalizedTargets(targetColumns.size).joinToString(",") { it.trim() }
            "${s.distanceM.trim()}|${s.trabPauseM.trim()}|$vals"
        }
        return "${distUnit.name}:${tpUnit.name}:$colPart:$parts"
    }

    fun saveCurrentIntervalProgramToRecent(showFeedback: Boolean = true) {
        val st = _uiState.value
        val sw = st.stopwatch
        val valid = sw.intervalSteps.filter { (it.distanceM.toIntOrNull() ?: 0) > 0 }
        if (valid.isEmpty()) {
            if (showFeedback) showToast("Bitte mindestens ein gültiges Intervall angeben.")
            return
        }
        val name = st.sessionTitleInput.trim().ifEmpty {
            buildShortProgramName(sw.intervalSteps, sw.distanceUnit, sw.trabPauseUnit)
        }
        val cols = sw.targetColumns.takeIf { it.isNotEmpty() } ?: TrackPulseConstants.DEFAULT_TARGET_COLUMNS
        val now = Date()
        val savedAt = "${TrackPulseMath.formatDateDE(now)} ${TrackPulseMath.formatTimeDE(now)}"
        val newSig = programSignature(sw.intervalSteps, sw.distanceUnit, sw.trabPauseUnit, cols)
        val newId = "prog_${System.currentTimeMillis()}"
        val savedProg = SavedIntervalProgram(
            id = newId,
            name = name,
            steps = sw.intervalSteps.mapIndexed { idx, s ->
                val vals = s.normalizedTargets(cols.size)
                s.copy(
                    id = "s_${idx + 1}",
                    targetPace = vals.firstOrNull().orEmpty(),
                    targetValues = vals,
                    distanceUnit = sw.distanceUnit,
                    trabPauseUnit = sw.trabPauseUnit
                )
            },
            distanceUnit = sw.distanceUnit,
            trabPauseUnit = sw.trabPauseUnit,
            targetColumns = cols,
            savedAt = savedAt
        )
        updatePersisted { p ->
            val filtered = p.recentIntervalPrograms.filterNot { existing ->
                val existingCols = existing.targetColumns.takeIf { it.isNotEmpty() } ?: TrackPulseConstants.DEFAULT_TARGET_COLUMNS
                programSignature(existing.steps, existing.distanceUnit, existing.trabPauseUnit, existingCols) == newSig
            }
            val nextList = (listOf(savedProg) + filtered).take(TrackPulseConstants.MAX_RECENT_INTERVAL_PROGRAMS)
            p.copy(recentIntervalPrograms = nextList)
        }
        _uiState.update {
            it.copy(stopwatch = it.stopwatch.copy(activeProgramId = newId))
        }
        if (showFeedback) {
            showToast("⭐ Intervallprogramm „$name“ gemerkt (letzte 20)")
        }
    }

    fun addIntervalTargetColumn() {
        _uiState.update { st ->
            val nextCols = st.stopwatch.targetColumns + ""
            val updatedSteps = st.stopwatch.intervalSteps.map { step ->
                val vals = step.normalizedTargets(st.stopwatch.targetColumns.size) + ""
                step.copy(
                    targetPace = vals.firstOrNull().orEmpty(),
                    targetValues = vals
                )
            }
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    targetColumns = nextCols,
                    intervalSteps = updatedSteps
                )
            )
        }
    }

    fun removeIntervalTargetColumn(colIndex: Int) {
        _uiState.update { st ->
            val cols = st.stopwatch.targetColumns
            if (cols.size <= 1 || colIndex !in cols.indices) return@update st
            val nextCols = cols.filterIndexed { idx, _ -> idx != colIndex }
            val updatedSteps = st.stopwatch.intervalSteps.map { step ->
                val vals = step.normalizedTargets(cols.size).filterIndexed { idx, _ -> idx != colIndex }
                step.copy(
                    targetPace = vals.firstOrNull().orEmpty(),
                    targetValues = vals
                )
            }
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    targetColumns = nextCols,
                    intervalSteps = updatedSteps
                )
            )
        }
    }

    fun updateIntervalTargetColumnName(colIndex: Int, name: String) {
        val clean = name.take(20)
        _uiState.update { st ->
            val cols = st.stopwatch.targetColumns
            if (colIndex !in cols.indices) return@update st
            val nextCols = cols.mapIndexed { idx, old -> if (idx == colIndex) clean else old }
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    targetColumns = nextCols
                )
            )
        }
    }

    fun addIntervalStep() {
        _uiState.update { st ->
            val prev = st.stopwatch.intervalSteps.lastOrNull()
            val dUnit = st.stopwatch.distanceUnit
            val tpUnit = st.stopwatch.trabPauseUnit
            val colCount = st.stopwatch.targetColumns.size.coerceAtLeast(1)
            val defaultRun = if (dUnit == IntervalUnit.SEC) "90" else "400"
            val defaultTp = if (tpUnit == IntervalUnit.SEC) "60" else "200"
            val nextStep = IntervalStep(
                id = "step_${System.currentTimeMillis()}_${st.stopwatch.intervalSteps.size + 1}",
                distanceM = prev?.distanceM?.ifBlank { defaultRun } ?: defaultRun,
                trabPauseM = prev?.trabPauseM ?: defaultTp,
                targetPace = "",
                targetValues = List(colCount) { "" },
                distanceUnit = dUnit,
                trabPauseUnit = tpUnit
            )
            val updated = st.stopwatch.intervalSteps + nextStep
            val totalM = if (dUnit == IntervalUnit.M) updated.sumOf { it.distanceM.toIntOrNull() ?: 0 } else 0
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    intervalSteps = updated,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
    }

    fun duplicateIntervalStep(stepId: String) {
        _uiState.update { st ->
            val list = st.stopwatch.intervalSteps.toMutableList()
            val idx = list.indexOfFirst { it.id == stepId }
            if (idx < 0) return@update st
            val colCount = st.stopwatch.targetColumns.size.coerceAtLeast(1)
            val src = list[idx]
            val normVals = src.normalizedTargets(colCount)
            val copy = src.copy(
                id = "step_${System.currentTimeMillis()}_${list.size + 1}",
                targetPace = normVals.firstOrNull().orEmpty(),
                targetValues = normVals
            )
            list.add(idx + 1, copy)
            val totalM = if (st.stopwatch.distanceUnit == IntervalUnit.M) list.sumOf { it.distanceM.toIntOrNull() ?: 0 } else 0
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    intervalSteps = list,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
    }

    fun updateIntervalStep(stepId: String, distanceM: String, trabPauseM: String) {
        val cleanDist = distanceM.filter { it.isDigit() }.take(5)
        val cleanTp = trabPauseM.filter { it.isDigit() }.take(5)
        _uiState.update { st ->
            val updated = st.stopwatch.intervalSteps.map { step ->
                if (step.id == stepId) {
                    step.copy(
                        distanceM = cleanDist,
                        trabPauseM = cleanTp,
                        distanceUnit = st.stopwatch.distanceUnit,
                        trabPauseUnit = st.stopwatch.trabPauseUnit
                    )
                } else step
            }
            val totalM = if (st.stopwatch.distanceUnit == IntervalUnit.M) updated.sumOf { it.distanceM.toIntOrNull() ?: 0 } else 0
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    intervalSteps = updated,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
    }

    fun updateIntervalStepTarget(stepId: String, colIndex: Int, value: String) {
        val cleanVal = value.take(18)
        _uiState.update { st ->
            val colCount = st.stopwatch.targetColumns.size.coerceAtLeast(1)
            if (colIndex !in 0 until colCount) return@update st
            val updated = st.stopwatch.intervalSteps.map { step ->
                if (step.id == stepId) {
                    val vals = step.normalizedTargets(colCount).toMutableList()
                    vals[colIndex] = cleanVal
                    step.copy(
                        targetPace = vals.firstOrNull().orEmpty(),
                        targetValues = vals
                    )
                } else step
            }
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    intervalSteps = updated
                )
            )
        }
    }

    fun removeIntervalStep(stepId: String) {
        _uiState.update { st ->
            val dUnit = st.stopwatch.distanceUnit
            val tpUnit = st.stopwatch.trabPauseUnit
            val colCount = st.stopwatch.targetColumns.size.coerceAtLeast(1)
            val updated = st.stopwatch.intervalSteps.filterNot { it.id == stepId }
            val safeList = updated.ifEmpty {
                listOf(
                    IntervalStep(
                        id = "step_${System.currentTimeMillis()}",
                        distanceM = if (dUnit == IntervalUnit.SEC) "90" else "400",
                        trabPauseM = if (tpUnit == IntervalUnit.SEC) "60" else "200",
                        targetPace = "",
                        targetValues = List(colCount) { "" },
                        distanceUnit = dUnit,
                        trabPauseUnit = tpUnit
                    )
                )
            }
            val totalM = if (dUnit == IntervalUnit.M) safeList.sumOf { it.distanceM.toIntOrNull() ?: 0 } else 0
            st.copy(
                stopwatch = st.stopwatch.copy(
                    activeProgramId = null,
                    intervalSteps = safeList,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
    }

    fun applyIntervalPreset(preset: IntervalPreset) {
        val ts = System.currentTimeMillis()
        val colCount = _uiState.value.stopwatch.targetColumns.size.coerceAtLeast(1)
        fun targetsWithFirst(first: String) = List(colCount) { idx -> if (idx == 0) first else "" }
        val steps = when (preset) {
            IntervalPreset.FIVE_X_1000 -> (1..5).map { idx ->
                val v = if (idx == 1) "3:50" else ""
                IntervalStep(
                    id = "preset_${ts}_$idx",
                    distanceM = "1000",
                    trabPauseM = "400",
                    targetPace = v,
                    targetValues = targetsWithFirst(v),
                    distanceUnit = IntervalUnit.M,
                    trabPauseUnit = IntervalUnit.M
                )
            }
            IntervalPreset.PYRAMID_400_800 -> listOf(
                IntervalStep("preset_${ts}_1", "400", "200", "80s", targetsWithFirst("80s"), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("preset_${ts}_2", "600", "200", "", targetsWithFirst(""), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("preset_${ts}_3", "800", "400", "2:50", targetsWithFirst("2:50"), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("preset_${ts}_4", "600", "200", "", targetsWithFirst(""), IntervalUnit.M, IntervalUnit.M),
                IntervalStep("preset_${ts}_5", "400", "200", "", targetsWithFirst(""), IntervalUnit.M, IntervalUnit.M)
            )
            IntervalPreset.FOUR_X_400 -> (1..4).map { idx ->
                val v = if (idx == 1) "75s" else ""
                IntervalStep(
                    id = "preset_${ts}_$idx",
                    distanceM = "400",
                    trabPauseM = "200",
                    targetPace = v,
                    targetValues = targetsWithFirst(v),
                    distanceUnit = IntervalUnit.M,
                    trabPauseUnit = IntervalUnit.M
                )
            }
        }
        val totalM = steps.sumOf { it.distanceM.toIntOrNull() ?: 0 }
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    distanceUnit = IntervalUnit.M,
                    trabPauseUnit = IntervalUnit.M,
                    activeProgramId = null,
                    intervalSteps = steps,
                    totalDistance = if (totalM > 0) totalM else st.stopwatch.totalDistance
                )
            )
        }
        showToast("Vorlage geladen: ${preset.label}")
    }

    private fun ensureStopwatchTickerRunning() {
        if (swTickJob?.isActive == true) return
        swTickJob = viewModelScope.launch {
            while (isActive && _uiState.value.stopwatch.running) {
                val t = SystemClock.elapsedRealtime()
                _uiState.update { st ->
                    if (!st.stopwatch.running) st
                    else {
                        val nextRunners = st.stopwatch.runnerStates.mapValues { (_, rs) ->
                            if (rs.running) rs.copy(elapsedMs = t - rs.runStartElapsedRealtimeMs) else rs
                        }
                        st.copy(
                            stopwatch = st.stopwatch.copy(
                                elapsedMs = t - st.stopwatch.startElapsedRealtimeMs,
                                runnerStates = nextRunners
                            ),
                            activeAthletes = st.activeAthletes.map { a ->
                                if (a.running) a.copy(elapsedMs = t - a.runStartElapsedRealtimeMs) else a
                            }
                        )
                    }
                }
                delay(33L)
            }
        }
    }

    fun swStart() {
        val cur = _uiState.value
        if (cur.stopwatch.running) return
        val now = SystemClock.elapsedRealtime()
        val startRef = now - cur.stopwatch.elapsedMs

        val updatedAthletes = cur.activeAthletes.map { a ->
            if (cur.stopwatch.startMode == StartMode.MASS) {
                a.copy(running = true, runStartElapsedRealtimeMs = now - a.elapsedMs)
            } else {
                a
            }
        }

        val updatedRunners = cur.stopwatch.runnerStates.toMutableMap()
        if (cur.stopwatch.startMode == StartMode.MASS) {
            cur.stopwatchAthletes.forEach { item ->
                val prev = updatedRunners[item.key] ?: StopwatchRunnerState()
                updatedRunners[item.key] = prev.copy(
                    running = true,
                    runStartElapsedRealtimeMs = now - prev.elapsedMs
                )
            }
        }

        _uiState.update {
            it.copy(
                stopwatch = it.stopwatch.copy(
                    running = true,
                    startElapsedRealtimeMs = startRef,
                    statusText = "LÄUFT",
                    runnerStates = updatedRunners
                ),
                activeAthletes = updatedAthletes
            )
        }

        ensureStopwatchTickerRunning()
    }

    fun swStop() {
        if (!_uiState.value.stopwatch.running) return
        swTickJob?.cancel()
        swTickJob = null
        val now = SystemClock.elapsedRealtime()
        _uiState.update { st ->
            val nextRunners = st.stopwatch.runnerStates.mapValues { (_, rs) ->
                if (rs.running) rs.copy(running = false, elapsedMs = now - rs.runStartElapsedRealtimeMs) else rs
            }
            st.copy(
                stopwatch = st.stopwatch.copy(
                    running = false,
                    elapsedMs = now - st.stopwatch.startElapsedRealtimeMs,
                    statusText = "GESTOPPT",
                    runnerStates = nextRunners
                ),
                activeAthletes = st.activeAthletes.map { a ->
                    if (a.running) a.copy(running = false, elapsedMs = now - a.runStartElapsedRealtimeMs) else a
                }
            )
        }
    }

    fun swReset() {
        swTickJob?.cancel()
        swTickJob = null
        _uiState.update { st ->
            st.copy(
                stopwatch = st.stopwatch.copy(
                    running = false,
                    elapsedMs = 0L,
                    statusText = "BEREIT",
                    selectedAthleteKey = null,
                    runnerStates = emptyMap()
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
            val nextRunners = st.stopwatch.runnerStates.toMutableMap()
            st.stopwatchAthletes.forEach { item ->
                val rs = nextRunners[item.key] ?: StopwatchRunnerState()
                val curMs = when {
                    rs.running -> now - rs.runStartElapsedRealtimeMs
                    st.stopwatch.running -> now - st.stopwatch.startElapsedRealtimeMs
                    else -> if (rs.elapsedMs > 0L) rs.elapsedMs else st.stopwatch.elapsedMs
                }
                if (curMs > 0L) {
                    nextRunners[item.key] = rs.copy(
                        elapsedMs = curMs,
                        splits = rs.splits + curMs,
                        lastSplitBpm = item.liveBpm.takeIf { it > 0 } ?: rs.lastSplitBpm
                    )
                }
            }
            st.copy(
                stopwatch = st.stopwatch.copy(runnerStates = nextRunners),
                activeAthletes = st.activeAthletes.map { a ->
                    val curMs = if (a.running) now - a.runStartElapsedRealtimeMs else st.stopwatch.elapsedMs
                    if (curMs > 0L) a.copy(splits = a.splits + curMs) else a
                }
            )
        }
        showToast("Zwischenzeit für alle Athleten erfasst")
    }

    fun tapStopwatchAthlete(athleteKey: String) {
        val now = SystemClock.elapsedRealtime()
        var needStartGlobal = false

        _uiState.update { st ->
            val item = st.stopwatchAthletes.find { it.key == athleteKey }
            val currentRs = st.stopwatch.runnerStates[athleteKey] ?: StopwatchRunnerState()
            val liveBpm = item?.liveBpm?.takeIf { it > 0 }

            val updatedRs: StopwatchRunnerState
            var updatedActive = st.activeAthletes

            if (st.stopwatch.startMode == StartMode.INDIVIDUAL) {
                if (!currentRs.running) {
                    if (!st.stopwatch.running) needStartGlobal = true
                    updatedRs = currentRs.copy(
                        running = true,
                        runStartElapsedRealtimeMs = now - currentRs.elapsedMs,
                        lastSplitBpm = liveBpm ?: currentRs.lastSplitBpm
                    )
                    if (item?.activeAthleteId != null) {
                        updatedActive = st.activeAthletes.map { a ->
                            if (a.id == item.activeAthleteId) {
                                a.copy(running = true, runStartElapsedRealtimeMs = now - a.elapsedMs)
                            } else a
                        }
                    }
                } else {
                    val splitMs = now - currentRs.runStartElapsedRealtimeMs
                    updatedRs = currentRs.copy(
                        elapsedMs = splitMs,
                        splits = if (splitMs > 0L) currentRs.splits + splitMs else currentRs.splits,
                        lastSplitBpm = liveBpm ?: currentRs.lastSplitBpm
                    )
                    if (item?.activeAthleteId != null && splitMs > 0L) {
                        updatedActive = st.activeAthletes.map { a ->
                            if (a.id == item.activeAthleteId) a.copy(splits = a.splits + splitMs) else a
                        }
                    }
                }
            } else {
                // MASS mode: tap captures Zwischenzeit if clock is running or has elapsed time
                val splitMs = if (st.stopwatch.running) {
                    now - st.stopwatch.startElapsedRealtimeMs
                } else {
                    st.stopwatch.elapsedMs
                }
                updatedRs = if (splitMs > 0L) {
                    currentRs.copy(
                        elapsedMs = splitMs,
                        splits = currentRs.splits + splitMs,
                        lastSplitBpm = liveBpm ?: currentRs.lastSplitBpm
                    )
                } else {
                    currentRs.copy(lastSplitBpm = liveBpm ?: currentRs.lastSplitBpm)
                }
                if (item?.activeAthleteId != null && splitMs > 0L) {
                    updatedActive = st.activeAthletes.map { a ->
                        if (a.id == item.activeAthleteId) a.copy(splits = a.splits + splitMs) else a
                    }
                }
            }

            st.copy(
                stopwatch = st.stopwatch.copy(
                    selectedAthleteKey = athleteKey,
                    runnerStates = st.stopwatch.runnerStates + (athleteKey to updatedRs)
                ),
                activeAthletes = updatedActive
            )
        }

        if (needStartGlobal) {
            swStart()
        }
    }

    fun stopSingleStopwatchAthlete(athleteKey: String) {
        val now = SystemClock.elapsedRealtime()
        _uiState.update { st ->
            val item = st.stopwatchAthletes.find { it.key == athleteKey }
            val rs = st.stopwatch.runnerStates[athleteKey] ?: return@update st
            val finalMs = if (rs.running) now - rs.runStartElapsedRealtimeMs else rs.elapsedMs
            val nextRs = rs.copy(running = false, elapsedMs = finalMs)
            val nextActive = if (item?.activeAthleteId != null) {
                st.activeAthletes.map { a ->
                    if (a.id == item.activeAthleteId && a.running) {
                        a.copy(running = false, elapsedMs = now - a.runStartElapsedRealtimeMs)
                    } else a
                }
            } else st.activeAthletes
            st.copy(
                stopwatch = st.stopwatch.copy(
                    runnerStates = st.stopwatch.runnerStates + (athleteKey to nextRs)
                ),
                activeAthletes = nextActive
            )
        }
    }

    fun toggleAthleteRun(id: String) {
        val now = SystemClock.elapsedRealtime()
        var shouldStartGlobal = false
        _uiState.update { st ->
            val linkedItem = st.stopwatchAthletes.find { it.activeAthleteId == id }
            val nextRunners = st.stopwatch.runnerStates.toMutableMap()
            val nextAthletes = st.activeAthletes.map { a ->
                if (a.id != id) a
                else if (a.running) {
                    val elapsed = now - a.runStartElapsedRealtimeMs
                    if (linkedItem != null) {
                        val prev = nextRunners[linkedItem.key] ?: StopwatchRunnerState()
                        nextRunners[linkedItem.key] = prev.copy(running = false, elapsedMs = elapsed)
                    }
                    a.copy(running = false, elapsedMs = elapsed)
                } else {
                    if (!st.stopwatch.running) shouldStartGlobal = true
                    if (linkedItem != null) {
                        val prev = nextRunners[linkedItem.key] ?: StopwatchRunnerState()
                        nextRunners[linkedItem.key] = prev.copy(running = true, runStartElapsedRealtimeMs = now - a.elapsedMs)
                    }
                    a.copy(running = true, runStartElapsedRealtimeMs = now - a.elapsedMs)
                }
            }
            st.copy(
                stopwatch = st.stopwatch.copy(runnerStates = nextRunners),
                activeAthletes = nextAthletes
            )
        }
        if (shouldStartGlobal) swStart()
    }

    fun splitSingleAthlete(id: String) {
        val linkedItem = _uiState.value.stopwatchAthletes.find { it.activeAthleteId == id }
        if (linkedItem != null) {
            tapStopwatchAthlete(linkedItem.key)
            return
        }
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

    private fun buildShortProgramName(
        steps: List<IntervalStep>,
        distUnit: IntervalUnit,
        tpUnit: IntervalUnit
    ): String {
        val valid = steps.filter { (it.distanceM.toIntOrNull() ?: 0) > 0 }
        if (valid.isEmpty()) return "Intervallprogramm"
        val distinct = valid.map { it.distanceM }.distinct()
        return if (distinct.size == 1 && valid.size > 1) {
            "${valid.size}×${distinct.first()}${distUnit.label}"
        } else {
            val seq = valid.joinToString("-") { it.distanceM }
            "${seq}${distUnit.label}"
        }
    }

    private fun buildIntervalProgramSummary(
        steps: List<IntervalStep>,
        distUnit: IntervalUnit,
        tpUnit: IntervalUnit,
        targetColumns: List<String>
    ): String {
        val valid = steps.filter { (it.distanceM.toIntOrNull() ?: 0) > 0 }
        if (valid.isEmpty()) return ""
        val fallbackLabel = if (distUnit == IntervalUnit.SEC) "Streckenvorgabe" else "Zeitvorgabe"
        val cols = targetColumns.takeIf { it.isNotEmpty() } ?: TrackPulseConstants.DEFAULT_TARGET_COLUMNS
        return valid.mapIndexed { idx, s ->
            val tpPart = s.trabPauseM.toIntOrNull()?.takeIf { it > 0 }?.let { " TP ${it}${tpUnit.label}" }.orEmpty()
            val normTargets = s.normalizedTargets(cols.size)
            val filledTargets = normTargets.mapIndexedNotNull { cIdx, v ->
                val trimmed = v.trim()
                if (trimmed.isEmpty()) null
                else {
                    val colName = cols.getOrNull(cIdx)?.trim().orEmpty().ifEmpty {
                        if (cols.size == 1) fallbackLabel else "Gruppe ${cIdx + 1}"
                    }
                    "$colName: $trimmed"
                }
            }
            val targetPart = if (filledTargets.isNotEmpty()) " (${filledTargets.joinToString(" | ")})" else ""
            "${idx + 1}. ${s.distanceM}${distUnit.label}$tpPart$targetPart"
        }.joinToString(" | ")
    }

    private fun buildDefaultTitleFromIntervals(
        steps: List<IntervalStep>,
        distUnit: IntervalUnit,
        tpUnit: IntervalUnit,
        fallbackDist: Int
    ): String {
        val valid = steps.filter { (it.distanceM.toIntOrNull() ?: 0) > 0 }
        if (valid.isEmpty()) return "Bahntraining ${fallbackDist}m"
        val distinctDists = valid.map { it.distanceM }.distinct()
        return if (distinctDists.size == 1 && valid.size > 1) {
            val tp = valid.first().trabPauseM.toIntOrNull()?.takeIf { it > 0 }?.let { " (TP ${it}${tpUnit.label})" }.orEmpty()
            "${valid.size}×${distinctDists.first()}${distUnit.label}$tp"
        } else {
            val seq = valid.joinToString("-") { it.distanceM }
            "Intervall ${seq}${distUnit.label}"
        }
    }

    fun saveStopwatchSession() {
        val st = _uiState.value
        val sw = st.stopwatch
        val intervalSummary = buildIntervalProgramSummary(
            sw.intervalSteps,
            sw.distanceUnit,
            sw.trabPauseUnit,
            sw.targetColumns
        )
        val defaultDist = sw.totalIntervalDistanceM.takeIf { it > 0 } ?: if (sw.distanceUnit == IntervalUnit.M) sw.totalDistance else 0
        val baseTitle = st.sessionTitleInput.trim().ifEmpty {
            buildDefaultTitleFromIntervals(sw.intervalSteps, sw.distanceUnit, sw.trabPauseUnit, sw.totalDistance)
        }
        val now = Date()
        val dateStr = TrackPulseMath.formatDateDE(now)
        val timeStr = TrackPulseMath.formatTimeDE(now)
        val rtNow = SystemClock.elapsedRealtime()

        // Always remember the used interval program in the last-20 slider
        saveCurrentIntervalProgramToRecent(showFeedback = false)

        val candidates = st.stopwatchAthletes.filter { item ->
            val rs = sw.runnerStates[item.key]
            item.isLiveConnected || (rs != null && (rs.elapsedMs > 0L || rs.splits.isNotEmpty()))
        }
        if (candidates.isEmpty()) {
            showToast("Keine aktiven Athleten oder erfassten Zeiten zum Speichern vorhanden.")
            return
        }

        val newEntries = candidates.map { item ->
            val liveAthlete = st.activeAthletes.find { it.id == item.activeAthleteId }
            val rs = sw.runnerStates[item.key]
            val durMs = when {
                rs?.running == true -> rtNow - rs.runStartElapsedRealtimeMs
                (rs?.elapsedMs ?: 0L) > 0L -> rs!!.elapsedMs
                liveAthlete?.running == true -> rtNow - liveAthlete.runStartElapsedRealtimeMs
                (liveAthlete?.elapsedMs ?: 0L) > 0L -> liveAthlete!!.elapsedMs
                else -> sw.elapsedMs
            }
            val samples = liveAthlete?.hrSamples.orEmpty()
            val avgHr = TrackPulseMath.avgInt(samples)
            val maxHr = samples.maxOrNull()
            val minHr = samples.minOrNull()
            val splits = rs?.splits?.takeIf { it.isNotEmpty() } ?: liveAthlete?.splits.orEmpty()
            val distM: Int? = if (sw.startMode == StartMode.INDIVIDUAL) {
                sw.individualDistances[item.key]?.toIntOrNull()?.takeIf { it > 0 } ?: defaultDist.takeIf { it > 0 }
            } else {
                defaultDist.takeIf { it > 0 }
            }

            val noteParts = mutableListOf<String>()
            noteParts.add("Athlet: ${item.fullName}")
            if (intervalSummary.isNotBlank()) noteParts.add("Programm: $intervalSummary")
            val cadAvg = liveAthlete?.let { TrackPulseMath.avgInt(it.cadSamples) }
            val cadMax = liveAthlete?.cadSamples?.maxOrNull()
            if (cadAvg != null) noteParts.add("Ø Schrittfrequenz $cadAvg spm (Max ${cadMax ?: cadAvg})")
            if (splits.isNotEmpty()) {
                noteParts.add("Splits: ${splits.joinToString(", ") { TrackPulseMath.formatStopwatchMs(it) }}")
            }

            val sensorId = item.sensorName.ifBlank { TrackPulseConstants.KNOWN_SENSORS.first() }
            HistorySession(
                id = "sw_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}",
                sensor = sensorId,
                athleteName = item.fullName,
                date = dateStr,
                time = timeStr,
                source = "TrackPulse Stoppuhr",
                title = baseTitle,
                duration = TrackPulseMath.formatDurationSec(durMs / 1000.0),
                distance = distM,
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

    fun selectActiveBleSensor(sensorName: String, macAddress: String) {
        val cleanName = sensorName.trim()
        val cleanAddr = macAddress.trim()
        if (cleanName.isEmpty()) return
        val currentGattName = bleManager.gattDeviceName()
        if (currentGattName != null && !currentGattName.equals(cleanName, ignoreCase = true)) {
            bleManager.disconnectGattDiagnostic()
        }
        updatePersisted { p ->
            val known = if (cleanAddr.isNotEmpty()) {
                (p.knownBleDevices.filterNot { it.address == cleanAddr } + KnownBleDevice(cleanAddr, cleanName)).takeLast(12)
            } else p.knownBleDevices
            p.copy(
                selectedBleSensorName = cleanName,
                selectedBleSensorAddress = cleanAddr,
                knownBleDevices = known
            )
        }
        _uiState.update { st ->
            st.copy(
                logPasteSelectedSensor = cleanName,
                sheetsSyncSelectedSensor = cleanName
            )
        }
    }

    private fun setBleConnectionHint(text: String, tone: String = "info") {
        _uiState.update {
            it.copy(
                bleConnectionHint = text,
                bleConnectionHintTone = tone
            )
        }
    }

    fun openBleScanner(purpose: BleScanPurpose) {
        if (!bleManager.isBluetoothSupported()) {
            setBleConnectionHint("BLE nicht unterstützt", "warn")
            return
        }
        if (!bleManager.isBluetoothEnabled()) {
            setBleConnectionHint("Bluetooth aktivieren", "warn")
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
            setBleConnectionHint("Scan fehlgeschlagen", "warn")
        }
    }

    fun closeBleScanner() {
        bleManager.stopScan()
        _uiState.update { it.copy(isBleScanDialogOpen = false, isBleScanning = false) }
    }

    fun selectScannedBleDevice(device: ScannedBleDevice) {
        closeBleScanner()
        selectActiveBleSensor(device.name, device.address)
        if (_uiState.value.activeAthletes.size >= TrackPulseConstants.MAX_ACTIVE_ATHLETES) {
            setBleConnectionHint("Max. 10 Sensoren aktiv", "warn")
            return
        }
        if (_uiState.value.activeAthletes.any { it.macAddress == device.address && !it.isDemo }) {
            setBleConnectionHint("Bereits verbunden", "ok")
            return
        }
        setBleConnectionHint("Verbinde…", "info")
        bleManager.connectLiveSensor(device.address, device.name)
    }

    fun reconnectKnownSensors() {
        if (!bleManager.isBluetoothSupported() || !bleManager.isBluetoothEnabled()) {
            setBleConnectionHint("Bluetooth deaktiviert", "warn")
            return
        }
        val known = _uiState.value.persisted.knownBleDevices
        if (known.isEmpty()) {
            setBleConnectionHint("Kein Sensor gespeichert", "warn")
            return
        }
        val target = _uiState.value.activeTargetBleDevice ?: known.last()
        selectActiveBleSensor(target.name, target.address)
        var attempts = 0
        known.forEach { dev ->
            if (_uiState.value.activeAthletes.none { it.macAddress == dev.address }) {
                bleManager.connectLiveSensor(dev.address, dev.name)
                attempts++
            }
        }
        if (attempts > 0) {
            setBleConnectionHint("Verbinde ($attempts)…", "info")
        } else {
            setBleConnectionHint("Bereits verbunden", "ok")
        }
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
        val target = _uiState.value.activeTargetBleDevice
        val statusMsg = when {
            bleManager.isGattConnected() -> "Verbunden mit ${bleManager.gattDeviceName() ?: target?.name.orEmpty()} (Chileaf aae28f00 aktiv)."
            target != null -> "Ziel-Sensor: ${target.name} – verbindet automatisch beim Auslesen."
            else -> "Kein BLE-Sensor ausgewählt. Bitte zuerst auf der Eingangsseite („Live & Stoppuhr“) einen Sensor auswählen."
        }
        _uiState.update {
            it.copy(
                logPasteSelectedSensor = target?.name ?: it.logPasteSelectedSensor,
                gatt = it.gatt.copy(
                    isOpen = true,
                    statusText = statusMsg
                )
            )
        }
    }

    fun closeGattModal() {
        gattAutoConnectJob?.cancel()
        gattAutoConnectJob = null
        pendingGattAction = null
        bleManager.stopTargetedSilentScan()
        _uiState.update { it.copy(gatt = it.gatt.copy(isOpen = false, isAutoConnecting = false)) }
    }

    fun goToLiveForBleSelection() {
        closeGattModal()
        _uiState.update { it.copy(activeTab = AppTab.LIVE) }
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
        gattAutoConnectJob?.cancel()
        gattAutoConnectJob = null
        pendingGattAction = null
        bleManager.stopTargetedSilentScan()
        bleManager.disconnectGattDiagnostic()
        _uiState.update { it.copy(gatt = it.gatt.copy(isAutoConnecting = false)) }
        appendCl831Log("Verbindung getrennt.")
        showToast("CL831-Verbindung getrennt")
    }

    fun connectSelectedSensorToGatt() {
        ensureGattConnectedToSelectedSensor {
            val name = bleManager.gattDeviceName() ?: _uiState.value.activeTargetBleDevice?.name.orEmpty()
            showToast("🟢 Verbunden mit $name")
        }
    }

    private fun startSilentTargetedGattConnect(targetName: String, onReady: () -> Unit) {
        pendingGattAction = onReady
        _uiState.update {
            it.copy(
                gatt = it.gatt.copy(
                    isAutoConnecting = true,
                    statusText = "Suche gezielt nach $targetName…"
                )
            )
        }
        appendCl831Log("Starte stillen Einzel-Scan gezielt für $targetName…")
        val started = bleManager.startTargetedSilentScan(
            targetName = targetName,
            durationMs = 10_000L,
            onFound = { found ->
                selectActiveBleSensor(found.name, found.address)
                _uiState.update {
                    it.copy(
                        gatt = it.gatt.copy(
                            isAutoConnecting = true,
                            statusText = "Gefunden: ${found.name} – verbinde GATT…"
                        )
                    )
                }
                appendCl831Log("Ziel-Sensor $targetName gefunden (${found.address}) – verbinde GATT…")
                bleManager.connectGattDiagnostic(found.address, found.name)
            },
            onTimeout = {
                pendingGattAction = null
                _uiState.update {
                    it.copy(
                        gatt = it.gatt.copy(
                            isAutoConnecting = false,
                            statusText = "Sensor $targetName nicht gefunden. Prüfe, ob er eingeschaltet & in Reichweite ist."
                        )
                    )
                }
                appendCl831Log("⚠️ Zeitüberschreitung: $targetName wurde nicht gefunden.")
                showToast("⚠️ $targetName nicht gefunden – bitte prüfen, ob der Sensor eingeschaltet ist.")
            }
        )
        if (!started) {
            pendingGattAction = null
            _uiState.update {
                it.copy(
                    gatt = it.gatt.copy(
                        isAutoConnecting = false,
                        statusText = "Gezielter BLE-Scan konnte nicht gestartet werden."
                    )
                )
            }
            showToast("BLE-Scan konnte nicht gestartet werden.")
        }
    }

    private fun ensureGattConnectedToSelectedSensor(onReady: () -> Unit) {
        if (!bleManager.isBluetoothSupported()) {
            showToast("Bluetooth LE wird auf diesem Gerät nicht unterstützt.")
            return
        }
        if (!bleManager.isBluetoothEnabled()) {
            showToast("Bitte Bluetooth in den Systemeinstellungen aktivieren.")
            return
        }
        val target = _uiState.value.activeTargetBleDevice
        if (target == null) {
            _uiState.update {
                it.copy(
                    gatt = it.gatt.copy(
                        isAutoConnecting = false,
                        statusText = "Kein BLE-Sensor ausgewählt. Bitte zuerst auf der Eingangsseite („Live & Stoppuhr“) einen Sensor auswählen."
                    )
                )
            }
            showToast("Bitte zuerst auf der Eingangsseite einen BLE-Sensor auswählen.")
            return
        }

        val currentName = bleManager.gattDeviceName()
        val currentAddr = bleManager.gattDeviceAddress()
        val sameConnected = bleManager.isGattConnected() && (
            (target.address.isNotBlank() && currentAddr.equals(target.address, ignoreCase = true)) ||
                (currentName != null && currentName.equals(target.name, ignoreCase = true))
            )
        if (sameConnected) {
            onReady()
            return
        }

        if (bleManager.isGattConnected()) {
            bleManager.disconnectGattDiagnostic()
        }

        gattAutoConnectJob?.cancel()
        bleManager.stopTargetedSilentScan()

        if (target.address.isNotBlank()) {
            // Fall A: Direct auto-connect via known MAC address (no scan dialog)
            pendingGattAction = onReady
            _uiState.update {
                it.copy(
                    gatt = it.gatt.copy(
                        isAutoConnecting = true,
                        statusText = "Verbinde automatisch mit ${target.name}…"
                    )
                )
            }
            gattAutoConnectJob = viewModelScope.launch {
                if (bleManager.isLiveSensorConnected(target.address)) {
                    appendCl831Log("Live-Verbindung zu ${target.name} für CL831-Speicherabruf freigegeben…")
                    bleManager.disconnectLiveSensor(target.address)
                    delay(450L)
                }
                appendCl831Log("Verbinde automatisch GATT mit ${target.name} (${target.address})…")
                bleManager.connectGattDiagnostic(target.address, target.name)

                // Watchdog: if direct MAC connect doesn't succeed in 8s, silently scan only for target.name
                delay(8_000L)
                if (!bleManager.isGattConnected() && pendingGattAction != null) {
                    appendCl831Log("Direktverbindung dauert länger – suche still nach ${target.name}…")
                    bleManager.disconnectGattDiagnostic()
                    startSilentTargetedGattConnect(target.name, onReady)
                }
            }
        } else {
            // Fall B: Only sensor name known -> silent targeted single-device scan
            startSilentTargetedGattConnect(target.name, onReady)
        }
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
        ensureGattConnectedToSelectedSensor {
            viewModelScope.launch {
                runCl831MemoryQuerySuspend()
            }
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
        ensureGattConnectedToSelectedSensor {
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
        val persistedNow = _uiState.value.persisted
        val ruleAthleteName = TrackPulseMath.resolveRuleAthleteForSession(persistedNow, sensorName, dateStr, timeStr)
        val mapped = TrackPulseMath.getAthleteForSensor(persistedNow, sensorName)
        val resolvedName = ruleAthleteName ?: mapped?.name.orEmpty()
        val hasSamples = samples.isNotEmpty()
        val entry = HistorySession(
            id = "cl831_${sensorName}_$tsSec",
            sensor = sensorName,
            athleteName = resolvedName,
            date = dateStr,
            time = timeStr,
            source = sourceLabel,
            title = if (resolvedName.isNotBlank()) "CL831 Einheit – $resolvedName" else "CL831 Speicher-Einheit",
            duration = if (hasSamples) TrackPulseMath.formatDurationSec(samples.size.toDouble()) else "",
            avgHr = TrackPulseMath.avgInt(samples),
            maxHr = samples.maxOrNull(),
            minHr = samples.minOrNull(),
            samplesCount = samples.size,
            samples = samples,
            notes = if (resolvedName.isNotBlank()) "Athlet: $resolvedName" else ""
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
        ensureGattConnectedToSelectedSensor {
            viewModelScope.launch {
                val sensorName = bleManager.gattDeviceName()
                    ?: _uiState.value.activeTargetBleDevice?.name
                    ?: TrackPulseConstants.KNOWN_SENSORS.first()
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
    }

    fun abortCl831Batch() {
        batchAbortFlag = true
    }

    fun batchImportCl831Sessions(onlyNew: Boolean) {
        if (_uiState.value.gatt.batchRunning) return
        ensureGattConnectedToSelectedSensor {
            viewModelScope.launch {
                batchImportCl831SessionsSuspend(onlyNew)
            }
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
        ensureGattConnectedToSelectedSensor {
            viewModelScope.launch {
                runCl831MemoryQuerySuspend()
                if (_uiState.value.gatt.foundTimestamps.isEmpty()) {
                    showToast("Keine Einheiten im Sensor gefunden.")
                    return@launch
                }
                val sensorName = bleManager.gattDeviceName()
                    ?: _uiState.value.activeTargetBleDevice?.name
                    ?: TrackPulseConstants.KNOWN_SENSORS.first()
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

    fun copyAppsScriptProfilesSnippet(
        sensor: String? = null,
        fromDate: String? = null,
        athleteName: String? = null
    ) {
        val persisted = _uiState.value.persisted
        val latestRule = persisted.athleteReassignmentRules.lastOrNull()
        val s = sensor?.trim()?.takeIf { it.isNotEmpty() } ?: latestRule?.sensor ?: "sPulse06261825"
        val d = fromDate?.trim()?.let { TrackPulseMath.normalizeGermanDateInput(it) ?: it }
            ?.takeIf { it.isNotEmpty() } ?: latestRule?.fromDate ?: "08.12.2026"
        val a = athleteName?.trim()?.takeIf { it.isNotEmpty() } ?: latestRule?.athleteName ?: "Felina"
        val snippet = GoogleSheetsClient.buildAppsScriptSnippet(
            sensor = s,
            fromDate = d,
            athleteName = a,
            folderId = persisted.driveFolderId
        )
        _uiState.update { it.copy(pendingClipboardText = snippet) }
        showToast("📋 Apps-Script-Code kopiert (inkl. 1-Klick-Funktion für $s → $a)!")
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

    fun reassignAthleteFromDate(
        sensor: String,
        fromDateInput: String,
        targetAthleteName: String,
        alsoAssignSensor: Boolean,
        syncToSheets: Boolean = true
    ) {
        val cleanSensor = sensor.trim()
        val cleanName = targetAthleteName.trim()
        val normFromDate = TrackPulseMath.normalizeGermanDateInput(fromDateInput)
        if (cleanSensor.isEmpty()) {
            showToast("Bitte einen Sensor auswählen.")
            return
        }
        if (normFromDate == null) {
            showToast("Bitte gültiges Datum eingeben (z. B. 08.12.2026 oder 8.12).")
            return
        }
        if (cleanName.isEmpty()) {
            showToast("Bitte den Namen des neuen Athleten eingeben.")
            return
        }

        val updatedSessions = mutableListOf<HistorySession>()
        var hrChanges: List<String> = emptyList()
        var createdProfile = false
        var resolvedTargetName = cleanName

        updatePersisted { cur ->
            val existingProf = cur.profiles.find { it.name.trim().equals(cleanName, ignoreCase = true) }
            val targetProf = existingProf ?: AthleteProfile(
                id = "ath_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
                name = cleanName,
                maxHr = 195,
                restHr = 55
            ).also { createdProfile = true }
            resolvedTargetName = targetProf.name

            val nextProfiles = if (existingProf != null) cur.profiles else cur.profiles + targetProf

            // Persist durable rule so subsequent "Sheets laden" syncs never revert back to old athlete
            val newRule = SensorAthleteRule(
                sensor = cleanSensor,
                fromDate = normFromDate,
                athleteName = targetProf.name
            )
            val nextRules = (cur.athleteReassignmentRules.filterNot { r ->
                r.sensor.equals(cleanSensor, ignoreCase = true) && r.fromDate == normFromDate
            } + newRule).sortedWith(
                compareBy<SensorAthleteRule> { it.sensor.lowercase() }
                    .thenBy { TrackPulseMath.parseGermanDateTimeToMs(it.fromDate, "00:00") }
            )

            // Clear conflicting single-session overrides for this sensor from normFromDate onward
            val nextOverrides = cur.sessionAthleteOverrides.filterKeys { compositeKey ->
                val parts = compositeKey.split("|")
                val kSensor = parts.getOrNull(0).orEmpty()
                val kDate = parts.getOrNull(1).orEmpty()
                !(kSensor.equals(cleanSensor, ignoreCase = true) &&
                    TrackPulseMath.isDateOnOrAfter(kDate, normFromDate))
            }

            val nextHistory = cur.history.map { h ->
                if (h.sensor.equals(cleanSensor, ignoreCase = true)) {
                    if (TrackPulseMath.isDateOnOrAfter(h.date, normFromDate)) {
                        val oldName = TrackPulseMath.getEntryAthleteName(cur, h)
                        val newNotes = TrackPulseMath.replaceAthleteInNotes(h.notes, targetProf.name, oldName)
                        val newTitle = TrackPulseMath.replaceAthleteInTitle(h.title, targetProf.name, oldName)
                        val changed = h.copy(
                            athleteName = targetProf.name,
                            notes = newNotes,
                            title = newTitle
                        )
                        updatedSessions.add(changed)
                        changed
                    } else if (h.athleteName.isBlank()) {
                        // Freeze older pre-cutover sessions with their prior athlete name before changing sensorMapping
                        val priorName = TrackPulseMath.getEntryAthleteName(cur, h)
                        if (priorName.isNotBlank()) h.copy(athleteName = priorName) else h
                    } else {
                        h
                    }
                } else h
            }

            val nextMapping = if (alsoAssignSensor) {
                cur.sensorMapping + (cleanSensor to targetProf.id)
            } else {
                cur.sensorMapping
            }

            val withChanges = cur.copy(
                profiles = nextProfiles,
                sensorMapping = nextMapping,
                history = nextHistory,
                athleteReassignmentRules = nextRules,
                sessionAthleteOverrides = nextOverrides,
                pendingProfileSync = true
            )
            val hrRes = TrackPulseMath.applyHistoricalHrToProfiles(withChanges)
            hrChanges = hrRes.changedSummaries
            hrRes.updatedState
        }

        refreshActiveAthleteDisplayNames()
        scheduleAutoSaveProfilesToDrive(silent = true)

        val count = updatedSessions.size
        val hrHint = if (hrChanges.isNotEmpty()) " · HF aktualisiert" else ""
        val profHint = if (createdProfile) " · Profil neu angelegt" else ""
        val mapHint = if (alsoAssignSensor) " · Sensor ab sofort zugeordnet" else ""

        val url = _uiState.value.persisted.sheetsWebAppUrl.trim()
        if (syncToSheets && url.startsWith("https://script.google.com/")) {
            viewModelScope.launch {
                val persistedNow = _uiState.value.persisted
                val folderId = persistedNow.driveFolderId.ifBlank { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
                val rows = updatedSessions.map { TrackPulseMath.buildSheetsRowForSession(persistedNow, it) }
                try {
                    val res = sheetsClient.reassignAthleteInSheets(
                        webAppUrl = url,
                        folderId = folderId,
                        sensor = cleanSensor,
                        fromDate = normFromDate,
                        athleteName = resolvedTargetName,
                        rows = rows,
                        alsoAssignSensor = alsoAssignSensor
                    )
                    if (res.ok && res.scriptSupported) {
                        val driveHint = if (res.driveFilesRenamed > 0) {
                            " · ${res.driveFilesRenamed} Datei(en) in Google Drive umbenannt"
                        } else ""
                        val fb = ExportFeedback(
                            title = "✅ Regel aktiv · Sheets & Drive aktualisiert",
                            detail = "$cleanSensor ab $normFromDate → $resolvedTargetName ($count lokal · ${res.updatedInSheets} in Sheets$driveHint$profHint$mapHint$hrHint). Bleibt auch nach „Sheets laden“ dauerhaft erhalten."
                        )
                        _uiState.update { it.copy(reassignFeedback = fb, exportFeedback = fb) }
                    } else {
                        val fb = ExportFeedback(
                            isWarning = true,
                            title = "⚠️ Apps-Script-Update für Google Drive & Sheets nötig",
                            detail = "In der App ist $cleanSensor ab $normFromDate dauerhaft auf $resolvedTargetName umgestellt ($count Einheiten$profHint$mapHint$hrHint). Damit auch deine Google-Drive-Dateien (TrackPulseCoach/$cleanSensor/…_Ella.csv) und die Tabelle „Übersicht“ umbenannt werden, tippe unten auf „Apps-Script-Code & Anleitung“."
                        )
                        _uiState.update { it.copy(reassignFeedback = fb, exportFeedback = fb) }
                    }
                } catch (e: Exception) {
                    val fb = ExportFeedback(
                        isWarning = true,
                        title = "✅ In der App dauerhaft auf $resolvedTargetName umgestellt",
                        detail = "$count Einheit(en) ab $normFromDate lokal umgestellt$profHint$mapHint$hrHint (Regel aktiv). Google-Sheets/Drive-Update fehlgeschlagen: ${e.message}"
                    )
                    _uiState.update { it.copy(reassignFeedback = fb, exportFeedback = fb) }
                }
            }
        } else {
            val fb = ExportFeedback(
                title = "✅ Regel aktiv: $cleanSensor ab $normFromDate → $resolvedTargetName",
                detail = if (count > 0) {
                    "$count Einheit(en) ab $normFromDate auf $resolvedTargetName umgestellt$profHint$mapHint$hrHint."
                } else {
                    "Regel gespeichert (0 vorhandene lokale Einheiten ab $normFromDate – künftige & aus Sheets geladene Einheiten ab $normFromDate werden automatisch $resolvedTargetName zugeordnet$profHint$mapHint)."
                }
            )
            _uiState.update { it.copy(reassignFeedback = fb) }
        }
    }

    fun removeAthleteReassignmentRule(sensor: String, fromDate: String) {
        updatePersisted { cur ->
            val nextRules = cur.athleteReassignmentRules.filterNot {
                it.sensor.equals(sensor, ignoreCase = true) && it.fromDate == fromDate
            }
            cur.copy(
                athleteReassignmentRules = nextRules,
                pendingProfileSync = true
            )
        }
        scheduleAutoSaveProfilesToDrive()
        showToast("Regel für $sensor ab $fromDate entfernt.")
    }

    fun reassignSingleHistorySession(sessionId: String, targetAthleteName: String) {
        val cleanName = targetAthleteName.trim()
        if (cleanName.isEmpty()) return
        var updatedSession: HistorySession? = null
        var createdProfile = false
        var resolvedTargetName = cleanName
        updatePersisted { cur ->
            val existingProf = cur.profiles.find { it.name.trim().equals(cleanName, ignoreCase = true) }
            val targetProf = existingProf ?: AthleteProfile(
                id = "ath_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
                name = cleanName,
                maxHr = 195,
                restHr = 55
            ).also { createdProfile = true }
            resolvedTargetName = targetProf.name
            val nextProfiles = if (existingProf != null) cur.profiles else cur.profiles + targetProf
            val nextOverrides = cur.sessionAthleteOverrides.toMutableMap()
            val nextHistory = cur.history.map { h ->
                if (h.id == sessionId) {
                    val oldName = TrackPulseMath.getEntryAthleteName(cur, h)
                    val newNotes = TrackPulseMath.replaceAthleteInNotes(h.notes, targetProf.name, oldName)
                    val newTitle = TrackPulseMath.replaceAthleteInTitle(h.title, targetProf.name, oldName)
                    val composite = "${h.sensor}|${TrackPulseMath.makeDateTimeKey(h.date, h.time)}"
                    nextOverrides[composite] = targetProf.name
                    h.copy(athleteName = targetProf.name, notes = newNotes, title = newTitle).also {
                        updatedSession = it
                    }
                } else h
            }
            val withChanges = cur.copy(
                profiles = nextProfiles,
                history = nextHistory,
                sessionAthleteOverrides = nextOverrides,
                pendingProfileSync = true
            )
            TrackPulseMath.applyHistoricalHrToProfiles(withChanges).updatedState
        }
        val sess = updatedSession ?: return
        scheduleAutoSaveProfilesToDrive()
        val url = _uiState.value.persisted.sheetsWebAppUrl.trim()
        if (url.startsWith("https://script.google.com/")) {
            viewModelScope.launch {
                val persistedNow = _uiState.value.persisted
                val folderId = persistedNow.driveFolderId.ifBlank { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
                val row = TrackPulseMath.buildSheetsRowForSession(persistedNow, sess)
                try {
                    val res = sheetsClient.reassignAthleteInSheets(
                        webAppUrl = url,
                        folderId = folderId,
                        sensor = sess.sensor,
                        fromDate = sess.date,
                        athleteName = resolvedTargetName,
                        rows = listOf(row),
                        alsoAssignSensor = false
                    )
                    if (res.ok && res.scriptSupported) {
                        val driveHint = if (res.driveFilesRenamed > 0) " & ${res.driveFilesRenamed} Drive-Datei(en) umbenannt" else ""
                        showToast("✅ Einheit auf $resolvedTargetName umgestellt & in Sheets aktualisiert$driveHint")
                    } else {
                        showToast("✅ Einheit dauerhaft lokal auf $resolvedTargetName umgestellt")
                    }
                } catch (_: Exception) {
                    showToast("✅ Einheit dauerhaft lokal auf $resolvedTargetName umgestellt")
                }
            }
        } else {
            showToast("✅ Einheit auf $resolvedTargetName umgestellt")
        }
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

                val mergedRulesMap = LinkedHashMap<String, SensorAthleteRule>()
                parsed.athleteReassignmentRules.forEach { r ->
                    mergedRulesMap["${r.sensor.lowercase()}|${r.fromDate}"] = r
                }
                cur.athleteReassignmentRules.forEach { r ->
                    mergedRulesMap.putIfAbsent("${r.sensor.lowercase()}|${r.fromDate}", r)
                }
                val mergedOverrides = LinkedHashMap<String, String>()
                mergedOverrides.putAll(parsed.sessionAthleteOverrides)
                cur.sessionAthleteOverrides.forEach { (k, v) -> mergedOverrides.putIfAbsent(k, v) }

                cur.copy(
                    profiles = parsed.profiles,
                    sensorMapping = mergedMapping,
                    athleteReassignmentRules = mergedRulesMap.values.toList(),
                    sessionAthleteOverrides = mergedOverrides,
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

    private fun scheduleAutoSaveProfilesToDrive(silent: Boolean = false) {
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
            pushProfilesToCloudSuspend(silent = silent)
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
                athleteReassignmentRules = persisted.athleteReassignmentRules,
                sessionAthleteOverrides = persisted.sessionAthleteOverrides,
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

                // Ensure profiles exist for any athlete referenced in persisted reassignment rules/overrides
                (cur.athleteReassignmentRules.map { it.athleteName } + cur.sessionAthleteOverrides.values)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase() }
                    .forEach { ruleName ->
                        if (profiles.none { it.name.trim().equals(ruleName, ignoreCase = true) }) {
                            profiles.add(
                                AthleteProfile(
                                    id = "ath_rule_${UUID.randomUUID().toString().take(6)}",
                                    name = ruleName,
                                    maxHr = 195,
                                    restHr = 55
                                )
                            )
                        }
                    }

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
                    // Never overwrite an already-configured local/Drive sensor mapping with stale Sheets Übersicht
                    val existingMappedId = mapping[sensorName]
                    val hasValidExistingMapping = !existingMappedId.isNullOrEmpty() &&
                        profiles.any { it.id == existingMappedId }
                    if (!hasValidExistingMapping) {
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
                        val ruleAthlete = TrackPulseMath.resolveRuleAthleteForSession(
                            cur,
                            sensorName,
                            dateStr,
                            timeStr
                        )
                        val noteAthlete = TrackPulseMath.extractAthleteFromNotes(
                            r.notes,
                            profiles.map { it.name }
                        )
                        val hasLaterRuleForSensor = cur.athleteReassignmentRules.any {
                            it.sensor.equals(sensorName, ignoreCase = true)
                        }
                        val sheetOverviewAthlete = data.athletes[sensorName]?.trim()
                            ?.takeIf { it.isNotEmpty() && it != "-" && it != "–" }
                        val resolvedAthleteName = ruleAthlete
                            ?: noteAthlete?.takeIf { it.isNotBlank() }
                            ?: existing?.athleteName?.takeIf { it.isNotBlank() }
                            ?: (if (hasLaterRuleForSensor) sheetOverviewAthlete else null)
                            ?: mappedProf?.name.orEmpty()
                        val resolvedNotes = if (ruleAthlete != null) {
                            TrackPulseMath.replaceAthleteInNotes(r.notes, ruleAthlete, noteAthlete.orEmpty())
                        } else {
                            r.notes
                        }
                        val baseTitle = r.title.ifBlank {
                            if (resolvedAthleteName.isNotBlank()) "Einheit – $resolvedAthleteName" else "Einheit"
                        }
                        val resolvedTitle = if (ruleAthlete != null && !noteAthlete.isNullOrBlank() &&
                            !noteAthlete.equals(ruleAthlete, ignoreCase = true)
                        ) {
                            TrackPulseMath.replaceAthleteInTitle(baseTitle, ruleAthlete, noteAthlete)
                        } else {
                            baseTitle
                        }

                        if (existing != null && !hasSheetHrData && ((existing.avgHr ?: 0) > 0 || existing.samplesCount > 0)) {
                            // Keep richer local 0x22 session rather than overwriting with an empty 0x21 Sheets placeholder
                            val targetAth = ruleAthlete ?: noteAthlete
                            mergedHistory.add(
                                if (targetAth != null && !existing.athleteName.equals(targetAth, ignoreCase = true)) {
                                    existing.copy(
                                        athleteName = targetAth,
                                        notes = if (ruleAthlete != null) {
                                            TrackPulseMath.replaceAthleteInNotes(existing.notes, ruleAthlete, existing.athleteName)
                                        } else existing.notes,
                                        title = if (ruleAthlete != null) {
                                            TrackPulseMath.replaceAthleteInTitle(existing.title, ruleAthlete, existing.athleteName)
                                        } else existing.title
                                    )
                                } else existing
                            )
                        } else {
                            mergedHistory.add(
                                HistorySession(
                                    id = existing?.id ?: "gs_${sensorName}_${dateStr}_$timeStr",
                                    sensor = sensorName,
                                    athleteName = resolvedAthleteName,
                                    date = dateStr,
                                    time = timeStr,
                                    source = r.source.ifBlank { "Google Sheets" },
                                    title = resolvedTitle,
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
                                    notes = resolvedNotes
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
                knownBleDevices = known,
                selectedBleSensorName = sensorName,
                selectedBleSensorAddress = address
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
            val nextAthletes = if (st.activeAthletes.any { it.macAddress == address }) {
                st.activeAthletes
            } else {
                st.activeAthletes + newAthlete
            }
            st.copy(
                activeAthletes = nextAthletes,
                logPasteSelectedSensor = sensorName,
                sheetsSyncSelectedSensor = sensorName
            )
        }
        syncHrvSensorSelection()
        setBleConnectionHint("Verbunden", "ok")
    }

    override fun onLiveDisconnected(address: String, sensorName: String) {
        _uiState.update { st ->
            st.copy(activeAthletes = st.activeAthletes.filterNot { it.macAddress == address })
        }
        syncHrvSensorSelection()
        setBleConnectionHint("Getrennt", "warn")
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
        gattAutoConnectJob?.cancel()
        gattAutoConnectJob = null
        bleManager.stopTargetedSilentScan()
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
                knownBleDevices = known,
                selectedBleSensorName = sensorName,
                selectedBleSensorAddress = address
            )
        }
        _uiState.update {
            it.copy(
                logPasteSelectedSensor = sensorName,
                sheetsSyncSelectedSensor = sensorName,
                gatt = it.gatt.copy(
                    isAutoConnecting = false,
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
                    isAutoConnecting = false,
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
