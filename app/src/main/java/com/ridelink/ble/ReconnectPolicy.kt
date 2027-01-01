package com.ridelink.ble

/**
 * Pure retry/backoff policy for [com.ridelink.service.RideService].
 *
 * When Android OS Companion Device presence observation is active (API 31+), the service
 * only retries briefly to ride out short RF dropouts, then stops itself so the OS watches
 * passively at near-zero battery cost.
 */
object ReconnectPolicy {
    /** Grace retries (total ~19 s) before handing presence watching back to Android OS. */
    val GRACE_DELAYS_MS: LongArray = longArrayOf(3_000L, 6_000L, 10_000L)

    const val MANUAL_STEP_MS: Long = 2_000L
    const val MANUAL_MAX_MS: Long = 30_000L

    /**
     * Returns the delay in milliseconds before retry [attempt] (1-indexed), or `null` if
     * the service should stop retrying and shut down cleanly.
     */
    fun nextDelayMs(attempt: Int, autoConnectManaged: Boolean, bluetoothOn: Boolean): Long? {
        if (!bluetoothOn || attempt < 1) return null
        return if (autoConnectManaged) {
            GRACE_DELAYS_MS.getOrNull(attempt - 1)
        } else {
            (attempt * MANUAL_STEP_MS).coerceAtMost(MANUAL_MAX_MS)
        }
    }
}
