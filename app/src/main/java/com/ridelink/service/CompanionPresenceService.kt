package com.ridelink.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.ridelink.data.Prefs
import com.ridelink.data.RideStore

/**
 * Bound by Android OS (API 31+) whenever the associated V-Strom SX cluster advertises
 * nearby or disappears. Starts [RideService] on appearance so no 24/7 foreground service
 * or polling loop is needed while the bike is parked.
 */
@RequiresApi(Build.VERSION_CODES.S)
class CompanionPresenceService : CompanionDeviceService() {

    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        if (Build.VERSION.SDK_INT < 36) return
        when (event.event) {
            DevicePresenceEvent.EVENT_BLE_APPEARED ->
                handleAppeared(associationId = event.associationId, address = null)
            DevicePresenceEvent.EVENT_BLE_DISAPPEARED ->
                handleDisappeared(associationId = event.associationId, address = null)
            DevicePresenceEvent.EVENT_ASSOCIATION_REMOVED -> {
                val prefs = Prefs(this)
                if (prefs.companionAssociationId == event.associationId) {
                    prefs.companionAssociationId = -1
                    Log.i(TAG, "Companion association removed by OS: ${event.associationId}")
                }
            }
        }
    }

    @Deprecated("API < 36")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        handleAppeared(
            associationId = associationInfo.id,
            address = associationInfo.deviceMacAddress?.toString(),
        )
    }

    @Deprecated("API < 36")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        handleDisappeared(
            associationId = associationInfo.id,
            address = associationInfo.deviceMacAddress?.toString(),
        )
    }

    @Deprecated("API < 33")
    override fun onDeviceAppeared(address: String) {
        handleAppeared(associationId = -1, address = address)
    }

    @Deprecated("API < 33")
    override fun onDeviceDisappeared(address: String) {
        handleDisappeared(associationId = -1, address = address)
    }

    private fun matchesSavedBike(prefs: Prefs, associationId: Int, address: String?): Boolean {
        val savedMac = prefs.deviceAddress ?: return false
        if (associationId >= 0 && prefs.companionAssociationId == associationId) return true
        return address != null && savedMac.equals(address, ignoreCase = true)
    }

    private fun handleAppeared(associationId: Int, address: String?) {
        val prefs = Prefs(this)
        if (!prefs.autoConnectEnabled) return
        if (!matchesSavedBike(prefs, associationId, address)) {
            Log.d(TAG, "Ignoring appeared device (assocId=$associationId, addr=$address)")
            return
        }
        val currentLink = RideStore.link.value
        if (currentLink is RideStore.Link.Connected || currentLink is RideStore.Link.Connecting) return
        Log.i(TAG, "Bike appeared (assocId=$associationId, addr=$address) — starting RideService")
        runCatching {
            RideService.startFromPresence(this)
        }.onFailure {
            Log.w(TAG, "Unable to start RideService from presence callback", it)
        }
    }

    private fun handleDisappeared(associationId: Int, address: String?) {
        val prefs = Prefs(this)
        if (!matchesSavedBike(prefs, associationId, address)) return
        if (RideStore.link.value is RideStore.Link.Reconnecting) {
            Log.i(TAG, "Bike disappeared during reconnect grace window — stopping RideService")
            runCatching { RideService.notifyPresenceLost(this) }
        }
    }

    companion object {
        private const val TAG = "CompanionPresenceSvc"
    }
}
