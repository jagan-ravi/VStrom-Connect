package com.ridelink.cloud

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import com.ridelink.data.CombinedTrip
import com.ridelink.data.HealthCheckLog
import com.ridelink.data.HealthLogStore
import com.ridelink.data.HealthMetric
import com.ridelink.data.MaintenanceStore
import com.ridelink.data.Prefs
import com.ridelink.data.ServiceCategory
import com.ridelink.data.ServiceItem
import com.ridelink.data.ServiceRecord
import com.ridelink.data.Trip
import com.ridelink.data.TripLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class CloudState(
    val configured: Boolean = false,
    val signedIn: Boolean = false,
    val uid: String? = null,
    val displayName: String? = null,
    val email: String? = null,
    val isAnonymous: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncedAt: Long = 0L,
    val lastError: String? = null,
)

/**
 * Offline-first Cloud Firestore sync manager.
 *
 * When `app/google-services.json` is absent, Firebase is not initialized and every operation
 * becomes a safe no-op while local storage keeps working normally.
 */
class FirebaseSyncManager private constructor(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = Prefs(appContext)
    private val trips = TripLog(appContext)
    private val maintenance = MaintenanceStore.get(appContext)
    private val health = HealthLogStore.get(appContext)
    private var syncJob: Job? = null

    private val isConfigured: Boolean = runCatching { FirebaseApp.getApps(appContext).isNotEmpty() }.getOrDefault(false)
    private val auth: FirebaseAuth? = if (isConfigured) runCatching { FirebaseAuth.getInstance() }.getOrNull() else null
    private val db: FirebaseFirestore? = if (isConfigured) {
        runCatching {
            FirebaseFirestore.getInstance().apply {
                firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                    .build()
            }
        }.getOrNull()
    } else null

    private val _state = MutableStateFlow(
        CloudState(
            configured = isConfigured && auth != null && db != null,
            lastSyncedAt = prefs.lastSyncedAt,
        )
    )
    val state: StateFlow<CloudState> = _state.asStateFlow()

    init {
        refreshUser()
        TripLog.onChanged = ::scheduleSync
        MaintenanceStore.onChanged = ::scheduleSync
        HealthLogStore.onChanged = ::scheduleSync
        auth?.addAuthStateListener { refreshUser() }
    }

    private fun refreshUser() {
        val u = auth?.currentUser
        _state.update {
            it.copy(
                signedIn = u != null,
                uid = u?.uid,
                displayName = u?.displayName,
                email = u?.email,
                isAnonymous = u?.isAnonymous == true,
                lastSyncedAt = prefs.lastSyncedAt,
            )
        }
    }

    fun hasGoogleWebClientId(): Boolean = webClientId() != null

    private fun webClientId(): String? {
        val resId = appContext.resources.getIdentifier("default_web_client_id", "string", appContext.packageName)
        return if (resId != 0) appContext.getString(resId).takeIf { it.isNotBlank() } else null
    }

    suspend fun signInAnonymously() {
        val a = auth ?: return
        _state.update { it.copy(syncing = true, lastError = null) }
        runCatching {
            a.signInAnonymously().await()
            refreshUser()
        }.onSuccess {
            syncNow()
        }.onFailure { e ->
            _state.update { it.copy(syncing = false, lastError = e.message ?: "Guest sign-in failed") }
        }
    }

    suspend fun signInWithGoogle(activityContext: Context) {
        val a = auth ?: return
        val clientId = webClientId() ?: run {
            _state.update { it.copy(lastError = "Google Sign-In client ID missing. Re-download google-services.json after enabling Google Auth.") }
            return
        }
        _state.update { it.copy(syncing = true, lastError = null) }
        runCatching {
            val cm = CredentialManager.create(activityContext)
            val option = GetGoogleIdOption.Builder()
                .setServerClientId(clientId)
                .setFilterByAuthorizedAccounts(false)
                .build()
            val req = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val result = cm.getCredential(activityContext, req)
            val custom = result.credential as? CustomCredential
                ?: error("Unexpected credential type")
            val googleCred = GoogleIdTokenCredential.createFrom(custom.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            val current = a.currentUser
            if (current != null && current.isAnonymous) {
                try {
                    current.linkWithCredential(firebaseCred).await()
                } catch (_: FirebaseAuthUserCollisionException) {
                    // Existing Google account: switch UID and merge local records.
                    a.signInWithCredential(firebaseCred).await()
                }
            } else {
                a.signInWithCredential(firebaseCred).await()
            }
            refreshUser()
        }.onSuccess {
            syncNow()
        }.onFailure { e ->
            _state.update { it.copy(syncing = false, lastError = e.message ?: "Google sign-in failed") }
        }
    }

    fun signOut() {
        auth?.signOut()
        refreshUser()
    }

    fun scheduleSync() {
        if (!isConfigured || auth?.currentUser == null) return
        syncJob?.cancel()
        syncJob = scope.launch {
            delay(2_000L)
            syncNow()
        }
    }

    suspend fun syncNow() {
        val firestore = db ?: return
        val uid = auth?.currentUser?.uid ?: return
        _state.update { it.copy(syncing = true, lastError = null) }
        runCatching {
            val userRef = firestore.collection("users").document(uid)

            // 1. Pull remote collections and merge last-write-wins.
            val remoteTripsSnap = userRef.collection("trips").get().await()
            val remoteTrips = remoteTripsSnap.documents.mapNotNull { d -> d.data?.let(::decodeTrip) }
            val remoteCombinedSnap = userRef.collection("combinedTrips").get().await()
            val remoteCombined = remoteCombinedSnap.documents.mapNotNull { d -> d.data?.let(::decodeCombined) }
            trips.mergeRemote(remoteTrips, remoteCombined)

            val remoteItemsSnap = userRef.collection("serviceItems").get().await()
            val remoteItems = remoteItemsSnap.documents.mapNotNull { d -> d.data?.let(::decodeServiceItem) }
            val remoteRecsSnap = userRef.collection("serviceRecords").get().await()
            val remoteRecs = remoteRecsSnap.documents.mapNotNull { d -> d.data?.let(::decodeServiceRecord) }
            maintenance.mergeRemote(remoteItems, remoteRecs)

            val remoteHealthSnap = userRef.collection("healthLogs").get().await()
            val remoteHealth = remoteHealthSnap.documents.mapNotNull { d -> d.data?.let(::decodeHealth) }
            health.mergeRemote(remoteHealth)

            // Pull profile if newer.
            val profileDoc = userRef.collection("meta").document("profile").get().await()
            val remoteProfileUpdated = (profileDoc.getLong("updatedAt") ?: 0L)
            if (profileDoc.exists() && remoteProfileUpdated > prefs.profileUpdatedAt) {
                profileDoc.getString("riderName")?.let { prefs.riderName = it }
                profileDoc.getLong("lastOdometerKm")?.toInt()?.let { if (it > prefs.lastOdometerKm) prefs.lastOdometerKm = it }
                profileDoc.getLong("speedAlertKmh")?.toInt()?.let { prefs.speedAlertKmh = it }
                profileDoc.getLong("lastFuelBars")?.toInt()?.let { if (it in 0..6) prefs.lastFuelBars = it }
                profileDoc.getDouble("parkedLat")?.let { prefs.parkedLat = it }
                profileDoc.getDouble("parkedLon")?.let { prefs.parkedLon = it }
                profileDoc.getLong("parkedAt")?.let { if (it > 0) prefs.parkedAt = it }
                prefs.profileUpdatedAt = remoteProfileUpdated
            }

            // 2. Push local non-demo records that are missing remotely or newer.
            val localDemoTripIds = trips.allIncludingDeleted().filter { it.isDemo }.map { it.id }.toSet()
            val rTripTs = remoteTrips.associate { it.id to it.updatedAt }
            trips.allIncludingDeleted().filter { !it.isDemo }.forEach { t ->
                if (t.updatedAt > (rTripTs[t.id] ?: -1L)) {
                    userRef.collection("trips").document(t.id).set(encodeTrip(t)).await()
                }
            }
            val rCombTs = remoteCombined.associate { it.id to it.updatedAt }
            trips.allCombinedIncludingDeleted()
                .filter { ct -> ct.tripIds.none { it in localDemoTripIds } }
                .forEach { c ->
                    if (c.updatedAt > (rCombTs[c.id] ?: -1L)) {
                        userRef.collection("combinedTrips").document(c.id).set(encodeCombined(c)).await()
                    }
                }

            val rItemTs = remoteItems.associate { it.id to it.updatedAt }
            maintenance.allItemsIncludingDeleted().forEach { item ->
                if (item.updatedAt > (rItemTs[item.id] ?: -1L)) {
                    userRef.collection("serviceItems").document(item.id).set(encodeServiceItem(item)).await()
                }
            }
            val rRecTs = remoteRecs.associate { it.id to it.updatedAt }
            maintenance.allRecordsIncludingDeleted().filter { !it.isDemo }.forEach { r ->
                if (r.updatedAt > (rRecTs[r.id] ?: -1L)) {
                    userRef.collection("serviceRecords").document(r.id).set(encodeServiceRecord(r)).await()
                }
            }

            val rHealthTs = remoteHealth.associate { it.id to it.updatedAt }
            health.allIncludingDeleted().filter { !it.isDemo }.forEach { h ->
                if (h.updatedAt > (rHealthTs[h.id] ?: -1L)) {
                    userRef.collection("healthLogs").document(h.id).set(encodeHealth(h)).await()
                }
            }

            if (prefs.profileUpdatedAt > remoteProfileUpdated || !profileDoc.exists()) {
                val pNow = prefs.profileUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis().also { prefs.profileUpdatedAt = it }
                val profileMap = hashMapOf<String, Any?>(
                    "riderName" to prefs.riderName.take(40),
                    "lastOdometerKm" to prefs.lastOdometerKm.coerceAtLeast(0),
                    "speedAlertKmh" to prefs.speedAlertKmh.coerceIn(0, 250),
                    "lastFuelBars" to prefs.lastFuelBars.coerceIn(0, 6),
                    "parkedLat" to prefs.parkedLat,
                    "parkedLon" to prefs.parkedLon,
                    "parkedAt" to prefs.parkedAt.coerceAtLeast(0L),
                    "updatedAt" to pNow,
                )
                userRef.collection("meta").document("profile").set(profileMap).await()
            }

            val doneAt = System.currentTimeMillis()
            prefs.lastSyncedAt = doneAt
            _state.update { it.copy(syncing = false, lastSyncedAt = doneAt, lastError = null) }
        }.onFailure { e ->
            Log.w(TAG, "Cloud sync failed", e)
            _state.update { it.copy(syncing = false, lastError = e.message ?: "Sync failed") }
        }
    }

    // ------------------------------------------------------------ codecs

    private fun encodeTrip(t: Trip) = hashMapOf(
        "id" to t.id,
        "startedAt" to t.startedAt,
        "endedAt" to t.endedAt,
        "startOdometerKm" to t.startOdometerKm,
        "endOdometerKm" to t.endOdometerKm,
        "distanceKm" to t.distanceKm,
        "maxSpeedKmh" to t.maxSpeedKmh,
        "avgSpeedKmh" to t.avgSpeedKmh,
        "fuelUsed" to t.fuelUsed,
        "notes" to t.notes.take(500),
        "isDemo" to false,
        "updatedAt" to t.updatedAt,
        "deleted" to t.deleted,
    )

    private fun decodeTrip(m: Map<String, Any>): Trip? = runCatching {
        Trip(
            id = m["id"] as String,
            startedAt = (m["startedAt"] as Number).toLong(),
            endedAt = (m["endedAt"] as Number).toLong(),
            startOdometerKm = (m["startOdometerKm"] as Number).toInt(),
            endOdometerKm = (m["endOdometerKm"] as Number).toInt(),
            distanceKm = (m["distanceKm"] as Number).toDouble(),
            maxSpeedKmh = (m["maxSpeedKmh"] as Number).toInt(),
            avgSpeedKmh = (m["avgSpeedKmh"] as Number).toInt(),
            fuelUsed = (m["fuelUsed"] as Number).toDouble(),
            notes = m["notes"] as? String ?: "",
            isDemo = m["isDemo"] as? Boolean ?: false,
            updatedAt = (m["updatedAt"] as Number).toLong(),
            deleted = m["deleted"] as? Boolean ?: false,
        )
    }.getOrNull()

    private fun encodeCombined(c: CombinedTrip) = hashMapOf(
        "id" to c.id,
        "name" to c.name.take(80),
        "tripIds" to c.tripIds.take(200),
        "notes" to c.notes.take(500),
        "createdAt" to c.createdAt,
        "updatedAt" to c.updatedAt,
        "deleted" to c.deleted,
    )

    @Suppress("UNCHECKED_CAST")
    private fun decodeCombined(m: Map<String, Any>): CombinedTrip? = runCatching {
        CombinedTrip(
            id = m["id"] as String,
            name = m["name"] as String,
            tripIds = (m["tripIds"] as? List<String>).orEmpty(),
            notes = m["notes"] as? String ?: "",
            createdAt = (m["createdAt"] as Number).toLong(),
            updatedAt = (m["updatedAt"] as Number).toLong(),
            deleted = m["deleted"] as? Boolean ?: false,
        )
    }.getOrNull()

    private fun encodeServiceItem(i: ServiceItem) = hashMapOf<String, Any?>(
        "id" to i.id,
        "name" to i.name.take(80),
        "category" to i.category.name,
        "intervalKm" to i.intervalKm,
        "intervalDays" to i.intervalDays,
        "firstIntervalKm" to i.firstIntervalKm,
        "firstIntervalDays" to i.firstIntervalDays,
        "soonThresholdKm" to i.soonThresholdKm,
        "soonThresholdDays" to i.soonThresholdDays,
        "lastDoneOdometerKm" to i.lastDoneOdometerKm,
        "lastDoneAt" to i.lastDoneAt,
        "notes" to i.notes.take(500),
        "updatedAt" to i.updatedAt,
        "deleted" to i.deleted,
    )

    private fun decodeServiceItem(m: Map<String, Any>): ServiceItem? = runCatching {
        ServiceItem(
            id = m["id"] as String,
            name = m["name"] as String,
            category = runCatching { ServiceCategory.valueOf(m["category"] as String) }.getOrDefault(ServiceCategory.CUSTOM),
            intervalKm = (m["intervalKm"] as? Number)?.toInt(),
            intervalDays = (m["intervalDays"] as? Number)?.toInt(),
            firstIntervalKm = (m["firstIntervalKm"] as? Number)?.toInt(),
            firstIntervalDays = (m["firstIntervalDays"] as? Number)?.toInt(),
            soonThresholdKm = (m["soonThresholdKm"] as? Number)?.toInt() ?: 500,
            soonThresholdDays = (m["soonThresholdDays"] as? Number)?.toInt() ?: 14,
            lastDoneOdometerKm = (m["lastDoneOdometerKm"] as? Number)?.toInt(),
            lastDoneAt = (m["lastDoneAt"] as? Number)?.toLong(),
            notes = m["notes"] as? String ?: "",
            updatedAt = (m["updatedAt"] as Number).toLong(),
            deleted = m["deleted"] as? Boolean ?: false,
        )
    }.getOrNull()

    private fun encodeServiceRecord(r: ServiceRecord) = hashMapOf<String, Any?>(
        "id" to r.id,
        "itemId" to r.itemId.take(80),
        "itemName" to r.itemName.take(80),
        "category" to r.category.name,
        "action" to r.action.take(40),
        "odometerKm" to r.odometerKm,
        "timestamp" to r.timestamp,
        "cost" to r.cost,
        "notes" to r.notes.take(500),
        "isDemo" to false,
        "updatedAt" to r.updatedAt,
        "deleted" to r.deleted,
    )

    private fun decodeServiceRecord(m: Map<String, Any>): ServiceRecord? = runCatching {
        ServiceRecord(
            id = m["id"] as String,
            itemId = m["itemId"] as String,
            itemName = m["itemName"] as String,
            category = runCatching { ServiceCategory.valueOf(m["category"] as String) }.getOrDefault(ServiceCategory.CUSTOM),
            action = m["action"] as String,
            odometerKm = (m["odometerKm"] as Number).toInt(),
            timestamp = (m["timestamp"] as Number).toLong(),
            cost = (m["cost"] as? Number)?.toDouble(),
            notes = m["notes"] as? String ?: "",
            isDemo = m["isDemo"] as? Boolean ?: false,
            updatedAt = (m["updatedAt"] as Number).toLong(),
            deleted = m["deleted"] as? Boolean ?: false,
        )
    }.getOrNull()

    private fun encodeHealth(h: HealthCheckLog) = hashMapOf(
        "id" to h.id,
        "type" to h.type.name,
        "value" to h.value,
        "odometerKm" to h.odometerKm,
        "timestamp" to h.timestamp,
        "notes" to h.notes.take(500),
        "isDemo" to false,
        "updatedAt" to h.updatedAt,
        "deleted" to h.deleted,
    )

    private fun decodeHealth(m: Map<String, Any>): HealthCheckLog? = runCatching {
        HealthCheckLog(
            id = m["id"] as String,
            type = runCatching { HealthMetric.valueOf(m["type"] as String) }.getOrDefault(HealthMetric.BATTERY_VOLTAGE),
            value = (m["value"] as Number).toDouble(),
            odometerKm = (m["odometerKm"] as Number).toInt(),
            timestamp = (m["timestamp"] as Number).toLong(),
            notes = m["notes"] as? String ?: "",
            isDemo = m["isDemo"] as? Boolean ?: false,
            updatedAt = (m["updatedAt"] as Number).toLong(),
            deleted = m["deleted"] as? Boolean ?: false,
        )
    }.getOrNull()

    companion object {
        private const val TAG = "FirebaseSync"
        @Volatile private var instance: FirebaseSyncManager? = null

        fun get(context: Context): FirebaseSyncManager =
            instance ?: synchronized(this) {
                instance ?: FirebaseSyncManager(context.applicationContext).also { instance = it }
            }
    }
}
