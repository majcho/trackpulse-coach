package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AppTab
import com.example.model.BleScanPurpose
import com.example.ui.modals.BleScanDialog
import com.example.ui.modals.GattDiagnosticModal
import com.example.ui.screens.HistoryTabScreen
import com.example.ui.screens.LiveTabScreen
import com.example.ui.screens.ProfilesTabScreen
import com.example.ui.theme.LocalTrackPulseColors
import com.example.ui.theme.TrackPulseTheme
import com.example.viewmodel.PendingFileExport
import com.example.viewmodel.TrackPulseViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: TrackPulseViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrackPulseRootApp(viewModel = viewModel)
        }
    }
}

@Composable
fun TrackPulseRootApp(viewModel: TrackPulseViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    // Pending BLE action after runtime permission grant
    var pendingBleAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        if (granted) {
            pendingBleAction?.invoke()
        } else {
            viewModel.showToast("Bluetooth-Berechtigungen erforderlich für BLE-Sensoren.")
        }
        pendingBleAction = null
    }

    fun runWithBlePermissions(action: () -> Unit) {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            action()
        } else {
            pendingBleAction = action
            blePermissionLauncher.launch(missing.toTypedArray())
        }
    }

    // Pending SAF file export (CSV / JSON)
    var activeExport by remember { mutableStateOf<PendingFileExport?>(null) }
    val createDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val exp = activeExport
        activeExport = null
        if (uri != null && exp != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(exp.content.toByteArray(Charsets.UTF_8))
                }
                viewModel.showToast("💾 Gespeichert: ${exp.suggestedName}")
            } catch (e: Exception) {
                viewModel.showToast("Fehler beim Speichern: ${e.message}")
            }
        }
    }

    // SAF JSON Backup import
    val openBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                if (text != null) viewModel.importJsonBackupText(text)
            } catch (e: Exception) {
                viewModel.showToast("Fehler beim Lesen: ${e.message}")
            }
        }
    }

    // Handle one-shot toast messages via SharedFlow (never self-cancels)
    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Long)
        }
    }

    // Handle one-shot clipboard writes
    LaunchedEffect(state.pendingClipboardText) {
        val text = state.pendingClipboardText ?: return@LaunchedEffect
        viewModel.consumePendingClipboard()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("TrackPulse Coach", text))
    }

    // Handle one-shot SAF file exports
    LaunchedEffect(state.pendingExport) {
        val exp = state.pendingExport ?: return@LaunchedEffect
        viewModel.consumePendingExport()
        activeExport = exp
        createDocLauncher.launch(exp.suggestedName)
    }

    // Back handling for secondary tabs
    BackHandler(enabled = state.activeTab != AppTab.LIVE && !state.gatt.isOpen) {
        viewModel.switchTab(AppTab.LIVE)
    }

    TrackPulseTheme(isSunlight = state.isSunlight) {
        val c = LocalTrackPulseColors.current

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(c.bg)
        ) {
            val isWide = maxWidth >= 700.dp

            Scaffold(
                containerColor = c.bg,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!isWide) {
                        NavigationBar(
                            containerColor = c.bgCard,
                            contentColor = c.text
                        ) {
                            NavBarTabItem(
                                selected = state.activeTab == AppTab.LIVE,
                                onClick = { viewModel.switchTab(AppTab.LIVE) },
                                label = "Live & Stoppuhr",
                                icon = if (state.activeTab == AppTab.LIVE) Icons.Filled.Timer else Icons.Outlined.Timer,
                                badgeCount = null,
                                tag = "nav_tab_live"
                            )
                            NavBarTabItem(
                                selected = state.activeTab == AppTab.HISTORY,
                                onClick = { viewModel.switchTab(AppTab.HISTORY) },
                                label = "Historie",
                                icon = if (state.activeTab == AppTab.HISTORY) Icons.Filled.History else Icons.Outlined.History,
                                badgeCount = state.persisted.history.size,
                                tag = "nav_tab_history"
                            )
                            NavBarTabItem(
                                selected = state.activeTab == AppTab.PROFILES,
                                onClick = { viewModel.switchTab(AppTab.PROFILES) },
                                label = "Profile",
                                icon = if (state.activeTab == AppTab.PROFILES) Icons.Filled.Person else Icons.Outlined.Person,
                                badgeCount = state.persisted.profiles.size,
                                tag = "nav_tab_profiles"
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isWide) {
                        NavigationRail(
                            containerColor = c.bgCard,
                            contentColor = c.text,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            NavigationRailItem(
                                selected = state.activeTab == AppTab.LIVE,
                                onClick = { viewModel.switchTab(AppTab.LIVE) },
                                icon = { Icon(if (state.activeTab == AppTab.LIVE) Icons.Filled.Timer else Icons.Outlined.Timer, contentDescription = "Live & Stoppuhr") },
                                label = { Text("Live") },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = c.text,
                                    indicatorColor = c.primary,
                                    unselectedIconColor = c.textMuted,
                                    unselectedTextColor = c.textMuted
                                )
                            )
                            NavigationRailItem(
                                selected = state.activeTab == AppTab.HISTORY,
                                onClick = { viewModel.switchTab(AppTab.HISTORY) },
                                icon = {
                                    BadgedBox(badge = { Badge { Text(state.persisted.history.size.toString()) } }) {
                                        Icon(if (state.activeTab == AppTab.HISTORY) Icons.Filled.History else Icons.Outlined.History, contentDescription = "Historie")
                                    }
                                },
                                label = { Text("Historie") },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = c.text,
                                    indicatorColor = c.primary,
                                    unselectedIconColor = c.textMuted,
                                    unselectedTextColor = c.textMuted
                                )
                            )
                            NavigationRailItem(
                                selected = state.activeTab == AppTab.PROFILES,
                                onClick = { viewModel.switchTab(AppTab.PROFILES) },
                                icon = {
                                    BadgedBox(badge = { Badge { Text(state.persisted.profiles.size.toString()) } }) {
                                        Icon(if (state.activeTab == AppTab.PROFILES) Icons.Filled.Person else Icons.Outlined.Person, contentDescription = "Profile")
                                    }
                                },
                                label = { Text("Profile") },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = c.text,
                                    indicatorColor = c.primary,
                                    unselectedIconColor = c.textMuted,
                                    unselectedTextColor = c.textMuted
                                )
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AnimatedVisibility(visible = state.startupSyncRunning) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = c.bgCard,
                                border = BorderStroke(1.dp, c.accent),
                                modifier = Modifier
                                    .widthIn(max = 880.dp)
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .testTag("startup_cloud_sync_banner")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudSync,
                                            contentDescription = "Cloud-Synchronisation aktiv",
                                            tint = c.accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = state.startupSyncBannerText.ifBlank {
                                                "Cloud-Startabgleich läuft…"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = c.text
                                        )
                                    }
                                    LinearProgressIndicator(
                                        color = c.accent,
                                        trackColor = c.bgElevated,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            val contentMod = Modifier.widthIn(max = 880.dp)
                            when (state.activeTab) {
                                AppTab.LIVE -> LiveTabScreen(
                                    state = state,
                                    viewModel = viewModel,
                                    onRequestConnectBle = {
                                        runWithBlePermissions { viewModel.openBleScanner(BleScanPurpose.LIVE_CONNECT) }
                                    },
                                    onRequestReconnectBle = {
                                        runWithBlePermissions { viewModel.reconnectKnownSensors() }
                                    },
                                    modifier = contentMod
                                )
                                AppTab.HISTORY -> HistoryTabScreen(
                                    state = state,
                                    viewModel = viewModel,
                                    modifier = contentMod
                                )
                                AppTab.PROFILES -> ProfilesTabScreen(
                                    state = state,
                                    viewModel = viewModel,
                                    onRequestImportJsonBackup = {
                                        openBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                                    },
                                    modifier = contentMod
                                )
                            }
                        }
                    }
                }
            }

            // Modals
            GattDiagnosticModal(
                state = state,
                viewModel = viewModel,
                onRequestGattScan = {
                    runWithBlePermissions { viewModel.openBleScanner(BleScanPurpose.GATT_DIAGNOSTIC) }
                }
            )

            BleScanDialog(
                state = state,
                onSelectDevice = { viewModel.selectScannedBleDevice(it) },
                onDismiss = { viewModel.closeBleScanner() }
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavBarTabItem(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeCount: Int?,
    tag: String
) {
    val c = LocalTrackPulseColors.current
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.testTag(tag),
        icon = {
            if (badgeCount != null) {
                BadgedBox(badge = { Badge { Text(badgeCount.toString()) } }) {
                    Icon(icon, contentDescription = label)
                }
            } else {
                Icon(icon, contentDescription = label)
            }
        },
        label = { Text(label) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Color.White,
            selectedTextColor = c.text,
            indicatorColor = c.primary,
            unselectedIconColor = c.textMuted,
            unselectedTextColor = c.textMuted
        )
    )
}
