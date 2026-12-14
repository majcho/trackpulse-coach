package com.example.network

import com.example.model.AthleteProfile
import com.example.model.DeviceInfoRecord
import com.example.model.SensorAthleteRule
import com.example.model.TrackPulseConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class SheetRemoteRow(
    val date: String,
    val time: String,
    val source: String,
    val title: String,
    val duration: String,
    val distance: Int?,
    val avgHr: Int?,
    val maxHr: Int?,
    val minHr: Int?,
    val samplesCount: Int,
    val notes: String
)

data class SheetsSyncResponse(
    val ok: Boolean,
    val error: String? = null,
    val athletes: Map<String, String> = emptyMap(),
    val sessions: Map<String, List<SheetRemoteRow>> = emptyMap()
)

data class SheetsUploadResult(
    val ok: Boolean,
    val error: String? = null,
    val added: Int = 0,
    val updated: Int = 0,
    val skipped: Int = 0,
    val filteredDuration: Int = 0,
    val filteredHr: Int = 0,
    val driveFilesCreated: Int = 0,
    val deviceUpdated: Int = 0
)

data class RawArchivePayload(
    val sensor: String,
    val athlete: String,
    val date: String,
    val time: String,
    val samples: List<Int>
)

data class CloudBackupSaveResult(
    val ok: Boolean,
    val error: String? = null,
    val fileName: String = "",
    val snapshotName: String = "",
    val savedAt: String = ""
)

data class CloudBackupLoadResult(
    val ok: Boolean,
    val error: String? = null,
    val fileName: String = "",
    val updatedAt: String = "",
    val backupJson: String = "{}"
)

data class DriveProfilesLoadResult(
    val ok: Boolean,
    val error: String? = null,
    val profilesJson: String = "{}",
    val fileName: String = "",
    val updatedAt: String = "",
    val usedFallback: Boolean = false,
    val notFound: Boolean = false
)

data class DriveProfilesSaveResult(
    val ok: Boolean,
    val error: String? = null,
    val fileName: String = "",
    val savedAt: String = "",
    val overviewUpdated: Int = 0,
    val usedFallback: Boolean = false
)

data class AthleteReassignSheetsResult(
    val ok: Boolean,
    val updatedInSheets: Int = 0,
    val driveFilesRenamed: Int = 0,
    val scriptSupported: Boolean = false,
    val error: String? = null
)

class GoogleSheetsClient {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchFromSheets(webAppUrl: String): SheetsSyncResponse = withContext(Dispatchers.IO) {
        val body = httpGetFollowRedirects(webAppUrl)
        val root = parseJsonObjectOrThrow(body)
        val ok = root["ok"]?.asBool() == true
        if (!ok) {
            return@withContext SheetsSyncResponse(
                ok = false,
                error = root["error"]?.asStr() ?: "Unerwartete Antwort von doGet()"
            )
        }

        val athletes = mutableMapOf<String, String>()
        (root["athletes"] as? JsonObject)?.forEach { (k, v) ->
            athletes[k] = v.asStr().orEmpty()
        }

        val sessions = mutableMapOf<String, List<SheetRemoteRow>>()
        (root["sessions"] as? JsonObject)?.forEach { (sensorName, arrEl) ->
            val rows = (arrEl as? JsonArray)?.mapNotNull { rowEl ->
                val obj = rowEl as? JsonObject ?: return@mapNotNull null
                SheetRemoteRow(
                    date = obj["date"]?.asStr().orEmpty(),
                    time = obj["time"]?.asStr().orEmpty(),
                    source = obj["source"]?.asStr().orEmpty(),
                    title = obj["title"]?.asStr().orEmpty(),
                    duration = obj["duration"]?.asStr().orEmpty(),
                    distance = obj["distance"]?.asIntOrNull(),
                    avgHr = obj["avgHr"]?.asIntOrNull(),
                    maxHr = obj["maxHr"]?.asIntOrNull(),
                    minHr = obj["minHr"]?.asIntOrNull(),
                    samplesCount = obj["samplesCount"]?.asIntOrNull() ?: 0,
                    notes = obj["notes"]?.asStr().orEmpty()
                )
            }.orEmpty()
            sessions[sensorName] = rows
        }

        SheetsSyncResponse(ok = true, athletes = athletes, sessions = sessions)
    }

    suspend fun fetchProfilesFromDrive(
        webAppUrl: String,
        folderId: String
    ): DriveProfilesLoadResult = withContext(Dispatchers.IO) {
        val safeFolder = folderId.trim().ifEmpty { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
        val sep = if (webAppUrl.contains("?")) "&" else "?"
        val encodedFolder = URLEncoder.encode(safeFolder, "UTF-8")
        val url = "${webAppUrl}${sep}action=getProfiles&folderId=$encodedFolder"

        try {
            val respBody = httpGetFollowRedirects(url)
            val root = parseJsonObjectOrThrow(respBody)
            val ok = root["ok"]?.asBool() == true

            // Detect whether an older Apps Script ignored action=getProfiles and returned default Sheets data
            val looksLikeDefaultSheets = root["sessions"] is JsonObject &&
                root["profiles"] == null &&
                root["data"] == null &&
                root["profilesData"] == null &&
                root["notFound"] == null

            if (ok && !looksLikeDefaultSheets) {
                val notFound = root["notFound"]?.asBool() == true
                if (notFound) {
                    return@withContext DriveProfilesLoadResult(
                        ok = true,
                        notFound = true,
                        fileName = root["fileName"]?.asStr() ?: TrackPulseConstants.PROFILES_DRIVE_FILENAME
                    )
                }
                val payloadElement: JsonElement? = root["data"]
                    ?: root["profilesData"]
                    ?: root["backup"]
                    ?: if (root["profiles"] is JsonArray) root else null

                if (payloadElement != null) {
                    return@withContext DriveProfilesLoadResult(
                        ok = true,
                        profilesJson = payloadElement.toString(),
                        fileName = root["fileName"]?.asStr() ?: TrackPulseConstants.PROFILES_DRIVE_FILENAME,
                        updatedAt = root["updatedAt"]?.asStr().orEmpty(),
                        usedFallback = false,
                        notFound = false
                    )
                }
            }
        } catch (_: Exception) {
            // Fall through to backwards-compatible getBackup fallback below
        }

        // Backwards-compatible fallback to action=getBackup
        return@withContext try {
            val fallback = loadBackupFromDrive(webAppUrl)
            if (fallback.ok) {
                DriveProfilesLoadResult(
                    ok = true,
                    profilesJson = fallback.backupJson,
                    fileName = fallback.fileName,
                    updatedAt = fallback.updatedAt,
                    usedFallback = true,
                    notFound = false
                )
            } else {
                val errLower = fallback.error.orEmpty().lowercase()
                if (errLower.contains("nicht gefunden") || errLower.contains("not found") || errLower.contains("kein backup")) {
                    DriveProfilesLoadResult(ok = true, notFound = true, usedFallback = true)
                } else {
                    DriveProfilesLoadResult(ok = false, error = fallback.error, usedFallback = true)
                }
            }
        } catch (e: Exception) {
            DriveProfilesLoadResult(ok = false, error = e.message ?: e::class.java.simpleName, usedFallback = true)
        }
    }

    suspend fun saveProfilesToDriveAndSheets(
        webAppUrl: String,
        folderId: String,
        profiles: List<AthleteProfile>,
        sensorMapping: Map<String, String>,
        athletesBySensor: Map<String, String>,
        athleteReassignmentRules: List<SensorAthleteRule> = emptyList(),
        sessionAthleteOverrides: Map<String, String> = emptyMap(),
        updatedAt: String,
        fallbackFullBackupJson: String
    ): DriveProfilesSaveResult = withContext(Dispatchers.IO) {
        val safeFolder = folderId.trim().ifEmpty { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
        val payload = buildJsonObject {
            put("action", "saveProfiles")
            put("folderId", safeFolder)
            put("fileName", TrackPulseConstants.PROFILES_DRIVE_FILENAME)
            put("updatedAt", updatedAt)
            put("profiles", buildJsonArray {
                profiles.forEach { p ->
                    add(buildJsonObject {
                        put("id", p.id)
                        put("name", p.name)
                        put("maxHr", p.maxHr)
                        put("restHr", p.restHr)
                        put("note", p.note)
                        put("sex", p.sex)
                        put("weight", p.weight)
                        put("age", p.age)
                    })
                }
            })
            put("sensorMapping", buildJsonObject {
                sensorMapping.forEach { (k, v) -> put(k, v) }
            })
            put("athletesBySensor", buildJsonObject {
                athletesBySensor.forEach { (k, v) -> put(k, v) }
            })
            put("athleteReassignmentRules", buildJsonArray {
                athleteReassignmentRules.forEach { r ->
                    add(buildJsonObject {
                        put("sensor", r.sensor)
                        put("fromDate", r.fromDate)
                        put("athleteName", r.athleteName)
                    })
                }
            })
            put("sessionAthleteOverrides", buildJsonObject {
                sessionAthleteOverrides.forEach { (k, v) -> put(k, v) }
            })
        }

        val respBody = httpPostFollowRedirects(webAppUrl, payload.toString())
        val root = parseJsonObjectOrThrow(respBody)
        val ok = root["ok"]?.asBool() == true

        val handledSaveProfiles = ok && (
            root["action"]?.asStr() == "saveProfiles" ||
                root["profilesSaved"] != null ||
                root["overviewUpdated"] != null ||
                root["fileName"]?.asStr()?.contains("profile", ignoreCase = true) == true ||
                root["folderId"] != null
            )

        if (handledSaveProfiles) {
            return@withContext DriveProfilesSaveResult(
                ok = true,
                fileName = root["fileName"]?.asStr() ?: TrackPulseConstants.PROFILES_DRIVE_FILENAME,
                savedAt = root["savedAt"]?.asStr() ?: updatedAt,
                overviewUpdated = root["overviewUpdated"]?.asIntOrNull() ?: 0,
                usedFallback = false
            )
        }

        // Backwards-compatible fallback: older Apps Script without saveProfiles -> use saveBackup
        val fb = saveBackupToDrive(webAppUrl, fallbackFullBackupJson)
        if (fb.ok) {
            return@withContext DriveProfilesSaveResult(
                ok = true,
                fileName = fb.fileName,
                savedAt = fb.savedAt.ifBlank { updatedAt },
                overviewUpdated = 0,
                usedFallback = true
            )
        }

        DriveProfilesSaveResult(
            ok = false,
            error = root["error"]?.asStr() ?: fb.error ?: "Speichern in Drive fehlgeschlagen",
            usedFallback = true
        )
    }

    suspend fun sendToSheets(
        webAppUrl: String,
        bySensor: Map<String, List<List<String>>>,
        rawArchives: List<RawArchivePayload>,
        applyFilters: Boolean,
        deviceInfo: Map<String, DeviceInfoRecord>
    ): SheetsUploadResult = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("bySensor", buildJsonObject {
                bySensor.forEach { (sensor, rows) ->
                    put(sensor, buildJsonArray {
                        rows.forEach { row ->
                            add(buildJsonArray {
                                row.forEachIndexed { idx, cell ->
                                    // Numeric columns: 5 (distance), 6 (avgHr), 7 (maxHr), 8 (minHr), 9 (samplesCount), 11 (calories)
                                    val asNum = if (idx in setOf(5, 6, 7, 8, 9, 11)) cell.toIntOrNull() else null
                                    if (asNum != null) add(JsonPrimitive(asNum)) else add(JsonPrimitive(cell))
                                }
                            })
                        }
                    })
                }
            })
            put("rawArchives", buildJsonArray {
                rawArchives.forEach { arch ->
                    add(buildJsonObject {
                        put("sensor", arch.sensor)
                        put("athlete", arch.athlete)
                        put("date", arch.date)
                        put("time", arch.time)
                        put("samples", buildJsonArray {
                            arch.samples.forEach { add(JsonPrimitive(it)) }
                        })
                    })
                }
            })
            put("applyFilters", applyFilters)
            put("deviceInfo", buildJsonObject {
                deviceInfo.forEach { (sensor, info) ->
                    put(sensor, buildJsonObject {
                        info.model?.let { put("model", it) }
                        info.hw?.let { put("hw", it) }
                        info.fw?.let { put("fw", it) }
                        info.sw?.let { put("sw", it) }
                        info.battery?.let { put("battery", it) }
                        info.batteryAt?.let { put("batteryAt", it) }
                    })
                }
            })
        }

        val respBody = httpPostFollowRedirects(webAppUrl, payload.toString())
        val root = parseJsonObjectOrThrow(respBody)
        val ok = root["ok"]?.asBool() == true
        if (!ok) {
            return@withContext SheetsUploadResult(
                ok = false,
                error = root["error"]?.asStr() ?: "Unbekannte Antwort vom Skript"
            )
        }
        SheetsUploadResult(
            ok = true,
            added = root["added"]?.asIntOrNull() ?: 0,
            updated = root["updated"]?.asIntOrNull() ?: 0,
            skipped = root["skipped"]?.asIntOrNull() ?: 0,
            filteredDuration = root["filteredDuration"]?.asIntOrNull() ?: 0,
            filteredHr = root["filteredHr"]?.asIntOrNull() ?: 0,
            driveFilesCreated = root["driveFilesCreated"]?.asIntOrNull() ?: 0,
            deviceUpdated = root["deviceUpdated"]?.asIntOrNull() ?: 0
        )
    }

    suspend fun saveBackupToDrive(webAppUrl: String, backupJsonString: String): CloudBackupSaveResult =
        withContext(Dispatchers.IO) {
            val backupEl = json.parseToJsonElement(backupJsonString)
            val payload = buildJsonObject {
                put("action", "saveBackup")
                put("backup", backupEl)
            }
            val respBody = httpPostFollowRedirects(webAppUrl, payload.toString())
            val root = parseJsonObjectOrThrow(respBody)
            val ok = root["ok"]?.asBool() == true
            if (!ok) {
                return@withContext CloudBackupSaveResult(
                    ok = false,
                    error = root["error"]?.asStr() ?: "Unerwartete Antwort"
                )
            }
            CloudBackupSaveResult(
                ok = true,
                fileName = root["fileName"]?.asStr().orEmpty(),
                snapshotName = root["snapshotName"]?.asStr().orEmpty(),
                savedAt = root["savedAt"]?.asStr().orEmpty()
            )
        }

    suspend fun loadBackupFromDrive(webAppUrl: String): CloudBackupLoadResult =
        withContext(Dispatchers.IO) {
            val sep = if (webAppUrl.contains("?")) "&" else "?"
            val url = "${webAppUrl}${sep}action=getBackup"
            val respBody = httpGetFollowRedirects(url)
            val root = parseJsonObjectOrThrow(respBody)
            val ok = root["ok"]?.asBool() == true
            if (!ok) {
                return@withContext CloudBackupLoadResult(
                    ok = false,
                    error = root["error"]?.asStr() ?: "Unerwartete Antwort"
                )
            }
            CloudBackupLoadResult(
                ok = true,
                fileName = root["fileName"]?.asStr().orEmpty(),
                updatedAt = root["updatedAt"]?.asStr().orEmpty(),
                backupJson = root["backup"]?.toString() ?: "{}"
            )
        }

    suspend fun reassignAthleteInSheets(
        webAppUrl: String,
        folderId: String,
        sensor: String,
        fromDate: String,
        athleteName: String,
        rows: List<List<String>>,
        alsoAssignSensor: Boolean = true
    ): AthleteReassignSheetsResult = withContext(Dispatchers.IO) {
        val safeFolder = folderId.trim().ifEmpty { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }
        val payload = buildJsonObject {
            put("action", "reassignAthlete")
            put("folderId", safeFolder)
            put("sensor", sensor)
            put("fromDate", fromDate)
            put("athleteName", athleteName)
            put("alsoAssignSensor", alsoAssignSensor)
            put("updates", buildJsonArray {
                rows.forEach { r ->
                    add(buildJsonObject {
                        put("date", r.getOrElse(0) { "" })
                        put("time", r.getOrElse(1) { "" })
                        put("title", r.getOrElse(3) { "" })
                        put("notes", r.getOrElse(10) { "" })
                        put("calories", r.getOrElse(11) { "" })
                    })
                }
            })
        }
        val respBody = httpPostFollowRedirects(webAppUrl, payload.toString())
        val root = parseJsonObjectOrThrow(respBody)
        val ok = root["ok"]?.asBool() == true
        if (!ok) {
            return@withContext AthleteReassignSheetsResult(
                ok = false,
                error = root["error"]?.asStr() ?: "Unbekannte Antwort vom Skript"
            )
        }
        val handledReassign = root["action"]?.asStr() == "reassignAthlete" ||
            root["reassigned"] != null ||
            root["driveFilesRenamed"] != null
        val updatedCount = root["reassigned"]?.asIntOrNull() ?: root["updated"]?.asIntOrNull() ?: 0
        val driveRenamed = root["driveFilesRenamed"]?.asIntOrNull() ?: 0
        AthleteReassignSheetsResult(
            ok = true,
            updatedInSheets = updatedCount,
            driveFilesRenamed = driveRenamed,
            scriptSupported = handledReassign
        )
    }

    companion object {
        const val APPS_SCRIPT_PROFILES_SNIPPET = """// === TrackPulse Coach: Drive-Ordner Profile-Sync, Übersicht & Athlet-Umzuordnung ===
// 1. In doGet(e) ergänzen (vor der normalen Sheets-Abfrage):
//    if (e && e.parameter && e.parameter.action === "getProfiles") {
//      return handleGetProfiles_(e.parameter.folderId);
//    }
// 2. In doPost(e) ergänzen (nach JSON.parse(e.postData.contents)):
//    if (data && data.action === "saveProfiles") {
//      return handleSaveProfiles_(data);
//    }
//    if (data && data.action === "reassignAthlete") {
//      return handleReassignAthlete_(data);
//    }

const DEFAULT_PROFILES_FOLDER_ID = "1EQ_1u6Z9udW73ZvBPJ-RAxGy6YBObHxy";
const PROFILES_FILE_NAME = "trackpulse_profiles.json";

function handleGetProfiles_(folderId) {
  const fid = (folderId || DEFAULT_PROFILES_FOLDER_ID).trim();
  const folder = DriveApp.getFolderById(fid);
  const files = folder.getFilesByName(PROFILES_FILE_NAME);
  if (!files.hasNext()) {
    return ContentService.createTextOutput(JSON.stringify({
      ok: true, notFound: true, folderId: fid, fileName: PROFILES_FILE_NAME
    })).setMimeType(ContentService.MimeType.JSON);
  }
  const file = files.next();
  const parsed = JSON.parse(file.getBlob().getDataAsString("UTF-8"));
  return ContentService.createTextOutput(JSON.stringify({
    ok: true,
    folderId: fid,
    fileName: file.getName(),
    updatedAt: Utilities.formatDate(file.getLastUpdated(), Session.getScriptTimeZone(), "dd.MM.yyyy HH:mm"),
    data: parsed
  })).setMimeType(ContentService.MimeType.JSON);
}

function handleSaveProfiles_(data) {
  const fid = (data.folderId || DEFAULT_PROFILES_FOLDER_ID).trim();
  const folder = DriveApp.getFolderById(fid);
  const payload = {
    schemaVersion: 1,
    updatedAt: data.updatedAt || Utilities.formatDate(new Date(), Session.getScriptTimeZone(), "dd.MM.yyyy HH:mm"),
    folderId: fid,
    profiles: data.profiles || [],
    sensorMapping: data.sensorMapping || {},
    athletesBySensor: data.athletesBySensor || {},
    athleteReassignmentRules: data.athleteReassignmentRules || [],
    sessionAthleteOverrides: data.sessionAthleteOverrides || {}
  };
  const content = JSON.stringify(payload, null, 2);
  const files = folder.getFilesByName(PROFILES_FILE_NAME);
  let file;
  if (files.hasNext()) {
    file = files.next();
    file.setContent(content);
  } else {
    file = folder.createFile(PROFILES_FILE_NAME, content, MimeType.PLAIN_TEXT);
  }

  // Optional: Athleten-Spalte in Tabellenblatt "Übersicht" aktualisieren
  let overviewUpdated = 0;
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  const sheet = ss ? ss.getSheetByName("Übersicht") : null;
  if (sheet && data.athletesBySensor) {
    const vals = sheet.getDataRange().getValues();
    for (let r = 0; r < vals.length; r++) {
      const sensor = String(vals[r][0] || "").trim();
      if (sensor && Object.prototype.hasOwnProperty.call(data.athletesBySensor, sensor)) {
        const nextName = String(data.athletesBySensor[sensor] || "").trim();
        if (String(vals[r][1] || "").trim() !== nextName) {
          sheet.getRange(r + 1, 2).setValue(nextName);
          overviewUpdated++;
        }
      }
    }
  }

  return ContentService.createTextOutput(JSON.stringify({
    ok: true,
    action: "saveProfiles",
    folderId: fid,
    fileName: file.getName(),
    profilesSaved: payload.profiles.length,
    overviewUpdated: overviewUpdated,
    savedAt: payload.updatedAt
  })).setMimeType(ContentService.MimeType.JSON);
}

function deDateToIso_(deDate) {
  const m = String(deDate || "").trim().match(/^(\d{1,2})\.(\d{1,2})\.(\d{4})$/);
  if (!m) return "";
  const d = ("0" + m[1]).slice(-2);
  const mo = ("0" + m[2]).slice(-2);
  return m[3] + "-" + mo + "-" + d;
}

function replaceAthleteInNotesJs_(notes, newName) {
  const target = String(newName || "").trim();
  const parts = String(notes || "").split("|").map(function(s) { return s.trim(); }).filter(function(s) {
    return s && !/^Athlet\s*:/i.test(s) && s.toLowerCase() !== target.toLowerCase();
  });
  return ["Athlet: " + target].concat(parts).join(" | ");
}

function renameSensorDriveFiles_(folderId, sensorName, fromDateDe, newAthleteName) {
  const fromIso = deDateToIso_(fromDateDe);
  if (!fromIso || !sensorName || !newAthleteName) return 0;
  const safeAthlete = String(newAthleteName).trim().replace(/[^\wäöüÄÖÜß-]+/g, "_");
  const candidateFolders = [];
  const seenIds = {};
  function addFolder(f) {
    if (f && !seenIds[f.getId()]) {
      seenIds[f.getId()] = true;
      candidateFolders.push(f);
    }
  }
  try {
    const root = DriveApp.getFolderById((folderId || DEFAULT_PROFILES_FOLDER_ID).trim());
    const subs = root.getFoldersByName(sensorName);
    while (subs.hasNext()) addFolder(subs.next());
    addFolder(root);
  } catch (e) {}
  try {
    const tpFolders = DriveApp.getFoldersByName("TrackPulseCoach");
    while (tpFolders.hasNext()) {
      const tp = tpFolders.next();
      const subs = tp.getFoldersByName(sensorName);
      while (subs.hasNext()) addFolder(subs.next());
    }
  } catch (e) {}
  try {
    const direct = DriveApp.getFoldersByName(sensorName);
    while (direct.hasNext()) addFolder(direct.next());
  } catch (e) {}

  let renamed = 0;
  const escRe = /[.*+?^()|[\]\\{}$]/g;
  const escSensor = sensorName.replace(escRe, "\\$&");
  const fileRe = new RegExp("^(\\d{4}-\\d{2}-\\d{2})_(\\d{2}-\\d{2})_(.*?" + escSensor + ")_([^.]+)\\.(csv|png|json|txt)$", "i");
  candidateFolders.forEach(function(folder) {
    const files = folder.getFiles();
    while (files.hasNext()) {
      const file = files.next();
      const name = file.getName();
      const m = name.match(fileRe);
      if (!m) continue;
      const fileDateIso = m[1];
      const oldAth = m[4];
      const ext = m[5];
      if (fileDateIso >= fromIso && oldAth.toLowerCase() !== safeAthlete.toLowerCase()) {
        const nextName = m[1] + "_" + m[2] + "_" + m[3] + "_" + safeAthlete + "." + ext;
        file.setName(nextName);
        if (ext.toLowerCase() === "csv") {
          try {
            const txt = file.getBlob().getDataAsString("UTF-8");
            const escOld = oldAth.replace(escRe, "\\$&");
            const updatedTxt = txt.replace(new RegExp("\\b" + escOld + "\\b", "g"), String(newAthleteName).trim());
            if (updatedTxt !== txt) file.setContent(updatedTxt);
          } catch (err) {}
        }
        renamed++;
      }
    }
  });
  return renamed;
}

function handleReassignAthlete_(data) {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  const sensorName = String(data.sensor || "").trim();
  const newAthlete = String(data.athleteName || "").trim();
  const fromIso = deDateToIso_(data.fromDate);
  const sheet = ss ? ss.getSheetByName(sensorName) : null;
  if (!sheet) {
    return ContentService.createTextOutput(JSON.stringify({
      ok: false, error: "Tabellenblatt nicht gefunden: " + sensorName
    })).setMimeType(ContentService.MimeType.JSON);
  }
  const updates = data.updates || [];
  const byKey = {};
  updates.forEach(function(u) {
    const k = String(u.date || "").trim() + "|" + String(u.time || "").trim().slice(0, 5);
    byKey[k] = u;
  });
  const vals = sheet.getDataRange().getDisplayValues();
  let reassigned = 0;
  for (let r = 0; r < vals.length; r++) {
    const d = String(vals[r][0] || "").trim();
    const t = String(vals[r][1] || "").trim().slice(0, 5);
    const upd = byKey[d + "|" + t];
    const rowIso = deDateToIso_(d);
    if (upd) {
      if (upd.title) sheet.getRange(r + 1, 4).setValue(upd.title);
      if (upd.notes !== undefined) sheet.getRange(r + 1, 11).setValue(upd.notes);
      if (upd.calories) sheet.getRange(r + 1, 12).setValue(Number(upd.calories) || upd.calories);
      reassigned++;
    } else if (fromIso && rowIso && rowIso >= fromIso && newAthlete) {
      const oldTitle = String(vals[r][3] || "").trim();
      if (oldTitle) {
        const nextTitle = oldTitle.replace(/([–-]\s*)[^–-]+$/, "$1" + newAthlete);
        if (nextTitle !== oldTitle) sheet.getRange(r + 1, 4).setValue(nextTitle);
      }
      const nextNotes = replaceAthleteInNotesJs_(vals[r][10], newAthlete);
      sheet.getRange(r + 1, 11).setValue(nextNotes);
      reassigned++;
    }
  }
  if (data.alsoAssignSensor && newAthlete) {
    const overview = ss.getSheetByName("Übersicht");
    if (overview) {
      const ov = overview.getDataRange().getValues();
      for (let r = 0; r < ov.length; r++) {
        if (String(ov[r][0] || "").trim() === sensorName) {
          overview.getRange(r + 1, 2).setValue(newAthlete);
        }
      }
    }
  }
  const driveFilesRenamed = renameSensorDriveFiles_(data.folderId, sensorName, data.fromDate, newAthlete);
  return ContentService.createTextOutput(JSON.stringify({
    ok: true,
    action: "reassignAthlete",
    reassigned: reassigned,
    driveFilesRenamed: driveFilesRenamed
  })).setMimeType(ContentService.MimeType.JSON);
}"""

        fun buildAppsScriptSnippet(
            sensor: String = "sPulse06261825",
            fromDate: String = "08.12.2026",
            athleteName: String = "Felina",
            folderId: String = TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID
        ): String {
            val s = sensor.trim().ifEmpty { "sPulse06261825" }.replace("\"", "")
            val d = fromDate.trim().ifEmpty { "08.12.2026" }.replace("\"", "")
            val a = athleteName.trim().ifEmpty { "Felina" }.replace("\"", "")
            val fid = folderId.trim().ifEmpty { TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID }.replace("\"", "")
            val oneClickRunner = """
// === SOFORT-AUSFÜHRUNG (im Apps-Script-Editor oben auswählen & auf ▶ Ausführen klicken) ===
function einmalig_Umstellung_ausfuehren() {
  const res = handleReassignAthlete_({
    sensor: "$s",
    fromDate: "$d",
    athleteName: "$a",
    alsoAssignSensor: true,
    folderId: "$fid",
    updates: []
  });
  Logger.log(res.getContent());
}
""".trimStart()
            return oneClickRunner + "\n" + APPS_SCRIPT_PROFILES_SNIPPET
        }
    }

    private fun parseJsonObjectOrThrow(raw: String): JsonObject {
        val trimmed = raw.trim()
        if (trimmed.startsWith("<")) {
            val lower = trimmed.lowercase()
            val hint = when {
                lower.contains("accounts.google.com") || lower.contains("sign in") || lower.contains("anmelden") ->
                    "Google-Login-Seite erhalten – Web-App muss auf „Zugriff: Jeder“ bereitgestellt sein."
                lower.contains("script function not found") || lower.contains("doget") ->
                    "doGet() im Apps Script nicht gefunden – neue Bereitstellung prüfen."
                else ->
                    "HTML statt JSON erhalten – Web-App-URL, ?token= und Bereitstellung prüfen."
            }
            throw IllegalStateException(hint)
        }
        return try {
            json.parseToJsonElement(trimmed).jsonObject
        } catch (e: Exception) {
            throw IllegalStateException("Ungültige JSON-Antwort: ${trimmed.take(120)}")
        }
    }

    private fun httpGetFollowRedirects(urlStr: String): String {
        var currentUrl = urlStr
        repeat(8) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 25000
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("User-Agent", "TrackPulseCoach-Android/1.0")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect ohne Location ($code)")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                } else {
                    val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                    val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                    if (code !in 200..299) throw IllegalStateException("HTTP $code: ${text.take(180)}")
                    return text
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Zu viele Weiterleitungen")
    }

    private fun httpPostFollowRedirects(urlStr: String, body: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            doOutput = true
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Content-Type", "text/plain;charset=utf-8")
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("User-Agent", "TrackPulseCoach-Android/1.0")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            // Google Apps Script responds to POST with 302 redirect to GET the JSON response
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect ohne Location ($code)")
                val resolved = URL(URL(urlStr), loc).toString()
                conn.disconnect()
                return httpGetFollowRedirects(resolved)
            }
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) throw IllegalStateException("HTTP $code: ${text.take(180)}")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun JsonElement.asStr(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement.asBool(): Boolean? {
        val p = this as? JsonPrimitive ?: return null
        return p.booleanOrNull ?: p.contentOrNull?.equals("true", ignoreCase = true)
    }
    private fun JsonElement.asIntOrNull(): Int? {
        val p = this as? JsonPrimitive ?: return null
        p.intOrNull?.let { return it }
        p.doubleOrNull?.let { return kotlin.math.round(it).toInt() }
        val normalized = p.contentOrNull?.trim()?.replace(',', '.') ?: return null
        return normalized.toDoubleOrNull()?.let { kotlin.math.round(it).toInt() }
    }
}
