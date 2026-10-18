package com.ridelink.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.data.RideStore
import com.ridelink.data.TripLog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val LIVE = -1L

@Composable
fun StatsScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val log = remember { TripLog(ctx) }
    val link by RideStore.link.collectAsStateWithLifecycle()
    val liveSamples by RideStore.samples.collectAsStateWithLifecycle()
    val model by RideStore.model.collectAsStateWithLifecycle()
    val trips = remember(link) { log.all() }
    var selected by remember { mutableStateOf(if (liveSamples.isNotEmpty()) LIVE else trips.firstOrNull()?.startedAt ?: LIVE) }
    val samples = if (selected == LIVE) liveSamples else remember(selected) { log.loadSamples(selected) }
    val chipFmt = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }
    val unit = if (model.isEv) "km/kWh" else "km/l"

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ------------------------------------------------ overview tiles
        val totalKm = trips.sumOf { it.distanceKm }
        val totalFuel = trips.sumOf { it.fuelUsed }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Total", "$totalKm km", Modifier.weight(1f))
            Stat("Rides", trips.size.toString(), Modifier.weight(1f))
            Stat("Top speed", "${trips.maxOfOrNull { it.maxSpeedKmh } ?: 0} km/h", Modifier.weight(1f))
            Stat("Economy", if (totalFuel > 0.01) "%.1f".format(Locale.US, totalKm / totalFuel) else "--", Modifier.weight(1f))
        }

        // ------------------------------------------------ one ride
        Text("Ride", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (liveSamples.isNotEmpty()) FilterChip(selected == LIVE, { selected = LIVE }, { Text("Live") }, shape = ChipShape)
            trips.take(15).forEach { t ->
                FilterChip(selected == t.startedAt, { selected = t.startedAt }, { Text(chipFmt.format(Date(t.startedAt))) }, shape = ChipShape)
            }
        }

        val minutes = samples.map { it.tMs / 60000f }
        val speeds = samples.map { it.speedKmh.toFloat() }
        val moving = samples.filter { it.speedKmh > 0 }
        val avgMoving = if (moving.isEmpty()) 0f else moving.map { it.speedKmh }.average().toFloat()
        val maxSpeed = samples.maxOfOrNull { it.speedKmh } ?: 0
        val minFmt: (Float) -> String = { "${it.toInt()} min" }

        ChartCard("Speed", "Max $maxSpeed km/h · moving avg ${avgMoving.toInt()} km/h") {
            LineChart(
                minutes, speeds, minFmt, { "${it.toInt()}" },
                tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${y.toInt()} km/h" },
                reference = avgMoving.takeIf { it > 0 }, referenceLabel = "avg ${avgMoving.toInt()}",
            )
        }

        val bands = listOf(0 to 20, 20 to 40, 40 to 60, 60 to 80, 80 to Int.MAX_VALUE)
        val bandLabels = listOf("<20", "20-40", "40-60", "60-80", "80+")
        val bandShare = bands.map { (lo, hi) ->
            if (moving.isEmpty()) 0f else moving.count { it.speedKmh in lo until hi } * 100f / moving.size
        }
        val topBand = bandShare.indices.maxByOrNull { bandShare[it] }
        ChartCard("Time in speed band", if (topBand != null && moving.isNotEmpty()) "Mostly ${bandLabels[topBand]} km/h (${bandShare[topBand].toInt()}% of moving time)" else "Share of moving time") {
            BarChart(bandLabels, bandShare, { "${it.toInt()}%" }) { i -> "${bandLabels[i]} km/h · ${bandShare[i].toInt()}%" }
        }

        val levels = samples.map { it.levelPercent.toFloat() }
        val levelName = if (model.isEv) "Battery" else "Fuel"
        ChartCard("$levelName level", if (levels.isNotEmpty()) "${levels.first().toInt()}% → ${levels.last().toInt()}%" else "From the cluster's gauge") {
            LineChart(minutes, levels, minFmt, { "${it.toInt()}%" }, tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${y.toInt()}%" }, yMaxHint = 100f, step = !model.isEv)
        }

        val km = samples.map { (it.odometerKm - (samples.firstOrNull()?.odometerKm ?: 0)).toFloat() }
        ChartCard("Distance", "${km.lastOrNull()?.toInt() ?: 0} km in ${minutes.lastOrNull()?.toInt() ?: 0} min") {
            LineChart(minutes, km, minFmt, { "${it.toInt()} km" }, tipFmt = { x, y -> "${"%.1f".format(Locale.US, x)} min · ${y.toInt()} km" })
        }

        // ------------------------------------------------ history
        Text("History", style = MaterialTheme.typography.titleMedium)

        val dayFmt = remember { SimpleDateFormat("d/M", Locale.getDefault()) }
        val days = (13 downTo 0).map { back ->
            Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -back); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        }
        val perDay = days.map { start -> trips.filter { it.startedAt in start until start + 86_400_000L }.sumOf { it.distanceKm }.toFloat() }
        ChartCard("Distance per day", "Last 14 days · ${perDay.sum().toInt()} km") {
            BarChart(days.map { dayFmt.format(Date(it)) }, perDay, { "${it.toInt()}" }) { i -> "${dayFmt.format(Date(days[i]))} · ${perDay[i].toInt()} km" }
        }

        val econTrips = trips.filter { it.economy != null }.take(20).reversed()
        val econ = econTrips.map { it.economy!!.toFloat() }
        val econAvg = if (econ.isEmpty()) null else econ.average().toFloat()
        ChartCard("Economy per ride", econAvg?.let { "Average %.1f %s over %d rides".format(Locale.US, it, unit, econ.size) } ?: "Needs rides with fuel data") {
            LineChart(
                econ.indices.map { it.toFloat() + 1 }, econ, { "#${it.toInt()}" }, { "%.0f".format(Locale.US, it) },
                tipFmt = { x, y -> "${chipFmt.format(Date(econTrips[x.toInt() - 1].startedAt))} · ${"%.1f".format(Locale.US, y)} $unit" },
                reference = econAvg, referenceLabel = "avg", showDots = true,
            )
        }

        val hours = IntArray(24)
        trips.forEach { t -> hours[Calendar.getInstance().apply { timeInMillis = t.startedAt }.get(Calendar.HOUR_OF_DAY)]++ }
        val busiest = hours.indices.maxByOrNull { hours[it] }
        ChartCard("When you ride", if (trips.isNotEmpty() && busiest != null) "Most rides start around ${busiest}:00" else "Ride start time, by hour") {
            BarChart((0 until 24).map { "$it" }, hours.map { it.toFloat() }, { "${it.toInt()}" }) { i -> "$i:00 · ${hours[i]} rides" }
        }
    }
}
