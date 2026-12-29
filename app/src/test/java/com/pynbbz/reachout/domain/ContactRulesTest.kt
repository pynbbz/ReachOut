package com.pynbbz.reachout.domain

import com.pynbbz.reachout.provider.ReachOutProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactRulesTest {

    @Test
    fun filtersCallLogRowsByMinCallDurationSec() {
        // min_call_duration_sec = 0, connected_calls_only = true -> duration > 0 kept
        assertFalse(
            CallLogRules.shouldIncludeCall(
                callType = CallLogRules.TYPE_OUTGOING,
                durationSec = 0L,
                connectedCallsOnly = true,
                includeMissed = false,
                minCallDurationSec = 0
            )
        )
        assertTrue(
            CallLogRules.shouldIncludeCall(
                callType = CallLogRules.TYPE_OUTGOING,
                durationSec = 5L,
                connectedCallsOnly = true,
                includeMissed = false,
                minCallDurationSec = 0
            )
        )

        // min_call_duration_sec = 30 -> requires duration >= 30
        assertFalse(
            CallLogRules.shouldIncludeCall(
                callType = CallLogRules.TYPE_INCOMING,
                durationSec = 29L,
                connectedCallsOnly = true,
                includeMissed = false,
                minCallDurationSec = 30
            )
        )
        assertTrue(
            CallLogRules.shouldIncludeCall(
                callType = CallLogRules.TYPE_INCOMING,
                durationSec = 30L,
                connectedCallsOnly = true,
                includeMissed = false,
                minCallDurationSec = 30
            )
        )
        assertFalse(
            CallLogRules.shouldIncludeCall(
                callType = CallLogRules.TYPE_MISSED,
                durationSec = 0L,
                connectedCallsOnly = false,
                includeMissed = true,
                minCallDurationSec = 10
            )
        )
    }

    @Test
    fun evaluatesPerPersonCadenceDaysAndFallbackToOlderThanDays() {
        val tenDaysSec = 10L * TimeFormatter.SECONDS_PER_DAY
        val result10DaysAgo = LastContactResult(
            found = true,
            contactQuery = "Sam",
            elapsedSeconds = tenDaysSec,
            daysInt = 10
        )

        // Person has cadenceDays = 7, fallback older_than_days = 14
        // With use_person_cadence = false -> uses 14d -> 10d is NOT stale
        assertFalse(
            StaleContactRules.isStale(
                result = result10DaysAgo,
                personCadenceDays = 7,
                fallbackOlderThanDays = 14,
                usePersonCadence = false
            )
        )
        // With use_person_cadence = true -> uses 7d -> 10d IS stale
        assertTrue(
            StaleContactRules.isStale(
                result = result10DaysAgo,
                personCadenceDays = 7,
                fallbackOlderThanDays = 14,
                usePersonCadence = true
            )
        )

        // Person has cadenceDays = 30, fallback = 7 -> with use_person_cadence = true, 10d is NOT stale
        assertFalse(
            StaleContactRules.isStale(
                result = result10DaysAgo,
                personCadenceDays = 30,
                fallbackOlderThanDays = 7,
                usePersonCadence = true
            )
        )

        // Person has cadenceDays = null -> falls back to older_than_days = 7 -> 10d IS stale
        assertTrue(
            StaleContactRules.isStale(
                result = result10DaysAgo,
                personCadenceDays = null,
                fallbackOlderThanDays = 7,
                usePersonCadence = true
            )
        )

        // Never found is always stale
        assertTrue(
            StaleContactRules.isStale(
                result = LastContactResult(found = false, contactQuery = "New Friend"),
                personCadenceDays = 90,
                fallbackOlderThanDays = 90,
                usePersonCadence = true
            )
        )
    }

    @Test
    fun deserializesLegacyPeopleJsonWithoutCadenceDaysCleanly() {
        val legacyJson = """
            [
              {
                "id": "11111111-1111-1111-1111-111111111111",
                "canonicalName": "Sam Smith",
                "aliases": ["Sammy"],
                "phones": ["+14155550199"],
                "excludedRoomIds": ["!old:beeper"]
              },
              {
                "canonicalName": "Alex",
                "cadenceDays": 21
              }
            ]
        """.trimIndent()

        val decoded = PeopleJsonCodec.decodeWithDefaults(legacyJson).getOrThrow()
        assertEquals(2, decoded.size)

        val sam = decoded[0]
        assertEquals("Sam Smith", sam.canonicalName)
        assertNull(sam.cadenceDays)
        assertEquals(listOf("Sammy"), sam.aliases)
        assertEquals(listOf("+14155550199"), sam.phones)
        assertEquals(listOf("!old:beeper"), sam.excludedRoomIds)

        val alex = decoded[1]
        assertEquals("Alex", alex.canonicalName)
        assertEquals(21, alex.cadenceDays)
        assertTrue(alex.id.isNotBlank())
        assertTrue(alex.aliases.isEmpty())

        // Round-trip encode/decode preserves cadenceDays
        val reEncoded = PeopleJsonCodec.encodePretty(decoded)
        val roundTrip = PeopleJsonCodec.decodeWithDefaults(reEncoded).getOrThrow()
        assertEquals(null, roundTrip[0].cadenceDays)
        assertEquals(21, roundTrip[1].cadenceDays)
    }

    @Test
    fun parsesNewQueryParametersAndPreservesOriginal17Columns() {
        val parsed = QueryParamParser.parse(
            uriParams = mapOf(
                "older_than_days" to "21",
                "use_person_cadence" to "true",
                "min_call_duration_sec" to "45"
            ),
            selection = null,
            selectionArgs = null,
            allowedKeys = QueryParamParser.STALE_CONTACTS_KEYS
        )
        assertNull(parsed.error)
        val staleQuery = QueryParamParser.toStaleContactsQuery(parsed.params, AppSettings())
        assertEquals(21, staleQuery.olderThanDays)
        assertTrue(staleQuery.usePersonCadence)
        assertEquals(45, staleQuery.minCallDurationSec)

        // Verify original 17 /last_contact columns remain strictly unchanged in name & order
        assertArrayEquals(
            arrayOf(
                "found",
                "contact_query",
                "matched_title",
                "source",
                "protocol",
                "direction",
                "last_ts_sec",
                "last_ts_ms",
                "elapsed_seconds",
                "days_int",
                "elapsed_human",
                "room_id",
                "phone_number",
                "duration_sec",
                "direction_search_exhausted",
                "error",
                "breakdown_json"
            ),
            ReachOutProvider.LAST_CONTACT_COLUMNS
        )
    }

    @Test
    fun mapsFriendlyProtocolLabels() {
        assertEquals("Google Messages (RCS)", ProtocolLabels.friendlyLabel("gmessages-rcs"))
        assertEquals("Google Messages (SMS)", ProtocolLabels.friendlyLabel("gmessages-sms"))
        assertEquals("Instagram", ProtocolLabels.friendlyLabel("instagramgo"))
        assertEquals("WhatsApp", ProtocolLabels.friendlyLabel("whatsapp"))
        assertEquals("SMS", ProtocolLabels.friendlyLabel("sms"))
        assertEquals("Phone Call", ProtocolLabels.friendlyLabel("call_log"))
    }
}
