package com.ridelink.protocol

/**
 * Vehicle model decoded from the cluster's 12-char BLE name (chars 1..4), per original
 * DeviceListingScanActivity / NavigationDeviceListingActivity.
 */
data class Model(
    val name: String,
    val type: String,
    val invertedChecksum: Boolean,
    val isTft: Boolean = false,
    val isEv: Boolean = false,
) {
    companion object {
        val UNKNOWN = Model("Suzuki", "Unknown", invertedChecksum = false)

        /** Same acceptance rule as the original scanner. */
        fun looksLikeCluster(bleName: String?): Boolean =
            bleName != null && bleName.length == 12 && listOf("SA", "SB", "SC").any { it in bleName }

        fun fromBleName(bleName: String?): Model {
            if (bleName == null || bleName.length < 5) return UNKNOWN
            val code = bleName.substring(1, 5)
            return when {
                code.startsWith("CE") -> Model("e-ACCESS", "Scooter", false, isEv = true)
                code.startsWith("CS0") -> Model("Access-TFT Edition", "Scooter", false, isTft = true)
                code.startsWith("CS1") -> Model("Burgman Street-TFT Edition", "Scooter", false, isTft = true)
                code.startsWith("BS4") -> Model("Access", "Scooter", false)
                code == "AS01" || code == "AS02" -> Model("Access 125", "Scooter", true)
                code == "AS11" || code == "AS12" -> Model("Burgman Street", "Scooter", true)
                code == "AS21" -> Model("Access", "Scooter", true)
                code == "BS21" || code == "BS22" -> Model("Avenis", "Scooter", false)
                code == "BS31" || code == "BS32" -> Model("Burgman Street EX", "Scooter", false)
                code == "BS11" || code == "BS12" || code == "BS51" -> Model("Burgman Street", "Scooter", false)
                code == "BM01" -> Model("V-STROM SX", "Motorcycle", false)
                code == "BM11" -> Model("GIXXER / GIXXER SF", "Motorcycle", false)
                code == "BM21" -> Model("GIXXER 250 / SF 250 / FFV", "Motorcycle", false)
                code.startsWith("BM") -> Model("Suzuki Motorcycle", "Motorcycle", false)
                code.startsWith("AS") -> Model("Suzuki Scooter", "Scooter", true)
                else -> UNKNOWN
            }
        }
    }
}
