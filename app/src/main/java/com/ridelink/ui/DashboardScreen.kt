package com.ridelink.ui

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.R
import com.ridelink.ble.CompanionHelper
import com.ridelink.ble.FoundDevice
import com.ridelink.ble.Scanner
import com.ridelink.data.HealthLogStore
import com.ridelink.data.HealthMetric
import com.ridelink.data.MaintenanceStore
import com.ridelink.data.Prefs
import com.ridelink.data.RangeCalculator
import com.ridelink.data.RideStore
import com.ridelink.data.ServiceDefaults
import com.ridelink.data.ServiceEvaluator
import com.ridelink.data.ServiceStatus
import com.ridelink.data.ServiceUrgency
import com.ridelink.data.TripLog
import com.ridelink.protocol.Model
import com.ridelink.protocol.Protocol
import com.ridelink.service.RideService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    modifier: Modifier = Modifier,
    onOpenService: () -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val tripLog = remember { TripLog(ctx) }
    val maintenance = remember { MaintenanceStore.get(ctx) }
    val healthStore = remember { HealthLogStore.get(ctx) }

    val link by RideStore.link.collectAsStateWithLifecycle()
    val status by RideStore.status.collectAsStateWithLifecycle()
    val ride by RideStore.ride.collectAsStateWithLifecycle()
    val liveSamples by RideStore.samples.collectAsStateWithLifecycle()
    val nav by RideStore.navigation.collectAsStateWithLifecycle()
    val trips by tripLog.tripsFlow.collectAsStateWithLifecycle()
    val serviceItems by maintenance.items.collectAsStateWithLifecycle()
    val healthLogs by healthStore.logs.collectAsStateWithLifecycle()

    var scanning by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }
    var osWatching by remember(link, prefs.deviceAddress) { mutableStateOf(CompanionHelper.isObservingActive(ctx)) }
    var loggingMetric by remember { mutableStateOf<HealthMetric?>(null) }

    val companionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val associated = CompanionHelper.handleAssociationResult(ctx, result.data)
            if (associated != null) {
                pairError = null
                osWatching = CompanionHelper.isObservingActive(ctx)
                RideService.reconnect(ctx)
            } else {
                pairError = "Could not read paired cluster info. Try manual scan."
            }
        }
    }

    fun startPairFlow() {
        pairError = null
        if (CompanionHelper.isSupported()) {
            CompanionHelper.associate(
                context = ctx,
                deviceAddress = null,
                onIntentSender = { sender ->
                    companionLauncher.launch(IntentSenderRequest.Builder(sender).build())
                },
                onError = { err ->
                    pairError = err
                    scanning = true
                },
            )
        } else {
            scanning = true
        }
    }

    val currentOdo = status?.odometerKm?.takeIf { it > 0 } ?: prefs.lastOdometerKm
    val fuelBars = status?.fuelBars ?: prefs.lastFuelBars
    val recentTripSamples = remember(trips.firstOrNull()?.startedAt) {
        trips.firstOrNull()?.let { tripLog.loadSamples(it.startedAt) }.orEmpty()
    }
    val range = remember(fuelBars, trips, liveSamples, recentTripSamples) {
        RangeCalculator.estimate(fuelBars, trips, liveSamples, recentTripSamples)
    }

    val now = remember(currentOdo, serviceItems) { System.currentTimeMillis() }
    val serviceStatuses = remember(serviceItems, currentOdo, now) {
        serviceItems.map { ServiceEvaluator.evaluate(it, currentOdo, now) }
    }
    val nextService = ServiceEvaluator.nextWorkshopService(serviceStatuses)
    val pendingItems = ServiceEvaluator.pendingForUpcomingService(serviceStatuses)
    val chainLube = ServiceEvaluator.chainLubeStatus(serviceStatuses)
    val brakeFront = serviceStatuses.firstOrNull { it.item.id == ServiceDefaults.ID_BRAKE_FRONT }
    val brakeRear = serviceStatuses.firstOrNull { it.item.id == ServiceDefaults.ID_BRAKE_REAR }
    val worstBrake = listOfNotNull(brakeFront, brakeRear).minByOrNull { it.kmRemaining ?: Int.MAX_VALUE }

    val lastBattery = healthLogs.firstOrNull { it.type == HealthMetric.BATTERY_VOLTAGE }
    val lastTemp = healthLogs.firstOrNull { it.type == HealthMetric.ENGINE_TEMP }
    val dateFmt = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    val cs = MaterialTheme.colorScheme

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(Model.NAME, style = MaterialTheme.typography.titleLarge)
                        val subtitle = when (val l = link) {
                            RideStore.Link.Idle -> when {
                                prefs.deviceName != null && osWatching -> "Auto-connect · ${prefs.deviceName}"
                                prefs.deviceName != null -> "Ready · ${prefs.deviceName}"
                                else -> "No bike paired"
                            }
                            RideStore.Link.Scanning -> "Scanning…"
                            is RideStore.Link.Connecting -> "Connecting to ${l.name}…"
                            is RideStore.Link.Reconnecting -> "Reconnecting (try ${l.attempt})…"
                            is RideStore.Link.Connected -> "Connected · Live"
                        }
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                },
                actions = {
                    val connected = link != RideStore.Link.Idle
                    val pillContainer = if (link is RideStore.Link.Connected) cs.tertiaryContainer else cs.secondaryContainer
                    val pillContent = if (link is RideStore.Link.Connected) cs.onTertiaryContainer else cs.onSecondaryContainer
                    SurfacePillButton(
                        label = if (connected) "Stop" else if (prefs.deviceAddress == null) "Pair" else "Connect",
                        container = pillContainer,
                        content = pillContent,
                        onClick = {
                            if (connected) RideService.stop(ctx)
                            else if (prefs.deviceAddress == null) startPairFlow()
                            else RideService.start(ctx)
                        },
                    )
                    Spacer(Modifier.width(12.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
            )
        },
    ) { innerPad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. PRIORITY: Next Service Due & Pending Items
            if (nextService != null) {
                NextServiceCard(
                    service = nextService,
                    pending = pendingItems,
                    onOpenService = onOpenService,
                )
            }

            // 2. Hero telemetry card: Speed, ODO, Fuel (12 L), Estimated Range
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.large,
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column {
                            Text("Speed", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    status?.speedKmh?.toString() ?: "--",
                                    style = MaterialTheme.typography.displayLarge,
                                    color = cs.onSurface,
                                )
                                Text(
                                    "km/h",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 10.dp),
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Odometer", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            Text(
                                if (currentOdo > 0) "%,d km".format(Locale.US, currentOdo) else "--",
                                style = MaterialTheme.typography.headlineSmall,
                                color = cs.onSurface,
                            )
                            Text(
                                if (status == null && currentOdo > 0) "Last recorded" else "Cluster live",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

                    // Fuel bar + Estimated range
                    val fuelFraction = if (fuelBars >= 0) fuelBars / 6f else 0f
                    val fuelColor = when {
                        fuelBars in 0..1 -> cs.error
                        fuelBars == 2 -> cs.primary
                        else -> cs.tertiary
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(painterResource(R.drawable.ic_fuel), null, tint = fuelColor, modifier = Modifier.size(18.dp))
                            Text(
                                if (fuelBars >= 0) "Fuel · $fuelBars/6 bars" else "Fuel · --",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        Text(
                            range?.let { "~${it.estimatedKm} km" } ?: "-- km",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    SegmentedBar(fuelFraction, fuelColor)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            range?.let { "~%.1f L of %.0f L tank".format(Locale.US, it.fuelLitres, RangeCalculator.TANK_LITRES) } ?: "12 L tank",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        Text(
                            range?.let {
                                "Range @ %.1f km/l (%s)".format(Locale.US, it.mileageKmpl, it.sourceLabel)
                            } ?: "Connect for range",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }

            // 3. Trip A and Trip B — separate cards!
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile(
                    label = "Trip A",
                    value = status?.tripAKm?.let { "%.1f km".format(Locale.US, it) } ?: "--",
                    subtitle = if (status != null) "Cluster live" else "Awaiting cluster",
                    iconRes = R.drawable.ic_nav_trips,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Trip B",
                    value = status?.tripBKm?.let { "%.1f km".format(Locale.US, it) } ?: "--",
                    subtitle = if (status != null) "Cluster live" else "Awaiting cluster",
                    iconRes = R.drawable.ic_nav_trips,
                    modifier = Modifier.weight(1f),
                )
            }

            // 4. Quick maintenance highlights: Chain Lube (one-tap) + Brake Pads
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (chainLube != null) {
                    val style = urgencyStyle(chainLube.urgency)
                    Card(
                        Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Chain lube", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                StatusPill(style.label, style.container, style.content)
                            }
                            Text(
                                chainLube.kmRemaining?.let { if (it <= 0) "${-it} km over" else "$it km left" } ?: "Set base",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            SegmentedBar(chainLube.progress, style.bar)
                            TextButton(
                                onClick = {
                                    if (currentOdo > 0) {
                                        maintenance.markDone(ServiceDefaults.ID_CHAIN_LUBE, "Lubed", currentOdo)
                                    } else {
                                        onOpenService()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("Mark lubed")
                            }
                        }
                    }
                }
                if (worstBrake != null) {
                    val style = urgencyStyle(worstBrake.urgency)
                    Card(
                        onClick = onOpenService,
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Brake pads", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                StatusPill(style.label, style.container, style.content)
                            }
                            Text(
                                worstBrake.kmRemaining?.let { if (it <= 0) "${-it} km over" else "$it km left" } ?: "Set base",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            SegmentedBar(worstBrake.progress, style.bar)
                            Text(
                                if (worstBrake.item.id == ServiceDefaults.ID_BRAKE_FRONT) "Front wears first" else "Rear wears first",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }

            // 5. Health Check Logs (Manual — clearly labeled)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile(
                    label = "Battery (Manual)",
                    value = lastBattery?.let { "%.1f V".format(Locale.US, it.value) } ?: "Log check",
                    subtitle = lastBattery?.let { "${dateFmt.format(Date(it.timestamp))} · ${it.odometerKm} km" } ?: "Tap to record voltage",
                    iconRes = R.drawable.ic_battery,
                    modifier = Modifier.weight(1f),
                    onClick = { loggingMetric = HealthMetric.BATTERY_VOLTAGE },
                )
                val liveTemp = status?.engineTempC
                val displayTempValue = when {
                    liveTemp != null -> "$liveTemp °C"
                    prefs.lastEngineTempC >= 0 -> "${prefs.lastEngineTempC} °C"
                    lastTemp != null -> "${lastTemp.value.toInt()} °C"
                    else -> "--"
                }
                val displayTempLabel = if (liveTemp != null || prefs.lastEngineTempC >= 0) "Engine temp" else "Engine temp (Manual)"
                val displayTempSub = when {
                    liveTemp != null -> "Cluster live"
                    prefs.lastEngineTempC >= 0 -> "Last recorded"
                    lastTemp != null -> "${dateFmt.format(Date(lastTemp.timestamp))} · ${lastTemp.odometerKm} km"
                    else -> "Awaiting cluster"
                }
                MetricTile(
                    label = displayTempLabel,
                    value = displayTempValue,
                    subtitle = displayTempSub,
                    iconRes = R.drawable.ic_thermostat,
                    modifier = Modifier.weight(1f),
                    onClick = { loggingMetric = HealthMetric.ENGINE_TEMP },
                )
            }

            // 6. Active ride session summary when connected
            ride?.let { r ->
                val dist = status?.let { st ->
                    val d = st.tripAKm - r.startTripAKm
                    val o = (st.odometerKm - r.startOdometerKm).coerceAtLeast(0).toDouble()
                    if (d >= 0.0 && d <= o + 2.0) d else o
                } ?: 0.0
                val econ = if (r.fuelUsed > 0.01 && dist > 0.1) "%.1f km/l".format(Locale.US, dist / r.fuelUsed) else "--"
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = cs.secondaryContainer.copy(alpha = 0.55f)),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Current ride", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            MiniStat("Distance", formatKm(dist))
                            MiniStat("Time", formatDuration(System.currentTimeMillis() - r.startedAt))
                            MiniStat("Max", "${r.maxSpeedKmh} km/h")
                            MiniStat("Avg", "${r.avgSpeedKmh} km/h")
                            MiniStat("Econ", econ)
                        }
                    }
                }
            }

            // 7. Turn-by-turn navigation card
            nav?.let { n ->
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Turn-by-turn active · icon ${n.icon}", style = MaterialTheme.typography.labelMedium, color = cs.onPrimaryContainer)
                        Text(n.instruction, style = MaterialTheme.typography.titleMedium, color = cs.onPrimaryContainer)
                        Text(
                            "Next: ${Protocol.formatDistance(n.nextTurnMeters).let { it.first + it.second }}  ·  Left: ${Protocol.formatDistance(n.remainingMeters).let { it.first + it.second }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onPrimaryContainer,
                        )
                    }
                }
            }

            if (link == RideStore.Link.Idle) {
                pairError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = cs.error)
                }
                OutlinedButton(onClick = { startPairFlow() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(R.drawable.ic_bluetooth), null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (prefs.deviceName != null) "Change bike (${prefs.deviceName})" else "Choose V-Strom SX cluster")
                }
                if (CompanionHelper.isSupported()) {
                    TextButton(onClick = { scanning = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Manual BLE scan (show all devices)")
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (scanning) {
        ScanDialog(
            ctx = ctx,
            onPick = { d ->
                val changed = prefs.deviceAddress != null && !prefs.deviceAddress.equals(d.address, ignoreCase = true)
                if (changed) CompanionHelper.disassociateAndForget(ctx)
                prefs.deviceAddress = d.address
                prefs.deviceName = d.name
                osWatching = CompanionHelper.isObservingActive(ctx)
                scanning = false
                RideService.reconnect(ctx)
            },
            onDismiss = { scanning = false },
        )
    }

    loggingMetric?.let { metric ->
        LogHealthDialog(
            metric = metric,
            defaultOdo = currentOdo,
            onSave = { value, odo, notes ->
                healthStore.add(metric, value, odo, notes)
                loggingMetric = null
            },
            onDismiss = { loggingMetric = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NextServiceCard(
    service: ServiceStatus,
    pending: List<ServiceStatus>,
    onOpenService: () -> Unit,
) {
    val style = urgencyStyle(service.urgency)
    Card(
        onClick = onOpenService,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = style.container),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_nav_service),
                        contentDescription = null,
                        tint = style.content,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        "Next service due",
                        style = MaterialTheme.typography.titleMedium,
                        color = style.content,
                    )
                }
                StatusPill(style.label, style.content.copy(alpha = 0.14f), style.content)
            }
            Text(
                formatDueLine(service),
                style = MaterialTheme.typography.headlineSmall,
                color = style.content,
            )
            if (service.nextDueKm != null && service.urgency != ServiceUrgency.NEEDS_BASELINE) {
                Text(
                    "Target: %,d km (or every %d months)".format(Locale.US, service.nextDueKm, (service.item.intervalDays ?: 180) / 30),
                    style = MaterialTheme.typography.bodySmall,
                    color = style.content.copy(alpha = 0.85f),
                )
            }
            if (pending.isNotEmpty()) {
                Text(
                    "Pending items (${pending.size}):",
                    style = MaterialTheme.typography.labelMedium,
                    color = style.content,
                    modifier = Modifier.padding(top = 4.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    pending.take(5).forEach { p ->
                        SuggestionChip(
                            onClick = onOpenService,
                            label = { Text(p.item.name, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                    if (pending.size > 5) {
                        SuggestionChip(
                            onClick = onOpenService,
                            label = { Text("+${pending.size - 5} more", style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SurfacePillButton(
    label: String,
    container: androidx.compose.ui.graphics.Color,
    content: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
            containerColor = container,
            contentColor = content,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bluetooth), null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LogHealthDialog(
    metric: HealthMetric,
    defaultOdo: Int,
    onSave: (value: Double, odo: Int, notes: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var valueText by remember { mutableStateOf(if (metric == HealthMetric.BATTERY_VOLTAGE) "12.6" else "") }
    var odoText by remember { mutableStateOf(if (defaultOdo > 0) defaultOdo.toString() else "") }
    var notes by remember { mutableStateOf("") }
    val parsed = valueText.toDoubleOrNull()
    val valid = parsed != null && when (metric) {
        HealthMetric.BATTERY_VOLTAGE -> parsed in 0.0..30.0
        HealthMetric.ENGINE_TEMP -> parsed in -50.0..300.0
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log ${metric.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Recorded as a manual check until verified against a real V-Strom SX BLE capture.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = { Text("${metric.label} (${metric.unit})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = odoText,
                    onValueChange = { odoText = it.filter(Char::isDigit) },
                    label = { Text("Odometer (km)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(200) },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = valid,
                onClick = { onSave(parsed!!, odoText.toIntOrNull() ?: defaultOdo, notes) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ScanDialog(ctx: Context, onPick: (FoundDevice) -> Unit, onDismiss: () -> Unit) {
    val found = remember { mutableStateListOf<FoundDevice>() }
    var showAll by remember { mutableStateOf(false) }
    val scanner = remember { Scanner(ctx) }
    DisposableEffect(Unit) {
        runCatching {
            scanner.start { d ->
                val i = found.indexOfFirst { it.address == d.address }
                if (i >= 0) found[i] = d else found.add(d)
            }
        }
        onDispose { scanner.stop() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Choose your V-Strom SX") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!scanner.bluetoothOn) {
                    Text("Turn Bluetooth on first.", color = MaterialTheme.colorScheme.error)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show all devices", Modifier.weight(1f))
                    Switch(showAll, { showAll = it })
                }
                val list = found.filter { showAll || it.isCluster }.sortedByDescending { it.rssi }
                if (list.isEmpty()) {
                    Text("Searching… turn the ignition on.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyColumn(Modifier.height(280.dp)) {
                    items(list, key = { it.address }) { d ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(d) }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(d.name, fontWeight = if (d.isCluster) FontWeight.Bold else FontWeight.Normal)
                            Text("${d.address}  ·  ${d.rssi} dBm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
    )
}
