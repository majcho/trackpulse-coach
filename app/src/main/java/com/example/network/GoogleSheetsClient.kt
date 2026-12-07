package com.example.network

import com.example.model.DeviceInfoRecord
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

class GoogleSheetsClient {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchFromSheets(webAppUrl: String): SheetsSyncResponse = withContext(Dispatchers.IO) {
        val body = httpGetFollowRedirects(webAppUrl)
        val root = json.parseToJsonElement(body).jsonObject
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
        val root = json.parseToJsonElement(respBody).jsonObject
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
            val root = json.parseToJsonElement(respBody).jsonObject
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
            val root = json.parseToJsonElement(respBody).jsonObject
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

    private fun httpGetFollowRedirects(urlStr: String): String {
        var currentUrl = urlStr
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 25000
                setRequestProperty("Cache-Control", "no-store")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect ohne Location ($code)")
                    currentUrl = loc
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
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            // Google Apps Script responds to POST with 302 redirect to GET the JSON response
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect ohne Location ($code)")
                conn.disconnect()
                return httpGetFollowRedirects(loc)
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
    private fun JsonElement.asBool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
    private fun JsonElement.asIntOrNull(): Int? {
        val p = this as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.doubleOrNull?.toInt() ?: p.contentOrNull?.toIntOrNull()
    }
}
