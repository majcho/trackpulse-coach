package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.TrackPulseMath
import com.example.model.ActiveAthlete
import com.example.model.StartMode
import com.example.ui.components.StatusTag
import com.example.ui.components.TagTone
import com.example.ui.components.TpButton
import com.example.ui.components.TpButtonStyle
import com.example.ui.components.TpCard
import com.example.ui.components.TpDropdownSelector
import com.example.ui.components.TpPill
import com.example.ui.components.TpTextField
import com.example.ui.components.ZoneBadge
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.LocalTrackPulseColors
import com.example.viewmodel.TrackPulseUiState
import com.example.viewmodel.TrackPulseViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveTabScreen(
    state: TrackPulseUiState,
    viewModel: TrackPulseViewModel,
    onRequestConnectBle: () -> Unit,
    onRequestReconnectBle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Header & Connection Card
        item(key = "header_card") {
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFEF4444), Color(0xFFF97316)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = "TrackPulse Coach",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TrackPulse Coach",
                            style = MaterialTheme.typography.headlineSmall,
                            color = c.text
                        )
                        Text(
                            text = "${state.activeAthletes.size} / 10 Athleten · ${if (state.isSunlight) "Sonnenlicht" else "Dark Mode"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textMuted
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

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
                    TpButton(
                        text = "GATT-Diagnose",
                        onClick = { viewModel.openGattModal() },
                        icon = Icons.Default.Search,
                        compact = true,
                        tag = "btn_open_gatt"
                    )
                }

                Spacer(Modifier.height(12.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpButton(
                        text = "+ BLE-Sensor verbinden",
                        onClick = onRequestConnectBle,
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.BluetoothSearching,
                        modifier = Modifier.fillMaxWidth(),
                        tag = "btn_connect_ble"
                    )
                    TpButton(
                        text = "Letzte Sensoren wiederverbinden",
                        onClick = onRequestReconnectBle,
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.Refresh,
                        modifier = Modifier.fillMaxWidth(),
                        tag = "btn_reconnect_ble"
                    )
                    TpButton(
                        text = if (state.demoModeActive) "Demo-Modus stoppen" else "Demo-Modus (3 Läufer)",
                        onClick = { viewModel.toggleDemoMode() },
                        style = if (state.demoModeActive) TpButtonStyle.DANGER else TpButtonStyle.DEFAULT,
                        icon = if (state.demoModeActive) Icons.Default.Stop else Icons.Default.PlayArrow,
                        modifier = Modifier.fillMaxWidth(),
                        tag = "btn_demo_mode"
                    )
                }
            }
        }

        // 2. 400m Track Stopwatch Card
        item(key = "stopwatch_card") {
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "400M-BAHN STOPPUHR",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.text
                    )
                    StatusTag(
                        text = state.stopwatch.statusText,
                        tone = when (state.stopwatch.statusText) {
                            "LÄUFT" -> TagTone.SHEETS
                            "GESTOPPT" -> TagTone.WARN
                            else -> TagTone.NEUTRAL
                        }
                    )
                }

                Text(
                    text = TrackPulseMath.formatStopwatchMs(state.stopwatch.elapsedMs),
                    style = MaterialTheme.typography.displayLarge,
                    color = c.text,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .testTag("stopwatch_display")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TpButton(
                        text = "Start",
                        onClick = { viewModel.swStart() },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.PlayArrow,
                        modifier = Modifier.weight(1f),
                        tag = "btn_sw_start"
                    )
                    TpButton(
                        text = "Stopp",
                        onClick = { viewModel.swStop() },
                        style = TpButtonStyle.DANGER,
                        icon = Icons.Default.Stop,
                        modifier = Modifier.weight(1f),
                        tag = "btn_sw_stop"
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TpButton(
                        text = "Split Alle",
                        onClick = { viewModel.swSplitAll() },
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.Flag,
                        modifier = Modifier.weight(1f),
                        tag = "btn_sw_split_all"
                    )
                    TpButton(
                        text = "Reset",
                        onClick = { viewModel.swReset() },
                        icon = Icons.Default.RestartAlt,
                        modifier = Modifier.weight(1f),
                        tag = "btn_sw_reset"
                    )
                }

                Spacer(Modifier.height(10.dp))

                TpTextField(
                    value = state.sessionTitleInput,
                    onValueChange = { viewModel.updateSessionTitle(it) },
                    placeholder = "Einheit-Titel (z. B. 4×400m Tempolauf)",
                    modifier = Modifier.testTag("session_title_input")
                )
                Spacer(Modifier.height(8.dp))
                TpButton(
                    text = "Einheit in Historie speichern",
                    onClick = { viewModel.saveStopwatchSession() },
                    style = TpButtonStyle.SUCCESS,
                    icon = Icons.Default.Save,
                    modifier = Modifier.fillMaxWidth(),
                    tag = "btn_save_stopwatch"
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "STARTMODUS",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StartMode.entries.forEach { mode ->
                        TpPill(
                            text = mode.label,
                            selected = state.stopwatch.startMode == mode,
                            onClick = { viewModel.setStartMode(mode) }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "GESAMTDISTANZ (M)",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(200, 400, 800, 1000).forEach { dist ->
                        TpPill(
                            text = "$dist m",
                            selected = state.stopwatch.totalDistance == dist,
                            onClick = { viewModel.setTotalDistance(dist) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                TpTextField(
                    value = state.customDistanceInput,
                    onValueChange = { txt ->
                        val digits = txt.filter { it.isDigit() }
                        viewModel.setTotalDistance(digits.toIntOrNull() ?: 400, digits)
                    },
                    placeholder = "Freie Distanz in Metern (z. B. 400)",
                    modifier = Modifier.testTag("custom_distance_input")
                )
            }
        }

        // 3. Active Athletes Section
        if (state.activeAthletes.isEmpty()) {
            item(key = "athletes_empty") {
                TpCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bluetooth,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Noch keine Athleten aktiv",
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Verbinde deine Sportstech sPulse (Chileaf CL831) Armbänder per Bluetooth oder starte den Demo-Modus.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textMuted,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TpButton(
                                text = "+ BLE-Sensor",
                                onClick = onRequestConnectBle,
                                style = TpButtonStyle.PRIMARY,
                                compact = true
                            )
                            TpButton(
                                text = "Demo-Modus",
                                onClick = { viewModel.toggleDemoMode() },
                                icon = Icons.Default.PlayArrow,
                                compact = true
                            )
                        }
                    }
                }
            }
        } else {
            items(state.activeAthletes, key = { it.id }) { athlete ->
                ActiveAthleteCard(
                    athlete = athlete,
                    state = state,
                    onToggleRun = { viewModel.toggleAthleteRun(athlete.id) },
                    onSplit = { viewModel.splitSingleAthlete(athlete.id) },
                    onRemove = { viewModel.removeActiveAthlete(athlete.id) }
                )
            }
        }

        // 4. Resting HRV (2 Min.) Card
        item(key = "hrv_card") {
            RestingHrvCard(state = state, viewModel = viewModel)
        }
    }
}

@Composable
private fun ActiveAthleteCard(
    athlete: ActiveAthlete,
    state: TrackPulseUiState,
    onToggleRun: () -> Unit,
    onSplit: () -> Unit,
    onRemove: () -> Unit
) {
    val c = LocalTrackPulseColors.current
    val mappedProf = TrackPulseMath.getAthleteForSensor(state.persisted, athlete.sensorName)
    val displayName = mappedProf?.name ?: athlete.displayName
    val zone = TrackPulseMath.computeHrZone(athlete.bpm, mappedProf?.maxHr ?: 195)
    val avgHr = TrackPulseMath.avgInt(athlete.hrSamples)
    val maxHr = athlete.hrSamples.maxOrNull()
    val cadTxt = if (athlete.cadSamples.isNotEmpty()) " · ${athlete.cadence} spm" else ""
    val batTxt = athlete.battery?.let { "$it%" } ?: "–"
    val statsTxt = "Ø ${avgHr ?: "–"} · Max ${maxHr ?: "–"} bpm$cadTxt · Akku $batTxt"

    TpCard(modifier = Modifier.testTag("athlete_card_${athlete.sensorName}")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text
                )
                Text(
                    text = "${athlete.sensorName} · ${if (athlete.isDemo) "Demo" else "Live"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Athlet entfernen",
                    tint = c.textMuted
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (athlete.bpm > 0) athlete.bpm.toString() else "–",
                    fontFamily = JetBrainsMonoFont,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Black,
                    color = c.text
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "BPM",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            ZoneBadge(zone = zone)
        }

        Spacer(Modifier.height(6.dp))
        Text(text = statsTxt, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        Spacer(Modifier.height(10.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = c.bgInput,
            border = BorderStroke(1.dp, c.border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(text = "LAUFZEIT", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                    Text(
                        text = TrackPulseMath.formatStopwatchMs(athlete.elapsedMs),
                        fontFamily = JetBrainsMonoFont,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = c.text
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpButton(
                        text = if (athlete.running) "Stopp" else "Start",
                        onClick = onToggleRun,
                        style = if (athlete.running) TpButtonStyle.DANGER else TpButtonStyle.SUCCESS,
                        icon = if (athlete.running) Icons.Default.Stop else Icons.Default.PlayArrow,
                        compact = true
                    )
                    TpButton(
                        text = "Split",
                        onClick = onSplit,
                        style = TpButtonStyle.PRIMARY,
                        compact = true
                    )
                }
            }
        }

        if (athlete.splits.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            val splitsTxt = "Splits: " + athlete.splits.mapIndexed { i, ms ->
                "#${i + 1} ${TrackPulseMath.formatStopwatchMs(ms)}"
            }.joinToString(" · ")
            Text(text = splitsTxt, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RestingHrvCard(
    state: TrackPulseUiState,
    viewModel: TrackPulseViewModel
) {
    val c = LocalTrackPulseColors.current
    val liveAthletes = state.activeAthletes.filterNot { it.isDemo }
    val options = if (liveAthletes.isEmpty()) {
        listOf("" to "– kein Sensor live verbunden –")
    } else {
        liveAthletes.map { it.sensorName to "${it.displayName} (${it.sensorName})" }
    }

    TpCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.MonitorHeart, contentDescription = null, tint = c.danger)
            Text(text = "Ruhe-HRV (2 Min.)", style = MaterialTheme.typography.titleMedium, color = c.text)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Athlet liegt/sitzt ruhig, Band live verbunden. Gültige RR-Intervalle: 300–2000 ms, Sprung ≤ 20 % zum vorigen.",
            style = MaterialTheme.typography.bodySmall,
            color = c.textMuted
        )
        Spacer(Modifier.height(10.dp))

        TpDropdownSelector(
            label = "",
            selectedValue = state.hrv.selectedSensor,
            options = options,
            onSelect = { viewModel.selectHrvSensor(it) }
        )
        Spacer(Modifier.height(8.dp))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.hrv.isMeasuring) {
                TpButton(
                    text = "Messung starten (120 s)",
                    onClick = { viewModel.startHrvMeasurement() },
                    style = TpButtonStyle.PRIMARY,
                    icon = Icons.Default.PlayArrow,
                    compact = true,
                    tag = "btn_hrv_start"
                )
            } else {
                TpButton(
                    text = "Abbrechen",
                    onClick = { viewModel.stopHrvMeasurement(aborted = true) },
                    style = TpButtonStyle.DANGER,
                    icon = Icons.Default.Stop,
                    compact = true,
                    tag = "btn_hrv_stop"
                )
            }
        }

        if (state.hrv.isMeasuring) {
            Spacer(Modifier.height(8.dp))
            val lastTxt = state.hrv.lastRrMs?.let { " · letztes RR: $it ms" }.orEmpty()
            Text(
                text = "⏱ ${state.hrv.remainingSec} s · ${state.hrv.selectedSensor} · gültige RR: ${state.hrv.validCount} · verworfen: ${state.hrv.rejectedCount}$lastTxt",
                style = MaterialTheme.typography.bodySmall,
                color = c.accent,
                fontWeight = FontWeight.Bold
            )
        } else if (state.hrv.liveMessage.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(text = state.hrv.liveMessage, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }

        state.hrv.warningMessage?.let { warn ->
            Spacer(Modifier.height(8.dp))
            StatusTag(text = warn, tone = TagTone.WARN)
        }

        state.hrv.result?.let { res ->
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = c.bgInput,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "RMSSD ${res.rmssd} ms · SDNN ${res.sdnn} ms · pNN50 ${res.pnn50} % · Ø Ruhepuls ${res.restHr} BPM",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.text
                    )
                    val artWarn = if (res.rejected > res.count * 0.1) " · Viele Artefakte – Messung ggf. wiederholen" else ""
                    Text(
                        text = "${res.count} gültige RR · ${res.rejected} verworfen$artWarn",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                    TpButton(
                        text = "In Historie speichern",
                        onClick = { viewModel.saveHrvToHistory() },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.Save,
                        compact = true,
                        tag = "btn_hrv_save"
                    )
                }
            }
        }

        state.hrv.savedSuccessMessage?.let { msg ->
            Spacer(Modifier.height(8.dp))
            StatusTag(text = msg, tone = TagTone.SHEETS)
        }
    }
}
