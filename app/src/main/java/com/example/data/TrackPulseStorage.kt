package com.example.data

import android.content.Context
import com.example.model.AthleteProfile
import com.example.model.DeviceInfoRecord
import com.example.model.DriveProfilesPayload
import com.example.model.HistorySession
import com.example.model.HrvSummary
import com.example.model.IntervalStep
import com.example.model.IntervalUnit
import com.example.model.KnownBleDevice
import com.example.model.PersistedAppState
import com.example.model.SavedIntervalProgram
import com.example.model.SensorAthleteRule
import com.example.model.TrackPulseConstants
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

class TrackPulseStorage(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val stateFile: File
        get() = File(context.filesDir, "trackpulse_coach_v10_state.json")

    fun loadState(): PersistedAppState {
        return try {
            if (!stateFile.exists()) return PersistedAppState()
            val text = stateFile.readText(Charsets.UTF_8)
            parseBackupJson(text, PersistedAppState())
        } catch (_: Exception) {
            PersistedAppState()
        }
    }

    fun saveState(state: PersistedAppState) {
        try {
            val tmp = File(context.filesDir, "trackpulse_coach_v10_state.tmp")
            tmp.writeText(json.encodeToString(state), Charsets.UTF_8)
            tmp.renameTo(stateFile)
        } catch (_: Exception) {
        }
    }

    fun exportBackupJson(state: PersistedAppState, stripWebAppUrl: Boolean = false): String {
        val toSave = if (stripWebAppUrl) state.copy(sheetsWebAppUrl = "") else state
        return json.encodeToString(toSave)
    }

    fun parseProfilesJson(rawJson: String): DriveProfilesPayload {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val profiles = parseProfilesArray(root["profiles"]?.asJsonArrayOrNull()) ?: emptyList()

        val sensorMapping = mutableMapOf<String, String>()
        root["sensorMapping"]?.asJsonObjectOrNull()?.forEach { (k, v) ->
            sensorMapping[k] = v.asStringOrEmpty()
        }

        val athletesBySensor = mutableMapOf<String, String>()
        root["athletesBySensor"]?.asJsonObjectOrNull()?.forEach { (k, v) ->
            athletesBySensor[k] = v.asStringOrEmpty()
        }

        val rules = parseReassignmentRulesArray(root["athleteReassignmentRules"]?.asJsonArrayOrNull())
            ?: emptyList()
        val overrides = parseStringMap(root["sessionAthleteOverrides"]?.asJsonObjectOrNull())
            ?: emptyMap()

        return DriveProfilesPayload(
            schemaVersion = root.intVal("schemaVersion") ?: 1,
            updatedAt = root.str("updatedAt").orEmpty(),
            folderId = extractDriveFolderId(root.str("folderId").orEmpty()),
            profiles = profiles,
            sensorMapping = sensorMapping,
            athletesBySensor = athletesBySensor,
            athleteReassignmentRules = rules,
            sessionAthleteOverrides = overrides
        )
    }

    /**
     * Tolerant parser that handles both native Android JSON backups and original
     * TrackPulse Coach Web PWA JSON backups (where numeric fields like avgHr or
     * distance can be empty strings "").
     */
    fun parseBackupJson(rawJson: String, base: PersistedAppState): PersistedAppState {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val theme = root["theme"]?.jsonPrimitive?.contentOrNull?.let {
            if (it == "sunlight") "sunlight" else "dark"
        } ?: base.theme

        val autoAssign = root["autoAssignLast3"]?.jsonPrimitive?.booleanOrNull ?: base.autoAssignLast3

        val url = root["sheetsWebAppUrl"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() } ?: base.sheetsWebAppUrl

        val driveFolderId = root["driveFolderId"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { extractDriveFolderId(it) }
            ?: base.driveFolderId.ifBlank { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }

        val pendingProfileSync = root["pendingProfileSync"]?.jsonPrimitive?.booleanOrNull
            ?: base.pendingProfileSync

        val lastProfilesSyncAt = root["lastProfilesSyncAt"]?.jsonPrimitive?.contentOrNull
            ?: base.lastProfilesSyncAt

        val lastHistorySyncAt = root["lastHistorySyncAt"]?.jsonPrimitive?.contentOrNull
            ?: base.lastHistorySyncAt

        val profiles = parseProfilesArray(root["profiles"]?.asJsonArrayOrNull()) ?: base.profiles

        val sensorMapping = base.sensorMapping.toMutableMap()
        root["sensorMapping"]?.asJsonObjectOrNull()?.forEach { (k, v) ->
            sensorMapping[k] = v.asStringOrEmpty()
        }
        TrackPulseConstants.KNOWN_SENSORS.forEach { s ->
            sensorMapping.putIfAbsent(s, "")
        }

        val history = root["history"]?.asJsonArrayOrNull()?.mapNotNull { el ->
            val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val samples = obj["samples"]?.asJsonArrayOrNull()?.mapNotNull { it.asIntOrNull() }.orEmpty()
            val hrvObj = obj["hrv"]?.asJsonObjectOrNull()
            val hrv = hrvObj?.let {
                HrvSummary(
                    rmssd = it.doubleVal("rmssd") ?: 0.0,
                    sdnn = it.doubleVal("sdnn") ?: 0.0,
                    pnn50 = it.doubleVal("pnn50") ?: 0.0,
                    count = it.intVal("count") ?: 0,
                    rejected = it.intVal("rejected") ?: 0
                )
            }
            HistorySession(
                id = id,
                sensor = obj.str("sensor").orEmpty(),
                athleteName = obj.str("athleteName").orEmpty(),
                date = obj.str("date").orEmpty(),
                time = obj.str("time").orEmpty(),
                source = obj.str("source").orEmpty(),
                title = obj.str("title").orEmpty(),
                duration = obj.str("duration").orEmpty(),
                distance = obj.intVal("distance"),
                avgHr = obj.intVal("avgHr"),
                maxHr = obj.intVal("maxHr"),
                minHr = obj.intVal("minHr"),
                samplesCount = obj.intVal("samplesCount") ?: samples.size,
                samples = samples,
                avgCadence = obj.intVal("avgCadence"),
                maxCadence = obj.intVal("maxCadence"),
                hrv = hrv,
                notes = obj.str("notes").orEmpty()
            )
        } ?: base.history

        val sheetsRefs = base.sheetsRefs.toMutableMap()
        root["sheetsRefs"]?.asJsonObjectOrNull()?.forEach { (k, v) ->
            sheetsRefs[k] = v.asJsonArrayOrNull()?.mapNotNull { it.asStringOrNull() }.orEmpty()
        }

        val sheetsIncompleteRefs = base.sheetsIncompleteRefs.toMutableMap()
        root["sheetsIncompleteRefs"]?.asJsonObjectOrNull()?.forEach { (k, v) ->
            sheetsIncompleteRefs[k] = v.asJsonArrayOrNull()?.mapNotNull { it.asStringOrNull() }.orEmpty()
        }

        val deviceInfo = base.deviceInfo.toMutableMap()
        root["deviceInfo"]?.asJsonObjectOrNull()?.forEach { (k, v) ->
            val obj = v.asJsonObjectOrNull() ?: return@forEach
            deviceInfo[k] = DeviceInfoRecord(
                model = obj.str("model"),
                hw = obj.str("hw"),
                fw = obj.str("fw"),
                sw = obj.str("sw"),
                battery = obj.intVal("battery"),
                batteryAt = obj.str("batteryAt")
            )
        }

        val knownBleDevices = root["knownBleDevices"]?.asJsonArrayOrNull()?.mapNotNull { el ->
            val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val addr = obj.str("address") ?: return@mapNotNull null
            val name = obj.str("name").orEmpty()
            KnownBleDevice(addr, name)
        } ?: base.knownBleDevices

        val selectedBleSensorName = root.str("selectedBleSensorName") ?: base.selectedBleSensorName
        val selectedBleSensorAddress = root.str("selectedBleSensorAddress") ?: base.selectedBleSensorAddress

        val recentIntervalPrograms = root["recentIntervalPrograms"]?.asJsonArrayOrNull()?.mapNotNull { el ->
            val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val progDistUnit = if (obj.str("distanceUnit").equals("SEC", ignoreCase = true)) IntervalUnit.SEC else IntervalUnit.M
            val progTpUnit = if (obj.str("trabPauseUnit").equals("SEC", ignoreCase = true)) IntervalUnit.SEC else IntervalUnit.M
            val progTargetCols = obj["targetColumns"]?.asJsonArrayOrNull()
                ?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
                ?.takeIf { it.isNotEmpty() }
                ?: TrackPulseConstants.DEFAULT_TARGET_COLUMNS
            val steps = obj["steps"]?.asJsonArrayOrNull()?.mapNotNull { sEl ->
                val sObj = sEl.asJsonObjectOrNull() ?: return@mapNotNull null
                val sId = sObj.str("id") ?: "step_${System.nanoTime()}"
                val sDistUnit = sObj.str("distanceUnit")?.let {
                    if (it.equals("SEC", ignoreCase = true)) IntervalUnit.SEC else IntervalUnit.M
                } ?: progDistUnit
                val sTpUnit = sObj.str("trabPauseUnit")?.let {
                    if (it.equals("SEC", ignoreCase = true)) IntervalUnit.SEC else IntervalUnit.M
                } ?: progTpUnit
                val rawPace = sObj.str("targetPace").orEmpty()
                val rawValues = sObj["targetValues"]?.asJsonArrayOrNull()
                    ?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
                    ?: if (rawPace.isNotBlank()) listOf(rawPace) else emptyList()
                val normalizedValues = List(progTargetCols.size.coerceAtLeast(1)) { idx ->
                    rawValues.getOrElse(idx) { "" }
                }
                IntervalStep(
                    id = sId,
                    distanceM = sObj.str("distanceM").orEmpty(),
                    trabPauseM = sObj.str("trabPauseM").orEmpty(),
                    targetPace = normalizedValues.firstOrNull().orEmpty(),
                    targetValues = normalizedValues,
                    distanceUnit = sDistUnit,
                    trabPauseUnit = sTpUnit
                )
            }.orEmpty()
            if (steps.isEmpty()) return@mapNotNull null
            SavedIntervalProgram(
                id = id,
                name = name,
                steps = steps,
                distanceUnit = progDistUnit,
                trabPauseUnit = progTpUnit,
                targetColumns = progTargetCols,
                savedAt = obj.str("savedAt").orEmpty()
            )
        }?.take(TrackPulseConstants.MAX_RECENT_INTERVAL_PROGRAMS)
            ?.takeIf { it.isNotEmpty() }
            ?: base.recentIntervalPrograms

        val athleteReassignmentRules = parseReassignmentRulesArray(
            root["athleteReassignmentRules"]?.asJsonArrayOrNull()
        ) ?: base.athleteReassignmentRules

        val sessionAthleteOverrides = parseStringMap(
            root["sessionAthleteOverrides"]?.asJsonObjectOrNull()
        ) ?: base.sessionAthleteOverrides

        return PersistedAppState(
            theme = theme,
            profiles = profiles,
            sensorMapping = sensorMapping,
            autoAssignLast3 = autoAssign,
            history = history,
            sheetsRefs = sheetsRefs,
            sheetsIncompleteRefs = sheetsIncompleteRefs,
            sheetsWebAppUrl = url,
            driveFolderId = driveFolderId,
            pendingProfileSync = pendingProfileSync,
            lastProfilesSyncAt = lastProfilesSyncAt,
            lastHistorySyncAt = lastHistorySyncAt,
            deviceInfo = deviceInfo,
            knownBleDevices = knownBleDevices,
            selectedBleSensorName = selectedBleSensorName,
            selectedBleSensorAddress = selectedBleSensorAddress,
            recentIntervalPrograms = recentIntervalPrograms,
            athleteReassignmentRules = athleteReassignmentRules,
            sessionAthleteOverrides = sessionAthleteOverrides
        )
    }

    private fun parseReassignmentRulesArray(arr: JsonArray?): List<SensorAthleteRule>? {
        return arr?.mapNotNull { el ->
            val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val sensor = obj.str("sensor")?.trim().orEmpty()
            val fromDate = obj.str("fromDate")?.trim().orEmpty()
            val athleteName = obj.str("athleteName")?.trim().orEmpty()
            if (sensor.isEmpty() || fromDate.isEmpty() || athleteName.isEmpty()) return@mapNotNull null
            SensorAthleteRule(sensor = sensor, fromDate = fromDate, athleteName = athleteName)
        }
    }

    private fun parseStringMap(obj: JsonObject?): Map<String, String>? {
        if (obj == null) return null
        val out = LinkedHashMap<String, String>()
        obj.forEach { (k, v) ->
            val value = v.asStringOrEmpty().trim()
            if (k.isNotBlank() && value.isNotEmpty()) out[k] = value
        }
        return out
    }

    private fun parseProfilesArray(arr: JsonArray?): List<AthleteProfile>? {
        return arr?.mapNotNull { el ->
            val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            AthleteProfile(
                id = id,
                name = name,
                maxHr = obj.intVal("maxHr") ?: 195,
                restHr = obj.intVal("restHr") ?: 55,
                note = obj.str("note").orEmpty(),
                sex = if (obj.str("sex") == "w") "w" else "m",
                weight = obj.doubleVal("weight") ?: 70.0,
                age = obj.intVal("age") ?: 25
            )
        }
    }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement.asJsonArrayOrNull(): JsonArray? = this as? JsonArray
    private fun JsonElement.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement.asStringOrEmpty(): String = asStringOrNull().orEmpty()
    private fun JsonElement.asIntOrNull(): Int? {
        val p = this as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.doubleOrNull?.toInt() ?: p.contentOrNull?.toIntOrNull()
    }
    private fun JsonObject.str(key: String): String? = this[key]?.asStringOrNull()
    private fun JsonObject.intVal(key: String): Int? = this[key]?.asIntOrNull()
    private fun JsonObject.doubleVal(key: String): Double? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.doubleOrNull ?: p.contentOrNull?.replace(',', '.')?.toDoubleOrNull()
    }

    companion object {
        private val DRIVE_FOLDER_URL_REGEX = Regex("""/folders/([a-zA-Z0-9_-]+)""")

        fun extractDriveFolderId(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID
            val match = DRIVE_FOLDER_URL_REGEX.find(trimmed)
            return if (match != null) match.groupValues[1] else trimmed.substringBefore("?").substringBefore("/")
        }
    }
}
