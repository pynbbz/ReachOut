package com.pynbbz.reachout.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pynbbz.reachout.domain.AppSettings
import com.pynbbz.reachout.domain.Normalizers
import com.pynbbz.reachout.domain.PeopleJsonCodec
import com.pynbbz.reachout.domain.PersonRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.UUID

private val Context.reachOutDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "reach_out_bridge_store"
)

class LocalDataStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val peopleKey = stringPreferencesKey("people_records_json")
    private val settingsKey = stringPreferencesKey("app_settings_json")

    val peopleFlow: Flow<List<PersonRecord>> = context.reachOutDataStore.data.map { prefs ->
        decodePeople(prefs[peopleKey])
    }

    val settingsFlow: Flow<AppSettings> = context.reachOutDataStore.data.map { prefs ->
        decodeSettings(prefs[settingsKey])
    }

    suspend fun getPeopleSnapshot(): List<PersonRecord> = peopleFlow.first()

    suspend fun getSettingsSnapshot(): AppSettings {
        val current = settingsFlow.first()
        if (current.broadcastToken.isNotBlank()) return current
        val initialized = current.copy(broadcastToken = generateRandomToken())
        updateSettings { initialized }
        return initialized
    }

    suspend fun upsertPerson(record: PersonRecord): Result<PersonRecord> {
        val trimmedName = record.canonicalName.trim()
        if (trimmedName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Canonical name cannot be empty"))
        }

        val cleaned = record.copy(
            id = record.id.ifBlank { UUID.randomUUID().toString() },
            canonicalName = trimmedName,
            aliases = record.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            phones = record.phones.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            excludedRoomIds = record.excludedRoomIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            cadenceDays = record.cadenceDays?.takeIf { it > 0 }
        )

        var error: Throwable? = null
        context.reachOutDataStore.edit { prefs ->
            val list = decodePeople(prefs[peopleKey]).toMutableList()
            val duplicate = list.firstOrNull {
                it.id != cleaned.id &&
                    it.canonicalName.equals(cleaned.canonicalName, ignoreCase = true)
            }
            if (duplicate != null) {
                error = IllegalArgumentException(
                    "A person named '${duplicate.canonicalName}' already exists"
                )
                return@edit
            }
            val existingIdx = list.indexOfFirst { it.id == cleaned.id }
            if (existingIdx >= 0) {
                list[existingIdx] = cleaned
            } else {
                list.add(cleaned)
            }
            list.sortBy { it.canonicalName.lowercase() }
            prefs[peopleKey] = json.encodeToString(list)
        }

        return error?.let { Result.failure(it) } ?: Result.success(cleaned)
    }

    suspend fun deletePerson(personId: String) {
        context.reachOutDataStore.edit { prefs ->
            val list = decodePeople(prefs[peopleKey]).filterNot { it.id == personId }
            prefs[peopleKey] = json.encodeToString(list)
        }
    }

    suspend fun exportPeopleJson(): String {
        return PeopleJsonCodec.encodePretty(getPeopleSnapshot())
    }

    /**
     * Imports people records from JSON safely, merging case-insensitively by canonicalName
     * and applying defaults for any omitted fields (e.g. legacy exports without cadenceDays).
     */
    suspend fun importPeopleJson(rawJson: String): Result<Int> {
        val decoded = PeopleJsonCodec.decodeWithDefaults(rawJson)
        val incoming = decoded.getOrElse { return Result.failure(it) }

        var importedCount = 0
        context.reachOutDataStore.edit { prefs ->
            val list = decodePeople(prefs[peopleKey]).toMutableList()
            for (item in incoming) {
                val existingIdx = list.indexOfFirst {
                    it.canonicalName.equals(item.canonicalName, ignoreCase = true)
                }
                if (existingIdx >= 0) {
                    val prev = list[existingIdx]
                    list[existingIdx] = item.copy(id = prev.id)
                } else {
                    list.add(item)
                }
                importedCount++
            }
            list.sortBy { it.canonicalName.lowercase() }
            prefs[peopleKey] = json.encodeToString(list)
        }
        return Result.success(importedCount)
    }

    /**
     * Adds [roomId] to the excludedRoomIds list of the matching saved person
     * (by [personId] or by [fallbackName]), creating a new record if none exists.
     */
    suspend fun addExcludedRoomId(
        roomId: String,
        personId: String?,
        fallbackName: String
    ): Result<PersonRecord> {
        val cleanRoomId = roomId.trim()
        if (cleanRoomId.isEmpty()) {
            return Result.failure(IllegalArgumentException("Room ID cannot be empty"))
        }

        val currentList = getPeopleSnapshot()
        val existing = currentList.firstOrNull { it.id == personId }
            ?: currentList.firstOrNull { Normalizers.personMatchesQuery(it, fallbackName) }

        val updated = if (existing != null) {
            existing.copy(
                excludedRoomIds = (existing.excludedRoomIds + cleanRoomId).distinct()
            )
        } else {
            val name = fallbackName.trim().ifEmpty { "Excluded Chat" }
            PersonRecord(
                canonicalName = name,
                excludedRoomIds = listOf(cleanRoomId)
            )
        }
        return upsertPerson(updated)
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        var result = AppSettings()
        context.reachOutDataStore.edit { prefs ->
            val current = decodeSettings(prefs[settingsKey])
            val ensured = if (current.broadcastToken.isBlank()) {
                current.copy(broadcastToken = generateRandomToken())
            } else {
                current
            }
            val next = transform(ensured)
            result = next
            prefs[settingsKey] = json.encodeToString(next)
        }
        return result
    }

    suspend fun regenerateBroadcastToken(): AppSettings {
        val newToken = generateRandomToken()
        return updateSettings { it.copy(broadcastToken = newToken) }
    }

    private fun decodePeople(raw: String?): List<PersonRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<PersonRecord>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun decodeSettings(raw: String?): AppSettings {
        if (raw.isNullOrBlank()) return AppSettings()
        return runCatching { json.decodeFromString<AppSettings>(raw) }
            .getOrDefault(AppSettings())
    }

    companion object {
        fun generateRandomToken(byteLength: Int = 16): String {
            val bytes = ByteArray(byteLength)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
