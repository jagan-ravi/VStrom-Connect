package com.ridelink.service

import android.app.Notification
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ridelink.data.RideStore
import com.ridelink.protocol.Protocol

/**
 * Reads WhatsApp / SMS notifications for the cluster, and Google Maps' navigation
 * notification for turn-by-turn arrows. Needs "Notification access" granted in settings.
 * This replaces the original's SMS receiver + bundled Mappls navigation SDK.
 */
class PhoneNotificationListener : NotificationListenerService() {

    private val waSenders = LinkedHashMap<String, Int>()
    private val smsSenders = LinkedHashMap<String, Int>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val sub = n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        when {
            sbn.packageName == MAPS -> if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) {
                MapsNavParser.parse(title, text, sub)?.let { RideStore.setNavigation(it) }
            }
            sbn.packageName in WHATSAPP -> whatsapp(sbn, title, text)
            sbn.packageName == Telephony.Sms.getDefaultSmsPackage(this) -> if (!isSummary(n) && title.isNotBlank()) {
                smsSenders[title] = (smsSenders[title] ?: 0) + 1
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.Message(smsSenders.values.sum(), title, Protocol.MessageKind.SMS, true))
            }
        }
    }

    private fun whatsapp(sbn: StatusBarNotification, title: String, text: String) {
        val n = sbn.notification
        if (isSummary(n) || title.isBlank()) return
        val lower = text.lowercase()
        when {
            "incoming voice call" in lower || "incoming video call" in lower ->
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.IncomingCall(title, Protocol.Source.WHATSAPP))
            "ongoing voice call" in lower || "ongoing video call" in lower ->
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.OngoingCall(title, Protocol.Source.WHATSAPP))
            "missed voice call" in lower || "missed video call" in lower ->
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.MissedCall(1, title, Protocol.Source.WHATSAPP))
            n.category == Notification.CATEGORY_MESSAGE || n.extras.containsKey(Notification.EXTRA_MESSAGES) -> {
                waSenders[title] = (waSenders[title] ?: 0) + 1
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.Message(waSenders.values.sum(), title, Protocol.MessageKind.WHATSAPP, true))
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val title = sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        when {
            sbn.packageName == MAPS && sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0 -> RideStore.setNavigation(null)
            sbn.packageName in WHATSAPP -> if (waSenders.remove(title) != null || isSummary(sbn.notification)) {
                if (isSummary(sbn.notification)) waSenders.clear()
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.Message(waSenders.values.sum(), "", Protocol.MessageKind.WHATSAPP, false))
            }
            sbn.packageName == Telephony.Sms.getDefaultSmsPackage(this) -> if (smsSenders.remove(title) != null) {
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.Message(smsSenders.values.sum(), "", Protocol.MessageKind.SMS, false))
            }
            sbn.notification.category == Notification.CATEGORY_MISSED_CALL ->
                RideStore.phoneEvents.tryEmit(RideStore.PhoneEvent.MissedCall(0, "", Protocol.Source.PHONE))
        }
    }

    private fun isSummary(n: Notification) = n.flags and Notification.FLAG_GROUP_SUMMARY != 0

    companion object {
        const val MAPS = "com.google.android.apps.maps"
        val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}

/** Best-effort parse of Google Maps' navigation notification into cluster nav data. */
object MapsNavParser {
    private val distance = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft)\b""", RegexOption.IGNORE_CASE)
    private val eta = Regex("""(\d{1,2}):(\d{2})\s*(am|pm)?""", RegexOption.IGNORE_CASE)

    fun parse(title: String, text: String, sub: String): RideStore.Navigation? {
        val next = distance.find(title) ?: distance.find(text)
        val instruction = if (next != null && distance.find(title) != null) text else title
        val remaining = distance.findAll(sub).lastOrNull()
        val arrived = listOf(title, text).any { it.contains("arriv", true) || it.contains("destination", true) && next == null }
        if (next == null && !arrived) return null
        val (h, m, pm) = eta.find(sub)?.let {
            val hh = it.groupValues[1].toInt()
            val ampm = it.groupValues[3].lowercase()
            val isPm = if (ampm.isNotEmpty()) ampm == "pm" else hh >= 12
            val h12 = (hh % 12).let { x -> if (x == 0) 12 else x }
            Triple(h12, it.groupValues[2].toInt(), isPm)
        } ?: Triple(12, 0, false)
        return RideStore.Navigation(
            icon = if (arrived) 9 else iconFor(instruction),
            instruction = instruction,
            nextTurnMeters = next?.let(::meters) ?: 0,
            remainingMeters = remaining?.let(::meters) ?: 0,
            etaHour12 = h,
            etaMinute = m,
            etaPm = pm,
            arrived = arrived,
        )
    }

    private fun meters(m: MatchResult): Int {
        val v = m.groupValues[1].replace(',', '.').toDouble()
        return when (m.groupValues[2].lowercase()) {
            "km" -> (v * 1000).toInt()
            "mi" -> (v * 1609.34).toInt()
            "ft" -> (v * 0.3048).toInt()
            else -> v.toInt()
        }
    }

    /** Cluster icon ids from docs/PROTOCOL_TX.md §2.2. */
    fun iconFor(instruction: String): Int {
        val s = instruction.lowercase()
        return when {
            "u-turn" in s || "make a u" in s -> 39
            "roundabout" in s || "rotary" in s -> roundabout(s)
            "ferry" in s -> 43
            "exit" in s && "left" in s || "ramp" in s && "left" in s -> 38
            "exit" in s || "ramp" in s -> 10
            "fork" in s && "left" in s -> 27
            "fork" in s && "right" in s -> 28
            "merge" in s && "left" in s -> 31
            "merge" in s && "right" in s -> 32
            "sharp left" in s -> 2
            "sharp right" in s -> 5
            "slight left" in s || "keep left" in s || "bear left" in s -> 3
            "slight right" in s || "keep right" in s || "bear right" in s -> 6
            "left" in s -> 1
            "right" in s -> 4
            "arriv" in s || "destination" in s -> 9
            else -> 8
        }
    }

    /** Left-hand-traffic roundabout icons 20..26; original used exit angle, exit number approximates it. */
    private fun roundabout(s: String): Int {
        val exit = Regex("""(\d)(?:st|nd|rd|th)\s+exit""").find(s)?.groupValues?.get(1)?.toIntOrNull()
            ?: listOf("first", "second", "third", "fourth", "fifth").indexOfFirst { "$it exit" in s }.let { if (it >= 0) it + 1 else null }
            ?: return 45
        return 20 + (exit - 1).coerceIn(0, 6)
    }
}
