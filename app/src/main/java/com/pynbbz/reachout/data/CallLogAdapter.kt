package com.pynbbz.reachout.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.provider.CallLog
import com.pynbbz.reachout.domain.CallLogRules
import com.pynbbz.reachout.domain.InteractionEvent
import com.pynbbz.reachout.domain.InteractionSource
import com.pynbbz.reachout.domain.Normalizers
import com.pynbbz.reachout.domain.TimestampParser

data class AdapterQueryResult(
    val events: List<InteractionEvent> = emptyList(),
    val error: String = ""
)

class CallLogAdapter(private val context: Context) {

    fun queryCalls(
        normalizedPhones: Set<String>,
        normalizedNameTokens: Set<String>,
        connectedCallsOnly: Boolean,
        includeMissed: Boolean,
        minCallDurationSec: Int = 0
    ): AdapterQueryResult {
        if (!PermissionChecker.isGranted(context, PermissionChecker.PERMISSION_CALL_LOG)) {
            return AdapterQueryResult()
        }
        if (normalizedPhones.isEmpty() && normalizedNameTokens.isEmpty()) {
            return AdapterQueryResult()
        }

        // Only fall back to CACHED_NAME when zero phone numbers were supplied or resolved.
        val useCachedNameFallback = normalizedPhones.isEmpty()

        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.DATE,
            CallLog.Calls.TYPE,
            CallLog.Calls.DURATION
        )

        return try {
            val events = mutableListOf<InteractionEvent>()
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)

                while (cursor.moveToNext()) {
                    val rawNumber = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    val cachedName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""

                    val matched = if (!useCachedNameFallback) {
                        val normNum = Normalizers.normalizePhone(rawNumber)
                        normNum.isNotEmpty() && normNum in normalizedPhones
                    } else {
                        Normalizers.matchesAnyToken(cachedName, normalizedNameTokens)
                    }
                    if (!matched) continue

                    val callType = if (typeIdx >= 0) cursor.getInt(typeIdx) else -1
                    val durationSec = if (durIdx >= 0) cursor.getLong(durIdx).coerceAtLeast(0L) else 0L

                    if (!CallLogRules.shouldIncludeCall(
                            callType = callType,
                            durationSec = durationSec,
                            connectedCallsOnly = connectedCallsOnly,
                            includeMissed = includeMissed,
                            minCallDurationSec = minCallDurationSec
                        )
                    ) {
                        continue
                    }

                    val tsMs = TimestampParser.parseTimestampToMillis(cursor, dateIdx) ?: continue

                    events.add(
                        InteractionEvent(
                            source = InteractionSource.CALL_LOG,
                            protocol = "call",
                            direction = CallLogRules.directionForType(callType),
                            matchedTitle = cachedName.ifEmpty { rawNumber },
                            phoneNumber = rawNumber,
                            timestampMs = tsMs,
                            durationSec = durationSec
                        )
                    )
                }
            }
            AdapterQueryResult(events = events)
        } catch (e: SecurityException) {
            AdapterQueryResult(error = "CallLog SecurityException: ${e.message}")
        } catch (e: IllegalArgumentException) {
            AdapterQueryResult(error = "CallLog IllegalArgumentException: ${e.message}")
        } catch (e: SQLiteException) {
            AdapterQueryResult(error = "CallLog SQLiteException: ${e.message}")
        }
    }
}
