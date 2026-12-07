package com.example.ui.modals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.TrackPulseMath
import com.example.model.BleScanPurpose
import com.example.model.ScannedBleDevice
import com.example.model.TrackPulseConstants
import com.example.ui.components.StatusTag
import com.example.ui.components.TagTone
import com.example.ui.components.TpButton
import com.example.ui.components.TpButtonStyle
import com.example.ui.components.TpCheckboxRow
import com.example.ui.components.TpTextField
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.LocalTrackPulseColors
import com.example.viewmodel.TrackPulseUiState
import com.example.viewmodel.TrackPulseViewModel
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GattDiagnosticModal(
    state: TrackPulseUiState,
    viewModel: TrackPulseViewModel,
    onRequestGattScan: () -> Unit
) {
    if (!state.gatt.isOpen) return
    val c = LocalTrackPulseColors.current
    val g = state.gatt
    val sensorName = g.connectedDeviceName ?: TrackPulseConstants.KNOWN_SENSORS.first()

    Dialog(
        onDismissRequest = { viewModel.closeGattModal() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .heightIn(max = 760.dp),
            shape = RoundedCornerShape(16.dp),
            color = c.bgCard,
            border = BorderStroke(1.dp, c.border)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "BLE GATT-Diagnose & CL831 Speicher",
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text
                        )
                        Text(
                            text = "Prüft Standard- und Chileaf/sPulse-Dienste (Verbindung bleibt bis „Trennen“ offen).",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textMuted
                        )
                    }
                    IconButton(onClick = { viewModel.closeGattModal() }, modifier = Modifier.testTag("btn_close_gatt_modal")) {
                        Icon(Icons.Default.Close, contentDescription = "Dialog schließen", tint = c.textMuted)
                    }
                }

                TpTextField(
                    value = g.extraServiceUuid,
                    onValueChange = { viewModel.updateGattExtraUuid(it) },
                    placeholder = "Optional: Zusätzliche Service-UUID (z. B. aae28f00-71b5-42a1-8c3c-f9cf6ac969d0)"
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TpButton(
                        text = "Sensor scannen & GATT",
                        onClick = onRequestGattScan,
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.Sensors,
                        compact = true,
                        modifier = Modifier.weight(1f),
                        tag = "btn_gatt_scan"
                    )
                    TpButton(
                        text = "Trennen",
                        onClick = { viewModel.disconnectGattDevice() },
                        style = TpButtonStyle.DANGER,
                        icon = Icons.Default.LinkOff,
                        compact = true,
                        modifier = Modifier.weight(0.6f),
                        tag = "btn_gatt_disconnect"
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TpButton(
                        text = "Demo-Diagnose",
                        onClick = { viewModel.showDemoGattReport() },
                        icon = Icons.Default.PlayArrow,
                        compact = true,
                        modifier = Modifier.weight(1f),
                        tag = "btn_gatt_demo"
                    )
                    TpButton(
                        text = "Bericht kopieren",
                        onClick = { viewModel.copyGattReport() },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.ContentCopy,
                        compact = true,
                        modifier = Modifier.weight(1f),
                        tag = "btn_gatt_copy"
                    )
                }

                Text(
                    text = g.statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = c.textMuted
                )

                if (g.reportText.isNotBlank()) {
                    LogConsoleBox(text = g.reportText, maxHeightDp = 150)
                }

                // CL831 Memory Box
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.cl831Bg,
                    border = BorderStroke(1.dp, c.cl831Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "CL831 Speicher-Test & Import (Chileaf aae28f00)",
                            style = MaterialTheme.typography.titleSmall,
                            color = c.text
                        )
                        Text(
                            text = "RX: aae28f02 · TX: aae28f01 (optional aae21541/aae21542)",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textMuted
                        )

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TpButton(
                                text = "Auslesen, importieren & senden",
                                onClick = { viewModel.cl831ImportAndSend() },
                                style = TpButtonStyle.SUCCESS,
                                icon = Icons.Default.Bolt,
                                compact = true,
                                tag = "btn_cl831_oneclick"
                            )
                            TpButton(
                                text = "Speicher abfragen (Read-Only)",
                                onClick = { viewModel.runCl831MemoryQuery() },
                                style = TpButtonStyle.WARNING,
                                icon = Icons.Default.Science,
                                compact = true,
                                tag = "btn_cl831_query"
                            )
                            TpButton(
                                text = "Uhrzeit setzen (UTC)",
                                onClick = { viewModel.setCl831UtcTime() },
                                style = TpButtonStyle.PRIMARY,
                                icon = Icons.Default.AccessTime,
                                compact = true,
                                tag = "btn_cl831_utc"
                            )
                            TpButton(
                                text = "Log leeren",
                                onClick = { viewModel.clearCl831Log() },
                                icon = Icons.Default.CleaningServices,
                                compact = true
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                TpCheckboxRow(
                                    checked = g.filter0x15,
                                    onCheckedChange = { viewModel.setFilter0x15(it) },
                                    label = "0x15-Heartbeat filtern"
                                )
                            }
                            StatusTag("0x15 gefiltert: ${g.heartbeatFilteredCount}", TagTone.NEUTRAL)
                        }

                        TpCheckboxRow(
                            checked = state.qualityFilterEnabled,
                            onCheckedChange = { viewModel.setQualityFilterEnabled(it) },
                            label = "Import-Filter: Ignoriere Dauer < 1 Min. (< 60 Messpunkte) & Ø Puls < 120 BPM"
                        )

                        // Quick Sheets Sync summary inside modal
                        val existingCount = g.foundTimestamps.count {
                            TrackPulseMath.isKeyInSheets(state.persisted, sensorName, it.dateStr, it.timeStr) ||
                                TrackPulseMath.isKeyInHistory(state.persisted, sensorName, it.dateStr, it.timeStr)
                        }
                        val newCount = g.foundTimestamps.size - existingCount

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.bgInput,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Google-Sheets-Abgleich ($sensorName)", style = MaterialTheme.typography.labelMedium, color = c.text)
                                StatusTag(
                                    text = if (g.foundTimestamps.isEmpty()) "Noch keine Liste geladen"
                                    else "${g.foundTimestamps.size} gesamt · $existingCount vorhanden · $newCount NEU",
                                    tone = when {
                                        g.foundTimestamps.isEmpty() -> TagTone.NEUTRAL
                                        newCount > 0 -> TagTone.NEW
                                        else -> TagTone.SHEETS
                                    }
                                )
                            }
                        }

                        if (g.foundTimestamps.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TpButton(
                                    text = "Alle NEUEN importieren",
                                    onClick = { viewModel.batchImportCl831Sessions(onlyNew = true) },
                                    style = TpButtonStyle.SUCCESS,
                                    icon = Icons.Default.Download,
                                    compact = true,
                                    enabled = !g.batchRunning
                                )
                                if (g.batchRunning) {
                                    TpButton(
                                        text = "Abbrechen",
                                        onClick = { viewModel.abortCl831Batch() },
                                        style = TpButtonStyle.DANGER,
                                        icon = Icons.Default.Stop,
                                        compact = true
                                    )
                                }
                                TpButton(
                                    text = "Historie & Export öffnen",
                                    onClick = { viewModel.goToHistoryFromModal() },
                                    style = TpButtonStyle.ACCENT,
                                    icon = Icons.Default.ListAlt,
                                    compact = true
                                )
                            }

                            if (g.batchRunning || g.batchProgressText.isNotBlank()) {
                                Text(g.batchProgressText, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                                LinearProgressIndicator(
                                    progress = { (g.batchProgressPct / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                                    color = c.success,
                                    trackColor = c.bgInput
                                )
                            }
                        }

                        if (g.days16.isNotEmpty()) {
                            Text("CL831 7-Tage-Speicher (0x16)", style = MaterialTheme.typography.titleSmall, color = c.text)
                            g.days16.forEach { d ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = c.bgInput,
                                    border = BorderStroke(1.dp, c.border),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("${d.dateStr}, ${d.timeStr}", style = MaterialTheme.typography.labelMedium, color = c.text)
                                        Text(
                                            "${d.steps} Schritte · ${String.format(Locale.GERMANY, "%.1f", d.kcal)} kcal",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = c.textMuted
                                        )
                                    }
                                }
                            }
                        }

                        if (g.foundTimestamps.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                g.foundTimestamps.forEach { item ->
                                    val inSheets = TrackPulseMath.isKeyInSheets(state.persisted, sensorName, item.dateStr, item.timeStr)
                                    val inHist = TrackPulseMath.isKeyInHistory(state.persisted, sensorName, item.dateStr, item.timeStr)
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = c.bgInput,
                                        border = BorderStroke(1.dp, c.border),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${item.dateStr}, ${item.timeStr}", style = MaterialTheme.typography.labelLarge, color = c.text)
                                                Spacer(Modifier.height(2.dp))
                                                StatusTag(
                                                    text = when {
                                                        inSheets -> "✅ Bereits in Sheets"
                                                        inHist -> "✅ Importiert"
                                                        else -> "🆕 NEU"
                                                    },
                                                    tone = if (inSheets || inHist) TagTone.SHEETS else TagTone.NEW
                                                )
                                            }
                                            TpButton(
                                                text = "Abrufen (0x22)",
                                                onClick = { viewModel.fetchSingleCl831Session(item.tsSec) },
                                                style = TpButtonStyle.SUCCESS,
                                                compact = true
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TpButton(
                                text = "RR-Status ins Log",
                                onClick = { viewModel.showRrStatus() },
                                style = TpButtonStyle.ACCENT,
                                icon = Icons.Default.MonitorHeart,
                                compact = true
                            )
                            TpButton(
                                text = "RR-Daten (CSV)",
                                onClick = { viewModel.exportRrCsv() },
                                style = TpButtonStyle.ACCENT,
                                icon = Icons.Default.Download,
                                compact = true
                            )
                        }

                        LogConsoleBox(
                            text = if (g.logLines.isEmpty()) "Bereit – CL831-Log erscheint hier." else g.logLines.joinToString("\n"),
                            maxHeightDp = 200
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogConsoleBox(text: String, maxHeightDp: Int) {
    val c = LocalTrackPulseColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp, max = maxHeightDp.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(c.logBg)
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .verticalScroll(rememberScrollState())
            .padding(10.dp)
    ) {
        Text(
            text = text,
            fontFamily = JetBrainsMonoFont,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = c.logText
        )
    }
}

@Composable
fun BleScanDialog(
    state: TrackPulseUiState,
    onSelectDevice: (ScannedBleDevice) -> Unit,
    onDismiss: () -> Unit
) {
    if (!state.isBleScanDialogOpen) return
    val c = LocalTrackPulseColors.current
    val title = if (state.bleScanPurpose == BleScanPurpose.LIVE_CONNECT) {
        "BLE-Pulssensor verbinden"
    } else {
        "Sensor für GATT-Diagnose wählen"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Bluetooth, contentDescription = null, tint = c.primary)
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isBleScanning) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Suche nach sPulse / CL831 / BLE-Pulssensoren…", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                    }
                } else {
                    Text(
                        text = if (state.scannedDevices.isEmpty()) "Keine BLE-Sensoren gefunden. Prüfe, ob der Sensor eingeschaltet ist."
                        else "Scan abgeschlossen (${state.scannedDevices.size} Gerät(e)).",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }

                state.scannedDevices.forEach { dev ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.bgInput,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectDevice(dev) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dev.name, style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.Bold)
                                Text("${dev.address} · ${dev.rssi} dBm", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                            }
                            Icon(Icons.Default.BluetoothConnected, contentDescription = "Verbinden", tint = c.accent)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schließen") }
        }
    )
}
