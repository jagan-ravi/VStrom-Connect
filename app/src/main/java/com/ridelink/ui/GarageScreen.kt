package com.ridelink.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.ridelink.data.Prefs
import com.ridelink.service.RideService
import java.text.DateFormat
import java.util.Date

@Composable
fun GarageScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var name by remember { mutableStateOf(prefs.riderName) }
    var speedAlert by remember { mutableFloatStateOf(prefs.speedAlertKmh.toFloat()) }
    var service by remember { mutableStateOf(prefs.nextServiceKm.takeIf { it > 0 }?.toString() ?: "") }
    val listenerOn = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Bike", style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(prefs.deviceName ?: "No bike paired")
                Text("Last odometer: ${prefs.lastOdometerKm} km", color = Color.Gray)
                OutlinedButton(onClick = {
                    RideService.stop(ctx)
                    prefs.deviceAddress = null
                    prefs.deviceName = null
                }) { Text("Forget bike") }
            }
        }

        val lat = prefs.parkedLat
        val lon = prefs.parkedLon
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Last parked", style = MaterialTheme.typography.titleSmall)
                if (lat != null && lon != null) {
                    Text(DateFormat.getDateTimeInstance().format(Date(prefs.parkedAt)), color = Color.Gray)
                    Button(onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon(My bike)")))
                    }) { Text("Open in maps") }
                } else {
                    Text("Saved automatically when the bike disconnects.", color = Color.Gray)
                }
            }
        }

        Text("Rider", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it.take(20); prefs.riderName = name }, label = { Text("Name shown on cluster") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text(if (speedAlert < 10) "Speed alert: off" else "Speed alert: ${speedAlert.toInt()} km/h")
        Slider(speedAlert, { speedAlert = it }, valueRange = 0f..150f, onValueChangeFinished = {
            prefs.speedAlertKmh = if (speedAlert < 10) 0 else speedAlert.toInt()
        })
        OutlinedTextField(
            service, { v -> service = v.filter(Char::isDigit); prefs.nextServiceKm = service.toIntOrNull() ?: 0 },
            label = { Text("Next service at (km)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
        )

        Text("Send to cluster", style = MaterialTheme.typography.titleMedium)
        Toggle("Calls", prefs.forwardCalls) { prefs.forwardCalls = it }
        Toggle("SMS & WhatsApp", prefs.forwardMessages) { prefs.forwardMessages = it }
        Toggle("Google Maps turn-by-turn", prefs.forwardNavigation) { prefs.forwardNavigation = it }
        Toggle("Voice alerts (low fuel, service)", prefs.voiceAlerts) { prefs.voiceAlerts = it }
        if (!listenerOn) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Messages and navigation need notification access.")
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Grant access") }
                }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, { on = it; onChange(it) })
    }
}
