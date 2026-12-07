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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.UploadFile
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.TrackPulseMath
import com.example.model.AthleteProfile
import com.example.model.TrackPulseConstants
import com.example.network.GoogleSheetsClient
import com.example.ui.components.StatusTag
import com.example.ui.components.TagTone
import com.example.ui.components.TpButton
import com.example.ui.components.TpButtonStyle
import com.example.ui.components.TpCard
import com.example.ui.components.TpCheckboxRow
import com.example.ui.components.TpDropdownSelector
import com.example.ui.components.TpTextField
import com.example.ui.theme.LocalTrackPulseColors
import com.example.viewmodel.ProfileSyncStatus
import com.example.viewmodel.TrackPulseUiState
import com.example.viewmodel.TrackPulseViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilesTabScreen(
    state: TrackPulseUiState,
    viewModel: TrackPulseViewModel,
    onRequestImportJsonBackup: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current

    var profName by remember { mutableStateOf("") }
    var profMaxHr by remember { mutableStateOf("195") }
    var profRestHr by remember { mutableStateOf("55") }
    var profNote by remember { mutableStateOf("") }
    var profSex by remember { mutableStateOf("m") }
    var profWeight by remember { mutableStateOf("70") }
    var profAge by remember { mutableStateOf("25") }
    var showAppsScriptHelper by remember { mutableStateOf(false) }

    val profileOptions = listOf("" to "– Nicht zugeordnet –") +
        state.persisted.profiles.map { it.id to "${it.name} (Max ${it.maxHr})" }

    val historicalStatsByProfile = remember(
        state.persisted.profiles,
        state.persisted.history,
        state.persisted.sensorMapping
    ) {
        TrackPulseMath.computeHistoricalHrStatsByProfile(state.persisted)
    }

    val isDriveBusy = state.profileSyncStatus == ProfileSyncStatus.LOADING ||
        state.profileSyncStatus == ProfileSyncStatus.SAVING

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Automatic Google Drive Profile Sync Card
        item(key = "drive_auto_sync_card") {
            TpCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Automatischer Drive-Profil-Sync",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.text,
                        modifier = Modifier.weight(1f)
                    )
                    val lastAt = state.persisted.lastProfilesSyncAt
                    val (badgeText, badgeTone) = when (state.profileSyncStatus) {
                        ProfileSyncStatus.LOADING -> "⏳ Lädt aus Drive…" to TagTone.NEW
                        ProfileSyncStatus.SAVING -> "☁️ Speichert…" to TagTone.NEW
                        ProfileSyncStatus.SYNCED -> (if (lastAt.isNotBlank()) "✅ Synchron ($lastAt)" else "✅ Synchronisiert") to TagTone.SHEETS
                        ProfileSyncStatus.PENDING -> "⚠️ Vorgemerkt" to TagTone.WARN
                        ProfileSyncStatus.ERROR -> "❌ Sync-Fehler" to TagTone.WARN
                        ProfileSyncStatus.IDLE -> "☁️ Auto-Sync aktiv" to TagTone.NEUTRAL
                    }
                    StatusTag(text = badgeText, tone = badgeTone)
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Profile und Sensor-Zuordnungen werden beim App-Start automatisch aus deinem Google-Drive-Ordner geladen und bei jeder Änderung automatisch dort gespeichert sowie in der Sheets-Übersicht aktualisiert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )

                AnimatedVisibility(visible = isDriveBusy) {
                    Column {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            color = c.accent,
                            trackColor = c.bgElevated,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (state.profileSyncMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    val statusColor = when (state.profileSyncStatus) {
                        ProfileSyncStatus.SYNCED -> c.success
                        ProfileSyncStatus.PENDING, ProfileSyncStatus.ERROR -> c.warning
                        ProfileSyncStatus.LOADING, ProfileSyncStatus.SAVING -> c.accent
                        ProfileSyncStatus.IDLE -> c.textMuted
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.bgInput,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.profileSyncMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.text,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Google-Drive-Zielordner (Ordner-ID oder Drive-Link):",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textMuted
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TpTextField(
                        value = state.persisted.driveFolderId,
                        onValueChange = { viewModel.saveDriveFolderId(it) },
                        placeholder = TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID,
                        mono = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("drive_folder_id_input")
                    )
                    if (state.persisted.driveFolderId != TrackPulseConstants.DEFAULT_DRIVE_FOLDER_ID) {
                        IconButton(onClick = { viewModel.resetDriveFolderIdToDefault() }) {
                            Icon(
                                Icons.Default.RestartAlt,
                                contentDescription = "Standard-Ordner wiederherstellen",
                                tint = c.textMuted
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Google Apps Script Web-App-URL:",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textMuted
                )
                Spacer(Modifier.height(4.dp))
                TpTextField(
                    value = state.persisted.sheetsWebAppUrl,
                    onValueChange = { viewModel.saveSheetsWebAppUrl(it) },
                    placeholder = "https://script.google.com/macros/s/.../exec?token=...",
                    modifier = Modifier.testTag("profiles_webapp_url_input")
                )

                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TpButton(
                        text = "Aus Drive laden",
                        onClick = { viewModel.syncProfilesFromDriveNow() },
                        style = TpButtonStyle.ACCENT,
                        icon = Icons.Default.CloudDownload,
                        enabled = !isDriveBusy,
                        compact = true,
                        tag = "btn_profiles_load_drive"
                    )
                    TpButton(
                        text = if (state.persisted.pendingProfileSync) "Jetzt nachholen" else "Jetzt in Drive speichern",
                        onClick = { viewModel.pushProfilesToDriveNow() },
                        style = if (state.persisted.pendingProfileSync) TpButtonStyle.WARNING else TpButtonStyle.SUCCESS,
                        icon = Icons.Default.CloudSync,
                        enabled = !isDriveBusy,
                        compact = true,
                        tag = "btn_profiles_save_drive"
                    )
                    TpButton(
                        text = if (showAppsScriptHelper) "Skript ausblenden" else "Apps-Script-Vorlage",
                        onClick = { showAppsScriptHelper = !showAppsScriptHelper },
                        style = if (state.profileSyncUsedFallback) TpButtonStyle.PRIMARY else TpButtonStyle.DEFAULT,
                        icon = Icons.Default.Code,
                        compact = true,
                        tag = "btn_toggle_apps_script_helper"
                    )
                }

                AnimatedVisibility(visible = showAppsScriptHelper || state.profileSyncUsedFallback) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.bgInput,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (state.profileSyncUsedFallback) {
                                        "Hinweis: Dein Apps Script nutzt noch den Fallback (getBackup/saveBackup). Ergänze diesen Baustein im Apps Script für direkten Ordner-Sync (${state.persisted.driveFolderId}) + Übersicht-Update:"
                                    } else {
                                        "Apps-Script-Erweiterung für trackpulse_profiles.json im Zielordner + Übersicht-Update:"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.textMuted
                                )
                                TpButton(
                                    text = "Apps-Script-Code kopieren",
                                    onClick = { viewModel.copyAppsScriptProfilesSnippet() },
                                    style = TpButtonStyle.PRIMARY,
                                    icon = Icons.Default.ContentCopy,
                                    compact = true,
                                    tag = "btn_copy_apps_script_snippet"
                                )
                                if (showAppsScriptHelper) {
                                    TpTextField(
                                        value = GoogleSheetsClient.APPS_SCRIPT_PROFILES_SNIPPET,
                                        onValueChange = {},
                                        placeholder = "",
                                        singleLine = false,
                                        minLines = 6,
                                        mono = true
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Sensor-to-Athlete Mapping
        item(key = "sensor_mapping_card") {
            TpCard {
                Text("Sensor-Zuordnung (Letzte 3 Athleten-Profile)", style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Ordne deine 3 Sportstech sPulse Pulsmesser direkt deinen Athleten-Profilen zu. Änderungen werden automatisch im Drive-Ordner und in der Sheets-Übersicht aktualisiert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(10.dp))

                TpButton(
                    text = "Letzte 3 Athleten automatisch zuordnen",
                    onClick = { viewModel.autoAssignLastThreeAthletes(showFeedback = true) },
                    style = TpButtonStyle.PRIMARY,
                    icon = Icons.Default.AutoFixHigh,
                    compact = true,
                    tag = "btn_auto_assign_3"
                )
                TpCheckboxRow(
                    checked = state.persisted.autoAssignLast3,
                    onCheckedChange = { viewModel.toggleAutoAssignSetting(it) },
                    label = "Neue Profile automatisch den 3 Sensoren zuordnen"
                )
                Spacer(Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrackPulseConstants.KNOWN_SENSORS.forEach { sensor ->
                        val curId = state.persisted.sensorMapping[sensor].orEmpty()
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.bgInput,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(text = sensor, style = MaterialTheme.typography.titleSmall, color = c.text)
                                TpDropdownSelector(
                                    label = "",
                                    selectedValue = curId,
                                    options = profileOptions,
                                    onSelect = { viewModel.setManualSensorMapping(sensor, it) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Add & Manage Athlete Profiles
        item(key = "add_profile_card") {
            TpCard {
                Text("Athleten-Profile verwalten", style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Max-HF und Ruhe-HF werden automatisch historisch aus den Trainingslogs jedes Athleten ermittelt, bei jeder neuen Einheit aktualisiert sowie lokal und in Google Drive & Sheets gespeichert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpTextField(
                        value = profName,
                        onValueChange = { profName = it },
                        placeholder = "Athleten-Name (z. B. Max Mustermann)"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TpTextField(
                            value = profMaxHr,
                            onValueChange = { profMaxHr = it.filter { ch -> ch.isDigit() } },
                            placeholder = "Max-HF (195)",
                            modifier = Modifier.weight(1f)
                        )
                        TpTextField(
                            value = profRestHr,
                            onValueChange = { profRestHr = it.filter { ch -> ch.isDigit() } },
                            placeholder = "Ruhe-HF (55)",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    TpTextField(
                        value = profNote,
                        onValueChange = { profNote = it },
                        placeholder = "Notiz / Disziplin (optional)"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TpDropdownSelector(
                            label = "",
                            selectedValue = profSex,
                            options = listOf("m" to "Geschlecht: m", "w" to "Geschlecht: w"),
                            onSelect = { profSex = it },
                            modifier = Modifier.weight(1.2f)
                        )
                        TpTextField(
                            value = profWeight,
                            onValueChange = { profWeight = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                            placeholder = "kg (70)",
                            modifier = Modifier.weight(0.9f)
                        )
                        TpTextField(
                            value = profAge,
                            onValueChange = { profAge = it.filter { ch -> ch.isDigit() } },
                            placeholder = "Alter (25)",
                            modifier = Modifier.weight(0.9f)
                        )
                    }
                    TpButton(
                        text = "+ Profil speichern",
                        onClick = {
                            if (profName.isNotBlank()) {
                                viewModel.addAthleteProfile(
                                    name = profName,
                                    maxHr = profMaxHr.toIntOrNull() ?: 195,
                                    restHr = profRestHr.toIntOrNull() ?: 55,
                                    note = profNote,
                                    sex = profSex,
                                    weight = profWeight.replace(',', '.').toDoubleOrNull() ?: 70.0,
                                    age = profAge.toIntOrNull() ?: 25
                                )
                                profName = ""
                                profNote = ""
                            } else {
                                viewModel.showToast("Bitte einen Athleten-Namen eingeben.")
                            }
                        },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.Add,
                        modifier = Modifier.fillMaxWidth(),
                        tag = "btn_add_profile"
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = c.border)
                Spacer(Modifier.height(12.dp))

                if (state.persisted.profiles.isEmpty()) {
                    Text("Noch keine Athleten-Profile gespeichert.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.persisted.profiles.forEachIndexed { idx, prof ->
                            val assignedSensors = state.persisted.sensorMapping
                                .filterValues { it == prof.id }
                                .keys
                                .toList()
                            ProfileRowItem(
                                index = idx + 1,
                                profile = prof,
                                assignedSensors = assignedSensors,
                                historicalStats = historicalStatsByProfile[prof.id],
                                isEditing = state.editingProfileId == prof.id,
                                onEditClick = { viewModel.startEditProfile(prof.id) },
                                onCancelEdit = { viewModel.startEditProfile(null) },
                                onSaveFull = { name, maxHr, restHr, note, sex, weight, age ->
                                    viewModel.saveProfileFull(
                                        id = prof.id,
                                        name = name,
                                        maxHr = maxHr,
                                        restHr = restHr,
                                        note = note,
                                        sex = sex,
                                        weight = weight,
                                        age = age
                                    )
                                },
                                onDelete = { viewModel.deleteAthleteProfile(prof.id) }
                            )
                        }
                    }
                }
            }
        }

        // 3. Full JSON Backup (Local + Google Drive)
        item(key = "json_backup_card") {
            TpCard {
                Text("Vollständiges JSON-Backup", style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Sichert Profile, Sensor-Zuordnungen, alle Einheiten und die Google-Sheets-Abgleichsdaten komplett in einer Datei.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
                Spacer(Modifier.height(10.dp))

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TpButton(
                        text = "JSON-Backup speichern",
                        onClick = { viewModel.exportJsonBackup() },
                        style = TpButtonStyle.PRIMARY,
                        icon = Icons.Default.Download,
                        tag = "btn_export_json_backup"
                    )
                    TpButton(
                        text = "JSON-Backup importieren",
                        onClick = onRequestImportJsonBackup,
                        icon = Icons.Default.UploadFile,
                        tag = "btn_import_json_backup"
                    )
                    TpButton(
                        text = "Komplett-Backup in Drive",
                        onClick = { viewModel.saveBackupToDrive() },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.CloudUpload,
                        enabled = !state.isCloudBackupBusy,
                        tag = "btn_cloud_backup_save"
                    )
                    TpButton(
                        text = "Komplett-Backup laden",
                        onClick = { viewModel.loadBackupFromDrive() },
                        style = TpButtonStyle.ACCENT,
                        icon = Icons.Default.CloudDownload,
                        enabled = !state.isCloudBackupBusy,
                        tag = "btn_cloud_backup_load"
                    )
                }

                if (state.cloudBackupStatus.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = state.cloudBackupStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }
            }
        }
    }

    state.pendingCloudRestore?.let { pending ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissCloudRestore() },
            title = { Text("Cloud-Backup laden?") },
            text = {
                Text(
                    "Backup vom ${pending.updatedAt.ifBlank { "?" }} laden (${pending.profileCount} Profile, ${pending.historyCount} Einheiten)?\n\nLokale Profile, Zuordnungen und Historie werden überschrieben."
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmCloudRestore() }) {
                    Text("Laden", color = c.primary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissCloudRestore() }) { Text("Abbrechen") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileRowItem(
    index: Int,
    profile: AthleteProfile,
    assignedSensors: List<String>,
    historicalStats: TrackPulseMath.HistoricalAthleteHrStats?,
    isEditing: Boolean,
    onEditClick: () -> Unit,
    onCancelEdit: () -> Unit,
    onSaveFull: (
        name: String,
        maxHr: Int,
        restHr: Int,
        note: String,
        sex: String,
        weight: Double,
        age: Int
    ) -> Unit,
    onDelete: () -> Unit
) {
    val c = LocalTrackPulseColors.current
    var editName by remember(profile.id, isEditing) { mutableStateOf(profile.name) }
    var editMaxHr by remember(profile.id, isEditing) { mutableStateOf(profile.maxHr.toString()) }
    var editRestHr by remember(profile.id, isEditing) { mutableStateOf(profile.restHr.toString()) }
    var editNote by remember(profile.id, isEditing) { mutableStateOf(profile.note) }
    var editSex by remember(profile.id, isEditing) { mutableStateOf(profile.sex) }
    var editWeight by remember(profile.id, isEditing) { mutableStateOf(profile.weight.toInt().toString()) }
    var editAge by remember(profile.id, isEditing) { mutableStateOf(profile.age.toString()) }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = c.bgInput,
        border = BorderStroke(1.dp, if (isEditing) c.accent else c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("#$index ${profile.name}", style = MaterialTheme.typography.titleSmall, color = c.text)
                    val notePart = if (profile.note.isNotBlank()) " · ${profile.note}" else ""
                    Text(
                        text = "Max-HF ${profile.maxHr} · Ruhe-HF ${profile.restHr} · ${profile.sex} · ${profile.weight.toInt()} kg · ${profile.age} J.$notePart",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                    if (assignedSensors.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            assignedSensors.forEach { sensor ->
                                StatusTag(text = sensor, tone = TagTone.NEW)
                            }
                        }
                    }
                    if (historicalStats != null && historicalStats.sessionCount > 0) {
                        val logLabel = if (historicalStats.sessionCount == 1) "1 Log" else "${historicalStats.sessionCount} Logs"
                        val minPart = historicalStats.minHr?.let { hr ->
                            val dt = historicalStats.minHrDate?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                            "Min $hr$dt"
                        } ?: "Min –"
                        val maxPart = historicalStats.maxHr?.let { hr ->
                            val dt = historicalStats.maxHrDate?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                            "Max $hr$dt"
                        } ?: "Max –"
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.tagSheetsBg,
                            border = BorderStroke(1.dp, c.tagSheetsBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp)
                                .testTag("profile_historical_hr_${profile.id}")
                        ) {
                            Text(
                                text = "Historisch ($logLabel): $minPart · $maxPart BPM",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.tagSheetsText,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    } else {
                        Text(
                            text = "Noch keine Logs für automatische Min-/Max-HF",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textMuted
                        )
                    }
                }
                Row {
                    IconButton(onClick = if (isEditing) onCancelEdit else onEditClick) {
                        Icon(
                            if (isEditing) Icons.Default.Close else Icons.Default.Edit,
                            contentDescription = if (isEditing) "Bearbeitung schließen" else "Athletenprofil bearbeiten",
                            tint = if (isEditing) c.accent else c.textMuted
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Profil löschen", tint = c.textMuted)
                    }
                }
            }

            AnimatedVisibility(visible = isEditing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = c.border)
                    TpTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        placeholder = "Athleten-Name"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TpTextField(
                            value = editMaxHr,
                            onValueChange = { editMaxHr = it.filter { ch -> ch.isDigit() } },
                            placeholder = "Max-HF",
                            modifier = Modifier.weight(1f)
                        )
                        TpTextField(
                            value = editRestHr,
                            onValueChange = { editRestHr = it.filter { ch -> ch.isDigit() } },
                            placeholder = "Ruhe-HF",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    TpTextField(
                        value = editNote,
                        onValueChange = { editNote = it },
                        placeholder = "Notiz / Disziplin"
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TpDropdownSelector(
                            label = "",
                            selectedValue = editSex,
                            options = listOf("m" to "m", "w" to "w"),
                            onSelect = { editSex = it },
                            modifier = Modifier.weight(0.9f)
                        )
                        TpTextField(
                            value = editWeight,
                            onValueChange = { editWeight = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                            placeholder = "kg",
                            modifier = Modifier.weight(1f)
                        )
                        TpTextField(
                            value = editAge,
                            onValueChange = { editAge = it.filter { ch -> ch.isDigit() } },
                            placeholder = "Alter",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        TpButton(
                            text = "Änderungen speichern",
                            onClick = {
                                onSaveFull(
                                    editName,
                                    editMaxHr.toIntOrNull() ?: profile.maxHr,
                                    editRestHr.toIntOrNull() ?: profile.restHr,
                                    editNote,
                                    editSex,
                                    editWeight.replace(',', '.').toDoubleOrNull() ?: profile.weight,
                                    editAge.toIntOrNull() ?: profile.age
                                )
                            },
                            style = TpButtonStyle.SUCCESS,
                            icon = Icons.Default.Save,
                            compact = true,
                            modifier = Modifier.weight(1f),
                            tag = "btn_save_profile_edit_${profile.id}"
                        )
                        TpButton(
                            text = "Abbrechen",
                            onClick = onCancelEdit,
                            icon = Icons.Default.Close,
                            compact = true
                        )
                    }
                }
            }
        }
    }
}
