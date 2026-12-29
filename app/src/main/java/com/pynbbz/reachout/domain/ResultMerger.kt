package com.pynbbz.reachout.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

object ResultMerger {

    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
    }

    private val eventComparator = Comparator<InteractionEvent> { a, b ->
        // Primary: newest second first
        val secCmp = (b.timestampMs / 1000L).compareTo(a.timestampMs / 1000L)
        if (secCmp != 0) return@Comparator secCmp

        // Same second tie-break: beeper -> call_log -> sms -> none
        val srcCmp = a.source.tieBreakPriority.compareTo(b.source.tieBreakPriority)
        if (srcCmp != 0) return@Comparator srcCmp

        // Within same source and same second: higher millisecond timestamp first
        val msCmp = b.timestampMs.compareTo(a.timestampMs)
        if (msCmp != 0) return@Comparator msCmp

        // Final deterministic tie-breakers
        val protoCmp = a.protocol.lowercase(Locale.ROOT).compareTo(b.protocol.lowercase(Locale.ROOT))
        if (protoCmp != 0) return@Comparator protoCmp

        val roomCmp = a.roomId.compareTo(b.roomId)
        if (roomCmp != 0) return@Comparator roomCmp

        a.phoneNumber.compareTo(b.phoneNumber)
    }

    fun merge(
        contactQuery: String,
        candidates: List<InteractionEvent>,
        directionFilter: Direction,
        nowMillis: Long,
        directionSearchExhausted: Boolean = false,
        errors: List<String> = emptyList(),
        warnings: List<String> = emptyList(),
        matchedPersonId: String? = null,
        cadenceDays: Int? = null
    ): LastContactResult {
        val filtered = candidates
            .filter { it.timestampMs > 0L }
            .filter { event ->
                when (directionFilter) {
                    Direction.ANY -> true
                    Direction.OUT -> event.direction == Direction.OUT
                    Direction.IN -> event.direction == Direction.IN
                    Direction.UNKNOWN -> true
                }
            }
            .sortedWith(eventComparator)

        val joinedErrors = errors.filter { it.isNotBlank() }.distinct().joinToString("; ")

        if (filtered.isEmpty()) {
            return LastContactResult(
                found = false,
                contactQuery = contactQuery,
                source = InteractionSource.NONE,
                direction = Direction.UNKNOWN,
                directionSearchExhausted = directionSearchExhausted,
                error = joinedErrors,
                breakdownJson = "[]",
                warnings = warnings.distinct(),
                allEvents = emptyList(),
                matchedPersonId = matchedPersonId,
                cadenceDays = cadenceDays
            )
        }

        val winner = filtered.first()
        val elapsedSec = TimeFormatter.computeElapsedSeconds(winner.timestampMs, nowMillis)
        val daysInt = TimeFormatter.computeDaysInt(elapsedSec)
        val elapsedHuman = TimeFormatter.formatElapsedHuman(elapsedSec)

        // Newest matching event per distinct (source, protocol)
        val seenChannelKeys = LinkedHashSet<Pair<InteractionSource, String>>()
        val breakdownEntries = mutableListOf<BreakdownEntry>()
        for (event in filtered) {
            val normalizedProtocol = event.protocol.trim().lowercase(Locale.ROOT).ifEmpty {
                event.source.wireValue
            }
            val key = event.source to normalizedProtocol
            if (seenChannelKeys.add(key)) {
                val evElapsed = TimeFormatter.computeElapsedSeconds(event.timestampMs, nowMillis)
                breakdownEntries.add(
                    BreakdownEntry(
                        source = event.source.wireValue,
                        protocol = normalizedProtocol,
                        direction = event.direction.wireValue,
                        matchedTitle = event.matchedTitle,
                        roomId = event.roomId,
                        phoneNumber = event.phoneNumber,
                        lastTsSec = event.timestampMs / 1000L,
                        elapsedHuman = TimeFormatter.formatElapsedHuman(evElapsed),
                        durationSec = event.durationSec
                    )
                )
            }
        }

        return LastContactResult(
            found = true,
            contactQuery = contactQuery,
            matchedTitle = winner.matchedTitle,
            source = winner.source,
            protocol = winner.protocol.trim().lowercase(Locale.ROOT),
            direction = winner.direction,
            lastTsSec = winner.timestampMs / 1000L,
            lastTsMs = winner.timestampMs,
            elapsedSeconds = elapsedSec,
            daysInt = daysInt,
            elapsedHuman = elapsedHuman,
            roomId = winner.roomId,
            phoneNumber = winner.phoneNumber,
            durationSec = winner.durationSec,
            directionSearchExhausted = directionSearchExhausted,
            error = joinedErrors,
            breakdownJson = json.encodeToString(breakdownEntries),
            warnings = warnings.distinct(),
            allEvents = filtered,
            matchedPersonId = matchedPersonId,
            cadenceDays = cadenceDays
        )
    }
}
