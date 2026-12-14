package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.domain.TrackPulseMath
import com.example.model.HistorySession
import com.example.ui.components.HrSparkline
import com.example.ui.components.StatusTag
import com.example.ui.components.TagTone
import com.example.ui.components.TpButton
import com.example.ui.components.TpButtonStyle
import com.example.ui.components.TpCard
import com.example.ui.components.TpCheckboxRow
import com.example.ui.components.TpDropdownSelector
import com.example.ui.components.TpPill
import com.example.ui.components.TpTextField
import com.example.ui.theme.LocalTrackPulseColors
import com.example.viewmodel.TrackPulseUiState
import com.example.viewmodel.TrackPulseViewModel
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryTabScreen(
    state: TrackPulseUiState,
    viewModel: TrackPulseViewModel,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    var showClearConfirm by remember { mutableStateOf(false) }
    var showTsvPreview by remember { mutableStateOf(false) }
    var showReassignPanel by remember { mutableStateOf(false) }
    var reassignSensor by remember {
        mutableStateOf(
            state.activeTargetBleDevice?.name?.takeIf { it in state.allKnownSensors }
                ?: state.allKnownSensors.firstOrNull().orEmpty()
        )
    }
    LaunchedEffect(state.allKnownSensors) {
        if (reassignSensor.isBlank() || reassignSensor !in state.allKnownSensors) {
            reassignSensor = state.activeTargetBleDevice?.name?.takeIf { it in state.allKnownSensors }
                ?: state.allKnownSensors.firstOrNull().orEmpty()
        }
    }
    var reassignFromDate by remember { mutableStateOf("08.12.2026") }
    var reassignAthleteName by remember { mutableStateOf("") }
    var reassignAlsoMapSensor by remember { mutableStateOf(true) }
    var showAppsScriptGuideDialog by remember { mutableStateOf(false) }
    var singleSessionToReassign by remember { mutableStateOf<HistorySession?>(null) }
    var singleSessionAthleteInput by remember { mutableStateOf("") }

    val sensorOptions = state.allKnownSensors.map { s ->
        val prof = TrackPulseMath.getAthleteForSensor(state.persisted, s)
        s to if (prof != null) "$s (${prof.name})" else s
    }
    val sensorOptionsWithAll = listOf("ALL" to "Alle Sensoren kombiniert") + sensorOptions

    val filteredHistory = remember(state.persisted.history, state.historyFilterSensor) {
        state.persisted.history.filter {
            state.historyFilterSensor == "ALL" || it.sensor == state.historyFilterSensor
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Quick bar: Sheets laden & Sonnenlicht (moved from Live & Stoppuhr)
        item(key = "history_quick_actions") {
            TpCard {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StatusTag(
                        text = state.sheetsSyncBadgeText,
                        tone = when (state.sheetsSyncBadgeType) {
                            "ok" -> TagTone.SHEETS
                            "warn" -> TagTone.WARN
                            else -> TagTone.NEUTRAL
                        }
                    )
                    TpButton(
                        text = "Sheets laden",
                        onClick = { viewModel.syncFromGoogleSheets(isAuto = false) },
                        icon = Icons.Default.Sync,
                        enabled = !state.isSheetsSyncing,
                        compact = true,
                        tag = "btn_sync_sheets_now"
                    )
                    TpButton(
                        text = if (state.isSunlight) "Dark Mode" else "Sonnenlicht",
                        onClick = { viewModel.toggleTheme() },
                        icon = if (state.isSunlight) Icons.Default.DarkMode else Icons.Default.LightMode,
                        compact = true,
                        tag = "btn_toggle_theme"
                    )
                }
            }
        }

        // Box 1: Google Sheets Reference Sync
        item(key = "sheets_ref_card") {
            val refCount = state.persisted.sheetsRefs[state.sheetsSyncSelectedSensor]?.size ?: 0
            val incCount = state.persisted.sheetsIncompleteRefs[state.sheetsSyncSelectedSensor]?.size ?: 0
            val lastSyncAt = state.persisted.lastHistorySyncAt
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Google Sheets Abgleich (TrackPulseCoach)",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.text,
                        modifier = Modifier.weight(1f)
                    )
                    StatusTag(
                        text = when {
                            state.isSheetsSyncing -> "⏳ Lädt…"
                            lastSyncAt.isNotBlank() -> "✅ Start-Sync $lastSyncAt"
                            else -> "☁️ Auto-Start aktiv"
                        },
                        tone = when {
                            state.isSheetsSyncing -> TagTone.NEW
                            lastSyncAt.isNotBlank() -> TagTone.SHEETS
                            else -> TagTone.NEUTRAL
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Beim App-Start werden die Einheiten automatisch zuerst aus Google Sheets geladen (lokale neue Einheiten bleiben erhalten). Du kannst jederzeit manuell nachladen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
                AnimatedVisibility(visible = state.isSheetsSyncing) {
                    Column {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            color = c.accent,
                            trackColor = c.bgElevated,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                Text(
                    text = "Google Apps Script Web-App-URL:",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                TpTextField(
                    value = state.persisted.sheetsWebAppUrl,
                    onValueChange = { viewModel.saveSheetsWebAppUrl(it) },
                    placeholder = "https://script.google.com/macros/s/.../exec?token=...",
                    modifier = Modifier.testTag("sheets_sync_webapp_url_input")
                )
                Spacer(Modifier.height(10.dp))

                TpDropdownSelector(
                    label = "Sensor-Tabellenblatt:",
                    selectedValue = state.sheetsSyncSelectedSensor,
                    options = sensorOptions,
                    onSelect = { viewModel.setSheetsSyncSensor(it) }
                )
                Spacer(Modifier.height(8.dp))
                val incSuffix = if (incCount > 0) " (+ $incCount leer/Update)" else ""
                StatusTag(
                    text = when {
                        refCount > 0 -> "✅ $refCount Referenz-Zeitstempel$incSuffix für ${state.sheetsSyncSelectedSensor} aktiv"
                        incCount > 0 -> "🔄 $incCount leere 0x21-Zeilen für ${state.sheetsSyncSelectedSensor} in Sheets"
                        else -> "Noch keine Referenz-Zeitstempel für ${state.sheetsSyncSelectedSensor}"
                    },
                    tone = when {
                        refCount > 0 -> TagTone.SHEETS
                        incCount > 0 -> TagTone.WARN
                        else -> TagTone.NEUTRAL
                    }
                )
                Spacer(Modifier.height(8.dp))
                TpTextField(
                    value = state.sheetsPasteInput,
                    onValueChange = { viewModel.setSheetsPasteInput(it) },
                    placeholder = "06.12.2026\t14:14\tCL831 Speicher (0x21)",
                    singleLine = false,
                    minLines = 3,
                    mono = true
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpButton(
                        text = if (state.isSheetsSyncing) "Lade aus Sheets…" else "Live aus Sheets abrufen",
                        onClick = { viewModel.syncFromGoogleSheets(isAuto = false) },
                        style = TpButtonStyle.ACCENT,
                        icon = Icons.Default.CloudDownload,
                        enabled = !state.isSheetsSyncing,
                        compact = true,
                        tag = "btn_history_sync_sheets"
                    )
                    TpButton(
                        text = "Manuell abgleichen",
                        onClick = { viewModel.importSheetsReferenceFromTextarea() },
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.Search,
                        compact = true,
                        tag = "btn_manual_sheets_ref"
                    )
                    TpButton(
                        text = "Abgleich leeren",
                        onClick = { viewModel.clearSheetsReferenceForSelected() },
                        icon = Icons.Default.Delete,
                        compact = true
                    )
                }

                state.sheetsSyncFeedback?.let { fb ->
                    Spacer(Modifier.height(10.dp))
                    val borderCol = when {
                        fb.isError -> c.danger
                        fb.isWarning -> c.warning
                        else -> c.success
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.bgInput,
                        border = BorderStroke(1.dp, borderCol),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text = fb.title, style = MaterialTheme.typography.labelLarge, color = borderCol)
                            Text(text = fb.detail, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                        }
                    }
                }
            }
        }

        // Box 2: CL831 Memory Import & Log-Paste
        item(key = "cl831_log_paste_card") {
            val activeBle = state.activeTargetBleDevice
            val activeBleAthlete = activeBle?.let { TrackPulseMath.getAthleteForSensor(state.persisted, it.name) }
            TpCard {
                Text("CL831 Speicher-Import & Log-Paste", style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Liest automatisch das auf der Eingangsseite gewählte BLE-Gerät aus oder importiert ein kopiertes CL831-Log (cmd=0x21 / cmd=0x22).",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(10.dp))

                if (activeBle != null) {
                    val sensorLabel = if (activeBleAthlete != null) {
                        "${activeBle.name} (${activeBleAthlete.name})"
                    } else {
                        activeBle.name
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.bgInput,
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("history_active_ble_target")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "AUSGEWÄHLTES BLE-GERÄT (EINGANGSSEITE)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = c.textMuted
                                )
                                Text(
                                    text = sensorLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = c.text,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            StatusTag(text = "Auto-Connect", tone = TagTone.NEW)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TpButton(
                        text = "Live aus ${activeBle.name} auslesen",
                        onClick = { viewModel.openGattModal() },
                        style = TpButtonStyle.ACCENT,
                        icon = Icons.Default.Sensors,
                        modifier = Modifier.fillMaxWidth(),
                        compact = true,
                        tag = "btn_open_cl831_from_history"
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.tagWarnBg,
                        border = BorderStroke(1.dp, c.tagWarnBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("history_no_ble_selected")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Kein BLE-Gerät ausgewählt. Bitte wähle zuerst auf der Eingangsseite („Live & Stoppuhr“) deinen Pulssensor aus.",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.text
                            )
                            TpButton(
                                text = "Sensor auf Eingangsseite wählen",
                                onClick = { viewModel.goToLiveForBleSelection() },
                                style = TpButtonStyle.PRIMARY,
                                icon = Icons.Default.Bluetooth,
                                compact = true,
                                tag = "btn_history_select_ble_on_live"
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TpTextField(
                    value = state.logPasteInput,
                    onValueChange = { viewModel.setLogPasteInput(it) },
                    placeholder = "Füge hier dein === CL831 Log === ein (mit RX ... cmd=0x21 / cmd=0x22)...",
                    singleLine = false,
                    minLines = 3,
                    mono = true
                )
                TpCheckboxRow(
                    checked = state.qualityFilterEnabled,
                    onCheckedChange = { viewModel.setQualityFilterEnabled(it) },
                    label = "Qualitätsfilter aktiv: Ignoriere Einheiten < 1 Min. (< 60 s) oder Ø Puls < 120 BPM"
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpButton(
                        text = "Log prüfen",
                        onClick = { viewModel.analyzePastedCl831Log() },
                        style = TpButtonStyle.PRIMARY,
                        compact = true,
                        tag = "btn_analyze_log"
                    )
                    TpButton(
                        text = "Nur NEUE importieren",
                        onClick = { viewModel.importPastedCl831Log(onlyNew = true) },
                        style = TpButtonStyle.SUCCESS,
                        compact = true,
                        tag = "btn_import_new_log"
                    )
                    TpButton(
                        text = "Alle importieren",
                        onClick = { viewModel.importPastedCl831Log(onlyNew = false) },
                        compact = true
                    )
                }

                state.pastedLogAnalysis?.let { analysis ->
                    Spacer(Modifier.height(10.dp))
                    if (analysis.items.isEmpty() && analysis.days16.isEmpty()) {
                        StatusTag("Keine gültigen 0x21/0x22 Pakete im Text erkannt.", TagTone.WARN)
                    } else {
                        val existCnt = analysis.items.count {
                            TrackPulseMath.isKeyInSheets(state.persisted, analysis.sensor, it.dateStr, it.timeStr) ||
                                TrackPulseMath.isKeyInHistory(state.persisted, analysis.sensor, it.dateStr, it.timeStr)
                        }
                        val newCnt = analysis.items.size - existCnt
                        if (analysis.items.isNotEmpty()) {
                            Text(
                                text = "Ergebnis für ${analysis.sensor}: ${analysis.items.size} insgesamt · $existCnt vorhanden · $newCnt NEU",
                                style = MaterialTheme.typography.labelLarge,
                                color = c.accent
                            )
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                analysis.items.take(30).forEach { it ->
                                    val inSheets = TrackPulseMath.isKeyInSheets(state.persisted, analysis.sensor, it.dateStr, it.timeStr)
                                    val inHist = TrackPulseMath.isKeyInHistory(state.persisted, analysis.sensor, it.dateStr, it.timeStr)
                                    val bpmInfo = if (it.samples.isNotEmpty()) "${it.samples.size} Messpunkte" else "Nur Zeitstempel (0x21)"
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = c.bgInput,
                                        border = BorderStroke(1.dp, c.border),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${it.dateStr}, ${it.timeStr}", style = MaterialTheme.typography.labelLarge, color = c.text)
                                                Text(bpmInfo, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                                            }
                                            StatusTag(
                                                text = when {
                                                    inSheets -> "✅ In Sheets"
                                                    inHist -> "✅ In Historie"
                                                    else -> "🆕 NEU"
                                                },
                                                tone = if (inSheets || inHist) TagTone.SHEETS else TagTone.NEW
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (analysis.days16.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("CL831 7-Tage-Speicher (0x16)", style = MaterialTheme.typography.titleSmall, color = c.text)
                            Spacer(Modifier.height(4.dp))
                            analysis.days16.forEach { d ->
                                Text(
                                    text = "${d.dateStr}, ${d.timeStr} · ${d.steps} Schritte · ${String.format(Locale.GERMANY, "%.1f", d.kcal)} kcal",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.textMuted
                                )
                            }
                        }
                    }
                }
            }
        }

        // Box 3: Google Sheets Direct Sync & CSV / TSV Export
        item(key = "sheets_export_card") {
            TpCard {
                Text("Google Sheets Export (12 Spalten – TrackPulseCoach)", style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Datum | Uhrzeit | Quelle | Einheit / Titel | Dauer | Distanz (m) | Ø Puls | Max Puls | Min Puls | Messpunkte | Notizen | Kalorien (kcal)",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(10.dp))

                TpDropdownSelector(
                    label = "Sensor für Export auswählen:",
                    selectedValue = state.exportSelectedSensor,
                    options = sensorOptionsWithAll,
                    onSelect = { viewModel.setExportSensor(it) }
                )
                Spacer(Modifier.height(6.dp))
                TpCheckboxRow(
                    checked = state.exportNoHeader,
                    onCheckedChange = { viewModel.setExportNoHeader(it) },
                    label = "Ohne Kopfzeile (direkt ab Zelle A12 einfügen)"
                )
                TpCheckboxRow(
                    checked = state.exportOnlyNew,
                    onCheckedChange = { viewModel.setExportOnlyNew(it) },
                    label = "Nur neue Einheiten exportieren (nicht in Sheets)"
                )
                TpCheckboxRow(
                    checked = state.qualityFilterEnabled,
                    onCheckedChange = { viewModel.setQualityFilterEnabled(it) },
                    label = "Filter: Ignoriere Dauer < 1 Min. & Ø Puls < 120 BPM"
                )

                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.bgInput,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Direkt-Übertragung (Google Apps Script Web-App-URL):",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.textMuted
                        )
                        TpTextField(
                            value = state.persisted.sheetsWebAppUrl,
                            onValueChange = { viewModel.saveSheetsWebAppUrl(it) },
                            placeholder = "https://script.google.com/macros/s/.../exec?token=...",
                            modifier = Modifier.testTag("sheets_webapp_url_input")
                        )
                        TpButton(
                            text = if (state.isDirectSending) "Sende an Google Sheets…" else "Direkt an Google Sheets senden",
                            onClick = { viewModel.sendDirectToGoogleSheets() },
                            style = TpButtonStyle.ACCENT,
                            icon = Icons.Default.Send,
                            enabled = !state.isDirectSending,
                            modifier = Modifier.fillMaxWidth(),
                            tag = "btn_send_direct_sheets"
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpButton(
                        text = "Für Google Sheets kopieren (TSV)",
                        onClick = { viewModel.copyGoogleSheetsTsv() },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.ContentCopy,
                        modifier = Modifier.fillMaxWidth(),
                        tag = "btn_copy_tsv"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        TpButton(
                            text = "Sensor-CSV",
                            onClick = { viewModel.exportSensorCsv(allSensors = false) },
                            style = TpButtonStyle.PRIMARY,
                            icon = Icons.Default.Download,
                            modifier = Modifier.weight(1f),
                            tag = "btn_export_sensor_csv"
                        )
                        TpButton(
                            text = "Alle CSV",
                            onClick = { viewModel.exportSensorCsv(allSensors = true) },
                            icon = Icons.Default.Download,
                            modifier = Modifier.weight(1f),
                            tag = "btn_export_all_csv"
                        )
                    }
                }

                state.exportFeedback?.let { fb ->
                    Spacer(Modifier.height(10.dp))
                    val borderCol = when {
                        fb.isError -> c.danger
                        fb.isWarning -> c.warning
                        else -> c.success
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.bgInput,
                        border = BorderStroke(1.dp, borderCol),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text = fb.title, style = MaterialTheme.typography.labelLarge, color = borderCol)
                            Text(text = fb.detail, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                            if (!fb.previewTsv.isNullOrBlank()) {
                                TextButton(onClick = { showTsvPreview = !showTsvPreview }) {
                                    Text(if (showTsvPreview) "TSV ausblenden" else "Kopierten TSV-Text anzeigen")
                                }
                                if (showTsvPreview) {
                                    TpTextField(
                                        value = fb.previewTsv,
                                        onValueChange = {},
                                        placeholder = "",
                                        singleLine = false,
                                        minLines = 3,
                                        mono = true
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Box 4: Saved History Header + Retroactive Athlete Reassignment
        item(key = "history_list_header") {
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Gespeicherte Einheiten (${filteredHistory.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.text
                    )
                    TpButton(
                        text = "Alle löschen",
                        onClick = { showClearConfirm = true },
                        style = TpButtonStyle.DANGER,
                        icon = Icons.Default.DeleteSweep,
                        compact = true,
                        enabled = state.persisted.history.isNotEmpty(),
                        tag = "btn_clear_all_history"
                    )
                }
                Spacer(Modifier.height(8.dp))
                TpDropdownSelector(
                    label = "",
                    selectedValue = state.historyFilterSensor,
                    options = sensorOptionsWithAll,
                    onSelect = { viewModel.setHistoryFilterSensor(it) }
                )
                Spacer(Modifier.height(8.dp))
                TpButton(
                    text = if (showReassignPanel) "Athlet-Umstellung schließen" else "Athlet ab Datum umstellen",
                    onClick = { showReassignPanel = !showReassignPanel },
                    style = if (showReassignPanel) TpButtonStyle.DEFAULT else TpButtonStyle.PRIMARY,
                    icon = Icons.Default.SwapHoriz,
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                    tag = "btn_toggle_reassign_panel"
                )

                AnimatedVisibility(visible = showReassignPanel) {
                    val normPreviewDate = TrackPulseMath.normalizeGermanDateInput(reassignFromDate)
                    val matchingCount = remember(state.persisted.history, reassignSensor, normPreviewDate) {
                        if (normPreviewDate == null) 0
                        else state.persisted.history.count { h ->
                            h.sensor.equals(reassignSensor, ignoreCase = true) &&
                                TrackPulseMath.isDateOnOrAfter(h.date, normPreviewDate)
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(color = c.border)
                        Text(
                            text = "Ändert den Athleten nur für Einheiten ab dem gewählten Datum (ältere Einheiten bleiben unverändert). Historische Max-/Ruhe-HF wird automatisch neu berechnet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textMuted
                        )
                        TpDropdownSelector(
                            label = "Sensor:",
                            selectedValue = reassignSensor,
                            options = sensorOptions,
                            onSelect = { reassignSensor = it }
                        )
                        TpTextField(
                            value = reassignFromDate,
                            onValueChange = { reassignFromDate = it },
                            placeholder = "Ab Datum (z. B. 08.12.2026 oder 8.12)",
                            mono = true,
                            modifier = Modifier.testTag("input_reassign_from_date")
                        )
                        if (state.persisted.profiles.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                state.persisted.profiles.forEach { prof ->
                                    TpPill(
                                        text = prof.name,
                                        selected = reassignAthleteName.trim().equals(prof.name, ignoreCase = true),
                                        onClick = { reassignAthleteName = prof.name }
                                    )
                                }
                            }
                        }
                        TpTextField(
                            value = reassignAthleteName,
                            onValueChange = { reassignAthleteName = it },
                            placeholder = "Neuer Athlet (z. B. Felina Tiecke – wird ggf. neu angelegt)",
                            modifier = Modifier.testTag("input_reassign_athlete_name")
                        )
                        TpCheckboxRow(
                            checked = reassignAlsoMapSensor,
                            onCheckedChange = { reassignAlsoMapSensor = it },
                            label = "Sensor $reassignSensor ab sofort diesem Athleten zuordnen"
                        )
                        StatusTag(
                            text = if (normPreviewDate != null) {
                                "$matchingCount Einheit(en) von $reassignSensor ab $normPreviewDate betroffen"
                            } else {
                                "Datum im Format TT.MM.JJJJ oder TT.MM eingeben"
                            },
                            tone = if (matchingCount > 0) TagTone.NEW else TagTone.WARN
                        )
                        TpButton(
                            text = "Einheiten umstellen & aktualisieren",
                            onClick = {
                                viewModel.reassignAthleteFromDate(
                                    sensor = reassignSensor,
                                    fromDateInput = reassignFromDate,
                                    targetAthleteName = reassignAthleteName,
                                    alsoAssignSensor = reassignAlsoMapSensor,
                                    syncToSheets = true
                                )
                            },
                            style = TpButtonStyle.SUCCESS,
                            icon = Icons.Default.SwapHoriz,
                            enabled = normPreviewDate != null && reassignAthleteName.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            tag = "btn_reassign_athlete_from_date"
                        )

                        if (state.persisted.athleteReassignmentRules.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Aktive Umstellungsregeln (bleiben auch nach „Sheets laden“ erhalten):",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.textMuted
                                )
                                state.persisted.athleteReassignmentRules.forEach { rule ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = c.bgInput,
                                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "${rule.sensor} ab ${rule.fromDate} → ${rule.athleteName}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = c.text,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    viewModel.removeAthleteReassignmentRule(rule.sensor, rule.fromDate)
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Umstellungsregel entfernen",
                                                    tint = c.textMuted
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        state.reassignFeedback?.let { fb ->
                            val borderCol = when {
                                fb.isError -> c.danger
                                fb.isWarning -> c.warning
                                else -> c.success
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = c.bgInput,
                                border = BorderStroke(1.dp, borderCol),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reassign_feedback_box")
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(text = fb.title, style = MaterialTheme.typography.labelLarge, color = borderCol)
                                    Text(text = fb.detail, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                                    if (fb.isWarning) {
                                        TpButton(
                                            text = "Apps-Script-Code & Anleitung",
                                            onClick = {
                                                viewModel.copyAppsScriptProfilesSnippet(
                                                    sensor = reassignSensor,
                                                    fromDate = normPreviewDate ?: reassignFromDate,
                                                    athleteName = reassignAthleteName
                                                )
                                                showAppsScriptGuideDialog = true
                                            },
                                            style = TpButtonStyle.PRIMARY,
                                            icon = Icons.Default.ContentCopy,
                                            compact = true,
                                            tag = "btn_copy_apps_script_from_reassign"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (filteredHistory.isEmpty()) {
            item(key = "history_empty") {
                TpCard {
                    Text(
                        text = "Keine Einheiten für diese Auswahl vorhanden.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.textMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp)
                    )
                }
            }
        } else {
            items(filteredHistory, key = { it.id }) { session ->
                HistorySessionCard(
                    session = session,
                    state = state,
                    onReassignClick = {
                        singleSessionToReassign = session
                        singleSessionAthleteInput = TrackPulseMath.getEntryAthleteName(state.persisted, session)
                    },
                    onNoteChange = { viewModel.updateHistoryNote(session.id, it) },
                    onDelete = { viewModel.deleteHistoryItem(session.id) }
                )
            }
        }
    }

    singleSessionToReassign?.let { targetSession ->
        AlertDialog(
            onDismissRequest = { singleSessionToReassign = null },
            title = { Text("Athlet dieser Einheit ändern") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${targetSession.date} · ${targetSession.time} (${targetSession.sensor})",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                    if (state.persisted.profiles.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.persisted.profiles.forEach { prof ->
                                TpPill(
                                    text = prof.name,
                                    selected = singleSessionAthleteInput.trim().equals(prof.name, ignoreCase = true),
                                    onClick = { singleSessionAthleteInput = prof.name }
                                )
                            }
                        }
                    }
                    TpTextField(
                        value = singleSessionAthleteInput,
                        onValueChange = { singleSessionAthleteInput = it },
                        placeholder = "Athleten-Name (z. B. Felina Tiecke)"
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = singleSessionAthleteInput.isNotBlank(),
                    onClick = {
                        viewModel.reassignSingleHistorySession(targetSession.id, singleSessionAthleteInput)
                        singleSessionToReassign = null
                    }
                ) {
                    Text("Übernehmen", color = c.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { singleSessionToReassign = null }) { Text("Abbrechen") }
            }
        )
    }

    if (showAppsScriptGuideDialog) {
        val targetAth = reassignAthleteName.trim().ifEmpty { "Felina" }
        val targetDate = TrackPulseMath.normalizeGermanDateInput(reassignFromDate) ?: reassignFromDate
        AlertDialog(
            onDismissRequest = { showAppsScriptGuideDialog = false },
            title = { Text("Google Drive & Sheets umbenennen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Der Code (inkl. 1-Klick-Funktion für $reassignSensor ab $targetDate → $targetAth) wurde bereits in deine Zwischenablage kopiert.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.accent,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "1. Öffne dein Google Sheet → Erweiterungen → Apps Script.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.text
                    )
                    Text(
                        text = "2. Füge den kopierten Code ganz unten ein und speichere (Strg+S).",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.text
                    )
                    Text(
                        text = "3. Wähle oben im Funktions-Menü „einmalig_Umstellung_ausfuehren“ und klicke ▶ Ausführen — sofort werden alle CSV-Dateien in Google Drive (ab $targetDate), Spalte D/K und „Übersicht“ auf $targetAth geändert.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.text
                    )
                    Text(
                        text = "Optional für künftige App-Umstellungen: Die 3 if-Zeilen aus dem Kommentar oben in doGet/doPost eintragen und „Bereitstellen → Bereitstellungen verwalten → Neue Version“ wählen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppsScriptGuideDialog = false }) {
                    Text("Verstanden", color = c.accent, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Alle Einheiten löschen?") },
            text = { Text("Wirklich alle gespeicherten Einheiten in der lokalen Historie löschen?") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearAllHistory()
                }) { Text("Löschen", color = c.danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Abbrechen") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistorySessionCard(
    session: HistorySession,
    state: TrackPulseUiState,
    onReassignClick: () -> Unit,
    onNoteChange: (String) -> Unit,
    onDelete: () -> Unit
) {
    val c = LocalTrackPulseColors.current
    val inSheets = TrackPulseMath.isKeyInSheets(state.persisted, session.sensor, session.date, session.time)
    val incompInSheets = TrackPulseMath.isKeyIncompleteInSheets(state.persisted, session.sensor, session.date, session.time)
    val prof = TrackPulseMath.getProfileForEntry(state.persisted, session)
    val athTxt = TrackPulseMath.getEntryAthleteName(state.persisted, session)
    val kcal = TrackPulseMath.calculateCaloriesKeytel(session, prof)

    TpCard(containerColor = c.bgElevated) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${session.date} · ${session.time} – ${session.title.ifBlank { "Einheit" }}",
                    style = MaterialTheme.typography.titleSmall,
                    color = c.text
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusTag(
                        text = session.sensor + if (athTxt.isNotBlank()) " ($athTxt) ✎" else " (Athlet wählen)",
                        tone = TagTone.NEW,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onReassignClick)
                    )
                    StatusTag(
                        text = session.source.ifBlank { "Stoppuhr" },
                        tone = if (session.source.contains("CL831")) TagTone.WARN else TagTone.NEUTRAL
                    )
                    StatusTag(
                        text = when {
                            inSheets -> "✅ In Sheets"
                            incompInSheets -> "🔄 In Sheets (leer – Update)"
                            else -> "🆕 NEU"
                        },
                        tone = when {
                            inSheets -> TagTone.SHEETS
                            incompInSheets -> TagTone.WARN
                            else -> TagTone.NEW
                        }
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Einheit löschen", tint = c.textMuted)
            }
        }

        Spacer(Modifier.height(8.dp))
        val kcalPart = kcal?.let { " · $it kcal" }.orEmpty()
        Text(
            text = "Dauer: ${session.duration.ifBlank { "–" }} · Distanz: ${session.distance?.let { "$it m" } ?: "–"} · Ø: ${session.avgHr ?: "–"} · Max: ${session.maxHr ?: "–"} · Min: ${session.minHr ?: "–"} BPM · Messpunkte: ${session.samplesCount}$kcalPart",
            style = MaterialTheme.typography.bodySmall,
            color = c.textMuted
        )

        if (session.samples.size >= 2) {
            Spacer(Modifier.height(8.dp))
            HrSparkline(samples = session.samples)
        }

        Spacer(Modifier.height(8.dp))
        TpTextField(
            value = session.notes,
            onValueChange = onNoteChange,
            placeholder = "Notiz für Spalte K (Google Sheets)..."
        )
    }
}
