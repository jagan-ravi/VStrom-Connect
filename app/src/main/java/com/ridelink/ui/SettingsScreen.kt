package com.ridelink.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.R
import com.ridelink.ble.CompanionHelper
import com.ridelink.cloud.FirebaseSyncManager
import com.ridelink.data.Prefs
import com.ridelink.service.RideService
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val sync = remember { FirebaseSyncManager.get(ctx) }
    val cloudState by sync.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf(prefs.riderName) }
    var speedAlert by remember { mutableFloatStateOf(prefs.speedAlertKmh.toFloat()) }
    var autoConnect by remember { mutableStateOf(prefs.autoConnectEnabled) }
    var osAssociated by remember { mutableStateOf(CompanionHelper.isAssociated(ctx)) }
    var osObserving by remember { mutableStateOf(CompanionHelper.isObservingActive(ctx)) }
    var autoConnectError by remember { mutableStateOf<String?>(null) }
    var fuelCal by remember { mutableStateOf(prefs.loadFuelCalibration()) }
    var showPacketLog by remember { mutableStateOf(false) }
    val listenerOn = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    val cs = MaterialTheme.colorScheme

    val companionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val associated = CompanionHelper.handleAssociationResult(ctx, result.data)
            autoConnectError = if (associated != null) null else "Could not complete auto-connect pairing."
        }
        osAssociated = CompanionHelper.isAssociated(ctx)
        osObserving = CompanionHelper.isObservingActive(ctx)
        autoConnect = prefs.autoConnectEnabled
    }

    fun launchAssociateForSavedBike() {
        autoConnectError = null
        CompanionHelper.associate(
            context = ctx,
            deviceAddress = prefs.deviceAddress,
            onIntentSender = { sender ->
                companionLauncher.launch(IntentSenderRequest.Builder(sender).build())
            },
            onError = { err -> autoConnectError = err },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Settings", style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
            )
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Cloud Sync (Firebase Firestore)
            Text("Cloud sync", style = MaterialTheme.typography.titleMedium)
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(R.drawable.ic_cloud), null, tint = cs.primary, modifier = Modifier.size(20.dp))
                            Text("Firebase Firestore", style = MaterialTheme.typography.titleSmall)
                        }
                        val (pill, bg, fg) = when {
                            !cloudState.configured -> Triple("Not configured", cs.secondaryContainer, cs.onSecondaryContainer)
                            cloudState.syncing -> Triple("Syncing…", cs.primaryContainer, cs.onPrimaryContainer)
                            cloudState.signedIn -> Triple(if (cloudState.isAnonymous) "Guest" else "Signed in", cs.tertiaryContainer, cs.onTertiaryContainer)
                            else -> Triple("Offline only", cs.secondaryContainer, cs.onSecondaryContainer)
                        }
                        StatusPill(pill, bg, fg)
                    }
                    if (!cloudState.configured) {
                        Text(
                            "Offline-first mode active. Drop your google-services.json into app/ and rebuild to enable Firebase sync with firestore.rules.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else if (!cloudState.signedIn) {
                        Text(
                            "Sign in to back up trips, combined rides, service history, and health logs across devices.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { scope.launch { sync.signInWithGoogle(ctx) } }) {
                                Text("Sign in with Google")
                            }
                            OutlinedButton(onClick = { scope.launch { sync.signInAnonymously() } }) {
                                Text("Guest")
                            }
                        }
                    } else {
                        val accountLabel = cloudState.email ?: cloudState.displayName ?: "Anonymous guest"
                        Text("Account: $accountLabel", style = MaterialTheme.typography.bodySmall)
                        if (cloudState.lastSyncedAt > 0L) {
                            Text(
                                "Last synced: ${DateFormat.getDateTimeInstance().format(Date(cloudState.lastSyncedAt))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !cloudState.syncing, onClick = { scope.launch { sync.syncNow() } }) {
                                Text("Sync now")
                            }
                            if (cloudState.isAnonymous && sync.hasGoogleWebClientId()) {
                                OutlinedButton(onClick = { scope.launch { sync.signInWithGoogle(ctx) } }) {
                                    Text("Link Google")
                                }
                            }
                            OutlinedButton(onClick = { sync.signOut() }) {
                                Text("Sign out")
                            }
                        }
                    }
                    cloudState.lastError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = cs.error)
                    }
                }
            }

            // Bike & Last parked
            Text("Bike", style = MaterialTheme.typography.titleMedium)
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(prefs.deviceName ?: "No bike paired", style = MaterialTheme.typography.titleSmall)
                        if (prefs.deviceAddress != null) {
                            val (pill, bg, fg) = when {
                                !CompanionHelper.isSupported() -> Triple("Manual only", cs.secondaryContainer, cs.onSecondaryContainer)
                                osObserving -> Triple("OS auto-connect", cs.tertiaryContainer, cs.onTertiaryContainer)
                                osAssociated -> Triple("Paused", cs.secondaryContainer, cs.onSecondaryContainer)
                                else -> Triple("Not associated", cs.secondaryContainer, cs.onSecondaryContainer)
                            }
                            StatusPill(pill, bg, fg)
                        }
                    }
                    Text("Last odometer: ${prefs.lastOdometerKm} km", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (CompanionHelper.isSupported()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Auto-connect when bike turns on", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Uses Android OS presence watching for low battery drain.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = autoConnect,
                                onCheckedChange = { enabled ->
                                    autoConnect = enabled
                                    prefs.autoConnectEnabled = enabled
                                    autoConnectError = null
                                    if (enabled) {
                                        if (prefs.deviceAddress != null && !CompanionHelper.isAssociated(ctx)) {
                                            launchAssociateForSavedBike()
                                        } else {
                                            CompanionHelper.startObserving(ctx)
                                        }
                                    } else {
                                        CompanionHelper.stopObserving(ctx)
                                    }
                                    osAssociated = CompanionHelper.isAssociated(ctx)
                                    osObserving = CompanionHelper.isObservingActive(ctx)
                                },
                            )
                        }
                        if (prefs.deviceAddress != null && !osAssociated) {
                            Button(onClick = { launchAssociateForSavedBike() }) {
                                Text("Enable OS auto-connect")
                            }
                        }
                        autoConnectError?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = cs.error)
                        }
                    } else {
                        Text(
                            "OS-managed auto-connect requires Android 12 or newer.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    if (prefs.deviceName != null) {
                        OutlinedButton(onClick = {
                            RideService.stop(ctx)
                            CompanionHelper.disassociateAndForget(ctx)
                            osAssociated = false
                            osObserving = false
                        }) { Text("Forget bike") }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Fuel estimator calibration", style = MaterialTheme.typography.bodyMedium)
                            val calText = if (fuelCal.verifiedDrops == 0) {
                                val anchorNote = if (fuelCal.anchorBars >= 0) " · anchor ${fuelCal.anchorBars}/6 bars" else ""
                                "Uncalibrated (1.00×)$anchorNote"
                            } else {
                                "${fuelCal.lastStatus.label} · ${"%.2f".format(Locale.US, fuelCal.factor)}× (${fuelCal.verifiedDrops} drop(s), ${"%+.1f".format(Locale.US, fuelCal.lastErrorPct)}%)"
                            }
                            Text(calText, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        if (fuelCal.verifiedDrops > 0 || fuelCal.anchorBars >= 0) {
                            TextButton(onClick = {
                                prefs.resetFuelCalibration()
                                fuelCal = prefs.loadFuelCalibration()
                            }) { Text("Reset") }
                        }
                    }
                }
            }

            val lat = prefs.parkedLat
            val lon = prefs.parkedLon
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Last parked", style = MaterialTheme.typography.titleSmall)
                    if (lat != null && lon != null) {
                        Text(DateFormat.getDateTimeInstance().format(Date(prefs.parkedAt)), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        Button(onClick = {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon(My V-Strom SX)")))
                        }) { Text("Open in maps") }
                    } else {
                        Text("Saved automatically when the bike disconnects.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }

            // Rider & cluster alerts
            Text("Rider & alerts", style = MaterialTheme.typography.titleMedium)
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it.take(20)
                            prefs.riderName = name
                            prefs.touchProfile()
                        },
                        label = { Text("Name shown on cluster") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        if (speedAlert < 10) "Speed alert: off" else "Speed alert: ${speedAlert.toInt()} km/h",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = speedAlert,
                        onValueChange = { speedAlert = it },
                        valueRange = 0f..150f,
                        onValueChangeFinished = {
                            prefs.speedAlertKmh = if (speedAlert < 10) 0 else speedAlert.toInt()
                            prefs.touchProfile()
                        },
                    )
                    ToggleRow("Calls", prefs.forwardCalls) { prefs.forwardCalls = it }
                    ToggleRow("SMS & WhatsApp", prefs.forwardMessages) { prefs.forwardMessages = it }
                    ToggleRow("Google Maps turn-by-turn", prefs.forwardNavigation) { prefs.forwardNavigation = it }
                    ToggleRow("Voice alerts (fuel & service)", prefs.voiceAlerts) { prefs.voiceAlerts = it }
                }
            }

            if (!listenerOn) {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Messages and navigation need notification access.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onPrimaryContainer,
                        )
                        Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                            Text("Grant access")
                        }
                    }
                }
            }

            // Diagnostics / Raw packet log
            Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
            Card(
                onClick = { showPacketLog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.medium,
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_terminal), null, tint = cs.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Raw packet log", style = MaterialTheme.typography.titleSmall)
                        Text("Inspect TX/RX 0x37 frames and bytes [23], [25]–[27]", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showPacketLog) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPacketLog = false },
            sheetState = sheetState,
        ) {
            LogScreen(Modifier.fillMaxWidth().height(560.dp))
        }
    }
}

@Composable
private fun ToggleRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = { on = it; onChange(it) })
    }
}
