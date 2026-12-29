package com.pynbbz.reachout.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimestampParserTest {

    @Test
    fun parsesUnixMillisecondsFromLongAndString() {
        val cursor = FakeCursor(
            columns = arrayOf("ts_long", "ts_str"),
            rows = listOf(arrayOf(1_735_430_000_123L, "1735430000456"))
        )
        cursor.moveToFirst()

        assertEquals(1_735_430_000_123L, TimestampParser.parseTimestampToMillis(cursor, 0))
        assertEquals(1_735_430_000_456L, TimestampParser.parseTimestampToMillis(cursor, 1))
    }

    @Test
    fun parsesUnixSecondsFromIntLongDoubleAndString() {
        val cursor = FakeCursor(
            columns = arrayOf("ts_int", "ts_long", "ts_double", "ts_str"),
            rows = listOf(arrayOf(1_700_000_000, 1_735_000_000L, 1_735_000_000.5, "1735000001"))
        )
        cursor.moveToFirst()

        assertEquals(1_700_000_000_000L, TimestampParser.parseTimestampToMillis(cursor, 0))
        assertEquals(1_735_000_000_000L, TimestampParser.parseTimestampToMillis(cursor, 1))
        assertEquals(1_735_000_000_500L, TimestampParser.parseTimestampToMillis(cursor, 2))
        assertEquals(1_735_000_001_000L, TimestampParser.parseTimestampToMillis(cursor, 3))
    }

    @Test
    fun parsesIso8601InstantAndOffsetDateTime() {
        val cursor = FakeCursor(
            columns = arrayOf("iso_z", "iso_offset"),
            rows = listOf(arrayOf("2025-01-15T12:00:00Z", "2025-01-15T14:00:00+02:00"))
        )
        cursor.moveToFirst()

        val expected = 1_736_942_400_000L
        assertEquals(expected, TimestampParser.parseTimestampToMillis(cursor, 0))
        assertEquals(expected, TimestampParser.parseTimestampToMillis(cursor, 1))
    }

    @Test
    fun returnsNullForMissingZeroNegativeOrInvalidValues() {
        val cursor = FakeCursor(
            columns = arrayOf("null_col", "zero_col", "neg_col", "small_col", "bad_str", "blob_col"),
            rows = listOf(arrayOf(null, 0L, -1_700_000_000L, 12345L, "not-a-timestamp", byteArrayOf(1, 2)))
        )
        cursor.moveToFirst()

        assertNull(TimestampParser.parseTimestampToMillis(cursor, -1))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 0))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 1))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 2))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 3))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 4))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 5))
        assertNull(TimestampParser.parseTimestampToMillis(cursor, 99))
    }
}
