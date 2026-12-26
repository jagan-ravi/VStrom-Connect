package com.ridelink.protocol

/**
 * Suzuki V-STROM SX cluster identifier (chars 1..4 == "BM01" of the 12-char BLE name).
 */
object Model {
    const val NAME = "V-STROM SX"

    /** Matches a V-STROM SX cluster advertised BLE name (e.g. SBM01XXXXXXX). */
    fun looksLikeCluster(bleName: String?): Boolean =
        bleName != null && bleName.length == 12 && bleName.substring(1, 5) == "BM01"
}
