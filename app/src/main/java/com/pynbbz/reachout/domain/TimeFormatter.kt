package com.pynbbz.reachout.domain

import kotlin.math.max

object TimeFormatter {

    const val SECONDS_PER_MINUTE = 60L
    const val SECONDS_PER_HOUR = 3_600L
    const val SECONDS_PER_DAY = 86_400L

    fun computeElapsedSeconds(latestMillis: Long, nowMillis: Long): Long {
        return max(0L, (nowMillis - latestMillis) / 1000L)
    }

    fun computeDaysInt(elapsedSeconds: Long): Int {
        return (max(0L, elapsedSeconds) / SECONDS_PER_DAY).toInt()
    }

    fun formatElapsedHuman(elapsedSeconds: Long): String {
        val safe = max(0L, elapsedSeconds)
        if (safe < SECONDS_PER_MINUTE) {
            return "just now"
        }
        val days = safe / SECONDS_PER_DAY
        val hours = (safe % SECONDS_PER_DAY) / SECONDS_PER_HOUR
        val minutes = (safe % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE

        return when {
            safe < SECONDS_PER_HOUR -> "${minutes}m ago"
            safe < SECONDS_PER_DAY -> "${hours}h ${minutes}m ago"
            else -> "${days}d ${hours}h ${minutes}m ago"
        }
    }
}
