package com.ridelink

import android.content.Context
import com.ridelink.data.HealthLogStore
import com.ridelink.data.HealthMetric
import com.ridelink.data.MaintenanceStore
import com.ridelink.data.Prefs
import com.ridelink.data.RideStore
import com.ridelink.data.ServiceDefaults
import com.ridelink.data.Trip
import com.ridelink.data.TripLog
import kotlin.math.sin
import kotlin.random.Random

/** Synthetic data for debug builds only so the dashboard, charts, and service tracker can be explored without the bike. */
object DemoData {
    fun seedIfEmpty(context: Context) {
        val log = TripLog(context)
        val prefs = Prefs(context)
        val maintenance = MaintenanceStore.get(context)
        val health = HealthLogStore.get(context)

        if (log.all().isEmpty()) {
            val rnd = Random(7)
            var odo = 12_000.0
            val now = System.currentTimeMillis()
            val seededIds = mutableListOf<String>()
            for (d in 13 downTo 0) {
                if (rnd.nextFloat() < 0.3f) continue
                val start = now - d * 86_400_000L - rnd.nextLong(3_600_000L * 10)
                val mins = 15 + rnd.nextInt(40)
                val samples = mutableListOf<RideStore.Sample>()
                var dist = 0.0
                var fuel = 0.0
                var level = 100 - rnd.nextInt(30)
                for (i in 0..mins * 30) {
                    val t = i * 2000L
                    val speed = (35 + 25 * sin(i / 40.0) + rnd.nextInt(-8, 9)).toInt()
                        .coerceAtLeast(0).let { if (i % 150 < 10) 0 else it }
                    dist += speed * 2 / 3600.0
                    fuel += speed * 2 / 3600.0 / 34.0
                    if (i % 300 == 299 && level > 17) level -= 17
                    val temp = (30 + 55 * (1.0 - kotlin.math.exp(-i / 120.0)) + rnd.nextInt(-2, 3)).toInt().coerceIn(28, 92)
                    samples += RideStore.Sample(t, speed, (odo + dist).toInt(), level, fuel, dist, temp)
                }
                val id = "demo-$start"
                seededIds += id
                log.saveSamples(start, samples)
                log.add(
                    Trip(
                        id = id,
                        startedAt = start,
                        endedAt = start + mins * 60_000L,
                        startOdometerKm = odo.toInt(),
                        endOdometerKm = (odo + dist).toInt(),
                        distanceKm = dist,
                        maxSpeedKmh = samples.maxOf { it.speedKmh },
                        avgSpeedKmh = samples.filter { it.speedKmh > 0 }.map { it.speedKmh }.average().toInt(),
                        fuelUsed = fuel,
                        isDemo = true,
                        updatedAt = start + mins * 60_000L,
                    )
                )
                odo += dist
            }
            if (seededIds.size >= 2) {
                log.combineTrips("Weekend highway loop", seededIds.take(2), "Demo combined ride")
            }
            if (prefs.lastOdometerKm == 0) prefs.lastOdometerKm = odo.toInt()
            if (prefs.lastFuelBars < 0) prefs.lastFuelBars = 4
        }

        if (maintenance.records.value.isEmpty() && prefs.lastOdometerKm > 0) {
            val odo = prefs.lastOdometerKm
            val now = System.currentTimeMillis()
            val day = 86_400_000L
            // Seed realistic past service points so the Dashboard shows upcoming service, brake pad & chain lube states.
            maintenance.markDone(ServiceDefaults.ID_PERIODIC, "Serviced", (odo - 4_650).coerceAtLeast(0), now - 155 * day, 1850.0, "Dealer periodic service", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_ENGINE_OIL, "Replaced", (odo - 4_650).coerceAtLeast(0), now - 155 * day, 920.0, "Ecstar 10W-40", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_OIL_FILTER, "Replaced", (odo - 9_600).coerceAtLeast(0), now - 310 * day, 220.0, "", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_AIR_FILTER, "Replaced", (odo - 11_700).coerceAtLeast(0), now - 340 * day, 450.0, "", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_SPARK_PLUG, "Replaced", (odo - 11_700).coerceAtLeast(0), now - 340 * day, 180.0, "", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_BRAKE_FRONT, "Replaced", (odo - 8_200).coerceAtLeast(0), now - 240 * day, 850.0, "OEM sintered", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_BRAKE_REAR, "Replaced", (odo - 10_400).coerceAtLeast(0), now - 280 * day, 650.0, "OEM rear", isDemo = true)
            maintenance.markDone(ServiceDefaults.ID_CHAIN_LUBE, "Lubed", (odo - 465).coerceAtLeast(0), now - 18 * day, null, "Motul C2", isDemo = true)
        }

        if (health.logs.value.isEmpty() && prefs.lastOdometerKm > 0) {
            val now = System.currentTimeMillis()
            health.add(HealthMetric.BATTERY_VOLTAGE, 12.6, prefs.lastOdometerKm - 20, "Resting voltage check", now - 2 * 86_400_000L, isDemo = true)
            health.add(HealthMetric.ENGINE_TEMP, 86.0, prefs.lastOdometerKm - 5, "City traffic idle", now - 86_400_000L, isDemo = true)
        }
    }
}
