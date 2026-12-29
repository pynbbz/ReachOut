package com.pynbbz.reachout.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.provider.ContactsContract
import com.pynbbz.reachout.domain.Normalizers

data class ContactExpansionResult(
    val phones: List<String> = emptyList(),
    val normalizedPhones: Set<String> = emptySet(),
    val nicknames: List<String> = emptyList(),
    val error: String = ""
)

class ContactsAdapter(private val context: Context) {

    fun expandContactIdentifiers(normalizedNameTokens: Set<String>): ContactExpansionResult {
        if (normalizedNameTokens.isEmpty()) return ContactExpansionResult()
        if (!PermissionChecker.isGranted(context, PermissionChecker.PERMISSION_CONTACTS)) {
            return ContactExpansionResult()
        }

        val phones = LinkedHashSet<String>()
        val normalizedPhones = LinkedHashSet<String>()
        val nicknames = LinkedHashSet<String>()
        val errors = mutableListOf<String>()

        // 1. Gather all phone numbers for matching contact display names
        try {
            val phoneProjection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                phoneProjection,
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (!Normalizers.matchesAnyToken(displayName, normalizedNameTokens)) continue

                    val rawNumber = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    val norm = Normalizers.normalizePhone(rawNumber)
                    if (norm.isNotEmpty()) {
                        phones.add(rawNumber)
                        normalizedPhones.add(norm)
                    }
                }
            }
        } catch (e: SecurityException) {
            errors.add("Contacts phone SecurityException: ${e.message}")
        } catch (e: IllegalArgumentException) {
            errors.add("Contacts phone IllegalArgumentException: ${e.message}")
        } catch (e: SQLiteException) {
            errors.add("Contacts phone SQLiteException: ${e.message}")
        }

        // 2. Gather nicknames as extra Beeper matching tokens
        try {
            val nickProjection = arrayOf(
                ContactsContract.Data.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Nickname.NAME
            )
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                nickProjection,
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE),
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.Data.DISPLAY_NAME)
                val nickIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Nickname.NAME)
                while (cursor.moveToNext()) {
                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val nickname = if (nickIdx >= 0) cursor.getString(nickIdx)?.trim().orEmpty() else ""
                    if (nickname.isEmpty()) continue

                    if (Normalizers.matchesAnyToken(displayName, normalizedNameTokens) ||
                        Normalizers.matchesAnyToken(nickname, normalizedNameTokens)
                    ) {
                        nicknames.add(nickname)
                        if (!displayName.isNullOrBlank()) {
                            nicknames.add(displayName.trim())
                        }
                    }
                }
            }
        } catch (e: SecurityException) {
            errors.add("Contacts nickname SecurityException: ${e.message}")
        } catch (e: IllegalArgumentException) {
            errors.add("Contacts nickname IllegalArgumentException: ${e.message}")
        } catch (e: SQLiteException) {
            errors.add("Contacts nickname SQLiteException: ${e.message}")
        }

        return ContactExpansionResult(
            phones = phones.toList(),
            normalizedPhones = normalizedPhones,
            nicknames = nicknames.toList(),
            error = errors.joinToString("; ")
        )
    }
}
