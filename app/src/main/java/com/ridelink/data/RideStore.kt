package com.ridelink.data

import android.util.Log
import com.ridelink.protocol.Protocol
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Single source of truth shared by the service, notification listener and UI. */
object RideStore {

    sealed interface Link {
        data object Idle : Link
        data object Scanning : Link
        data class Connecting(val name: String) : Link
        data class Connected(val name: String) : Link
        data class Reconnecting(val name: String, val attempt: Int) : Link
    }

    data class LiveRide(
        val startedAt: Long,
        val startOdometerKm: Int,
        val startTripAKm: Double,
        val maxSpeedKmh: Int = 0,
        val speedSamples: Long = 0,
        val speedSum: Long = 0,
        val fuelUsed: Double = 0.0,
    ) {
        val avgSpeedKmh: Int get() = if (speedSamples == 0L) 0 else (speedSum / speedSamples).toInt()
    }

    /** One point of the ride's time series, recorded every [SAMPLE_MS]. */
    data class Sample(
        val tMs: Long,
        val speedKmh: Int,
        val odometerKm: Int,
        val levelPercent: Int,
        val fuelUsed: Double,
        val distanceKm: Double = 0.0,
        val engineTempC: Int? = null,
    )

    data class EndedRide(val ride: LiveRide, val last: Protocol.ClusterStatus, val samples: List<Sample>)

    const val SAMPLE_MS = 2000L

    data class PacketLine(val time: Long, val outgoing: Boolean, val hex: String, val note: String, val raw: ByteArray? = null)

    /** Events produced by phone-side listeners and consumed by the BLE service. */
    sealed interface PhoneEvent {
        data class IncomingCall(val caller: String, val source: Protocol.Source) : PhoneEvent
        data class OngoingCall(val caller: String, val source: Protocol.Source) : PhoneEvent
        data class MissedCall(val count: Int, val caller: String, val source: Protocol.Source) : PhoneEvent
        data class Message(val count: Int, val sender: String, val kind: Protocol.MessageKind, val isNew: Boolean) : PhoneEvent
    }

    data class Navigation(
        val icon: Int,
        val instruction: String,
        val nextTurnMeters: Int,
        val remainingMeters: Int,
        val etaHour12: Int,
        val etaMinute: Int,
        val etaPm: Boolean,
        val arrived: Boolean,
    )

    private val _link = MutableStateFlow<Link>(Link.Idle)
    val link: StateFlow<Link> = _link.asStateFlow()

    private val _status = MutableStateFlow<Protocol.ClusterStatus?>(null)
    val status: StateFlow<Protocol.ClusterStatus?> = _status.asStateFlow()

    private val _ride = MutableStateFlow<LiveRide?>(null)
    val ride: StateFlow<LiveRide?> = _ride.asStateFlow()

    private val _samples = MutableStateFlow<List<Sample>>(emptyList())
    val samples: StateFlow<List<Sample>> = _samples.asStateFlow()

    private val _navigation = MutableStateFlow<Navigation?>(null)
    val navigation: StateFlow<Navigation?> = _navigation.asStateFlow()

    private val _packets = MutableStateFlow<List<PacketLine>>(emptyList())
    val packets: StateFlow<List<PacketLine>> = _packets.asStateFlow()

    val phoneEvents = MutableSharedFlow<PhoneEvent>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile var messagesCleared = true
    @Volatile var missedCallsCleared = true

    fun setLink(l: Link) { _link.value = l }
    fun setNavigation(n: Navigation?) { _navigation.value = n }

    fun onStatus(s: Protocol.ClusterStatus, fuelDelta: Double) {
        _status.value = s
        _ride.update { r ->
            val ride = r ?: LiveRide(System.currentTimeMillis(), s.odometerKm, s.tripAKm)
            ride.copy(
                maxSpeedKmh = maxOf(ride.maxSpeedKmh, s.speedKmh),
                speedSamples = if (s.speedKmh > 0) ride.speedSamples + 1 else ride.speedSamples,
                speedSum = if (s.speedKmh > 0) ride.speedSum + s.speedKmh else ride.speedSum,
                fuelUsed = ride.fuelUsed + fuelDelta,
            )
        }
        val r = _ride.value ?: return
        val t = System.currentTimeMillis() - r.startedAt
        val lastT = _samples.value.lastOrNull()?.tMs
        if (lastT == null || t - lastT >= SAMPLE_MS) {
            val level = s.fuelBars * 100 / 6
            val tripADelta = s.tripAKm - r.startTripAKm
            val odoDelta = (s.odometerKm - r.startOdometerKm).coerceAtLeast(0).toDouble()
            val dist = if (tripADelta >= 0.0 && tripADelta <= odoDelta + 2.0) tripADelta else odoDelta
            _samples.update { it + Sample(t, s.speedKmh, s.odometerKm, level, r.fuelUsed, dist, s.engineTempC) }
        }
    }

    /** Ends the live ride and returns it with the last known status and its samples, if any. */
    fun endRide(): EndedRide? {
        val r = _ride.value ?: return null
        val s = _status.value ?: return null
        val samples = _samples.value
        _ride.value = null
        _samples.value = emptyList()
        return EndedRide(r, s, samples)
    }

    fun log(outgoing: Boolean, bytes: ByteArray, note: String) {
        val line = PacketLine(System.currentTimeMillis(), outgoing, Protocol.hex(bytes), note, bytes.copyOf())
        Log.i("RideLinkPkt", "${if (outgoing) "TX" else "RX"} ${line.hex} | $note")
        _packets.update { (listOf(line) + it).take(300) }
    }
}
