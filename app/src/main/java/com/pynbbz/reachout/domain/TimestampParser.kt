package com.pynbbz.reachout.domain

import android.database.Cursor
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.roundToLong

object TimestampParser {

    const val MIN_UNIX_SECONDS = 1_000_000_000L
    const val MAX_UNIX_SECONDS = 999_999_999_999L
    const val MIN_UNIX_MILLIS = 1_000_000_000_000L

    /**
     * Parses a timestamp from a [Cursor] cell into Unix epoch milliseconds.
     * - Handles Long, Int, Double, and String cursor values.
     * - Numeric values > 1_000_000_000_000L are treated as Unix milliseconds.
     * - Numeric values in [1_000_000_000L, 999_999_999_999L] are treated as Unix seconds (* 1000).
     * - ISO-8601 strings are parsed with Instant.parse() / OffsetDateTime.parse().
     * - Missing, zero, negative, or unparseable values return null.
     */
    fun parseTimestampToMillis(cursor: Cursor, colIndex: Int): Long? {
        if (colIndex < 0 || colIndex >= cursor.columnCount) return null
        if (cursor.isNull(colIndex)) return null

        return when (cursor.getType(colIndex)) {
            Cursor.FIELD_TYPE_NULL, Cursor.FIELD_TYPE_BLOB -> null
            Cursor.FIELD_TYPE_INTEGER -> normalizeNumericLong(cursor.getLong(colIndex))
            Cursor.FIELD_TYPE_FLOAT -> normalizeNumericDouble(cursor.getDouble(colIndex))
            Cursor.FIELD_TYPE_STRING -> parseTimestampString(cursor.getString(colIndex))
            else -> {
                // Defensive fallback for custom Cursor implementations
                val str = runCatching { cursor.getString(colIndex) }.getOrNull()
                if (str != null) {
                    parseTimestampString(str)
                } else {
                    runCatching { cursor.getLong(colIndex) }.getOrNull()
                        ?.let(::normalizeNumericLong)
                }
            }
        }
    }

    fun parseTimestampString(raw: String?): Long? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        // Try integer string first
        trimmed.toLongOrNull()?.let { return normalizeNumericLong(it) }

        // Try floating-point numeric string
        trimmed.toDoubleOrNull()?.let { return normalizeNumericDouble(it) }

        // Try ISO-8601 Instant (e.g. 2025-02-01T12:34:56Z)
        runCatching { Instant.parse(trimmed).toEpochMilli() }
            .getOrNull()
            ?.takeIf { it > 0L }
            ?.let { return it }

        // Try ISO-8601 OffsetDateTime (e.g. 2025-02-01T12:34:56+02:00)
        runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
            .getOrNull()
            ?.takeIf { it > 0L }
            ?.let { return it }

        return null
    }

    fun normalizeNumericLong(value: Long): Long? = when {
        value <= 0L -> null
        value > MIN_UNIX_MILLIS -> value
        value == MIN_UNIX_MILLIS -> value
        value in MIN_UNIX_SECONDS..MAX_UNIX_SECONDS -> value * 1000L
        else -> null
    }

    fun normalizeNumericDouble(value: Double): Long? {
        if (!value.isFinite() || value <= 0.0) return null
        return when {
            value >= MIN_UNIX_MILLIS.toDouble() -> value.roundToLong()
            value >= MIN_UNIX_SECONDS.toDouble() && value <= MAX_UNIX_SECONDS.toDouble() ->
                (value * 1000.0).roundToLong()
            else -> null
        }
    }

    /**
     * Produces a privacy-safe description of a sample timestamp's format/magnitude
     * for the Schema Inspector (never exposes message text).
     */
    fun describeTimestampFormat(cursor: Cursor, colIndex: Int): String {
        if (colIndex < 0 || colIndex >= cursor.columnCount || cursor.isNull(colIndex)) {
            return "null/missing"
        }
        return when (cursor.getType(colIndex)) {
            Cursor.FIELD_TYPE_INTEGER -> {
                val v = cursor.getLong(colIndex)
                when {
                    v <= 0L -> "integer(<=0)"
                    v >= MIN_UNIX_MILLIS -> "integer(unix_ms, ${v.toString().length} digits)"
                    v in MIN_UNIX_SECONDS..MAX_UNIX_SECONDS -> "integer(unix_sec, ${v.toString().length} digits)"
                    else -> "integer(other, ${v.toString().length} digits)"
                }
            }
            Cursor.FIELD_TYPE_FLOAT -> {
                val v = cursor.getDouble(colIndex)
                when {
                    !v.isFinite() || v <= 0.0 -> "float(invalid)"
                    v >= MIN_UNIX_MILLIS.toDouble() -> "float(unix_ms)"
                    v >= MIN_UNIX_SECONDS.toDouble() && v <= MAX_UNIX_SECONDS.toDouble() -> "float(unix_sec)"
                    else -> "float(other)"
                }
            }
            Cursor.FIELD_TYPE_STRING -> {
                val s = cursor.getString(colIndex)?.trim().orEmpty()
                when {
                    s.isEmpty() -> "string(empty)"
                    s.toLongOrNull() != null -> {
                        val v = s.toLong()
                        if (v >= MIN_UNIX_MILLIS) "string(unix_ms)" else if (v in MIN_UNIX_SECONDS..MAX_UNIX_SECONDS) "string(unix_sec)" else "string(numeric_other)"
                    }
                    runCatching { Instant.parse(s) }.isSuccess -> "string(iso8601_instant)"
                    runCatching { OffsetDateTime.parse(s) }.isSuccess -> "string(iso8601_offset)"
                    else -> "string(unrecognized)"
                }
            }
            Cursor.FIELD_TYPE_BLOB -> "blob"
            else -> "unknown"
        }
    }
}
