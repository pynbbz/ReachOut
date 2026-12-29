package com.pynbbz.reachout.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale
import java.util.UUID

enum class Direction(val wireValue: String) {
    ANY("any"),
    OUT("out"),
    IN("in"),
    UNKNOWN("unknown");

    companion object {
        fun parseFilter(raw: String?): Direction = when (raw?.trim()?.lowercase()) {
            "out", "outgoing", "sent" -> OUT
            "in", "incoming", "received" -> IN
            else -> ANY
        }
    }
}

enum class InteractionSource(val wireValue: String, val tieBreakPriority: Int) {
    BEEPER("beeper", 0),
    CALL_LOG("call_log", 1),
    SMS("sms", 2),
    NONE("none", 3)
}

object ProtocolLabels {
    fun friendlyLabel(protocol: String, source: InteractionSource = InteractionSource.NONE): String {
        val key = protocol.trim().lowercase(Locale.ROOT).ifEmpty { source.wireValue }
        return when (key) {
            "gmessages-rcs" -> "Google Messages (RCS)"
            "gmessages-sms" -> "Google Messages (SMS)"
            "instagramgo" -> "Instagram"
            "whatsapp" -> "WhatsApp"
            "telegram" -> "Telegram"
            "signal" -> "Signal"
            "sms" -> "SMS"
            "call", "call_log" -> "Phone Call"
            else -> key
        }
    }
}

@Serializable
data class PersonRecord(
    val id: String = UUID.randomUUID().toString(),
    val canonicalName: String,
    val aliases: List<String> = emptyList(),
    val phones: List<String> = emptyList(),
    val excludedRoomIds: List<String> = emptyList(),
    val cadenceDays: Int? = null
)

@Serializable
data class AppSettings(
    val allowedCallerPackages: List<String> = listOf(DEFAULT_TASKER_PACKAGE),
    val allowAdbShellQueries: Boolean = true,
    val broadcastReceiverEnabled: Boolean = false,
    val broadcastToken: String = "",
    val defaultConnectedCallsOnly: Boolean = true,
    val defaultIncludeMissed: Boolean = false,
    val defaultExpandContacts: Boolean = true,
    val defaultMinCallDurationSec: Int = 0
) {
    companion object {
        const val DEFAULT_TASKER_PACKAGE = "net.dinglisch.android.taskerm"
    }
}

data class LookupQuery(
    val query: String = "",
    val phones: List<String> = emptyList(),
    val direction: Direction = Direction.ANY,
    val includeGroups: Boolean = false,
    val includeCalls: Boolean = true,
    val includeSms: Boolean = true,
    val connectedCallsOnly: Boolean = true,
    val includeMissed: Boolean = false,
    val minCallDurationSec: Int = 0,
    val expandContacts: Boolean = true,
    val noCache: Boolean = false
)

data class StaleContactsQuery(
    val olderThanDays: Int = 14,
    val direction: Direction = Direction.ANY,
    val onlySavedPeople: Boolean = true,
    val usePersonCadence: Boolean = false,
    val includeGroups: Boolean = false,
    val includeCalls: Boolean = true,
    val includeSms: Boolean = true,
    val connectedCallsOnly: Boolean = true,
    val includeMissed: Boolean = false,
    val minCallDurationSec: Int = 0,
    val expandContacts: Boolean = true,
    val noCache: Boolean = false
)

data class InteractionEvent(
    val source: InteractionSource,
    val protocol: String,
    val direction: Direction,
    val matchedTitle: String,
    val roomId: String = "",
    val phoneNumber: String = "",
    val timestampMs: Long,
    val durationSec: Long = 0L
)

@Serializable
data class BreakdownEntry(
    val source: String,
    val protocol: String,
    val direction: String,
    @SerialName("matched_title") val matchedTitle: String,
    @SerialName("room_id") val roomId: String,
    @SerialName("phone_number") val phoneNumber: String,
    @SerialName("last_ts_sec") val lastTsSec: Long,
    @SerialName("elapsed_human") val elapsedHuman: String,
    @SerialName("duration_sec") val durationSec: Long
)

data class LastContactResult(
    val found: Boolean,
    val contactQuery: String,
    val matchedTitle: String = "",
    val source: InteractionSource = InteractionSource.NONE,
    val protocol: String = "",
    val direction: Direction = Direction.UNKNOWN,
    val lastTsSec: Long = 0L,
    val lastTsMs: Long = 0L,
    val elapsedSeconds: Long = 0L,
    val daysInt: Int = 0,
    val elapsedHuman: String = "",
    val roomId: String = "",
    val phoneNumber: String = "",
    val durationSec: Long = 0L,
    val directionSearchExhausted: Boolean = false,
    val error: String = "",
    val breakdownJson: String = "[]",
    val warnings: List<String> = emptyList(),
    val allEvents: List<InteractionEvent> = emptyList(),
    val matchedPersonId: String? = null,
    val cadenceDays: Int? = null
) {
    companion object {
        fun error(contactQuery: String, message: String): LastContactResult = LastContactResult(
            found = false,
            contactQuery = contactQuery,
            error = message
        )
    }
}

data class BeeperChatSummary(
    val roomId: String,
    val title: String,
    val protocol: String,
    val timestampMs: Long?,
    val senderEntityId: String?,
    val oneToOne: Boolean?,
    val isMuted: Boolean? = null,
    val unreadCount: Int? = null
)

data class TimestampOrderAnalysis(
    val orderLabel: String, // "descending", "ascending", or "unsorted"
    val outOfOrderAdjacentPairs: Int,
    val missingOrInvalidCount: Int,
    val newestTimestampMs: Long?,
    val oldestTimestampMs: Long?,
    val isStrictlyNonIncreasing: Boolean
)

data class SchemaEndpointReport(
    val endpoint: String,
    val rowCount: Int,
    val columnNames: List<String>,
    val columnTypes: Map<String, String>,
    val sampleTimestampFormat: String,
    val protocolValues: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val error: String = ""
)
