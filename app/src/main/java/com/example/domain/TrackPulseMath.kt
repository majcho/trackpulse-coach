package com.example.domain

import com.example.model.AthleteProfile
import com.example.model.Cl831DayRecord
import com.example.model.Cl831TimestampItem
import com.example.model.HistorySession
import com.example.model.HrZone
import com.example.model.HrvMeasurementResult
import com.example.model.PersistedAppState
import com.example.model.TrackPulseConstants
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object TrackPulseMath {

    data class QualityFilterResult(
        val ok: Boolean,
        val reason: String = "",
        val detail: String = ""
    )

    data class SheetsRowsBundle(
        val header: List<String>,
        val rows: List<List<String>>,
        val entries: List<HistorySession>,
        val skippedDur: Int,
        val skippedHr: Int
    )

    data class HistoricalAthleteHrStats(
        val profileId: String,
        val sessionCount: Int,
        val minHr: Int?,
        val minHrDate: String?,
        val maxHr: Int?,
        val maxHrDate: String?
    )

    data class HistoricalHrUpdateResult(
        val updatedState: PersistedAppState,
        val changedSummaries: List<String>
    )

    fun pad2(n: Int): String = abs(n).toString().padStart(2, '0')

    fun formatStopwatchMs(ms: Long): String {
        val totalCs = max(0L, ms) / 10L
        val cs = (totalCs % 100L).toInt()
        val totalSec = totalCs / 100L
        val sec = (totalSec % 60L).toInt()
        val min = (totalSec / 60L).toInt()
        return "${pad2(min)}:${pad2(sec)}.${pad2(cs)}"
    }

    fun formatDurationSec(sec: Double): String {
        val s = max(0, sec.roundToInt())
        val h = s / 3600
        val m = (s % 3600) / 60
        val r = s % 60
        return "${pad2(h)}:${pad2(m)}:${pad2(r)}"
    }

    fun formatDateDE(date: Date): String {
        val cal = Calendar.getInstance().apply { time = date }
        return "${pad2(cal.get(Calendar.DAY_OF_MONTH))}.${pad2(cal.get(Calendar.MONTH) + 1)}.${cal.get(Calendar.YEAR)}"
    }

    fun formatTimeDE(date: Date): String {
        val cal = Calendar.getInstance().apply { time = date }
        return "${pad2(cal.get(Calendar.HOUR_OF_DAY))}:${pad2(cal.get(Calendar.MINUTE))}"
    }

    fun formatLogTimestamp(date: Date = Date()): String {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
        return "[${fmt.format(date)}] "
    }

    fun parseDurationToSeconds(durStr: String?): Int {
        val s = durStr?.trim().orEmpty()
        if (s.isEmpty()) return 0
        val parts = s.split(":").map { it.toIntOrNull() }
        if (parts.any { it == null }) return 0
        val nums = parts.filterNotNull()
        return when (nums.size) {
            3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
            2 -> nums[0] * 60 + nums[1]
            1 -> nums[0]
            else -> 0
        }
    }

    private val dateRegex = Regex("""^(\d{2})\.(\d{2})\.(\d{4})$""")
    private val timeRegex = Regex("""^(\d{2}):(\d{2})""")

    fun parseGermanDateTimeToMs(dateStr: String?, timeStr: String? = "00:00"): Long {
        val dm = dateRegex.matchEntire(dateStr?.trim().orEmpty()) ?: return 0L
        val tm = timeRegex.find(timeStr?.trim().orEmpty().ifEmpty { "00:00" })
        val hh = tm?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val mm = tm?.groupValues?.get(2)?.toIntOrNull() ?: 0
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, dm.groupValues[3].toInt())
            set(Calendar.MONTH, dm.groupValues[2].toInt() - 1)
            set(Calendar.DAY_OF_MONTH, dm.groupValues[1].toInt())
            set(Calendar.HOUR_OF_DAY, hh)
            set(Calendar.MINUTE, mm)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun isValidGermanDate(dateStr: String?): Boolean =
        dateRegex.matches(dateStr?.trim().orEmpty())

    private val flexDeDateRegex = Regex("""^(\d{1,2})\.(\d{1,2})\.?(\d{2,4})?$""")
    private val isoDateRegex = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")

    fun normalizeGermanDateInput(input: String?): String? {
        val trimmed = input?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val curYear = Calendar.getInstance().get(Calendar.YEAR)
        flexDeDateRegex.matchEntire(trimmed)?.let { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val rawY = m.groupValues[3]
            val y = when {
                rawY.isEmpty() -> curYear
                rawY.length == 2 -> 2000 + (rawY.toIntOrNull() ?: return null)
                rawY.length == 4 -> rawY.toIntOrNull() ?: return null
                else -> return null
            }
            if (d !in 1..31 || mo !in 1..12 || y !in 2020..2100) return null
            return "${pad2(d)}.${pad2(mo)}.$y"
        }
        isoDateRegex.matchEntire(trimmed)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val d = m.groupValues[3].toIntOrNull() ?: return null
            if (d !in 1..31 || mo !in 1..12 || y !in 2020..2100) return null
            return "${pad2(d)}.${pad2(mo)}.$y"
        }
        return null
    }

    fun isDateOnOrAfter(dateStr: String?, fromDateStr: String?): Boolean {
        val normDate = normalizeGermanDateInput(dateStr) ?: return false
        val normFrom = normalizeGermanDateInput(fromDateStr) ?: return false
        val dMs = parseGermanDateTimeToMs(normDate, "00:00")
        val fMs = parseGermanDateTimeToMs(normFrom, "00:00")
        return dMs > 0L && fMs > 0L && dMs >= fMs
    }

    fun isBeforeSyncStart(dateStr: String?): Boolean {
        val ms = parseGermanDateTimeToMs(dateStr, "00:00")
        val startMs = parseGermanDateTimeToMs(TrackPulseConstants.SYNC_START_DATE, "00:00")
        return ms > 0L && ms < startMs
    }

    fun makeDateTimeKey(dateStr: String?, timeStr: String?): String {
        val d = dateStr?.trim().orEmpty()
        val t = timeStr?.trim().orEmpty().take(5)
        return "$d|$t"
    }

    fun avgInt(list: List<Int>): Int? {
        if (list.isEmpty()) return null
        return (list.sum().toDouble() / list.size).roundToInt()
    }

    fun checkSessionQualityFilter(
        source: String = "",
        duration: String = "",
        samplesCount: Int = 0,
        avgHr: Int? = null
    ): QualityFilterResult {
        if (source == "HRV-Messung") return QualityFilterResult(ok = true)
        val durSec = parseDurationToSeconds(duration)
        val effectiveSec = max(durSec, samplesCount)
        if (effectiveSec < TrackPulseConstants.MIN_SESSION_DURATION_SEC) {
            return QualityFilterResult(
                ok = false,
                reason = "duration",
                detail = "Dauer < 1 Min. ($effectiveSec s)"
            )
        }
        val hr = avgHr ?: 0
        if (hr < TrackPulseConstants.MIN_SESSION_AVG_HR_BPM) {
            return QualityFilterResult(
                ok = false,
                reason = "hr",
                detail = "Ø Puls < 120 BPM ($hr BPM)"
            )
        }
        return QualityFilterResult(ok = true)
    }

    fun computeHrZone(bpm: Int, maxHr: Int): HrZone {
        if (bpm <= 0) return HrZone.Z1
        val m = if (maxHr > 100) maxHr else 195
        val pct = bpm.toDouble() / m.toDouble()
        return when {
            pct >= 0.90 -> HrZone.Z5
            pct >= 0.80 -> HrZone.Z4
            pct >= 0.70 -> HrZone.Z3
            pct >= 0.60 -> HrZone.Z2
            else -> HrZone.Z1
        }
    }

    fun calculateCaloriesKeytel(
        session: HistorySession,
        profile: AthleteProfile?
    ): Int? {
        if (session.source == "HRV-Messung") return null
        val hr = session.avgHr ?: return null
        val sec = parseDurationToSeconds(session.duration)
        if (hr <= 0 || sec <= 0) return null
        val sex = if (profile?.sex == "w") "w" else "m"
        val weight = if ((profile?.weight ?: 0.0) > 0.0) profile!!.weight else 70.0
        val age = if ((profile?.age ?: 0) > 0) profile!!.age else 25
        val perMin = if (sex == "w") {
            (-20.4022 + 0.4472 * hr - 0.1263 * weight + 0.074 * age) / 4.184
        } else {
            (-55.0969 + 0.6309 * hr + 0.1988 * weight + 0.2017 * age) / 4.184
        }
        return max(0, (perMin * sec / 60.0).roundToInt())
    }

    fun parseHeartRateValue(bytes: ByteArray): Int {
        if (bytes.size < 2) return 0
        val flags = bytes[0].toInt() and 0xFF
        val is16Bit = (flags and 0x01) != 0
        return if (is16Bit && bytes.size >= 3) {
            (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
        } else {
            bytes[1].toInt() and 0xFF
        }
    }

    fun parseRrMs(bytes: ByteArray): List<Int> {
        if (bytes.size < 2) return emptyList()
        val flags = bytes[0].toInt() and 0xFF
        if ((flags and 0x10) == 0) return emptyList()
        var off = 1 + (if ((flags and 0x01) != 0) 2 else 1) + (if ((flags and 0x08) != 0) 2 else 0)
        val out = mutableListOf<Int>()
        while (off + 1 < bytes.size) {
            val raw = (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)
            out.add(((raw * 1000.0) / 1024.0).roundToInt())
            off += 2
        }
        return out
    }

    fun isValidRr(rr: Int, prevRaw: Int): Boolean {
        if (rr < 300 || rr > 2000) return false
        return !(prevRaw > 0 && abs(rr - prevRaw).toDouble() / prevRaw.toDouble() > 0.2)
    }

    fun computeHrv(rr: List<Int>, sensor: String, rejected: Int, durationSec: Int): HrvMeasurementResult? {
        val n = rr.size
        if (n < 3) return null
        val mean = rr.sum().toDouble() / n
        var sq = 0.0
        var nn50 = 0
        for (i in 1 until n) {
            val d = (rr[i] - rr[i - 1]).toDouble()
            sq += d * d
            if (abs(d) > 50.0) nn50++
        }
        var varSum = 0.0
        for (v in rr) {
            val diff = v - mean
            varSum += diff * diff
        }
        fun r1(v: Double): Double = (v * 10.0).roundToInt() / 10.0
        return HrvMeasurementResult(
            sensor = sensor,
            rmssd = r1(sqrt(sq / (n - 1))),
            sdnn = r1(sqrt(varSum / (n - 1))),
            pnn50 = r1(nn50.toDouble() / (n - 1) * 100.0),
            restHr = (60000.0 / mean).roundToInt(),
            count = n,
            rejected = rejected,
            durationSec = durationSec
        )
    }

    fun computeRmssdFromRows(rows: List<Pair<Long, Int>>): Double? {
        if (rows.size < 3) return null
        var sum = 0.0
        for (i in 1 until rows.size) {
            val d = (rows[i].second - rows[i - 1].second).toDouble()
            sum += d * d
        }
        return (sqrt(sum / (rows.size - 1)) * 10.0).roundToInt() / 10.0
    }

    fun hrvNote(r: HrvMeasurementResult): String =
        "HRV: RMSSD ${r.rmssd} ms · SDNN ${r.sdnn} ms · pNN50 ${r.pnn50} % · Ø Ruhepuls ${r.restHr} BPM · ${r.count} RR"

    /* =========================================================================
       CHILEAF CL831 PROTOCOL
    ========================================================================= */

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }

    fun u32(bytes: ByteArray, index: Int): Long {
        val b0 = (bytes[index].toLong() and 0xFFL) shl 24
        val b1 = (bytes[index + 1].toLong() and 0xFFL) shl 16
        val b2 = (bytes[index + 2].toLong() and 0xFFL) shl 8
        val b3 = bytes[index + 3].toLong() and 0xFFL
        return b0 or b1 or b2 or b3
    }

    fun chileafChecksum(bytesWithoutChecksum: ByteArray): Byte {
        var sum = 0
        for (b in bytesWithoutChecksum) {
            sum = (sum + (b.toInt() and 0xFF)) and 0xFF
        }
        return (((0 - sum) xor 0x3A) and 0xFF).toByte()
    }

    fun chileafBuildFrame(cmd: Int, payloadBytes: ByteArray = byteArrayOf()): ByteArray {
        val len = 4 + payloadBytes.size
        val body = ByteArray(3 + payloadBytes.size)
        body[0] = 0xFF.toByte()
        body[1] = len.toByte()
        body[2] = cmd.toByte()
        payloadBytes.copyInto(body, destinationOffset = 3)
        val out = ByteArray(body.size + 1)
        body.copyInto(out)
        out[out.lastIndex] = chileafChecksum(body)
        return out
    }

    fun parse0x21FrameTimestamps(bytes: ByteArray): List<Cl831TimestampItem> {
        if (bytes.size < 8 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[2].toInt() and 0xFF) != 0x21) {
            return emptyList()
        }
        if (bytes.size == 8 &&
            (bytes[3].toInt() and 0xFF) == 0xFF &&
            (bytes[4].toInt() and 0xFF) == 0xFF &&
            (bytes[5].toInt() and 0xFF) == 0xFF &&
            (bytes[6].toInt() and 0xFF) == 0xFF
        ) {
            return emptyList()
        }
        val res = mutableListOf<Cl831TimestampItem>()
        var i = 3
        while (i + 3 < bytes.size - 1) {
            val tsSec = u32(bytes, i)
            if (tsSec != 0L && tsSec != 0xFFFFFFFFL) {
                val d = Date(tsSec * 1000L)
                val dateStr = formatDateDE(d)
                val timeStr = formatTimeDE(d)
                res.add(
                    Cl831TimestampItem(
                        tsSec = tsSec,
                        hexTs = tsSec.toString(16).uppercase().padStart(8, '0'),
                        dateStr = dateStr,
                        timeStr = timeStr,
                        key = makeDateTimeKey(dateStr, timeStr)
                    )
                )
            }
            i += 4
        }
        return res
    }

    fun parseCl831Frame0x22Bytes(bytes: ByteArray): List<Int> {
        if (bytes.size < 9 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[2].toInt() and 0xFF) != 0x22) {
            return emptyList()
        }
        val bpmList = mutableListOf<Int>()
        for (i in 7 until bytes.size - 1) {
            val b = bytes[i].toInt() and 0xFF
            if (b in 30..235) bpmList.add(b)
        }
        return bpmList
    }

    fun parse0x16Records(bytes: ByteArray): List<Cl831DayRecord> {
        if (bytes.size < 14 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[2].toInt() and 0xFF) != 0x16) {
            return emptyList()
        }
        val out = mutableListOf<Cl831DayRecord>()
        var i = 3
        while (i + 10 <= bytes.size - 1) {
            val ts = u32(bytes, i)
            if (ts in 1500000000L until 0xFFFFFFFFL) {
                val steps = ((bytes[i + 4].toInt() and 0xFF) shl 16) or
                    ((bytes[i + 5].toInt() and 0xFF) shl 8) or
                    (bytes[i + 6].toInt() and 0xFF)
                val kcal10 = ((bytes[i + 7].toInt() and 0xFF) shl 16) or
                    ((bytes[i + 8].toInt() and 0xFF) shl 8) or
                    (bytes[i + 9].toInt() and 0xFF)
                val d = Date(ts * 1000L)
                out.add(
                    Cl831DayRecord(
                        tsSec = ts,
                        dateStr = formatDateDE(d),
                        timeStr = formatTimeDE(d),
                        steps = steps,
                        kcal = kcal10 / 10.0
                    )
                )
            }
            i += 10
        }
        return out
    }

    private val hexFrameRegex = Regex("""FF(?:\s+[0-9A-Fa-f]{2}){4,}""")

    fun parsePastedCl831Text(rawText: String): Pair<List<Cl831TimestampItem>, List<Cl831DayRecord>> {
        val lines = rawText.split(Regex("""\r?\n"""))
        val sessionsMap = LinkedHashMap<Long, MutableList<Int>>()
        val metaMap = LinkedHashMap<Long, Cl831TimestampItem>()
        val days16 = mutableListOf<Cl831DayRecord>()
        var current0x22Ts: Long? = null

        for (line in lines) {
            val match = hexFrameRegex.find(line) ?: continue
            val hexParts = match.value.trim().split(Regex("""\s+"""))
            val bytes = ByteArray(hexParts.size) { hexParts[it].toInt(16).toByte() }
            if (bytes.size < 5 || (bytes[0].toInt() and 0xFF) != 0xFF) continue
            val cmd = bytes[2].toInt() and 0xFF

            when (cmd) {
                0x16 -> days16.addAll(parse0x16Records(bytes))
                0x21 -> {
                    for (item in parse0x21FrameTimestamps(bytes)) {
                        if (!metaMap.containsKey(item.tsSec)) {
                            metaMap[item.tsSec] = item
                            sessionsMap[item.tsSec] = mutableListOf()
                        }
                    }
                }
                0x22 -> if (bytes.size >= 9) {
                    val isFollowUp = (bytes[3].toInt() and 0xFF) == 0 &&
                        (bytes[4].toInt() and 0xFF) == 0 &&
                        (bytes[5].toInt() and 0xFF) == 0
                    if (!isFollowUp) {
                        val tsSec = u32(bytes, 3)
                        if (tsSec > 1500000000L) {
                            current0x22Ts = tsSec
                            if (!metaMap.containsKey(tsSec)) {
                                val d = Date(tsSec * 1000L)
                                val ds = formatDateDE(d)
                                val ts = formatTimeDE(d)
                                metaMap[tsSec] = Cl831TimestampItem(
                                    tsSec = tsSec,
                                    hexTs = tsSec.toString(16).uppercase().padStart(8, '0'),
                                    dateStr = ds,
                                    timeStr = ts,
                                    key = makeDateTimeKey(ds, ts)
                                )
                                sessionsMap[tsSec] = mutableListOf()
                            }
                        }
                    }
                    val curTs = current0x22Ts
                    if (curTs != null) {
                        sessionsMap[curTs]?.addAll(parseCl831Frame0x22Bytes(bytes))
                    }
                }
                0x23 -> current0x22Ts = null
            }
        }

        val items = metaMap.values
            .filter { !isBeforeSyncStart(it.dateStr) }
            .map { it.copy(samples = sessionsMap[it.tsSec]?.toList().orEmpty()) }
            .sortedByDescending { it.tsSec }

        val uniqDays = days16.associateBy { it.tsSec }.values.sortedByDescending { it.tsSec }
        return items to uniqDays
    }

    private val refDateRegex = Regex("""(\d{2}\.\d{2}\.\d{4})""")
    private val refTimeRegex = Regex("""(\d{2}:\d{2})""")

    fun parseSheetsReferenceText(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (line in text.split(Regex("""\r?\n"""))) {
            val dm = refDateRegex.find(line)
            val tm = refTimeRegex.find(line)
            if (dm != null && tm != null) {
                out.add(makeDateTimeKey(dm.groupValues[1], tm.groupValues[1]))
            }
        }
        return out.toList()
    }

    private val noteAthleteRegex = Regex("""(?i)\bAthlet\s*:\s*([^|\r\n]+)""")

    fun extractAthleteFromNotes(notes: String?, knownProfileNames: List<String> = emptyList()): String? {
        val raw = notes?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val explicit = noteAthleteRegex.find(raw)?.groupValues?.getOrNull(1)?.trim()
        if (!explicit.isNullOrBlank() && !explicit.equals("Athlet", ignoreCase = true)) {
            return explicit
        }
        if (knownProfileNames.isNotEmpty()) {
            val firstSeg = raw.substringBefore("|").trim()
            if (firstSeg.isNotEmpty()) {
                knownProfileNames.firstOrNull { it.trim().equals(firstSeg, ignoreCase = true) }?.let {
                    return it.trim()
                }
            }
        }
        return null
    }

    fun replaceAthleteInNotes(notes: String?, newAthleteName: String, oldAthleteName: String = ""): String {
        val target = newAthleteName.trim()
        if (target.isEmpty()) return notes?.trim().orEmpty()
        val oldNorm = oldAthleteName.trim()
        val keptParts = notes.orEmpty()
            .split("|")
            .map { it.trim() }
            .filter { seg ->
                if (seg.isEmpty()) return@filter false
                if (seg.startsWith("Athlet:", ignoreCase = true)) return@filter false
                if (seg.equals(target, ignoreCase = true)) return@filter false
                if (oldNorm.isNotEmpty() && seg.equals(oldNorm, ignoreCase = true)) return@filter false
                true
            }
        return (listOf("Athlet: $target") + keptParts).joinToString(" | ")
    }

    fun replaceAthleteInTitle(title: String, newAthleteName: String, oldAthleteName: String = ""): String {
        val t = title.trim()
        val target = newAthleteName.trim()
        val old = oldAthleteName.trim()
        if (t.isEmpty() || target.isEmpty() || old.isEmpty()) return t
        val suffixes = listOf("– $old", "- $old")
        for (sfx in suffixes) {
            if (t.endsWith(sfx, ignoreCase = true)) {
                val prefix = t.dropLast(sfx.length).trimEnd()
                return if (prefix.isNotEmpty()) "$prefix – $target" else target
            }
        }
        return t
    }

    fun resolveRuleAthleteForSession(
        state: PersistedAppState,
        sensor: String,
        date: String,
        time: String
    ): String? {
        val cleanSensor = sensor.trim()
        if (cleanSensor.isEmpty()) return null
        val key = makeDateTimeKey(date, time)
        val composite = "$cleanSensor|$key"
        state.sessionAthleteOverrides[composite]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        state.sessionAthleteOverrides.entries.firstOrNull { (k, v) ->
            k.equals(composite, ignoreCase = true) && v.isNotBlank()
        }?.value?.trim()?.let { return it }

        val matchingRule = state.athleteReassignmentRules
            .filter { rule ->
                rule.sensor.trim().equals(cleanSensor, ignoreCase = true) &&
                    rule.athleteName.isNotBlank() &&
                    isDateOnOrAfter(date, rule.fromDate)
            }
            .maxByOrNull { parseGermanDateTimeToMs(it.fromDate, "00:00") }
        return matchingRule?.athleteName?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun getAthleteForSensor(state: PersistedAppState, sensorName: String): AthleteProfile? {
        val profId = state.sensorMapping[sensorName]
        if (profId.isNullOrEmpty()) return null
        return state.profiles.find { it.id == profId }
    }

    fun getEntryAthleteName(state: PersistedAppState, h: HistorySession): String {
        resolveRuleAthleteForSession(state, h.sensor, h.date, h.time)?.let { return it }
        val explicit = h.athleteName.trim().ifEmpty {
            extractAthleteFromNotes(h.notes, state.profiles.map { it.name }).orEmpty()
        }
        if (explicit.isNotEmpty()) return explicit
        return getAthleteForSensor(state, h.sensor)?.name.orEmpty()
    }

    fun getProfileForEntry(state: PersistedAppState, h: HistorySession): AthleteProfile? {
        val resolved = resolveRuleAthleteForSession(state, h.sensor, h.date, h.time)
            ?: h.athleteName.trim().ifEmpty {
                extractAthleteFromNotes(h.notes, state.profiles.map { it.name }).orEmpty()
            }
        if (resolved.isNotEmpty()) {
            val norm = resolved.lowercase(Locale.GERMANY)
            return state.profiles.find { it.name.trim().lowercase(Locale.GERMANY) == norm }
        }
        return getAthleteForSensor(state, h.sensor)
    }

    private val NON_SENSOR_TAB_NAMES = setOf(
        "übersicht",
        "uebersicht",
        "chileaf synopse",
        "synopse",
        "info",
        "notizen",
        "readme",
        "vorlage",
        "template"
    )

    fun isNonSensorInfoTab(tabName: String): Boolean {
        val norm = tabName.trim().lowercase(Locale.GERMANY)
        if (norm.isEmpty()) return true
        if (norm in NON_SENSOR_TAB_NAMES) return true
        if (norm.contains("synopse") || norm.contains("übersicht")) return true
        return false
    }

    /**
     * Removes stale non-session entries (e.g. documentation tabs like "Chileaf Synopse"
     * or rows without a valid German DD.MM.YYYY date) from local history and Sheets refs.
     */
    fun sanitizePersistedState(state: PersistedAppState): PersistedAppState {
        val cleanHistory = state.history.filter { h ->
            isValidGermanDate(h.date) && !isNonSensorInfoTab(h.sensor)
        }
        val validSensorsFromHistory = cleanHistory.mapNotNull { it.sensor.trim().takeIf { s -> s.isNotEmpty() } }.toSet()
        val allowedSensors = (TrackPulseConstants.KNOWN_SENSORS + state.sensorMapping.keys + validSensorsFromHistory)
            .filterNot { isNonSensorInfoTab(it) }
            .toSet()

        fun cleanRefsMap(raw: Map<String, List<String>>): Map<String, List<String>> {
            val out = LinkedHashMap<String, List<String>>()
            raw.forEach { (sensor, keys) ->
                if (!isNonSensorInfoTab(sensor) && (sensor in allowedSensors || keys.any { isValidGermanDate(it.substringBefore("|")) })) {
                    val validKeys = keys.filter { isValidGermanDate(it.substringBefore("|")) }
                    if (sensor in TrackPulseConstants.KNOWN_SENSORS || validKeys.isNotEmpty()) {
                        out[sensor] = validKeys
                    }
                }
            }
            TrackPulseConstants.KNOWN_SENSORS.forEach { s -> out.putIfAbsent(s, emptyList()) }
            return out
        }

        val cleanMapping = state.sensorMapping
            .filterKeys { !isNonSensorInfoTab(it) }
            .toMutableMap()
        TrackPulseConstants.KNOWN_SENSORS.forEach { s -> cleanMapping.putIfAbsent(s, "") }

        val cleanRules = state.athleteReassignmentRules.filter { r ->
            r.sensor.isNotBlank() &&
                !isNonSensorInfoTab(r.sensor) &&
                isValidGermanDate(r.fromDate) &&
                r.athleteName.isNotBlank()
        }

        return state.copy(
            history = cleanHistory,
            sensorMapping = cleanMapping,
            sheetsRefs = cleanRefsMap(state.sheetsRefs),
            sheetsIncompleteRefs = cleanRefsMap(state.sheetsIncompleteRefs),
            athleteReassignmentRules = cleanRules
        )
    }

    /**
     * Computes historical minimum and maximum valid heart rate (30..230 BPM) per athlete profile
     * across all valid sessions/logs (Google Sheets, CL831 0x22, Stopwatch, HRV).
     */
    fun computeHistoricalHrStatsByProfile(state: PersistedAppState): Map<String, HistoricalAthleteHrStats> {
        data class Acc(
            var count: Int = 0,
            var minHr: Int? = null,
            var minDate: String? = null,
            var maxHr: Int? = null,
            var maxDate: String? = null
        )

        val accByProfile = LinkedHashMap<String, Acc>()
        state.profiles.forEach { p -> accByProfile[p.id] = Acc() }

        state.history.forEach { session ->
            if (!isValidGermanDate(session.date) || isNonSensorInfoTab(session.sensor)) return@forEach
            val profile = getProfileForEntry(state, session) ?: return@forEach
            val acc = accByProfile.getOrPut(profile.id) { Acc() }

            val validSamples = session.samples.filter { it in 30..230 }
            val sampleMax = validSamples.maxOrNull()
            val sampleMin = validSamples.minOrNull()

            val sessionMax = listOfNotNull(
                session.maxHr?.takeIf { it in 30..230 },
                sampleMax
            ).maxOrNull()

            val sessionMin = listOfNotNull(
                session.minHr?.takeIf { it in 30..230 },
                sampleMin,
                if (session.source == "HRV-Messung") session.avgHr?.takeIf { it in 30..120 } else null
            ).minOrNull()

            if (sessionMax != null || sessionMin != null) {
                acc.count++
                if (sessionMax != null && (acc.maxHr == null || sessionMax > acc.maxHr!!)) {
                    acc.maxHr = sessionMax
                    acc.maxDate = session.date
                }
                if (sessionMin != null && (acc.minHr == null || sessionMin < acc.minHr!!)) {
                    acc.minHr = sessionMin
                    acc.minDate = session.date
                }
            }
        }

        return accByProfile.mapValues { (profId, acc) ->
            HistoricalAthleteHrStats(
                profileId = profId,
                sessionCount = acc.count,
                minHr = acc.minHr,
                minHrDate = acc.minDate,
                maxHr = acc.maxHr,
                maxHrDate = acc.maxDate
            )
        }
    }

    /**
     * Automatically updates each athlete profile's maxHr and restHr from their historical
     * min/max pulse logs whenever a valid historical value differs from the stored value.
     */
    fun applyHistoricalHrToProfiles(state: PersistedAppState): HistoricalHrUpdateResult {
        val statsMap = computeHistoricalHrStatsByProfile(state)
        val changes = mutableListOf<String>()

        val updatedProfiles = state.profiles.map { prof ->
            val st = statsMap[prof.id] ?: return@map prof
            if (st.sessionCount == 0) return@map prof

            val nextMaxHr = st.maxHr?.takeIf { it in 120..230 } ?: prof.maxHr
            val nextRestHr = st.minHr?.takeIf { it in 30..110 && it < nextMaxHr } ?: prof.restHr

            if (nextMaxHr != prof.maxHr || nextRestHr != prof.restHr) {
                changes.add("${prof.name}: Ruhe $nextRestHr / Max $nextMaxHr BPM")
                prof.copy(maxHr = nextMaxHr, restHr = nextRestHr)
            } else {
                prof
            }
        }

        return HistoricalHrUpdateResult(
            updatedState = if (changes.isNotEmpty()) state.copy(profiles = updatedProfiles) else state,
            changedSummaries = changes
        )
    }

    fun isKeyInSheets(state: PersistedAppState, sensor: String, date: String, time: String): Boolean {
        val key = makeDateTimeKey(date, time)
        return state.sheetsRefs[sensor]?.contains(key) == true
    }

    fun isKeyIncompleteInSheets(state: PersistedAppState, sensor: String, date: String, time: String): Boolean {
        val key = makeDateTimeKey(date, time)
        return state.sheetsIncompleteRefs[sensor]?.contains(key) == true
    }

    fun isKeyInHistory(state: PersistedAppState, sensor: String, date: String, time: String): Boolean {
        val key = makeDateTimeKey(date, time)
        return state.history.any { it.sensor == sensor && makeDateTimeKey(it.date, it.time) == key }
    }

    fun buildSheetsRowsForSensor(
        state: PersistedAppState,
        sensorFilter: String,
        onlyNew: Boolean,
        useFilter: Boolean
    ): SheetsRowsBundle {
        val header = listOf(
            "Datum", "Uhrzeit", "Quelle", "Einheit / Titel", "Dauer",
            "Distanz (m)", "Ø Puls (BPM)", "Max Puls (BPM)", "Min Puls (BPM)",
            "Messpunkte", "Notizen", "Kalorien (kcal)"
        )
        var skippedDur = 0
        var skippedHr = 0
        val entries = state.history.filter { h ->
            if (isBeforeSyncStart(h.date)) return@filter false
            if (sensorFilter != "ALL" && h.sensor != sensorFilter) return@filter false
            if (onlyNew && isKeyInSheets(state, h.sensor, h.date, h.time)) return@filter false
            if (useFilter) {
                val chk = checkSessionQualityFilter(
                    source = h.source,
                    duration = h.duration,
                    samplesCount = max(h.samplesCount, h.samples.size),
                    avgHr = h.avgHr
                )
                if (!chk.ok) {
                    if (chk.reason == "duration") skippedDur++ else skippedHr++
                    return@filter false
                }
            }
            true
        }
        val rows = entries.map { h -> buildSheetsRowForSession(state, h) }
        return SheetsRowsBundle(header, rows, entries, skippedDur, skippedHr)
    }

    fun buildSheetsRowForSession(state: PersistedAppState, h: HistorySession): List<String> {
        val athName = getEntryAthleteName(state, h)
        val oldFromNotes = extractAthleteFromNotes(h.notes, state.profiles.map { it.name }).orEmpty()
        var note = h.notes
        if (athName.isNotEmpty() && !note.contains(athName, ignoreCase = true)) {
            note = replaceAthleteInNotes(note, athName, oldFromNotes)
        }
        var title = h.title
        if (athName.isNotEmpty() && oldFromNotes.isNotEmpty() && !oldFromNotes.equals(athName, ignoreCase = true)) {
            title = replaceAthleteInTitle(title, athName, oldFromNotes)
        }
        val durSec = parseDurationToSeconds(h.duration)
        val kcal = calculateCaloriesKeytel(h, getProfileForEntry(state, h))
        return listOf(
            h.date,
            h.time,
            h.source,
            title,
            if (durSec > 0) formatDurationSec(durSec.toDouble()) else h.duration,
            h.distance?.toString() ?: "",
            h.avgHr?.toString() ?: "",
            h.maxHr?.toString() ?: "",
            h.minHr?.toString() ?: "",
            if (h.samplesCount > 0) h.samplesCount.toString() else "",
            note,
            kcal?.toString() ?: ""
        )
    }

    fun buildTsv(bundle: SheetsRowsBundle, noHeader: Boolean): String {
        val outRows = if (noHeader) bundle.rows else listOf(bundle.header) + bundle.rows
        return outRows.joinToString("\n") { row ->
            row.joinToString("\t") { cell -> cell.replace(Regex("""[\t\r\n]"""), " ") }
        }
    }

    private fun csvEscapeCell(valStr: String): String {
        return if (Regex("""[;"\n\r]""").containsMatchIn(valStr)) {
            "\"${valStr.replace("\"", "\"\"")}\""
        } else {
            valStr
        }
    }

    fun buildCsv(bundle: SheetsRowsBundle): String {
        val allRows = listOf(bundle.header) + bundle.rows
        val body = allRows.joinToString("\r\n") { row ->
            row.joinToString(";") { csvEscapeCell(it) }
        }
        return "\uFEFF$body"
    }
}
