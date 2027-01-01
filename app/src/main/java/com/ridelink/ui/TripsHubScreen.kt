package com.ridelink.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.R
import com.ridelink.data.CombinedTrip
import com.ridelink.data.CombinedTripSummary
import com.ridelink.data.FuelEstimator
import com.ridelink.data.FuelRefillEvent
import com.ridelink.data.FuelRefillStore
import com.ridelink.data.Prefs
import com.ridelink.data.Trip
import com.ridelink.data.TripExporter
import com.ridelink.data.TripLog
import com.ridelink.data.aggregateCombinedTrip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripsHubScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val log = remember { TripLog(ctx) }
    val refillStore = remember { FuelRefillStore.get(ctx) }
    val trips by log.tripsFlow.collectAsStateWithLifecycle()
    val combinedList by log.combinedFlow.collectAsStateWithLifecycle()
    val refills by refillStore.refills.collectAsStateWithLifecycle()

    val fileFmt = remember { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showLogRefill by remember { mutableStateOf(false) }
    var editingRefill by remember { mutableStateOf<FuelRefillEvent?>(null) }

    fun saveTextFile(uri: android.net.Uri?, content: String, okMsg: String) {
        uri ?: return
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }.onSuccess {
            Toast.makeText(ctx, okMsg, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(ctx, "Export failed", Toast.LENGTH_SHORT).show()
        }
    }

    val exportSummaryCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        saveTextFile(uri, log.toCsv(), "Summary CSV saved")
    }
    val exportTelemetryCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        saveTextFile(uri, TripExporter.allTripsTelemetryCsv(trips, log::loadSamples), "Full telemetry CSV saved")
    }
    val exportAnalysisJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        saveTextFile(
            uri,
            TripExporter.analysisJson(
                trips = trips,
                combinedTrips = combinedList,
                loadSamples = log::loadSamples,
                refills = refills,
                calibration = prefs.loadFuelCalibration(),
            ),
            "Analysis JSON saved",
        )
    }
    val exportRefillsCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        saveTextFile(uri, TripExporter.refillsCsv(refills), "Refills CSV saved")
    }

    var segment by remember { mutableIntStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }
    var showCombineDialog by remember { mutableStateOf(false) }
    var editingCombined by remember { mutableStateOf<CombinedTrip?>(null) }
    var confirmingDeleteTrip by remember { mutableStateOf<Trip?>(null) }
    var expandedCombinedId by remember { mutableStateOf<String?>(null) }
    var detailTarget by remember { mutableStateOf<TripDetailTarget?>(null) }

    val tripsById = remember(trips) { trips.associateBy { it.id } }
    val combinedSummaries = remember(combinedList, tripsById) {
        combinedList.map { aggregateCombinedTrip(it, tripsById) }.filter { it.legs.isNotEmpty() }
    }
    val groupedIds = remember(combinedSummaries) {
        combinedSummaries.flatMap { s -> s.legs.map { it.id } }.toSet()
    }
    val ungroupedTrips = remember(trips, groupedIds) { trips.filterNot { it.id in groupedIds } }
    val fmt = remember { SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()) }
    val cs = MaterialTheme.colorScheme

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(if (selecting) "${selectedIds.size} selected" else "Trips", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    if (segment == 0) {
                        if (selecting) {
                            TextButton(onClick = { selecting = false; selectedIds.clear() }) { Text("Cancel") }
                        } else {
                            if (ungroupedTrips.size >= 2) {
                                TextButton(onClick = { selecting = true; selectedIds.clear() }) { Text("Combine") }
                            }
                            Box {
                                IconButton(
                                    onClick = { showExportMenu = true },
                                    enabled = trips.isNotEmpty() || refills.isNotEmpty(),
                                ) {
                                    Icon(painterResource(R.drawable.ic_share), contentDescription = "Export logs")
                                }
                                DropdownMenu(expanded = showExportMenu, onDismissRequest = { showExportMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Summary CSV") },
                                        onClick = {
                                            showExportMenu = false
                                            exportSummaryCsv.launch("stromrider-trips-${fileFmt.format(Date())}.csv")
                                        },
                                        enabled = trips.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Full telemetry CSV (all samples)") },
                                        onClick = {
                                            showExportMenu = false
                                            exportTelemetryCsv.launch("stromrider-telemetry-${fileFmt.format(Date())}.csv")
                                        },
                                        enabled = trips.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Analysis JSON (trips + refills)") },
                                        onClick = {
                                            showExportMenu = false
                                            exportAnalysisJson.launch("stromrider-analysis-${fileFmt.format(Date())}.json")
                                        },
                                        enabled = trips.isNotEmpty() || refills.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Refills CSV") },
                                        onClick = {
                                            showExportMenu = false
                                            exportRefillsCsv.launch("stromrider-refills-${fileFmt.format(Date())}.csv")
                                        },
                                        enabled = refills.isNotEmpty(),
                                    )
                                }
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
            )
        },
        floatingActionButton = {
            if (selecting && selectedIds.size >= 2) {
                ExtendedFloatingActionButton(
                    onClick = { showCombineDialog = true },
                    icon = { Icon(painterResource(R.drawable.ic_layers), contentDescription = null) },
                    text = { Text("Combine (${selectedIds.size})") },
                )
            }
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val segments = listOf("History", "Stats")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                segments.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = segment == idx,
                        onClick = {
                            segment = idx
                            if (idx != 0) { selecting = false; selectedIds.clear() }
                        },
                        shape = SegmentedButtonDefaults.itemShape(idx, segments.size),
                    ) { Text(label) }
                }
            }

            if (segment == 0) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                    item {
                        val total = trips.sumOf { it.distanceKm }
                        val fuel = trips.sumOf { it.fuelUsed }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Stat("Trips", trips.size.toString(), Modifier.weight(1f))
                            Stat("Distance", formatKm(total), Modifier.weight(1f))
                            Stat("Avg econ", if (fuel > 0.01 && total > 0.5) "%.1f".format(Locale.US, total / fuel) else "--", Modifier.weight(1f))
                        }
                    }
                    if (!selecting) {
                        item {
                            FuelRefillsCard(
                                refills = refills.take(3),
                                fmt = fmt,
                                onLogManual = { showLogRefill = true },
                                onEdit = { editingRefill = it },
                            )
                        }
                    }
                    if (trips.isEmpty()) {
                        item {
                            Text(
                                "Every connect → disconnect session is saved automatically as a trip leg.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                    }
                    if (combinedSummaries.isNotEmpty() && !selecting) {
                        item { Text("Combined trips", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
                        items(combinedSummaries, key = { it.combined.id }) { summary ->
                            CombinedTripCard(
                                summary = summary,
                                expanded = expandedCombinedId == summary.combined.id,
                                fmt = fmt,
                                onToggleExpand = {
                                    expandedCombinedId = if (expandedCombinedId == summary.combined.id) null else summary.combined.id
                                },
                                onRename = { editingCombined = summary.combined },
                                onUncombine = { log.uncombineTrip(summary.combined.id) },
                                onViewDetails = {
                                    detailTarget = TripDetailTarget(
                                        title = summary.combined.name,
                                        subtitle = "${summary.legs.size} legs · ${fmt.format(Date(summary.legs.first().startedAt))}",
                                        startedAt = summary.legs.first().startedAt,
                                        endedAt = summary.legs.last().endedAt,
                                        distanceKm = summary.distanceKm,
                                        durationMs = summary.durationMs,
                                        maxSpeedKmh = summary.maxSpeedKmh,
                                        avgSpeedKmh = summary.avgSpeedKmh,
                                        fuelUsed = summary.fuelUsed,
                                        notes = summary.combined.notes,
                                        samples = loadStitchedSamples(log, summary.legs),
                                        fuelEstimated = summary.legs.any { it.fuelEstimated },
                                        fuelSource = when {
                                            summary.legs.all { it.fuelSource == "gauge-verified" } -> "gauge-verified"
                                            summary.legs.any { it.fuelEstimated } -> "est."
                                            else -> ""
                                        },
                                    )
                                },
                                onOpenLeg = { leg ->
                                    detailTarget = TripDetailTarget(
                                        title = fmt.format(Date(leg.startedAt)),
                                        subtitle = "Leg of ${summary.combined.name} · ${leg.startOdometerKm} → ${leg.endOdometerKm} km",
                                        startedAt = leg.startedAt,
                                        endedAt = leg.endedAt,
                                        distanceKm = leg.distanceKm,
                                        durationMs = leg.durationMs,
                                        maxSpeedKmh = leg.maxSpeedKmh,
                                        avgSpeedKmh = leg.avgSpeedKmh,
                                        fuelUsed = leg.fuelUsed,
                                        notes = leg.notes,
                                        samples = log.loadSamples(leg.startedAt),
                                        deletableTrip = leg,
                                        fuelEstimated = leg.fuelEstimated,
                                        fuelSource = leg.fuelSource,
                                    )
                                },
                                onDeleteLeg = { leg -> confirmingDeleteTrip = leg },
                            )
                        }
                    }
                    if (ungroupedTrips.isNotEmpty()) {
                        item {
                            Text(
                                if (selecting) "Select 2+ legs to combine" else "Individual trips",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        items(ungroupedTrips, key = { it.id }) { t ->
                            TripLegCard(
                                trip = t,
                                fmt = fmt,
                                selectable = selecting,
                                selected = t.id in selectedIds,
                                onToggleSelect = {
                                    if (t.id in selectedIds) selectedIds.remove(t.id) else selectedIds.add(t.id)
                                },
                                onOpen = {
                                    detailTarget = TripDetailTarget(
                                        title = fmt.format(Date(t.startedAt)),
                                        subtitle = "${t.startOdometerKm} → ${t.endOdometerKm} km",
                                        startedAt = t.startedAt,
                                        endedAt = t.endedAt,
                                        distanceKm = t.distanceKm,
                                        durationMs = t.durationMs,
                                        maxSpeedKmh = t.maxSpeedKmh,
                                        avgSpeedKmh = t.avgSpeedKmh,
                                        fuelUsed = t.fuelUsed,
                                        notes = t.notes,
                                        samples = log.loadSamples(t.startedAt),
                                        deletableTrip = t,
                                        fuelEstimated = t.fuelEstimated,
                                        fuelSource = t.fuelSource,
                                    )
                                },
                                onDelete = { confirmingDeleteTrip = t },
                            )
                        }
                    }
                    item { Spacer(Modifier.height(72.dp)) }
                }
            } else {
                StatsScreen(Modifier.fillMaxSize())
            }
        }
    }

    if (showCombineDialog) {
        CombineTripDialog(
            title = "Name combined trip",
            initialName = "",
            initialNotes = "",
            confirmLabel = "Save",
            onSave = { name, notes ->
                log.combineTrips(name, selectedIds.toList(), notes)
                selectedIds.clear()
                selecting = false
                showCombineDialog = false
            },
            onDismiss = { showCombineDialog = false },
        )
    }

    editingCombined?.let { ct ->
        CombineTripDialog(
            title = "Edit combined trip",
            initialName = ct.name,
            initialNotes = ct.notes,
            confirmLabel = "Save",
            onSave = { name, notes ->
                log.renameCombinedTrip(ct.id, name, notes)
                editingCombined = null
            },
            onDismiss = { editingCombined = null },
        )
    }

    confirmingDeleteTrip?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmingDeleteTrip = null },
            title = { Text("Delete trip?") },
            text = { Text("This removes the ${formatKm(t.distanceKm)} trip from ${fmt.format(Date(t.startedAt))}.") },
            confirmButton = {
                Button(onClick = {
                    log.deleteTrip(t.id)
                    confirmingDeleteTrip = null
                    detailTarget = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmingDeleteTrip = null }) { Text("Cancel") } },
        )
    }

    detailTarget?.let { target ->
        TripDetailSheet(
            target = target,
            onDeleteTrip = { trip -> confirmingDeleteTrip = trip },
            onDismiss = { detailTarget = null },
        )
    }

    if (showLogRefill) {
        RefillDialog(
            title = "Log fuel refill",
            initialBarsAfter = prefs.lastFuelBars.takeIf { it in 0..6 } ?: 6,
            initialActualLitres = null,
            initialNotes = "",
            showDelete = false,
            onSave = { barsAfter, actualL, notes ->
                val cal = prefs.loadFuelCalibration()
                val barsBefore = if (cal.anchorBars >= 0) cal.anchorBars else prefs.lastFuelBars.takeIf { it in 0..6 } ?: -1
                val estL = if (barsBefore in 0..6 && barsAfter > barsBefore) {
                    (FuelEstimator.estimateTankLitres(barsAfter) - FuelEstimator.estimateTankLitres(barsBefore)).coerceAtLeast(0.0)
                } else actualL ?: 0.0
                val now = System.currentTimeMillis()
                refillStore.add(
                    FuelRefillEvent(
                        timestamp = now,
                        odometerKm = prefs.lastOdometerKm,
                        barsBefore = barsBefore,
                        barsAfter = barsAfter,
                        estimatedLitresAdded = estL,
                        distanceSincePrevAnchorKm = cal.anchorDistanceKm,
                        estimatedFuelSincePrevAnchorL = cal.anchorRawModelFuelL * cal.factor,
                        isFullTank = barsAfter == 6,
                        autoDetected = false,
                        actualLitresAdded = actualL,
                        notes = notes,
                    )
                )
                prefs.saveFuelCalibration(
                    cal.copy(
                        anchorBars = barsAfter,
                        anchorRawModelFuelL = 0.0,
                        anchorDistanceKm = 0.0,
                        lastStatus = FuelEstimator.VerifyStatus.REFUEL_RESET,
                        lastVerifiedAt = now,
                    )
                )
                showLogRefill = false
            },
            onDelete = {},
            onDismiss = { showLogRefill = false },
        )
    }

    editingRefill?.let { rf ->
        RefillDialog(
            title = "Edit fuel refill",
            initialBarsAfter = rf.barsAfter,
            initialActualLitres = rf.actualLitresAdded,
            initialNotes = rf.notes,
            showDelete = true,
            onSave = { _, actualL, notes ->
                refillStore.updateActualLitres(rf.id, actualL, notes)
                editingRefill = null
            },
            onDelete = {
                refillStore.delete(rf.id)
                editingRefill = null
            },
            onDismiss = { editingRefill = null },
        )
    }
}

@Composable
private fun FuelRefillsCard(
    refills: List<FuelRefillEvent>,
    fmt: SimpleDateFormat,
    onLogManual: () -> Unit,
    onEdit: (FuelRefillEvent) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Fuel refills", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onLogManual) { Text("Log refill") }
            }
            if (refills.isEmpty()) {
                Text(
                    "Auto-detected when the fuel gauge climbs after a stable reading. Tap Log refill to record pump litres.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                refills.forEach { rf ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onEdit(rf) }.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            val barLabel = if (rf.barsBefore >= 0) "${rf.barsBefore}→${rf.barsAfter} bars" else "→${rf.barsAfter} bars"
                            val src = if (rf.autoDetected) "auto" else "manual"
                            Text("${fmt.format(Date(rf.timestamp))} · $barLabel ($src)", style = MaterialTheme.typography.labelMedium)
                            val dist = if (rf.distanceSincePrevAnchorKm > 1.0) " · ${formatKm(rf.distanceSincePrevAnchorKm)}" else ""
                            val kmpl = rf.tankToTankKmpl?.let { " · %.1f km/l".format(Locale.US, it) } ?: ""
                            Text("${rf.odometerKm} km$dist$kmpl", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        val litres = rf.actualLitresAdded ?: rf.estimatedLitresAdded
                        val prefix = if (rf.actualLitresAdded != null) "" else "~"
                        Text(
                            "$prefix${"%.1f".format(Locale.US, litres)} L",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RefillDialog(
    title: String,
    initialBarsAfter: Int,
    initialActualLitres: Double?,
    initialNotes: String,
    showDelete: Boolean,
    onSave: (barsAfter: Int, actualLitres: Double?, notes: String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var barsText by remember { mutableStateOf(initialBarsAfter.toString()) }
    var litresText by remember { mutableStateOf(initialActualLitres?.let { "%.2f".format(Locale.US, it) } ?: "") }
    var notes by remember { mutableStateOf(initialNotes) }
    val barsVal = barsText.toIntOrNull()?.coerceIn(0, 6)
    val litresVal = litresText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val valid = barsVal != null && (litresText.isBlank() || (litresVal != null && litresVal in 0.1..15.0))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!showDelete) {
                    OutlinedTextField(
                        value = barsText,
                        onValueChange = { barsText = it.filter(Char::isDigit).take(1) },
                        label = { Text("Gauge bars after fill (0–6)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = litresText,
                    onValueChange = { litresText = it },
                    label = { Text("Actual pump litres (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(120) },
                    label = { Text("Notes / station (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = { onSave(barsVal ?: 6, litresVal, notes) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (showDelete) {
                    TextButton(onClick = onDelete) { Text("Delete") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun CombinedTripCard(
    summary: CombinedTripSummary,
    expanded: Boolean,
    fmt: SimpleDateFormat,
    onToggleExpand: () -> Unit,
    onRename: () -> Unit,
    onUncombine: () -> Unit,
    onViewDetails: () -> Unit,
    onOpenLeg: (Trip) -> Unit,
    onDeleteLeg: (Trip) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clickable { onToggleExpand() },
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer.copy(alpha = 0.35f)),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(painterResource(R.drawable.ic_layers), null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(summary.combined.name, style = MaterialTheme.typography.titleMedium)
                }
                StatusPill("${summary.legs.size} legs", cs.primaryContainer, cs.onPrimaryContainer)
            }
            Text(
                "${formatKm(summary.distanceKm)} · ${formatDuration(summary.durationMs)} · max ${summary.maxSpeedKmh} · avg ${summary.avgSpeedKmh} km/h" +
                    (summary.economy?.let { " · %.1f km/l".format(Locale.US, it) } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            if (summary.combined.notes.isNotBlank()) {
                Text(summary.combined.notes, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            if (expanded) {
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 4.dp))
                summary.legs.forEach { leg ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenLeg(leg) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(fmt.format(Date(leg.startedAt)), style = MaterialTheme.typography.labelMedium)
                            Text(
                                "${formatKm(leg.distanceKm)} · ${formatDuration(leg.durationMs)} · max ${leg.maxSpeedKmh} km/h",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onDeleteLeg(leg) }) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete leg", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onViewDetails) { Text("Details") }
                    TextButton(onClick = onRename) { Text("Rename") }
                    TextButton(onClick = onUncombine) { Text("Uncombine") }
                }
            }
        }
    }
}

@Composable
private fun TripLegCard(
    trip: Trip,
    fmt: SimpleDateFormat,
    selectable: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier
            .fillMaxWidth()
            .clickable { if (selectable) onToggleSelect() else onOpen() },
        colors = CardDefaults.cardColors(containerColor = if (selected) cs.primaryContainer.copy(alpha = 0.4f) else cs.surfaceContainerLow),
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selectable) {
                Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(fmt.format(Date(trip.startedAt)), style = MaterialTheme.typography.titleSmall)
                Text(
                    "${formatKm(trip.distanceKm)} · ${formatDuration(trip.durationMs)} · max ${trip.maxSpeedKmh} · avg ${trip.avgSpeedKmh} km/h" +
                        (trip.economy?.let {
                            val prefix = if (trip.fuelEstimated) "~" else ""
                            " · $prefix%.1f km/l".format(Locale.US, it)
                        } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (!selectable) {
                IconButton(onClick = onDelete) {
                    Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete trip", tint = cs.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CombineTripDialog(
    title: String,
    initialName: String,
    initialNotes: String,
    confirmLabel: String,
    onSave: (name: String, notes: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var notes by remember { mutableStateOf(initialNotes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Trip name (e.g. Nandi Hills Loop)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(300) },
                    label = { Text("Notes (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = { onSave(name, notes) }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
