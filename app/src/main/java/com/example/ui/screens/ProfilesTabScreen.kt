package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AthleteProfile
import com.example.model.TrackPulseConstants
import com.example.ui.components.TpButton
import com.example.ui.components.TpButtonStyle
import com.example.ui.components.TpCard
import com.example.ui.components.TpCheckboxRow
import com.example.ui.components.TpDropdownSelector
import com.example.ui.components.TpTextField
import com.example.ui.theme.LocalTrackPulseColors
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

    val profileOptions = listOf("" to "– Nicht zugeordnet –") +
        state.persisted.profiles.map { it.id to "${it.name} (Max ${it.maxHr})" }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Sensor-to-Athlete Mapping
        item(key = "sensor_mapping_card") {
            TpCard {
                Text("Sensor-Zuordnung (Letzte 3 Athleten-Profile)", style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Ordne deine 3 Sportstech sPulse Pulsmesser direkt deinen Athleten-Profilen zu. Bei BLE-Kopplung, CL831-Import und Google-Sheets-Export werden Athleten-Name und Max-HF automatisch übernommen.",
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
                Text("Neues Athleten-Profil anlegen", style = MaterialTheme.typography.titleMedium, color = c.text)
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
                            onValueChange = { profWeight = it.filter { ch -> ch.isDigit() || ch == '.' } },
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
                                    weight = profWeight.toDoubleOrNull() ?: 70.0,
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
                            ProfileRowItem(
                                index = idx + 1,
                                profile = prof,
                                isEditing = state.editingProfileId == prof.id,
                                onEditClick = { viewModel.startEditProfile(prof.id) },
                                onCancelEdit = { viewModel.startEditProfile(null) },
                                onSaveBody = { sex, weight, age -> viewModel.saveProfileBody(prof.id, sex, weight, age) },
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
                    text = "Sichert Profile, Sensor-Zuordnungen, alle Einheiten und die Google-Sheets-Abgleichsdaten in einer Datei.",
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
                        text = "In Google Drive sichern",
                        onClick = { viewModel.saveBackupToDrive() },
                        style = TpButtonStyle.SUCCESS,
                        icon = Icons.Default.CloudUpload,
                        enabled = !state.isCloudBackupBusy,
                        tag = "btn_cloud_backup_save"
                    )
                    TpButton(
                        text = "Aus Google Drive laden",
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

@Composable
private fun ProfileRowItem(
    index: Int,
    profile: AthleteProfile,
    isEditing: Boolean,
    onEditClick: () -> Unit,
    onCancelEdit: () -> Unit,
    onSaveBody: (String, Double, Int) -> Unit,
    onDelete: () -> Unit
) {
    val c = LocalTrackPulseColors.current
    var editSex by remember(profile.id, isEditing) { mutableStateOf(profile.sex) }
    var editWeight by remember(profile.id, isEditing) { mutableStateOf(profile.weight.toInt().toString()) }
    var editAge by remember(profile.id, isEditing) { mutableStateOf(profile.age.toString()) }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = c.bgInput,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("#$index ${profile.name}", style = MaterialTheme.typography.titleSmall, color = c.text)
                    val notePart = if (profile.note.isNotBlank()) " · ${profile.note}" else ""
                    Text(
                        text = "Max-HF ${profile.maxHr} · Ruhe-HF ${profile.restHr} · ${profile.sex} · ${profile.weight.toInt()} kg · ${profile.age} J.$notePart",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }
                Row {
                    IconButton(onClick = onEditClick) {
                        Icon(Icons.Default.Edit, contentDescription = "Körperdaten bearbeiten", tint = c.textMuted)
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Profil löschen", tint = c.textMuted)
                    }
                }
            }

            if (isEditing) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TpDropdownSelector(
                        label = "",
                        selectedValue = editSex,
                        options = listOf("m" to "m", "w" to "w"),
                        onSelect = { editSex = it },
                        modifier = Modifier.width(82.dp)
                    )
                    TpTextField(
                        value = editWeight,
                        onValueChange = { editWeight = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        placeholder = "kg",
                        modifier = Modifier.weight(1f)
                    )
                    TpTextField(
                        value = editAge,
                        onValueChange = { editAge = it.filter { ch -> ch.isDigit() } },
                        placeholder = "Alter",
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        onSaveBody(
                            editSex,
                            editWeight.toDoubleOrNull() ?: 70.0,
                            editAge.toIntOrNull() ?: 25
                        )
                    }) {
                        Icon(Icons.Default.Save, contentDescription = "Speichern", tint = c.success)
                    }
                    IconButton(onClick = onCancelEdit) {
                        Icon(Icons.Default.Close, contentDescription = "Abbrechen", tint = c.textMuted)
                    }
                }
            }
        }
    }
}
