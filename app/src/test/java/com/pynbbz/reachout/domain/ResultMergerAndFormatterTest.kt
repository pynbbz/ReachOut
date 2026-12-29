package com.pynbbz.reachout.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultMergerAndFormatterTest {

    @Test
    fun formatsElapsedHumanAndDaysIntAccurately() {
        assertEquals("just now", TimeFormatter.formatElapsedHuman(0))
        assertEquals("just now", TimeFormatter.formatElapsedHuman(59))
        assertEquals("1m ago", TimeFormatter.formatElapsedHuman(60))
        assertEquals("45m ago", TimeFormatter.formatElapsedHuman(45 * 60 + 20))
        assertEquals("1h 0m ago", TimeFormatter.formatElapsedHuman(3_600))
        assertEquals("5h 12m ago", TimeFormatter.formatElapsedHuman(5 * 3_600 + 12 * 60))
        assertEquals("1d 0h 0m ago", TimeFormatter.formatElapsedHuman(86_400))
        assertEquals("3d 4h 12m ago", TimeFormatter.formatElapsedHuman(3 * 86_400 + 4 * 3_600 + 12 * 60))

        assertEquals(0, TimeFormatter.computeDaysInt(86_399))
        assertEquals(1, TimeFormatter.computeDaysInt(86_400))
        assertEquals(14, TimeFormatter.computeDaysInt(14 * 86_400 + 3_600))

        // Future timestamp clamps to 0
        assertEquals(0L, TimeFormatter.computeElapsedSeconds(latestMillis = 20_000L, nowMillis = 10_000L))
    }

    @Test
    fun mergesCandidatesFiltersDirectionAndBreaksSameSecondTiesDeterministically() {
        val nowMs = 1_740_000_000_000L
        val sameSecondBase = nowMs - 3_600_000L // 1 hour ago

        val smsEvent = InteractionEvent(
            source = InteractionSource.SMS,
            protocol = "sms",
            direction = Direction.OUT,
            matchedTitle = "Sam",
            phoneNumber = "+14155550100",
            timestampMs = sameSecondBase + 900L // Higher ms within same second
        )
        val callEvent = InteractionEvent(
            source = InteractionSource.CALL_LOG,
            protocol = "call",
            direction = Direction.OUT,
            matchedTitle = "Sam",
            phoneNumber = "+14155550100",
            timestampMs = sameSecondBase + 500L,
            durationSec = 120L
        )
        val beeperEvent = InteractionEvent(
            source = InteractionSource.BEEPER,
            protocol = "whatsapp",
            direction = Direction.OUT,
            matchedTitle = "Sam",
            roomId = "!wa-sam:beeper.local",
            timestampMs = sameSecondBase + 100L // Lower ms, same second -> beeper still wins tie-break!
        )
        val incomingTelegram = InteractionEvent(
            source = InteractionSource.BEEPER,
            protocol = "telegram",
            direction = Direction.IN,
            matchedTitle = "Sam",
            roomId = "!tg-sam:beeper.local",
            timestampMs = nowMs - 600_000L // 10 minutes ago (newer, but IN)
        )

        // Direction ANY -> incomingTelegram (10m ago) wins
        val anyResult = ResultMerger.merge(
            contactQuery = "Sam",
            candidates = listOf(smsEvent, callEvent, beeperEvent, incomingTelegram),
            directionFilter = Direction.ANY,
            nowMillis = nowMs
        )
        assertTrue(anyResult.found)
        assertEquals(InteractionSource.BEEPER, anyResult.source)
        assertEquals("telegram", anyResult.protocol)
        assertEquals(Direction.IN, anyResult.direction)
        assertEquals("10m ago", anyResult.elapsedHuman)

        // Direction OUT -> same-second tie-break: beeper > call_log > sms
        val outResult = ResultMerger.merge(
            contactQuery = "Sam",
            candidates = listOf(smsEvent, callEvent, beeperEvent, incomingTelegram),
            directionFilter = Direction.OUT,
            nowMillis = nowMs
        )
        assertTrue(outResult.found)
        assertEquals(InteractionSource.BEEPER, outResult.source)
        assertEquals("whatsapp", outResult.protocol)
        assertEquals("!wa-sam:beeper.local", outResult.roomId)

        // Verify breakdown_json contains 3 distinct channels (whatsapp, call, sms)
        val breakdown = Json.decodeFromString<List<BreakdownEntry>>(outResult.breakdownJson)
        assertEquals(3, breakdown.size)
        assertEquals(listOf("whatsapp", "call", "sms"), breakdown.map { it.protocol })
        assertEquals(120L, breakdown[1].durationSec)

        // Tie-break between call_log and sms in same second -> call_log wins
        val callVsSms = ResultMerger.merge(
            contactQuery = "Sam",
            candidates = listOf(smsEvent, callEvent),
            directionFilter = Direction.OUT,
            nowMillis = nowMs
        )
        assertEquals(InteractionSource.CALL_LOG, callVsSms.source)
    }

    @Test
    fun returnsEmptyResultWhenNoCandidatesMatchDirection() {
        val outOnly = InteractionEvent(
            source = InteractionSource.SMS,
            protocol = "sms",
            direction = Direction.OUT,
            matchedTitle = "Sam",
            timestampMs = 1_740_000_000_000L
        )
        val result = ResultMerger.merge(
            contactQuery = "Sam",
            candidates = listOf(outOnly),
            directionFilter = Direction.IN,
            nowMillis = 1_740_000_100_000L,
            directionSearchExhausted = true
        )
        assertFalse(result.found)
        assertEquals(InteractionSource.NONE, result.source)
        assertTrue(result.directionSearchExhausted)
        assertEquals("[]", result.breakdownJson)
    }
}
