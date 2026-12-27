package com.ridelink.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.data.HealthLogStore
import com.ridelink.data.HealthMetric
import com.ridelink.data.RideStore
import com.ridelink.data.Trip
import com.ridelink.data.TripLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class TripMetric(val label: String) {
    SPEED("Speed"),
    FUEL_USED("Fuel used"),
    FUEL_LEVEL("Fuel level"),
    DISTANCE("Distance"),
    TEMP("Temp"),
}

data class TripDetailTarget(
    val title: String,
    val subtitle: String,
    val startedAt: Long,
    val endedAt: Long,
    val distanceKm: Double,
    val durationMs: Long,
    val maxSpeedKmh: Int,
    val avgSpeedKmh: Int,
    val fuelUsed: Double,
    val notes: String,
    val samples: List<RideStore.Sample>,
    val deletableTrip: Trip? = null,
) {
    val economy: Double? get() = if (fuelUsed > 0.01 && distanceKm > 0.05) distanceKm / fuelUsed else null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripDetailSheet(
    target: TripDetailTarget,
    onDeleteTrip: ((Trip) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val healthStore = remember { HealthLogStore.get(ctx) }
    val allHealth by healthStore.logs.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var metric by remember(target) { mutableStateOf(TripMetric.SPEED) }
    val cs = MaterialTheme.colorScheme

    val tempLogs = remember(allHealth, target.startedAt, target.endedAt) {
        val windowStart = target.startedAt - 3_600_000L
        val windowEnd = target.endedAt + 3_600_000L
        allHealth
            .filter { it.type == HealthMetric.ENGINE_TEMP && it.timestamp in windowStart..windowEnd }
            .sortedBy { it.timestamp }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(target.title, style = MaterialTheme.typography.headlineSmall)
                Text(target.subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (target.notes.isNotBlank()) {
                    Text(target.notes, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }

            // Summary metrics
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Distance", formatKm(target.distanceKm), Modifier.weight(1f))
                Stat("Duration", formatDuration(target.durationMs), Modifier.weight(1f))
                Stat("Max", "${target.maxSpeedKmh} km/h", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Avg", "${target.avgSpeedKmh} km/h", Modifier.weight(1f))
                Stat("Fuel used", if (target.fuelUsed > 0.001) "%.2f L".format(Locale.US, target.fuelUsed) else "--", Modifier.weight(1f))
                Stat("Economy", target.economy?.let { "%.1f km/l".format(Locale.US, it) } ?: "--", Modifier.weight(1f))
            }

            // Quick metric switcher for the single GUI chart
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TripMetric.entries.forEach { m ->
                    FilterChip(
                        selected = metric == m,
                        onClick = { metric = m },
                        label = { Text(m.label) },
                        shape = ChipShape,
                    )
                }
            }

            // Exactly one switchable GUI representation
            val samples = target.samples
            val minutes = samples.map { it.tMs / 60_000f }
            val minFmt: (Float) -> String = { "${it.toInt()}m" }

            when (metric) {
                TripMetric.SPEED -> {
                    val ys = samples.map { it.speedKmh.toFloat() }
                    val movingAvg = ys.filter { it > 0f }.takeIf { it.isNotEmpty() }?.average()?.toFloat()
                    ChartCard(
                        title = "Speed",
                        summary = "Max ${target.maxSpeedKmh} km/h · avg ${target.avgSpeedKmh} km/h",
                    ) {
                        LineChart(
                            xs = minutes,
                            ys = ys,
                            xFmt = minFmt,
                            yFmt = { "${it.toInt()}" },
                            tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${y.toInt()} km/h" },
                            reference = movingAvg,
                            referenceLabel = movingAvg?.let { "avg ${it.toInt()}" } ?: "",
                        )
                    }
                }

                TripMetric.FUEL_USED -> {
                    val ys = samples.map { it.fuelUsed.toFloat() }
                    ChartCard(
                        title = "Fuel consumption",
                        summary = if (target.fuelUsed > 0.001) {
                            "%.2f L used · %s".format(
                                Locale.US,
                                target.fuelUsed,
                                target.economy?.let { "%.1f km/l".format(Locale.US, it) } ?: "avg pending",
                            )
                        } else "No fuel consumption samples recorded",
                    ) {
                        LineChart(
                            xs = minutes,
                            ys = ys,
                            xFmt = minFmt,
                            yFmt = { "%.2f".format(Locale.US, it) },
                            tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${"%.2f".format(Locale.US, y)} L" },
                        )
                    }
                }

                TripMetric.FUEL_LEVEL -> {
                    val ys = samples.map { it.levelPercent.toFloat() }
                    val summary = if (ys.isNotEmpty()) "${ys.first().toInt()}% → ${ys.last().toInt()}% (cluster bars)"
                    else "No fuel gauge samples recorded"
                    ChartCard(title = "Fuel level", summary = summary) {
                        LineChart(
                            xs = minutes,
                            ys = ys,
                            xFmt = minFmt,
                            yFmt = { "${it.toInt()}%" },
                            tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${y.toInt()}%" },
                            yMaxHint = 100f,
                            step = true,
                        )
                    }
                }

                TripMetric.DISTANCE -> {
                    val baseOdo = samples.firstOrNull()?.odometerKm ?: 0
                    val ys = samples.map { (it.odometerKm - baseOdo).coerceAtLeast(0).toFloat() }
                    ChartCard(
                        title = "Distance covered",
                        summary = "${formatKm(target.distanceKm)} in ${formatDuration(target.durationMs)}",
                    ) {
                        LineChart(
                            xs = minutes,
                            ys = ys,
                            xFmt = minFmt,
                            yFmt = { "${it.toInt()} km" },
                            tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${"%.1f".format(Locale.US, y)} km" },
                        )
                    }
                }

                TripMetric.TEMP -> {
                    val tempSamples = samples.filter { it.engineTempC != null }
                    if (tempSamples.size >= 2) {
                        val tXs = tempSamples.map { it.tMs / 60_000f }
                        val tYs = tempSamples.map { it.engineTempC!!.toFloat() }
                        ChartCard(
                            title = "Engine temperature",
                            summary = "${tempSamples.minOf { it.engineTempC!! }}–${tempSamples.maxOf { it.engineTempC!! }} °C · peak ${tempSamples.maxOf { it.engineTempC!! }} °C (cluster)",
                        ) {
                            LineChart(
                                xs = tXs,
                                ys = tYs,
                                xFmt = minFmt,
                                yFmt = { "${it.toInt()}°" },
                                tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${y.toInt()} °C" },
                            )
                        }
                    } else {
                        val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                        ChartCard(
                            title = "Engine temperature (Manual)",
                            summary = when (tempLogs.size) {
                                0 -> "No temperature samples recorded for this trip"
                                1 -> "${tempLogs.first().value.toInt()} °C at ${timeFmt.format(Date(tempLogs.first().timestamp))}"
                                else -> "${tempLogs.minOf { it.value }.toInt()}–${tempLogs.maxOf { it.value }.toInt()} °C (${tempLogs.size} checks)"
                            },
                        ) {
                            when {
                                tempLogs.size >= 2 -> {
                                    val t0 = tempLogs.first().timestamp
                                    val xs = tempLogs.map { (it.timestamp - t0) / 60_000f }
                                    val ys = tempLogs.map { it.value.toFloat() }
                                    LineChart(
                                        xs = xs,
                                        ys = ys,
                                        xFmt = minFmt,
                                        yFmt = { "${it.toInt()}°" },
                                        tipFmt = { x, y -> "${"%.0f".format(Locale.US, x)} min · ${y.toInt()} °C" },
                                        showDots = true,
                                    )
                                }
                                tempLogs.size == 1 -> {
                                    val only = tempLogs.first()
                                    Text(
                                        "${only.value.toInt()} °C recorded at ${only.odometerKm} km" +
                                            (only.notes.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.padding(vertical = 20.dp),
                                    )
                                }
                                else -> {
                                    Text(
                                        "No live or manual engine temperature samples were recorded during this trip.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (target.deletableTrip != null && onDeleteTrip != null) {
                    OutlinedButton(onClick = { onDeleteTrip(target.deletableTrip) }) {
                        Text("Delete trip")
                    }
                } else {
                    Spacer(Modifier.height(1.dp))
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}

/** Builds a stitched sample timeline across multiple legs (offsetting time and fuel cumulatively). */
fun loadStitchedSamples(log: TripLog, legs: List<Trip>): List<RideStore.Sample> {
    if (legs.isEmpty()) return emptyList()
    val sorted = legs.sortedBy { it.startedAt }
    val out = mutableListOf<RideStore.Sample>()
    var timeOffset = 0L
    var fuelOffset = 0.0
    var lastOdo = sorted.first().startOdometerKm
    sorted.forEach { leg ->
        val s = log.loadSamples(leg.startedAt)
        if (s.isNotEmpty()) {
            s.forEach { pt ->
                out += RideStore.Sample(
                    tMs = timeOffset + pt.tMs,
                    speedKmh = pt.speedKmh,
                    odometerKm = maxOf(lastOdo, pt.odometerKm),
                    levelPercent = pt.levelPercent,
                    fuelUsed = fuelOffset + pt.fuelUsed,
                    distanceKm = pt.distanceKm,
                    engineTempC = pt.engineTempC,
                )
            }
            timeOffset += (s.last().tMs + RideStore.SAMPLE_MS)
            fuelOffset += s.last().fuelUsed
            lastOdo = out.last().odometerKm
        } else {
            timeOffset += leg.durationMs
            fuelOffset += leg.fuelUsed
            lastOdo = leg.endOdometerKm
        }
    }
    return out
}
