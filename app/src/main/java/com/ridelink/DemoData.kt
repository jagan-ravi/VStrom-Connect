package com.ridelink

import android.content.Context
import com.ridelink.data.RideStore
import com.ridelink.data.Trip
import com.ridelink.data.TripLog
import kotlin.math.sin
import kotlin.random.Random

/** Synthetic rides for debug builds only, so charts can be checked without the bike. */
object DemoData {
    fun seedIfEmpty(context: Context) {
        val log = TripLog(context)
        if (log.all().isNotEmpty()) return
        val rnd = Random(7)
        var odo = 12_000
        val now = System.currentTimeMillis()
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
                val speed = (35 + 25 * sin(i / 40.0) + rnd.nextInt(-8, 9)).toInt().coerceAtLeast(0).let { if (i % 150 < 10) 0 else it }
                dist += speed * 2 / 3600.0
                fuel += speed * 2 / 3600.0 / 45.0
                if (i % 300 == 299 && level > 17) level -= 17
                samples += RideStore.Sample(t, speed, odo + dist.toInt(), level, fuel)
            }
            log.saveSamples(start, samples)
            log.add(Trip(start, start + mins * 60_000L, odo, odo + dist.toInt(), samples.maxOf { it.speedKmh }, samples.filter { it.speedKmh > 0 }.map { it.speedKmh }.average().toInt(), fuel))
            odo += dist.toInt()
        }
    }
}
