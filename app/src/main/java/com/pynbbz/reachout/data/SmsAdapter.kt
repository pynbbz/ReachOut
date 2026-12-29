package com.pynbbz.reachout.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.provider.Telephony
import com.pynbbz.reachout.domain.Direction
import com.pynbbz.reachout.domain.InteractionEvent
import com.pynbbz.reachout.domain.InteractionSource
import com.pynbbz.reachout.domain.Normalizers
import com.pynbbz.reachout.domain.TimestampParser

class SmsAdapter(private val context: Context) {

    fun querySms(
        normalizedPhones: Set<String>,
        fallbackDisplayTitle: String
    ): AdapterQueryResult {
        if (normalizedPhones.isEmpty()) return AdapterQueryResult()
        if (!PermissionChecker.isGranted(context, PermissionChecker.PERMISSION_SMS)) {
            return AdapterQueryResult()
        }

        // PRIVACY: Strictly metadata-only projection. NEVER request Telephony.Sms.BODY.
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE
        )

        return try {
            val events = mutableListOf<InteractionEvent>()
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)

                while (cursor.moveToNext()) {
                    val rawAddress = if (addrIdx >= 0) cursor.getString(addrIdx)?.trim().orEmpty() else ""
                    val normAddr = Normalizers.normalizePhone(rawAddress)
                    if (normAddr.isEmpty() || normAddr !in normalizedPhones) continue

                    val smsType = if (typeIdx >= 0) cursor.getInt(typeIdx) else -1
                    val direction = when (smsType) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> Direction.IN
                        Telephony.Sms.MESSAGE_TYPE_SENT -> Direction.OUT
                        else -> continue
                    }

                    val tsMs = TimestampParser.parseTimestampToMillis(cursor, dateIdx) ?: continue

                    events.add(
                        InteractionEvent(
                            source = InteractionSource.SMS,
                            protocol = "sms",
                            direction = direction,
                            matchedTitle = fallbackDisplayTitle.ifEmpty { rawAddress },
                            phoneNumber = rawAddress,
                            timestampMs = tsMs
                        )
                    )
                }
            }
            AdapterQueryResult(events = events)
        } catch (e: SecurityException) {
            AdapterQueryResult(error = "SMS SecurityException: ${e.message}")
        } catch (e: IllegalArgumentException) {
            AdapterQueryResult(error = "SMS IllegalArgumentException: ${e.message}")
        } catch (e: SQLiteException) {
            AdapterQueryResult(error = "SMS SQLiteException: ${e.message}")
        }
    }
}
