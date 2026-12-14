package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.TrackPulseMath
import com.example.model.ActiveAthlete
import com.example.model.IntervalStep
import com.example.model.IntervalUnit
import com.example.model.SavedIntervalProgram
import com.example.model.StartMode
import com.example.model.StopwatchRunnerState
import com.example.ui.components.StatusTag
import com.example.ui.components.TagTone
import com.example.ui.components.TpButton
import com.example.ui.components.TpButtonStyle
import com.example.ui.components.TpCard
import com.example.ui.components.TpPill
import com.example.ui.components.TpTextField
import com.example.ui.components.ZoneBadge
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.LocalTrackPulseColors
import com.example.ui.theme.color
import com.example.viewmodel.StopwatchAthleteItem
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
    val sw = state.stopwatch
    val stopwatchAthletes = state.stopwatchAthletes

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 400m Track Stopwatch Card — FIRST item at the very top
        item(key = "stopwatch_card") {
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "400M-BAHN STOPPUHR",
                            style = MaterialTheme.typography.titleMedium,
                            color = c.text
                        )
                        StatusTag(
                            text = sw.statusText,
                            tone = when (sw.statusText) {
                                "LÄUFT" -> TagTone.SHEETS
                                "GESTOPPT" -> TagTone.WARN
                                else -> TagTone.NEUTRAL
                            }
                        )
                    }
                    Text(
                        text = "${state.activeAthletes.size} BLE",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.activeAthletes.isNotEmpty()) c.accent else c.textMuted
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "GESAMTZEIT",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textMuted
                )
                Text(
                    text = TrackPulseMath.formatStopwatchMs(sw.elapsedMs),
                    style = MaterialTheme.typography.displayLarge,
                    color = c.text,
                    modifier = Modifier
                        .padding(vertical = 4.dp)
                        .testTag("stopwatch_display")
                )

                // Athlete Vorname tap tiles directly under Gesamtzeit:
                // Vorname -> Zwischenzeit (on click) -> Pulswert (BPM)
                if (stopwatchAthletes.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (sw.startMode == StartMode.INDIVIDUAL) {
                            "ATHLETEN (ANTIPPEN: EINZELSTART / ZWISCHENZEIT & PULS)"
                        } else {
                            "ATHLETEN (ANTIPPEN: ZWISCHENZEIT & PULS)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                    Spacer(Modifier.height(6.dp))

                    val columnsPerRow = if (stopwatchAthletes.size == 3) 3 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        stopwatchAthletes.chunked(columnsPerRow).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowItems.forEach { item ->
                                    val runnerState = sw.runnerStates[item.key]
                                    val isSelected = sw.selectedAthleteKey == item.key
                                    StopwatchAthleteTapTile(
                                        item = item,
                                        runnerState = runnerState,
                                        isSelected = isSelected,
                                        isIndividualMode = sw.startMode == StartMode.INDIVIDUAL,
                                        individualDistText = sw.individualDistances[item.key].orEmpty(),
                                        onTap = { viewModel.tapStopwatchAthlete(item.key) },
                                        onStopIndividual = { viewModel.stopSingleStopwatchAthlete(item.key) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(columnsPerRow - rowItems.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // Focused split history for the currently clicked athlete (if multiple splits exist)
                    val selectedItem = stopwatchAthletes.find { it.key == sw.selectedAthleteKey }
                    val selectedRs = selectedItem?.let { sw.runnerStates[it.key] }
                    if (selectedItem != null && selectedRs != null && selectedRs.splits.size > 1) {
                        Spacer(Modifier.height(8.dp))
                        val splitText = selectedRs.splits.mapIndexed { idx, ms ->
                            "#${idx + 1} ${TrackPulseMath.formatStopwatchMs(ms)}"
                        }.joinToString(" · ")
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.bgInput,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${selectedItem.firstName} Splits: $splitText",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.textMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Verbinde unten einen BLE-Sensor oder lege unter „Profile“ Athleten an, um hier direkt Zwischenzeiten & Puls abzurufen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Main stopwatch controls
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

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = c.border)
                Spacer(Modifier.height(12.dp))

                // Start Mode (only Massenstart & Einzelstart)
                Text(
                    text = "STARTMODUS",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StartMode.entries.forEach { mode ->
                        TpPill(
                            text = mode.label,
                            selected = sw.startMode == mode,
                            onClick = { viewModel.setStartMode(mode) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pill_start_mode_${mode.name.lowercase()}")
                        )
                    }
                }

                // Individual distances when Einzelstart is selected
                AnimatedVisibility(visible = sw.startMode == StartMode.INDIVIDUAL) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.bgInput,
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "EINZELSTART – DISTANZFELDER (M)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c.accent
                                    )
                                    TpButton(
                                        text = "+ Feld",
                                        onClick = { viewModel.addExtraDistanceSlot() },
                                        style = TpButtonStyle.PRIMARY,
                                        icon = Icons.Default.Add,
                                        compact = true,
                                        tag = "btn_add_individual_distance_slot"
                                    )
                                }

                                stopwatchAthletes.forEach { item ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = item.firstName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = c.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(0.9f)
                                        )
                                        TpTextField(
                                            value = sw.individualDistances[item.key].orEmpty(),
                                            onValueChange = { viewModel.setIndividualDistance(item.key, it) },
                                            placeholder = "z. B. 400",
                                            mono = true,
                                            modifier = Modifier
                                                .weight(1.1f)
                                                .testTag("individual_dist_${item.key}")
                                        )
                                        Text(
                                            text = "m",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = c.textMuted
                                        )
                                    }
                                }

                                sw.extraDistanceSlots.forEach { slot ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        TpTextField(
                                            value = slot.label,
                                            onValueChange = { viewModel.updateExtraDistanceSlot(slot.id, it, slot.distanceText) },
                                            placeholder = "Name/Bahn",
                                            modifier = Modifier.weight(1f)
                                        )
                                        TpTextField(
                                            value = slot.distanceText,
                                            onValueChange = { viewModel.updateExtraDistanceSlot(slot.id, slot.label, it) },
                                            placeholder = "Meter",
                                            mono = true,
                                            modifier = Modifier.weight(0.85f)
                                        )
                                        Text(
                                            text = "m",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = c.textMuted
                                        )
                                        IconButton(
                                            onClick = { viewModel.removeExtraDistanceSlot(slot.id) },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Distanzfeld entfernen",
                                                tint = c.textMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = c.border)
                Spacer(Modifier.height(12.dp))

                // Interval Program Builder (Strecke m/sec, TP m/sec, Zeitvorgabe/Streckenvorgabe)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "INTERVALLPROGRAMM",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                    val totalRun = sw.totalIntervalRunValue
                    val totalTp = sw.totalTrabPauseValue
                    val dUnit = sw.distanceUnit.label
                    val tpUnit = sw.trabPauseUnit.label
                    val summaryLabel = if (totalTp > 0) {
                        "${sw.intervalSteps.size}× · $totalRun$dUnit + $totalTp$tpUnit TP"
                    } else {
                        "${sw.intervalSteps.size}× · $totalRun$dUnit"
                    }
                    StatusTag(text = summaryLabel, tone = TagTone.NEW)
                }

                // Swipeable horizontal slider of the last 20 interval programs directly under INTERVALLPROGRAMM
                val recentPrograms = state.persisted.recentIntervalPrograms
                if (recentPrograms.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "LETZTE PROGRAMME (${recentPrograms.size}/20) · NACH LINKS WISCHEN",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recent_interval_programs_slider"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(recentPrograms, key = { it.id }) { program ->
                            SavedIntervalProgramChip(
                                program = program,
                                selected = sw.activeProgramId == program.id,
                                onClick = { viewModel.selectSavedIntervalProgram(program) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Horizontally scrollable multi-column table: # | Strecke (m/sec.) | TP (m/sec.) | 3+ editable target columns | + Spalte
                val targetHeaderLabel = if (sw.distanceUnit == IntervalUnit.SEC) {
                    "Streckenvorgabe"
                } else {
                    "Zeitvorgabe"
                }
                val targetSelectedUnit = if (sw.distanceUnit == IntervalUnit.SEC) {
                    IntervalUnit.M
                } else {
                    IntervalUnit.SEC
                }
                val targetColumns = sw.targetColumns.ifEmpty { listOf("", "", "") }
                val tableScrollState = rememberScrollState()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${targetHeaderLabel.uppercase()} (${targetColumns.size} SPALTEN · SEITLICH WISCHEN)",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = c.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.tagNewBg,
                        border = BorderStroke(1.dp, c.accent),
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.addIntervalTargetColumn() }
                            .testTag("btn_add_interval_column_quick")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Weitere Vorgabe-Spalte rechts anlegen",
                                tint = c.accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Spalte",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.accent,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(tableScrollState),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Header row starting with '#'
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .width(INTERVAL_COL_INDEX_W)
                                .heightIn(min = 44.dp)
                        ) {
                            Text(
                                text = "#",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = c.textMuted
                            )
                        }
                        IntervalHeaderUnitCell(
                            title = "Strecke",
                            selectedUnit = sw.distanceUnit,
                            onSelect = { viewModel.setIntervalDistanceUnit(it) },
                            tagPrefix = "unit_distance",
                            modifier = Modifier.width(INTERVAL_COL_DIST_W)
                        )
                        IntervalHeaderUnitCell(
                            title = "TP",
                            selectedUnit = sw.trabPauseUnit,
                            onSelect = { viewModel.setIntervalTrabPauseUnit(it) },
                            tagPrefix = "unit_tp",
                            modifier = Modifier.width(INTERVAL_COL_TP_W)
                        )
                        targetColumns.forEachIndexed { colIdx, colName ->
                            IntervalTargetColumnHeaderCell(
                                colIndex = colIdx,
                                colName = colName,
                                targetTypeLabel = targetHeaderLabel,
                                targetUnit = targetSelectedUnit,
                                canRemove = targetColumns.size > 1,
                                onToggleUnit = {
                                    viewModel.setIntervalDistanceUnit(
                                        if (sw.distanceUnit == IntervalUnit.M) IntervalUnit.SEC else IntervalUnit.M
                                    )
                                },
                                onNameChange = { viewModel.updateIntervalTargetColumnName(colIdx, it) },
                                onRemove = { viewModel.removeIntervalTargetColumn(colIdx) },
                                modifier = Modifier.width(INTERVAL_COL_TARGET_W)
                            )
                        }
                        // Right-edge "+ Spalte" action aligned with row action buttons
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.tagNewBg,
                            border = BorderStroke(1.dp, c.accent),
                            modifier = Modifier
                                .width(INTERVAL_COL_ACTIONS_W)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.addIntervalTargetColumn() }
                                .testTag("btn_add_interval_column")
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Spalte rechts hinzufügen",
                                    tint = c.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Spalte",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.accent,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Interval step rows
                    sw.intervalSteps.forEachIndexed { idx, step ->
                        IntervalStepRow(
                            index = idx + 1,
                            step = step,
                            columnCount = targetColumns.size,
                            distanceUnit = sw.distanceUnit,
                            trabPauseUnit = sw.trabPauseUnit,
                            canDelete = sw.intervalSteps.size > 1,
                            onDistTpChange = { dist, tp ->
                                viewModel.updateIntervalStep(step.id, dist, tp)
                            },
                            onTargetChange = { colIdx, value ->
                                viewModel.updateIntervalStepTarget(step.id, colIdx, value)
                            },
                            onDuplicate = { viewModel.duplicateIntervalStep(step.id) },
                            onRemove = { viewModel.removeIntervalStep(step.id) }
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TpButton(
                        text = "+ Intervall",
                        onClick = { viewModel.addIntervalStep() },
                        style = TpButtonStyle.DEFAULT,
                        icon = Icons.Default.Add,
                        compact = true,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        tag = "btn_add_interval_step"
                    )
                    TpButton(
                        text = "Programm merken",
                        onClick = { viewModel.saveCurrentIntervalProgramToRecent(showFeedback = true) },
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.BookmarkAdd,
                        compact = true,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        tag = "btn_save_interval_program"
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = c.border)
                Spacer(Modifier.height(12.dp))

                TpTextField(
                    value = state.sessionTitleInput,
                    onValueChange = { viewModel.updateSessionTitle(it) },
                    placeholder = "Einheit-Titel (optional, sonst aus Intervallprogramm)",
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
            }
        }

        // 2. Active Connected BLE Athletes (live sensor cards)
        if (state.activeAthletes.isNotEmpty()) {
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

        // 3. BLE Connection Controls side-by-side at the very bottom
        item(key = "ble_controls_bottom_card") {
            val activeBle = state.activeTargetBleDevice
            val selectableDevices = buildList {
                state.activeAthletes.filterNot { it.isDemo }.forEach { a ->
                    add(com.example.model.KnownBleDevice(a.macAddress.orEmpty(), a.sensorName))
                }
                state.persisted.knownBleDevices.forEach { k ->
                    if (none { it.name.equals(k.name, ignoreCase = true) }) {
                        add(k)
                    }
                }
            }
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "BLE-Sensoren",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.text
                    )
                    Text(
                        text = "${state.activeAthletes.size} / 10 verbunden",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }
                if (activeBle != null || state.bleConnectionHint.isNotBlank()) {
                    val hintTone = when (state.bleConnectionHintTone) {
                        "ok" -> TagTone.SHEETS
                        "warn" -> TagTone.WARN
                        "info" -> TagTone.NEW
                        else -> TagTone.NEUTRAL
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (activeBle != null) {
                            val mapped = TrackPulseMath.getAthleteForSensor(state.persisted, activeBle.name)
                            val targetTxt = if (mapped != null) "${activeBle.name} (${mapped.name})" else activeBle.name
                            StatusTag(
                                text = targetTxt,
                                tone = TagTone.NEW,
                                modifier = Modifier.testTag("live_active_target_ble_tag")
                            )
                        }
                        if (state.bleConnectionHint.isNotBlank()) {
                            StatusTag(
                                text = state.bleConnectionHint,
                                tone = hintTone,
                                modifier = Modifier.testTag("live_ble_connection_hint")
                            )
                        }
                    }
                }
                if (selectableDevices.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "AKTIVES BLE-GERÄT WÄHLEN",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        selectableDevices.forEach { dev ->
                            val isCurrent = activeBle?.name.equals(dev.name, ignoreCase = true)
                            val prof = TrackPulseMath.getAthleteForSensor(state.persisted, dev.name)
                            val label = if (prof != null) "${dev.name} (${prof.name.substringBefore(" ")})" else dev.name
                            TpPill(
                                text = label,
                                selected = isCurrent,
                                onClick = { viewModel.selectActiveBleSensor(dev.name, dev.address) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TpButton(
                        text = "+ BLE-Sensor",
                        onClick = onRequestConnectBle,
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.BluetoothSearching,
                        compact = true,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        tag = "btn_connect_ble"
                    )
                    TpButton(
                        text = "Wiederverbinden",
                        onClick = onRequestReconnectBle,
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.Refresh,
                        compact = true,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        tag = "btn_reconnect_ble"
                    )
                }
            }
        }
    }
}

@Composable
private fun StopwatchAthleteTapTile(
    item: StopwatchAthleteItem,
    runnerState: StopwatchRunnerState?,
    isSelected: Boolean,
    isIndividualMode: Boolean,
    individualDistText: String,
    onTap: () -> Unit,
    onStopIndividual: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    val splits = runnerState?.splits.orEmpty()
    val hasClicked = isSelected || splits.isNotEmpty() || (runnerState?.running == true)
    val lastSplitMs = splits.lastOrNull()
    val prevSplitMs = if (splits.size >= 2) splits[splits.size - 2] else null
    val lapDeltaMs = if (lastSplitMs != null && prevSplitMs != null) lastSplitMs - prevSplitMs else null

    val displayBpm = when {
        item.liveBpm > 0 -> item.liveBpm
        (runnerState?.lastSplitBpm ?: 0) > 0 -> runnerState!!.lastSplitBpm!!
        else -> 0
    }
    val zone = TrackPulseMath.computeHrZone(displayBpm, item.maxHr)

    val borderCol = when {
        isSelected -> c.accent
        runnerState?.running == true -> c.success
        else -> c.border
    }
    val bgCol = when {
        isSelected -> c.tagNewBg
        else -> c.bgInput
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bgCol,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderCol),
        modifier = modifier
            .heightIn(min = 84.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onTap)
            .testTag("sw_athlete_tile_${item.key}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Line 1: Vorname + status/split count
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (runnerState?.running == true) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(c.success)
                        )
                    }
                    Text(
                        text = item.firstName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (splits.isNotEmpty()) {
                    Text(
                        text = "#${splits.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.accent
                    )
                } else if (isIndividualMode && individualDistText.isNotBlank()) {
                    Text(
                        text = "${individualDistText}m",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                }
            }

            // Line 2: Zwischenzeit directly beneath Vorname when clicked / running
            if (hasClicked) {
                val timeDisplay = when {
                    lastSplitMs != null -> TrackPulseMath.formatStopwatchMs(lastSplitMs)
                    runnerState?.running == true -> TrackPulseMath.formatStopwatchMs(runnerState.elapsedMs)
                    (runnerState?.elapsedMs ?: 0L) > 0L -> TrackPulseMath.formatStopwatchMs(runnerState!!.elapsedMs)
                    else -> "00:00.00"
                }
                Text(
                    text = timeDisplay,
                    fontFamily = JetBrainsMonoFont,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (isSelected) c.accent else c.text,
                    maxLines = 1
                )
                if (lapDeltaMs != null && lapDeltaMs > 0L) {
                    Text(
                        text = "Runde ${TrackPulseMath.formatStopwatchMs(lapDeltaMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted,
                        maxLines = 1
                    )
                }

                // Line 3: Pulswert directly beneath Zwischenzeit
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = "Puls",
                        tint = if (displayBpm > 0) zone.color() else c.textMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (displayBpm > 0) "$displayBpm BPM" else "– BPM",
                        fontFamily = JetBrainsMonoFont,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (displayBpm > 0) zone.color() else c.textMuted,
                        maxLines = 1
                    )
                    if (isIndividualMode && runnerState?.running == true) {
                        Spacer(Modifier.weight(1f))
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Einzelzeit stoppen",
                            tint = c.danger,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onStopIndividual)
                        )
                    }
                }
            } else {
                Text(
                    text = if (isIndividualMode) "Start tippen" else "Split tippen",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SavedIntervalProgramChip(
    program: SavedIntervalProgram,
    selected: Boolean,
    onClick: () -> Unit
) {
    val c = LocalTrackPulseColors.current
    val distinctTps = program.steps.map { it.trabPauseM.trim() }.filter { it.isNotEmpty() }.distinct()
    val tpLabel = when {
        distinctTps.isEmpty() -> "ohne TP"
        distinctTps.size == 1 -> "TP ${distinctTps.first()}${program.trabPauseUnit.label}"
        else -> "TP var."
    }
    val subLine = "${program.steps.size}× · $tpLabel"

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) c.tagNewBg else c.bgInput,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.border),
        modifier = Modifier
            .widthIn(min = 112.dp, max = 186.dp)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("saved_program_chip_${program.id}")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = program.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (selected) c.accent else c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subLine,
                style = MaterialTheme.typography.labelSmall,
                color = c.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun IntervalHeaderUnitCell(
    title: String,
    selectedUnit: IntervalUnit,
    onSelect: (IntervalUnit) -> Unit,
    tagPrefix: String,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                onSelect(if (selectedUnit == IntervalUnit.M) IntervalUnit.SEC else IntervalUnit.M)
            }
            .testTag("${tagPrefix}_header_toggle"),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.5.sp,
            color = c.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Surface(
            shape = RoundedCornerShape(7.dp),
            color = c.bgInput,
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(
                    IntervalUnit.M to "m",
                    IntervalUnit.SEC to "sec."
                ).forEach { (unit, shortLabel) ->
                    val isSel = selectedUnit == unit
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(if (unit == IntervalUnit.SEC) 1.25f else 0.85f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isSel) c.accent else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onSelect(unit) }
                            .padding(vertical = 3.dp)
                            .testTag("${tagPrefix}_${unit.name.lowercase()}")
                    ) {
                        Text(
                            text = shortLabel,
                            fontSize = 10.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSel) androidx.compose.ui.graphics.Color.White else c.textMuted,
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private val INTERVAL_COL_INDEX_W = 24.dp
private val INTERVAL_COL_DIST_W = 84.dp
private val INTERVAL_COL_TP_W = 78.dp
private val INTERVAL_COL_TARGET_W = 104.dp
private val INTERVAL_COL_ACTIONS_W = 74.dp

@Composable
private fun IntervalTargetColumnHeaderCell(
    colIndex: Int,
    colName: String,
    targetTypeLabel: String,
    targetUnit: IntervalUnit,
    canRemove: Boolean,
    onToggleUnit: () -> Unit,
    onNameChange: (String) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    val unitBadge = if (targetUnit == IntervalUnit.SEC) "sec." else "m"
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (colIndex == 0) "$targetTypeLabel ($unitBadge)" else "Vorgabe ${colIndex + 1} ($unitBadge)",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                color = c.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onToggleUnit)
                    .testTag("unit_target_col_$colIndex")
            )
            if (canRemove) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onRemove)
                        .testTag("btn_remove_interval_col_$colIndex")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Spalte entfernen",
                        tint = c.textMuted,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
        TpTextField(
            value = colName,
            onValueChange = onNameChange,
            placeholder = "Gruppe ${colIndex + 1}",
            modifier = Modifier
                .fillMaxWidth()
                .testTag("interval_col_name_$colIndex")
        )
    }
}

@Composable
private fun IntervalStepRow(
    index: Int,
    step: IntervalStep,
    columnCount: Int,
    distanceUnit: IntervalUnit,
    trabPauseUnit: IntervalUnit,
    canDelete: Boolean,
    onDistTpChange: (distanceM: String, trabPauseM: String) -> Unit,
    onTargetChange: (colIndex: Int, value: String) -> Unit,
    onDuplicate: () -> Unit,
    onRemove: () -> Unit
) {
    val c = LocalTrackPulseColors.current
    val distPlaceholder = if (distanceUnit == IntervalUnit.SEC) "90" else "1000"
    val tpPlaceholder = if (trabPauseUnit == IntervalUnit.SEC) "60" else "400"
    val targetPlaceholder = if (distanceUnit == IntervalUnit.SEC) "400m" else "3:50"
    val targets = step.normalizedTargets(columnCount)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = c.bgInput,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier.testTag("interval_row_$index")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "$index.",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = c.accent,
                modifier = Modifier.width(INTERVAL_COL_INDEX_W)
            )
            TpTextField(
                value = step.distanceM,
                onValueChange = { onDistTpChange(it, step.trabPauseM) },
                placeholder = distPlaceholder,
                mono = true,
                modifier = Modifier
                    .width(INTERVAL_COL_DIST_W)
                    .testTag("interval_dist_$index")
            )
            TpTextField(
                value = step.trabPauseM,
                onValueChange = { onDistTpChange(step.distanceM, it) },
                placeholder = tpPlaceholder,
                mono = true,
                modifier = Modifier
                    .width(INTERVAL_COL_TP_W)
                    .testTag("interval_tp_$index")
            )
            targets.forEachIndexed { colIdx, targetVal ->
                TpTextField(
                    value = targetVal,
                    onValueChange = { onTargetChange(colIdx, it) },
                    placeholder = targetPlaceholder,
                    modifier = Modifier
                        .width(INTERVAL_COL_TARGET_W)
                        .testTag("interval_target_${index}_$colIdx")
                )
            }
            Row(
                modifier = Modifier.width(INTERVAL_COL_ACTIONS_W),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDuplicate,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Intervall duplizieren",
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onRemove,
                    enabled = canDelete,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Intervall löschen",
                        tint = if (canDelete) c.danger else c.textMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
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
                    text = "${athlete.sensorName} · Live",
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
