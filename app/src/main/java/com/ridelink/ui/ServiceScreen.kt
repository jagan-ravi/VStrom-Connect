package com.ridelink.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.ridelink.data.MaintenanceStore
import com.ridelink.data.Prefs
import com.ridelink.data.RideStore
import com.ridelink.data.ServiceCategory
import com.ridelink.data.ServiceDefaults
import com.ridelink.data.ServiceEvaluator
import com.ridelink.data.ServiceItem
import com.ridelink.data.ServiceStatus
import com.ridelink.data.ServiceUrgency
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val store = remember { MaintenanceStore.get(ctx) }
    val liveStatus by RideStore.status.collectAsStateWithLifecycle()
    val items by store.items.collectAsStateWithLifecycle()
    val records by store.records.collectAsStateWithLifecycle()

    val currentOdo = liveStatus?.odometerKm?.takeIf { it > 0 } ?: prefs.lastOdometerKm
    val now = remember(currentOdo, items) { System.currentTimeMillis() }
    val statuses = remember(items, currentOdo, now) {
        items.map { ServiceEvaluator.evaluate(it, currentOdo, now) }
    }
    val needsAnyBaseline = statuses.any { it.urgency == ServiceUrgency.NEEDS_BASELINE }
    val periodic = ServiceEvaluator.nextWorkshopService(statuses)
    val pending = ServiceEvaluator.pendingForUpcomingService(statuses)
    val chainLube = ServiceEvaluator.chainLubeStatus(statuses)
    val brakes = statuses.filter { it.item.category == ServiceCategory.BRAKES }

    var section by remember { mutableIntStateOf(0) }
    var loggingItem by remember { mutableStateOf<ServiceItem?>(null) }
    var editingItem by remember { mutableStateOf<ServiceItem?>(null) }
    var showAddCustom by remember { mutableStateOf(false) }
    var showBaselineDialog by remember { mutableStateOf(false) }

    val fmt = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    val cs = MaterialTheme.colorScheme

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Service", style = MaterialTheme.typography.titleLarge)
                        Text(
                            if (currentOdo > 0) "V-Strom SX · %,d km".format(Locale.US, currentOdo) else "V-Strom SX maintenance",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (needsAnyBaseline) {
                        TextButton(onClick = { showBaselineDialog = true }) { Text("Set baseline") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddCustom = true }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "Add part or service")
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
            val sections = listOf("Due", "All items", "History")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                sections.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = section == idx,
                        onClick = { section = idx },
                        shape = SegmentedButtonDefaults.itemShape(idx, sections.size),
                    ) { Text(label) }
                }
            }

            when (section) {
                0 -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (needsAnyBaseline) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = cs.secondaryContainer)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Some items need a starting odometer", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Set a baseline so Stromrider won't fire false overdue alerts for services done before you installed the app.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Button(onClick = { showBaselineDialog = true }) { Text("Set baseline now") }
                                }
                            }
                        }
                    }
                    if (periodic != null) {
                        item {
                            ServiceItemCard(
                                status = periodic,
                                onLogDone = { loggingItem = periodic.item },
                                onEdit = { editingItem = periodic.item },
                            )
                        }
                    }
                    if (chainLube != null) {
                        item {
                            Text("Quick care", style = MaterialTheme.typography.titleMedium)
                        }
                        item {
                            val st = urgencyStyle(chainLube.urgency)
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("Chain Lube & Clean", style = MaterialTheme.typography.titleMedium)
                                        StatusPill(st.label, st.container, st.content)
                                    }
                                    Text(formatDueLine(chainLube), style = MaterialTheme.typography.bodyMedium)
                                    Text(chainLube.item.notes, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                    SegmentedBar(chainLube.progress, st.bar)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { store.markDone(ServiceDefaults.ID_CHAIN_LUBE, "Lubed", currentOdo) }) {
                                            Text("Mark lubed")
                                        }
                                        OutlinedButton(onClick = { editingItem = chainLube.item }) {
                                            Text("Edit")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (brakes.isNotEmpty()) {
                        item { Text("Brake pads", style = MaterialTheme.typography.titleMedium) }
                        items(brakes, key = { it.item.id }) { st ->
                            ServiceItemCard(
                                status = st,
                                onLogDone = { loggingItem = st.item },
                                onEdit = { editingItem = st.item },
                            )
                        }
                    }
                    item {
                        Text(
                            if (pending.isEmpty()) "Upcoming workshop items: none pending" else "Pending in upcoming service (${pending.size})",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(pending, key = { "pending_${it.item.id}" }) { st ->
                        ServiceItemCard(
                            status = st,
                            onLogDone = { loggingItem = st.item },
                            onEdit = { editingItem = st.item },
                        )
                    }
                    item { Spacer(Modifier.height(72.dp)) }
                }

                1 -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(statuses, key = { it.item.id }) { st ->
                        ServiceItemCard(
                            status = st,
                            onLogDone = { loggingItem = st.item },
                            onEdit = { editingItem = st.item },
                        )
                    }
                    item { Spacer(Modifier.height(72.dp)) }
                }

                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (records.isEmpty()) {
                        item {
                            Text(
                                "No service records logged yet. Mark an item done or tap + to log a part replacement.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                    }
                    items(records, key = { it.id }) { r ->
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                        ) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${r.itemName} · ${r.action}", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        buildString {
                                            append("${fmt.format(Date(r.timestamp))} · %,d km".format(Locale.US, r.odometerKm))
                                            r.cost?.let { append(" · ₹%.0f".format(Locale.US, it)) }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                    if (r.notes.isNotBlank()) {
                                        Text(r.notes, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                    }
                                }
                                IconButton(onClick = { store.deleteRecord(r.id) }) {
                                    Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete record", tint = cs.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(72.dp)) }
                }
            }
        }
    }

    if (showBaselineDialog) {
        var odoText by remember { mutableStateOf(if (currentOdo > 0) currentOdo.toString() else "0") }
        AlertDialog(
            onDismissRequest = { showBaselineDialog = false },
            title = { Text("Set starting baseline") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Items with no history will start counting from this odometer & today's date. You can edit any item individually afterward.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = odoText,
                        onValueChange = { odoText = it.filter(Char::isDigit) },
                        label = { Text("Current / last service odometer (km)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    store.setBaselineForAll(odoText.toIntOrNull() ?: currentOdo)
                    showBaselineDialog = false
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { showBaselineDialog = false }) { Text("Cancel") } },
        )
    }

    loggingItem?.let { item ->
        LogServiceDialog(
            item = item,
            defaultOdo = currentOdo,
            onSave = { action, odo, cost, notes, resetTimer ->
                store.markDone(item.id, action, odo, cost = cost, notes = notes, updateItemBaseline = resetTimer)
                loggingItem = null
            },
            onDismiss = { loggingItem = null },
        )
    }

    editingItem?.let { item ->
        EditItemDialog(
            item = item,
            defaultOdo = currentOdo,
            onSave = { km, days, notes, lastKm ->
                store.updateItem(item.id, km, days, notes, lastKm, item.lastDoneAt ?: System.currentTimeMillis())
                editingItem = null
            },
            onDismiss = { editingItem = null },
        )
    }

    if (showAddCustom) {
        AddCustomPartDialog(
            defaultOdo = currentOdo,
            onAdd = { name, intervalKm, intervalDays, notes, cost ->
                val item = store.addCustomItem(name, ServiceCategory.CUSTOM, intervalKm, intervalDays, notes, currentOdo, System.currentTimeMillis())
                store.markDone(item.id, "Replaced", currentOdo, cost = cost, notes = notes)
                showAddCustom = false
            },
            onDismiss = { showAddCustom = false },
        )
    }
}

@Composable
private fun ServiceItemCard(
    status: ServiceStatus,
    onLogDone: () -> Unit,
    onEdit: () -> Unit,
) {
    val st = urgencyStyle(status.urgency)
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(status.item.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        buildString {
                            append(status.item.category.label)
                            status.item.intervalKm?.let { append(" · every %,d km".format(Locale.US, it)) }
                            status.item.intervalDays?.let { append(" / $it d") }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                StatusPill(st.label, st.container, st.content)
            }
            Text(formatDueLine(status), style = MaterialTheme.typography.bodyMedium)
            if (status.item.notes.isNotBlank()) {
                Text(status.item.notes, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            if (status.urgency != ServiceUrgency.NEEDS_BASELINE) {
                SegmentedBar(status.progress, st.bar)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp)) {
                FilledTonalButton(onClick = onLogDone) { Text("Log done") }
                OutlinedButton(onClick = onEdit) { Text("Edit") }
            }
        }
    }
}

@Composable
private fun LogServiceDialog(
    item: ServiceItem,
    defaultOdo: Int,
    onSave: (action: String, odo: Int, cost: Double?, notes: String, resetTimer: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = if (item.category == ServiceCategory.DRIVETRAIN) listOf("Lubed", "Cleaned", "Replaced")
    else listOf("Replaced", "Serviced", "Inspected", "Cleaned")
    var action by remember { mutableStateOf(actions.first()) }
    var odoText by remember { mutableStateOf(if (defaultOdo > 0) defaultOdo.toString() else "0") }
    var costText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log: ${item.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    actions.take(3).forEachIndexed { idx, a ->
                        SegmentedButton(
                            selected = action == a,
                            onClick = { action = a },
                            shape = SegmentedButtonDefaults.itemShape(idx, minOf(3, actions.size)),
                        ) { Text(a, style = MaterialTheme.typography.labelSmall) }
                    }
                }
                OutlinedTextField(
                    value = odoText,
                    onValueChange = { odoText = it.filter(Char::isDigit) },
                    label = { Text("Odometer (km)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = costText,
                    onValueChange = { costText = it },
                    label = { Text("Cost ₹ (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(300) },
                    label = { Text("Notes / part brand (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val reset = action != "Inspected"
                onSave(action, odoText.toIntOrNull() ?: defaultOdo, costText.toDoubleOrNull(), notes, reset)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EditItemDialog(
    item: ServiceItem,
    defaultOdo: Int,
    onSave: (intervalKm: Int?, intervalDays: Int?, notes: String, lastDoneKm: Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var kmText by remember { mutableStateOf(item.intervalKm?.toString() ?: "") }
    var daysText by remember { mutableStateOf(item.intervalDays?.toString() ?: "") }
    var lastKmText by remember { mutableStateOf((item.lastDoneOdometerKm ?: defaultOdo).toString()) }
    var notes by remember { mutableStateOf(item.notes) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit: ${item.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = kmText,
                    onValueChange = { kmText = it.filter(Char::isDigit) },
                    label = { Text("Interval (km, blank = none)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = daysText,
                    onValueChange = { daysText = it.filter(Char::isDigit) },
                    label = { Text("Interval (days, blank = none)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = lastKmText,
                    onValueChange = { lastKmText = it.filter(Char::isDigit) },
                    label = { Text("Last done odometer (km)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(300) },
                    label = { Text("Notes / spec") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(kmText.toIntOrNull(), daysText.toIntOrNull(), notes, lastKmText.toIntOrNull())
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddCustomPartDialog(
    defaultOdo: Int,
    onAdd: (name: String, intervalKm: Int?, intervalDays: Int?, notes: String, cost: Double?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var kmText by remember { mutableStateOf("") }
    var daysText by remember { mutableStateOf("") }
    var costText by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add part replacement") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Part or service name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = kmText,
                        onValueChange = { kmText = it.filter(Char::isDigit) },
                        label = { Text("Every (km)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = daysText,
                        onValueChange = { daysText = it.filter(Char::isDigit) },
                        label = { Text("Every (days)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = costText,
                    onValueChange = { costText = it },
                    label = { Text("Cost ₹ (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it.take(200) },
                    label = { Text("Notes @ $defaultOdo km") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                onAdd(name, kmText.toIntOrNull(), daysText.toIntOrNull(), notes, costText.toDoubleOrNull())
            }) { Text("Add & log") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
