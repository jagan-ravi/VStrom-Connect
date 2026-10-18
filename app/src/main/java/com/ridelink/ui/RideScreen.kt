package com.ridelink.ui

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.ble.FoundDevice
import com.ridelink.ble.Scanner
import com.ridelink.data.Prefs
import com.ridelink.data.RideStore
import com.ridelink.protocol.Protocol
import com.ridelink.service.RideService
import java.util.Locale

@Composable
fun RideScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val link by RideStore.link.collectAsStateWithLifecycle()
    val status by RideStore.status.collectAsStateWithLifecycle()
    val model by RideStore.model.collectAsStateWithLifecycle()
    val ride by RideStore.ride.collectAsStateWithLifecycle()
    val nav by RideStore.navigation.collectAsStateWithLifecycle()
    var scanning by remember { mutableStateOf(false) }
    val prefs = remember { Prefs(ctx) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LinkCard(link, model.name, onConnect = {
            if (prefs.deviceAddress == null) scanning = true else RideService.start(ctx)
        }, onDisconnect = { RideService.stop(ctx) }, onChoose = { scanning = true })

        val s = status
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s?.speedKmh?.toString() ?: "--", fontSize = 96.sp, fontWeight = FontWeight.Bold)
                Text("km/h", color = Color.Gray)
                Spacer(Modifier.height(12.dp))
                if (model.isEv) Gauge("Battery", (s?.batteryPercent ?: 0) / 100f, "${s?.batteryPercent ?: "--"}%")
                else Gauge("Fuel", (s?.fuelBars ?: 0) / 6f, "${s?.fuelBars ?: "-"}/6")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Odometer", s?.odometerKm?.let { "$it km" } ?: "--", Modifier.weight(1f))
            Stat("Trip A", s?.tripAKm?.let { "%.1f km".format(Locale.US, it) } ?: "--", Modifier.weight(1f))
            Stat("Trip B", s?.tripBKm?.let { "%.1f km".format(Locale.US, it) } ?: "--", Modifier.weight(1f))
        }

        ride?.let { r ->
            val dist = (s?.odometerKm ?: r.startOdometerKm) - r.startOdometerKm
            val mins = (System.currentTimeMillis() - r.startedAt) / 60000
            val econ = if (r.fuelUsed > 0.01 && dist > 0) "%.1f %s".format(Locale.US, dist / r.fuelUsed, if (model.isEv) "km/kWh" else "km/l") else "--"
            Text("This ride", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Distance", "$dist km", Modifier.weight(1f))
                Stat("Time", "$mins min", Modifier.weight(1f))
                Stat("Max", "${r.maxSpeedKmh} km/h", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Avg", "${r.avgSpeedKmh} km/h", Modifier.weight(1f))
                Stat("Economy", econ, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
        }

        nav?.let { n ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Navigating (icon ${n.icon})", color = MaterialTheme.colorScheme.primary)
                    Text(n.instruction, style = MaterialTheme.typography.titleMedium)
                    Text("Next: ${Protocol.formatDistance(n.nextTurnMeters).let { it.first + it.second }}  ·  Left: ${Protocol.formatDistance(n.remainingMeters).let { it.first + it.second }}")
                }
            }
        }
    }

    if (scanning) ScanDialog(ctx, onPick = { d ->
        prefs.deviceAddress = d.address
        prefs.deviceName = d.name
        scanning = false
        RideService.reconnect(ctx)
    }, onDismiss = { scanning = false })
}

@Composable
private fun LinkCard(link: RideStore.Link, model: String, onConnect: () -> Unit, onDisconnect: () -> Unit, onChoose: () -> Unit) {
    val (label, color) = when (link) {
        RideStore.Link.Idle -> "Not connected" to Color.Gray
        RideStore.Link.Scanning -> "Scanning…" to Color(0xFFFFB74D)
        is RideStore.Link.Connecting -> "Connecting to ${link.name}…" to Color(0xFFFFB74D)
        is RideStore.Link.Reconnecting -> "Reconnecting (try ${link.attempt})…" to Color(0xFFFFB74D)
        is RideStore.Link.Connected -> "Connected · $model" to Color(0xFF81C784)
    }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(color, RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(10.dp))
            Text(label, Modifier.weight(1f))
            if (link == RideStore.Link.Idle) {
                TextButton(onClick = onChoose) { Text("Choose") }
                Button(onClick = onConnect) { Text("Connect") }
            } else {
                OutlinedButton(onClick = onDisconnect) { Text("Stop") }
            }
        }
    }
}

@Composable
private fun Gauge(label: String, fraction: Float, text: String) {
    val c = when {
        fraction <= 0.2f -> Color(0xFFE57373)
        fraction <= 0.4f -> Color(0xFFFFB74D)
        else -> Color(0xFF81C784)
    }
    Column(Modifier.fillMaxWidth()) {
        Row { Text(label, Modifier.weight(1f), color = Color.Gray); Text(text) }
        Box(Modifier.fillMaxWidth().height(10.dp).background(Color(0xFF333333), RoundedCornerShape(5.dp))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(10.dp).background(c, RoundedCornerShape(5.dp)))
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, color = Color.Gray, fontSize = 12.sp)
            Text(value, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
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
        title = { Text("Choose your bike") },
        text = {
            Column {
                if (!scanner.bluetoothOn) Text("Turn Bluetooth on first.", color = Color(0xFFE57373))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show all devices", Modifier.weight(1f))
                    Switch(showAll, { showAll = it })
                }
                val list = found.filter { showAll || it.isCluster }.sortedByDescending { it.rssi }
                if (list.isEmpty()) Text("Searching… switch the ignition on.", color = Color.Gray)
                LazyColumn(Modifier.height(300.dp)) {
                    items(list, key = { it.address }) { d ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(d) }.padding(vertical = 10.dp)) {
                            Text(d.name, fontWeight = if (d.isCluster) FontWeight.Bold else FontWeight.Normal)
                            Text("${d.address}  ·  ${d.rssi} dBm", color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
    )
}
