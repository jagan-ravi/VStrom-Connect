package com.ridelink.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.data.RideStore
import com.ridelink.data.TripLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TripsScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val log = remember { TripLog(ctx) }
    val link by RideStore.link.collectAsStateWithLifecycle()
    val trips = remember(link) { log.all() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(log.toCsv().toByteArray()) }
    }
    val fmt = remember { SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()) }

    LazyColumn(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val total = trips.sumOf { it.distanceKm }
            val fuel = trips.sumOf { it.fuelUsed }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Trips", trips.size.toString(), Modifier.weight(1f))
                Stat("Distance", "$total km", Modifier.weight(1f))
                Stat("Avg economy", if (fuel > 0.01) "%.1f".format(Locale.US, total / fuel) else "--", Modifier.weight(1f))
            }
        }
        item {
            Button(onClick = { export.launch("ridelink-trips.csv") }, enabled = trips.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text("Export CSV")
            }
        }
        if (trips.isEmpty()) item { Text("Trips are saved automatically when the bike disconnects.", color = Color.Gray) }
        items(trips) { t ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(fmt.format(Date(t.startedAt)), style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${t.distanceKm} km · ${(t.endedAt - t.startedAt) / 60000} min · max ${t.maxSpeedKmh} km/h · avg ${t.avgSpeedKmh} km/h" +
                            (t.economy?.let { " · %.1f km/l".format(Locale.US, it) } ?: ""),
                        color = Color.Gray,
                    )
                }
            }
        }
    }
}
