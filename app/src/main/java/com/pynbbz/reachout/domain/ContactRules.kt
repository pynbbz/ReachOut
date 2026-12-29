package com.pynbbz.reachout.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

object TimestampOrderAnalyzer {

    /**
     * Analyzes timestamp ordering across a list of rows in provider order.
     * - [outOfOrderAdjacentPairs] counts adjacent valid timestamp pairs where ts[i+1] > ts[i]
     *   (violations of descending/newest-first order).
     * - [isStrictlyNonIncreasing] is true only when missingOrInvalidCount == 0 AND
     *   outOfOrderAdjacentPairs == 0.
     * - [orderLabel] is one of "descending", "ascending", or "unsorted".
     */
    fun analyze(timestamps: List<Long?>): TimestampOrderAnalysis {
        var missing = 0
        val valid = ArrayList<Long>(timestamps.size)
        for (ts in timestamps) {
            if (ts == null || ts <= 0L) {
                missing++
            } else {
                valid.add(ts)
            }
        }

        var descendingViolations = 0 // next > prev
        var ascendingViolations = 0  // next < prev
        for (i in 0 until valid.size - 1) {
            val curr = valid[i]
            val next = valid[i + 1]
            if (next > curr) descendingViolations++
            if (next < curr) ascendingViolations++
        }

        val orderLabel = when {
            valid.size <= 1 -> if (missing > 0 && valid.isEmpty()) "unsorted" else "descending"
            descendingViolations == 0 && ascendingViolations > 0 -> "descending"
            ascendingViolations == 0 && descendingViolations > 0 -> "ascending"
            descendingViolations == 0 && ascendingViolations == 0 -> "descending"
            else -> "unsorted"
        }

        return TimestampOrderAnalysis(
            orderLabel = orderLabel,
            outOfOrderAdjacentPairs = descendingViolations,
            missingOrInvalidCount = missing,
            newestTimestampMs = valid.maxOrNull(),
            oldestTimestampMs = valid.minOrNull(),
            isStrictlyNonIncreasing = missing == 0 && descendingViolations == 0
        )
    }
}

object CallLogRules {

    const val TYPE_INCOMING = 1
    const val TYPE_OUTGOING = 2
    const val TYPE_MISSED = 3
    const val TYPE_VOICEMAIL = 4
    const val TYPE_REJECTED = 5
    const val TYPE_BLOCKED = 6

    fun isMissedLike(callType: Int): Boolean {
        return callType == TYPE_MISSED ||
            callType == TYPE_VOICEMAIL ||
            callType == TYPE_REJECTED ||
            callType == TYPE_BLOCKED
    }

    fun directionForType(callType: Int): Direction = when (callType) {
        TYPE_OUTGOING -> Direction.OUT
        TYPE_INCOMING,
        TYPE_MISSED,
        TYPE_VOICEMAIL,
        TYPE_REJECTED,
        TYPE_BLOCKED -> Direction.IN
        else -> Direction.UNKNOWN
    }

    /**
     * Evaluates whether a CallLog row passes filtering rules:
     * - Excludes missed/voicemail/rejected/blocked when [includeMissed] is false.
     * - When [minCallDurationSec] > 0, requires [durationSec] >= [minCallDurationSec].
     * - When [connectedCallsOnly] is true, requires [durationSec] > 0 for connected call types.
     */
    fun shouldIncludeCall(
        callType: Int,
        durationSec: Long,
        connectedCallsOnly: Boolean,
        includeMissed: Boolean,
        minCallDurationSec: Int
    ): Boolean {
        val missedLike = isMissedLike(callType)
        if (missedLike && !includeMissed) return false
        if (minCallDurationSec > 0 && durationSec < minCallDurationSec.toLong()) return false
        if (connectedCallsOnly && !missedLike && durationSec <= 0L) return false
        return true
    }
}

object StaleContactRules {

    fun effectiveThresholdDays(
        personCadenceDays: Int?,
        fallbackOlderThanDays: Int,
        usePersonCadence: Boolean
    ): Int {
        val chosen = if (usePersonCadence && personCadenceDays != null && personCadenceDays > 0) {
            personCadenceDays
        } else {
            fallbackOlderThanDays
        }
        return chosen.coerceAtLeast(0)
    }

    fun isStale(
        result: LastContactResult,
        personCadenceDays: Int?,
        fallbackOlderThanDays: Int,
        usePersonCadence: Boolean
    ): Boolean {
        if (!result.found) return true
        val days = effectiveThresholdDays(personCadenceDays, fallbackOlderThanDays, usePersonCadence)
        val thresholdSeconds = days.toLong() * TimeFormatter.SECONDS_PER_DAY
        return result.elapsedSeconds >= thresholdSeconds
    }
}

object PeopleJsonCodec {

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Serializable
    private data class PeopleExportEnvelope(
        val people: List<PersonRecord> = emptyList()
    )

    fun encodePretty(people: List<PersonRecord>): String {
        return prettyJson.encodeToString(people)
    }

    /**
     * Decodes either a plain JSON array `[...]` of [PersonRecord] or an object `{"people": [...]}`.
     * Safely applies defaults for missing fields (such as legacy records without `cadenceDays` or `id`).
     */
    fun decodeWithDefaults(rawJson: String): Result<List<PersonRecord>> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("JSON input is empty"))
        }

        val parsed = runCatching {
            if (trimmed.startsWith("[")) {
                lenientJson.decodeFromString<List<PersonRecord>>(trimmed)
            } else {
                lenientJson.decodeFromString<PeopleExportEnvelope>(trimmed).people
            }
        }

        return parsed.map { records ->
            records.mapNotNull { rec ->
                val cleanName = rec.canonicalName.trim()
                if (cleanName.isEmpty()) return@mapNotNull null
                rec.copy(
                    id = rec.id.trim().ifEmpty { UUID.randomUUID().toString() },
                    canonicalName = cleanName,
                    aliases = rec.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                    phones = rec.phones.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                    excludedRoomIds = rec.excludedRoomIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                    cadenceDays = rec.cadenceDays?.takeIf { it > 0 }
                )
            }
        }
    }
}
