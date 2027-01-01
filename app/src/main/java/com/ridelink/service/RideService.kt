package com.ridelink.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.IBinder
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.telephony.TelephonyManager
import com.ridelink.MainActivity
import com.ridelink.R
import com.ridelink.ble.ClusterLink
import com.ridelink.ble.CompanionHelper
import com.ridelink.ble.ReconnectPolicy
import com.ridelink.cloud.FirebaseSyncManager
import com.ridelink.data.FuelEstimator
import com.ridelink.data.FuelRefillEvent
import com.ridelink.data.FuelRefillStore
import com.ridelink.data.MaintenanceStore
import com.ridelink.data.Prefs
import com.ridelink.data.RideStore
import com.ridelink.data.ServiceCategory
import com.ridelink.data.ServiceEvaluator
import com.ridelink.data.ServiceUrgency
import com.ridelink.data.Trip
import com.ridelink.data.TripLog
import com.ridelink.protocol.Model
import com.ridelink.protocol.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

/** Owns the cluster connection for as long as the user wants to be connected. */
class RideService : Service(), ClusterLink.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var prefs: Prefs
    private lateinit var trips: TripLog
    private lateinit var maintenance: MaintenanceStore
    private lateinit var refills: FuelRefillStore
    private lateinit var syncManager: FirebaseSyncManager
    private var link: ClusterLink? = null
    private var heartbeat: Job? = null
    private var navJob: Job? = null
    private var reconnectJob: Job? = null
    private var attempt = 0
    private var stopping = false
    private var tts: TextToSpeech? = null
    private var lowFuelWarned = false
    private var lastConsumption: Int? = null
    private var fuelSession = FuelEstimator.SessionState()
    private var usedEstimatedFuel = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        trips = TripLog(this)
        maintenance = MaintenanceStore.get(this)
        refills = FuelRefillStore.get(this)
        syncManager = FirebaseSyncManager.get(this)
        fuelSession = FuelEstimator.SessionState(calibration = prefs.loadFuelCalibration())
        createChannels()
        checkServiceAlerts(prefs.lastOdometerKm)
        registerReceiver(callReceiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED))
        registerReceiver(bluetoothStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        scope.launch { RideStore.phoneEvents.collect(::forward) }
        scope.launch {
            RideStore.navigation.collect { nav -> onNavigation(nav) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopping = true
            shutdown()
            // stopSelf(startId) is a no-op if a newer start is already queued, so stop→start can't race.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PRESENCE_LOST) {
            if (link == null) {
                stopping = true
                shutdown()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            return if (CompanionHelper.isObservingActive(this)) START_NOT_STICKY else START_STICKY
        }
        startForeground(1, ongoing("Connecting…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        stopping = false
        if (intent?.action == ACTION_RECONNECT) {
            reconnectJob?.cancel()
            heartbeat?.cancel()
            link?.close()
            link = null
            attempt = 0
        }
        if (link == null) connect()
        // When OS presence observation is active, let CompanionDeviceService wake us instead of START_STICKY.
        return if (CompanionHelper.isObservingActive(this)) START_NOT_STICKY else START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun connect() {
        val address = prefs.deviceAddress ?: run { stopSelf(); return }
        val name = prefs.deviceName ?: address
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        if (adapter?.isEnabled != true) {
            stopping = true
            shutdown()
            stopSelf()
            return
        }
        RideStore.setLink(if (attempt == 0) RideStore.Link.Connecting(name) else RideStore.Link.Reconnecting(name, attempt))
        link = ClusterLink(this, adapter.getRemoteDevice(address), this).also { it.connect() }
    }

    private fun scheduleReconnect(name: String) {
        if (stopping) return
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        val nextAttempt = attempt + 1
        val managed = CompanionHelper.isObservingActive(this)
        val delayMs = ReconnectPolicy.nextDelayMs(nextAttempt, autoConnectManaged = managed, bluetoothOn = adapter?.isEnabled == true)
        if (delayMs == null) {
            stopping = true
            shutdown()
            stopSelf()
            return
        }
        attempt = nextAttempt
        RideStore.setLink(RideStore.Link.Reconnecting(name, attempt))
        notifyOngoing(
            if (managed) "Disconnected — retrying ($attempt/${ReconnectPolicy.GRACE_DELAYS_MS.size})"
            else "Disconnected — retrying"
        )
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            connect()
        }
    }

    // ------------------------------------------------------------ ClusterLink.Listener

    override fun onReady() {
        attempt = 0
        val name = prefs.deviceName ?: "Cluster"
        RideStore.setLink(RideStore.Link.Connected(name))
        notifyOngoing("Connected to ${Model.NAME}")
        val first = prefs.pairedAddress != prefs.deviceAddress
        send(Protocol.riderName(prefs.riderName, first), "rider name")
        prefs.pairedAddress = prefs.deviceAddress
        heartbeat?.cancel()
        heartbeat = scope.launch {
            while (isActive) {
                send(Protocol.phoneStatus(phoneStatus()), "status")
                delay(1000)
            }
        }
    }

    override fun onFrame(bytes: ByteArray) {
        when (val p = Protocol.parse(bytes)) {
            is Protocol.Parsed.Status -> {
                RideStore.log(false, bytes, "cluster")
                val s = p.status
                val rawCons = s.consumptionRaw
                val nowMs = System.currentTimeMillis()
                val delta = if (rawCons != null) {
                    val prev = lastConsumption
                    lastConsumption = rawCons
                    usedEstimatedFuel = false
                    if (prev != null && rawCons != prev) Protocol.consumptionUnits(rawCons) else 0.0
                } else {
                    lastConsumption = null
                    usedEstimatedFuel = true
                    val step = FuelEstimator.stepFrameDetailed(
                        state = fuelSession,
                        speedKmh = s.speedKmh,
                        engineTempC = s.engineTempC,
                        fuelBars = s.fuelBars,
                        nowMs = nowMs,
                    )
                    val nextSession = step.state
                    val estDelta = step.calibratedFuelDeltaL
                    val prevCal = fuelSession.calibration
                    val nextCal = nextSession.calibration
                    step.refill?.let { rf ->
                        refills.add(
                            FuelRefillEvent(
                                timestamp = rf.timestamp,
                                odometerKm = if (s.odometerKm > 0) s.odometerKm else prefs.lastOdometerKm,
                                barsBefore = rf.barsBefore,
                                barsAfter = rf.barsAfter,
                                estimatedLitresAdded = rf.estimatedLitresAdded,
                                distanceSincePrevAnchorKm = rf.distanceSincePrevAnchorKm,
                                estimatedFuelSincePrevAnchorL = rf.estimatedFuelSincePrevAnchorL,
                                isFullTank = rf.isFullTank,
                                autoDetected = true,
                            )
                        )
                        val note = "refill detected: ${rf.barsBefore}→${rf.barsAfter} bars (~${"%.1f".format(Locale.US, rf.estimatedLitresAdded)} L est.)"
                        RideStore.log(false, bytes, note)
                        alert("Fuel refill: ${rf.barsBefore}→${rf.barsAfter} bars (~${"%.1f".format(Locale.US, rf.estimatedLitresAdded)} L est.)", CH_MAINTENANCE, speakAlert = false)
                    }
                    if (nextCal.verifiedDrops != prevCal.verifiedDrops || nextCal.lastStatus != prevCal.lastStatus || step.refill != null) {
                        prefs.saveFuelCalibration(nextCal)
                        if (step.refill == null) {
                            RideStore.log(
                                false,
                                bytes,
                                "fuel verify: ${nextCal.lastStatus.label} (${"%.2f".format(Locale.US, nextCal.factor)}x, ${"%+.1f".format(Locale.US, nextCal.lastErrorPct)}%)",
                            )
                        }
                    }
                    fuelSession = nextSession
                    estDelta
                }
                RideStore.onStatus(s, delta)
                if (s.odometerKm > 0) prefs.lastOdometerKm = s.odometerKm
                prefs.lastFuelBars = s.fuelBars
                s.engineTempC?.let { prefs.lastEngineTempC = it }
                prefs.touchProfile()
                checkAlerts(s)
            }
            is Protocol.Parsed.Unknown -> RideStore.log(false, bytes, "unparsed: ${p.reason}")
        }
    }

    override fun onDisconnected(status: Int) {
        heartbeat?.cancel()
        link = null
        lastConsumption = null
        saveRide()
        fuelSession = FuelEstimator.SessionState(calibration = prefs.loadFuelCalibration())
        usedEstimatedFuel = false
        saveParkedLocation()
        scheduleReconnect(prefs.deviceName ?: "Cluster")
    }

    // ------------------------------------------------------------ outgoing

    private fun send(frame: ByteArray, note: String) {
        val l = link ?: return
        if (!l.ready) return
        l.send(frame)
        RideStore.log(true, frame, note)
    }

    /** Event frames are sent 3x, 200 ms apart, like the original, so the cluster never misses one. */
    private fun sendBurst(frame: ByteArray, note: String, copies: Int = 3) {
        scope.launch {
            repeat(copies) {
                send(frame, note)
                delay(200)
            }
        }
    }

    private fun forward(e: RideStore.PhoneEvent) {
        when (e) {
            is RideStore.PhoneEvent.IncomingCall -> if (prefs.forwardCalls) sendBurst(Protocol.call(e.caller, e.source, false), "call")
            is RideStore.PhoneEvent.OngoingCall -> if (prefs.forwardCalls) sendBurst(Protocol.call(e.caller, e.source, true), "call active")
            is RideStore.PhoneEvent.MissedCall -> if (prefs.forwardCalls) {
                RideStore.missedCallsCleared = e.count == 0
                if (e.count == 0) missedCount = 0
                sendBurst(Protocol.missedCall(e.count, e.caller, e.source), "missed call")
            }
            is RideStore.PhoneEvent.Message -> if (prefs.forwardMessages) {
                RideStore.messagesCleared = e.count == 0
                sendBurst(Protocol.message(e.count, e.sender, e.kind, e.isNew), "message")
            }
        }
    }

    private fun onNavigation(nav: RideStore.Navigation?) {
        navJob?.cancel()
        if (!prefs.forwardNavigation) return
        if (nav == null) {
            // End navigation: 10 inactive frames like the original.
            val last = Protocol.navigation(8, 0, 0, 12, 0, false, Protocol.NavStatus.NORMAL, false)
            sendBurst(last, "nav end", copies = 10)
            return
        }
        navJob = scope.launch {
            while (isActive) {
                val status = if (nav.arrived) Protocol.NavStatus.ARRIVED else Protocol.NavStatus.NORMAL
                send(
                    Protocol.navigation(nav.icon, nav.nextTurnMeters, nav.remainingMeters, nav.etaHour12, nav.etaMinute, nav.etaPm, status, true),
                    "nav",
                )
                delay(500)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun phoneStatus(): Protocol.PhoneStatus {
        val bm = getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val signal = runCatching { getSystemService(TelephonyManager::class.java).signalStrength?.level ?: 0 }.getOrDefault(0)
        val now = Calendar.getInstance()
        val h = now.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        return Protocol.PhoneStatus(
            batteryPercent = pct,
            charging = bm.isCharging,
            speedAlertKmh = prefs.speedAlertKmh,
            signalBars = signal.coerceIn(0, 3),
            hour12 = h,
            minute = now.get(Calendar.MINUTE),
            second = now.get(Calendar.SECOND),
            messagesCleared = RideStore.messagesCleared,
            missedCallsCleared = RideStore.missedCallsCleared,
        )
    }

    // ------------------------------------------------------------ alerts, trips, parking

    private fun checkAlerts(s: Protocol.ClusterStatus) {
        val low = s.fuelBars <= 1
        if (low && !lowFuelWarned) {
            lowFuelWarned = true
            alert("Fuel level low", CH_ALERT)
        } else if (!low) {
            lowFuelWarned = false
        }
        checkServiceAlerts(s.odometerKm)
    }

    private fun checkServiceAlerts(currentOdoKm: Int) {
        val now = System.currentTimeMillis()
        maintenance.items.value.forEach { item ->
            val st = ServiceEvaluator.evaluate(item, currentOdoKm, now)
            if (st.urgency != ServiceUrgency.DUE_SOON && st.urgency != ServiceUrgency.OVERDUE) return@forEach
            val level = st.urgency.name
            if (prefs.getNotifiedLevel(item.id) == level) return@forEach
            prefs.setNotifiedLevel(item.id, level)
            val detail = when {
                st.kmRemaining != null && st.kmRemaining <= 0 -> "${-st.kmRemaining} km overdue"
                st.daysRemaining != null && st.daysRemaining <= 0 -> "${-st.daysRemaining} days overdue"
                st.kmRemaining != null -> "due in ${st.kmRemaining} km"
                st.daysRemaining != null -> "due in ${st.daysRemaining} days"
                else -> "due"
            }
            val channel = if (item.category == ServiceCategory.DRIVETRAIN) CH_MAINTENANCE else CH_SERVICE
            val prefix = if (st.urgency == ServiceUrgency.OVERDUE) "Overdue" else "Upcoming"
            alert("$prefix: ${item.name} ($detail)", channel, speakAlert = item.category != ServiceCategory.DRIVETRAIN)
        }
    }

    private fun alert(text: String, channel: String = CH_ALERT, speakAlert: Boolean = true) {
        val n = Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_bike)
            .setContentTitle(text)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(text.hashCode(), n)
        if (speakAlert && prefs.voiceAlerts) speak(text)
    }

    private fun speak(text: String) {
        val existing = tts
        if (existing != null) {
            existing.speak(text, TextToSpeech.QUEUE_ADD, null, text)
            return
        }
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text)
            }
        }
    }

    private fun saveRide() {
        val (ride, last, samples) = RideStore.endRide() ?: return
        val endTime = System.currentTimeMillis()
        val tripADelta = last.tripAKm - ride.startTripAKm
        val odoDelta = (last.odometerKm - ride.startOdometerKm).coerceAtLeast(0).toDouble()
        val distanceKm = if (tripADelta >= 0.0 && tripADelta <= odoDelta + 2.0) tripADelta else odoDelta
        val (finalFuel, fuelEst, fuelSource) = if (usedEstimatedFuel) {
            val result = FuelEstimator.finishTrip(fuelSession, distanceKm)
            prefs.saveFuelCalibration(result.calibration)
            Triple(result.fuelLitres, true, result.sourceLabel)
        } else {
            Triple(ride.fuelUsed, false, "cluster")
        }
        fuelSession = FuelEstimator.SessionState(calibration = prefs.loadFuelCalibration())
        usedEstimatedFuel = false
        trips.saveSamples(ride.startedAt, samples)
        trips.add(
            Trip(
                id = ride.startedAt.toString(),
                startedAt = ride.startedAt,
                endedAt = endTime,
                startOdometerKm = ride.startOdometerKm,
                endOdometerKm = last.odometerKm,
                distanceKm = distanceKm,
                maxSpeedKmh = ride.maxSpeedKmh,
                avgSpeedKmh = ride.avgSpeedKmh,
                fuelUsed = finalFuel,
                updatedAt = endTime,
                fuelEstimated = fuelEst,
                fuelSource = fuelSource,
            )
        )
        syncManager.scheduleSync()
    }

    @SuppressLint("MissingPermission")
    private fun saveParkedLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LocationManager::class.java)
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time } ?: return
        prefs.parkedLat = loc.latitude
        prefs.parkedLon = loc.longitude
        prefs.parkedAt = System.currentTimeMillis()
    }

    // ------------------------------------------------------------ calls

    private var lastCallState = TelephonyManager.EXTRA_STATE_IDLE
    private var lastCaller = ""
    private var missedCount = 0

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                stopping = true
                shutdown()
                stopSelf()
            }
        }
    }

    private val callReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            @Suppress("DEPRECATION")
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            if (number == null && state == TelephonyManager.EXTRA_STATE_RINGING) return // duplicate broadcast without number
            if (number != null) lastCaller = contactName(number) ?: number.replace("+", "")
            when (state) {
                TelephonyManager.EXTRA_STATE_RINGING ->
                    RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.IncomingCall(lastCaller, Protocol.Source.PHONE))
                TelephonyManager.EXTRA_STATE_OFFHOOK -> if (lastCallState == TelephonyManager.EXTRA_STATE_RINGING)
                    RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.OngoingCall(lastCaller, Protocol.Source.PHONE))
                TelephonyManager.EXTRA_STATE_IDLE -> if (lastCallState == TelephonyManager.EXTRA_STATE_RINGING) {
                    missedCount++
                    RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.MissedCall(missedCount, lastCaller, Protocol.Source.PHONE))
                }
            }
            lastCallState = state
        }
    }

    private fun contactName(number: String): String? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    // ------------------------------------------------------------ notifications

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ONGOING, "Connection", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Ride alerts", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_SERVICE, "Service due", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_MAINTENANCE, "Chain lube & care", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun ongoing(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RideService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CH_ONGOING)
            .setSmallIcon(R.drawable.ic_bike)
            .setContentTitle("Stromrider")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build())
            .build()
    }

    private fun notifyOngoing(text: String) {
        getSystemService(NotificationManager::class.java).notify(1, ongoing(text))
    }

    private fun shutdown() {
        reconnectJob?.cancel()
        heartbeat?.cancel()
        navJob?.cancel()
        link?.close()
        link = null
        saveRide()
        saveParkedLocation()
        RideStore.setLink(RideStore.Link.Idle)
    }

    override fun onDestroy() {
        stopping = true
        shutdown()
        runCatching { unregisterReceiver(callReceiver) }
        runCatching { unregisterReceiver(bluetoothStateReceiver) }
        tts?.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.ridelink.STOP"
        const val ACTION_RECONNECT = "com.ridelink.RECONNECT"
        const val ACTION_START_PRESENCE = "com.ridelink.START_PRESENCE"
        const val ACTION_PRESENCE_LOST = "com.ridelink.PRESENCE_LOST"
        private const val CH_ONGOING = "ongoing"
        private const val CH_ALERT = "alerts"
        private const val CH_SERVICE = "service_alerts"
        private const val CH_MAINTENANCE = "maintenance_alerts"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, RideService::class.java))
        }

        /** Started by CompanionPresenceService when Android OS detects the bike nearby. */
        fun startFromPresence(context: Context) {
            context.startForegroundService(Intent(context, RideService::class.java).setAction(ACTION_START_PRESENCE))
        }

        /** Lets a reconnecting service stop immediately when Android OS confirms the bike left. */
        fun notifyPresenceLost(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_PRESENCE_LOST))
        }

        /** Drops any current link and connects to the device saved in Prefs. */
        fun reconnect(context: Context) {
            context.startForegroundService(Intent(context, RideService::class.java).setAction(ACTION_RECONNECT))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_STOP))
        }
    }
}
