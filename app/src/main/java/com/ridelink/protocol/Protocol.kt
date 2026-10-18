package com.ridelink.protocol

/**
 * Suzuki Ride Connect cluster protocol (reverse engineered, see docs/PROTOCOL_TX.md).
 *
 * Every frame is exactly 30 bytes:
 *   [0] 0xA5  [1] type '1'..'7'  [2..27] payload  [28] checksum  [29] 0x7F
 * Checksum = low byte of sum(bytes[1..27]); inverted (bitwise NOT) for the first-gen
 * "AS" clusters (Access 125 / Burgman Street, names ?AS01 ?AS02 ?AS11 ?AS12 ?AS21).
 */
object Protocol {
    const val FRAME_LEN = 30
    const val SOF: Byte = 0xA5.toByte()
    const val EOF: Byte = 0x7F
    private const val FF: Byte = 0xFF.toByte()

    fun checksum(frame: ByteArray, inverted: Boolean): Byte {
        var sum = 0
        for (i in 1..27) sum += frame[i].toInt() and 0xFF
        val s = sum and 0xFF
        return (if (inverted) s.inv() and 0xFF else s).toByte()
    }

    private fun frame(type: Char): ByteArray =
        ByteArray(FRAME_LEN).also {
            it[0] = SOF
            it[1] = type.code.toByte()
        }

    private fun ByteArray.seal(inverted: Boolean): ByteArray {
        this[28] = checksum(this, inverted)
        this[29] = EOF
        return this
    }

    private fun ByteArray.fill(from: Int, toInclusive: Int, b: Byte = FF) {
        for (i in from..toInclusive) this[i] = b
    }

    /** Writes [text] as ASCII into [from, from+len), NUL padded, never overflowing (fixes original bugs #1-3). */
    private fun ByteArray.ascii(from: Int, len: Int, text: String) {
        val clean = sanitize(text)
        for (i in 0 until len) this[from + i] = if (i < clean.length) clean[i].code.toByte() else 0
    }

    /** ASCII-only, punctuation the cluster font can't draw replaced with space (mirrors original filter). */
    fun sanitize(text: String): String = buildString {
        for (c in text) append(if (c.code in 0x20..0x7E && c !in "!#&$%'(;)<=>?@`{|}~.^,") c else ' ')
    }

    private fun ByteArray.digits(from: Int, len: Int, value: Int) {
        val s = value.coerceIn(0, "9".repeat(len).toInt()).toString().padStart(len, '0')
        for (i in 0 until len) this[from + i] = s[i].code.toByte()
    }

    // ---------------------------------------------------------------- RX

    data class ClusterStatus(
        val speedKmh: Int,
        val odometerKm: Int,
        val tripAKm: Double,
        val tripBKm: Double,
        /** Fuel bars 0..6 (ICE models). */
        val fuelBars: Int,
        /** Raw byte 24 minus 0x40: battery SoC % on e-ACCESS. */
        val batteryPercent: Int,
        /** Raw 24-bit consumption counter (bytes 25..27); scaling depends on model. */
        val consumptionRaw: Int,
        val unknownByte23: Int,
    )

    sealed interface Parsed {
        data class Status(val status: ClusterStatus) : Parsed
        data class Unknown(val reason: String) : Parsed
    }

    /** Validates checksum in either polarity so the parser never depends on model detection. */
    fun parse(raw: ByteArray): Parsed {
        if (raw.size != FRAME_LEN) return Parsed.Unknown("len=${raw.size}")
        if (raw[0] != SOF || raw[29] != EOF) return Parsed.Unknown("bad framing")
        if (raw[28] != checksum(raw, false) && raw[28] != checksum(raw, true)) return Parsed.Unknown("bad checksum")
        if (raw[1] != '7'.code.toByte()) return Parsed.Unknown("type=${raw[1].toInt().toChar()}")
        val s = String(raw, Charsets.ISO_8859_1)
        fun num(a: Int, b: Int) = s.substring(a, b).trim().toIntOrNull() ?: 0
        val fuelByte = raw[24].toInt() and 0xFF
        return Parsed.Status(
            ClusterStatus(
                speedKmh = num(2, 5),
                odometerKm = num(5, 11),
                tripAKm = num(11, 17) / 10.0,
                tripBKm = num(17, 23) / 10.0,
                fuelBars = if (fuelByte in '1'.code..'6'.code) fuelByte - '0'.code else 0,
                batteryPercent = (fuelByte - 0x40).coerceIn(0, 100),
                consumptionRaw = ((raw[25].toInt() and 0xFF) shl 16) or ((raw[26].toInt() and 0xFF) shl 8) or (raw[27].toInt() and 0xFF),
                unknownByte23 = raw[23].toInt() and 0xFF,
            )
        )
    }

    /** Fuel litres (or kWh) represented by one consumption counter value, per original app scaling. */
    fun consumptionUnits(raw: Int, model: Model): Double = when {
        model.isEv -> raw / 10000.0
        model.isTft -> raw / 10.0 / 2048.0
        else -> ((raw shr 11) + (raw and 0x7FF) / 2048.0) / 10.0
    }

    // ---------------------------------------------------------------- TX

    /** Type '6': rider name handshake. [firstPairing] = 'F' else 'R'. */
    fun riderName(name: String, firstPairing: Boolean, inverted: Boolean): ByteArray =
        frame('6').apply {
            ascii(2, 20, name)
            fill(22, 26)
            this[27] = (if (firstPairing) 'F' else 'R').code.toByte()
        }.seal(inverted)

    data class PhoneStatus(
        val batteryPercent: Int,
        val charging: Boolean,
        /** 0 = disabled. */
        val speedAlertKmh: Int,
        /** 0..3 */
        val signalBars: Int,
        val hour12: Int,
        val minute: Int,
        val second: Int,
        val messagesCleared: Boolean,
        val missedCallsCleared: Boolean,
        /** 0 unknown, 1 clear ... 11 windy (see doc §4.2). */
        val weatherCode: Int = 1,
        val temperatureC: Int? = null,
    )

    /** Type '3': phone status heartbeat (~1 Hz). */
    fun phoneStatus(p: PhoneStatus, model: Model): ByteArray =
        frame('3').apply {
            val bars = when {
                p.batteryPercent >= 75 -> 3
                p.batteryPercent >= 50 -> 2
                p.batteryPercent >= 25 -> 1
                else -> 0
            }
            this[2] = if (model.isTft || model.isEv) p.batteryPercent.coerceIn(0, 100).toByte() else ('0' + bars).code.toByte()
            this[3] = (if (p.charging) 'Y' else 'N').code.toByte()
            if (p.speedAlertKmh > 0) digits(4, 3, p.speedAlertKmh) else fill(4, 6)
            this[7] = if (!model.invertedChecksum && p.signalBars == 0) 0 else ('0' + p.signalBars.coerceIn(0, 3)).code.toByte()
            digits(8, 2, p.hour12)
            digits(10, 2, p.minute)
            digits(12, 2, p.second)
            this[14] = (if (p.messagesCleared) 'Y' else 'N').code.toByte()
            this[15] = (if (p.missedCallsCleared) 'Y' else 'N').code.toByte()
            if (model.invertedChecksum) {
                fill(16, 27)
            } else {
                fill(16, 20)
                this[21] = p.weatherCode.toByte()
                this[22] = (p.temperatureC?.let { 115 + Math.ceil(it * 9.0 / 5.0 + 32).toInt() } ?: 0).coerceIn(0, 255).toByte()
                this[23] = 1
                fill(24, 27)
            }
        }.seal(model.invertedChecksum)

    enum class Source(val code: Char) { PHONE('N'), WHATSAPP('W') }

    /** Type '2': incoming ('1') or ongoing ('2') call. */
    fun call(caller: String, source: Source, ongoing: Boolean, inverted: Boolean): ByteArray =
        frame('2').apply {
            ascii(2, 20, caller)
            this[22] = source.code.code.toByte()
            this[23] = (if (ongoing) '2' else '1').code.toByte()
            fill(24, 27)
        }.seal(inverted)

    /** Type '4': missed calls; count 0 clears the icon. */
    fun missedCall(count: Int, caller: String, source: Source, inverted: Boolean): ByteArray =
        frame('4').apply {
            this[2] = FF
            this[3] = count.coerceIn(0, 255).toByte()
            ascii(4, 20, caller)
            this[24] = source.code.code.toByte()
            fill(25, 27)
        }.seal(inverted)

    enum class MessageKind(val code: Char) { SMS('N'), WHATSAPP('W'), CALENDAR('X') }

    /** Type '5': message notification. [isNew] false = notification removed / count update. */
    fun message(count: Int, sender: String, kind: MessageKind, isNew: Boolean, inverted: Boolean): ByteArray =
        frame('5').apply {
            this[2] = FF
            this[3] = (if (isNew) 'Y' else 'N').code.toByte()
            this[4] = count.coerceIn(0, 255).toByte()
            ascii(5, 20, sender)
            this[25] = kind.code.code.toByte()
            fill(26, 27)
        }.seal(inverted)

    /** Navigation status byte [23]. */
    enum class NavStatus(val code: Char) {
        NO_SIGNAL('0'), NORMAL('1'), REROUTING('2'), VIA_REACHED('3'), GPS_LOST('4'), ARRIVED('5'), NO_INTERNET('6')
    }

    /**
     * Type '1': turn-by-turn. Distances in metres; formatted like the original (4 chars + 'K'/'M').
     * [etaHour12]/[etaMinute]/[pm] for the cluster ETA field.
     */
    fun navigation(
        icon: Int,
        nextTurnMeters: Int,
        remainingMeters: Int,
        etaHour12: Int,
        etaMinute: Int,
        pm: Boolean,
        status: NavStatus,
        active: Boolean,
        model: Model,
    ): ByteArray = frame('1').apply {
        val effectiveIcon = if (status in setOf(NavStatus.NORMAL, NavStatus.VIA_REACHED, NavStatus.ARRIVED)) icon else 46
        this[2] = effectiveIcon.toByte()
        this[3] = FF
        val (d1, u1) = formatDistance(if (status == NavStatus.ARRIVED) 0 else nextTurnMeters)
        ascii(4, 4, d1); this[8] = u1.code.toByte()
        var eta = "%02d%02d%s".format(etaHour12, etaMinute, if (pm) "PM" else "AM")
        if ((model.isTft || model.isEv) && eta[0] == '0') eta = " " + eta.substring(1)
        for (i in 0 until 6) this[9 + i] = eta[i].code.toByte()
        fill(15, 17)
        val (d2, u2) = formatDistance(if (status == NavStatus.ARRIVED) 0 else remainingMeters)
        ascii(18, 4, d2); this[22] = u2.code.toByte()
        this[23] = status.code.code.toByte()
        this[24] = (if (active) '1' else '0').code.toByte()
        fill(25, 27)
    }.seal(model.invertedChecksum)

    /** <1 km → "0450"+M; <10 km → "01.2"+K; <100 km → "25.3"+K; else "0123"+K. */
    fun formatDistance(meters: Int): Pair<String, Char> {
        val m = (meters.coerceAtLeast(0) / 10) * 10
        return when {
            m < 1000 -> m.toString().padStart(4, '0') to 'M'
            m < 100_000 -> {
                val km = m / 1000.0
                val s = "%.1f".format(java.util.Locale.US, Math.floor(km * 10) / 10)
                s.padStart(4, '0') to 'K'
            }
            else -> (m / 1000).coerceAtMost(9999).toString().padStart(4, '0') to 'K'
        }
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it) }
}
