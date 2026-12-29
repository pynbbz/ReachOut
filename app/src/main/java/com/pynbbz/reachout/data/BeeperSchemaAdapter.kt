package com.pynbbz.reachout.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import com.pynbbz.reachout.domain.BeeperChatSummary
import com.pynbbz.reachout.domain.Direction
import com.pynbbz.reachout.domain.InteractionEvent
import com.pynbbz.reachout.domain.InteractionSource
import com.pynbbz.reachout.domain.Normalizers
import com.pynbbz.reachout.domain.SchemaEndpointReport
import com.pynbbz.reachout.domain.TimestampParser
import java.util.Locale

data class BeeperChatsSnapshot(
    val chats: List<BeeperChatSummary>,
    val oneToOneColumnPresent: Boolean,
    val observedLimitUsed: Int,
    val warnings: List<String> = emptyList(),
    val error: String = "",
    val fetchedAtMs: Long = System.currentTimeMillis()
)

data class BeeperLookupResult(
    val events: List<InteractionEvent>,
    val matchedRooms: List<BeeperChatSummary>,
    val directionSearchExhausted: Boolean,
    val warnings: List<String>,
    val error: String
)

/**
 * Isolates all read-only access to the experimental Beeper Android provider
 * (`content://com.beeper.api`).
 *
 * PRIVACY CONTRACT:
 * - Strictly read-only (only `ContentResolver.query`, never insert/update/delete).
 * - Never reads, copies, logs, or returns message body/text/snippet columns.
 * - Closes every Cursor with `.use {}`.
 */
class BeeperSchemaAdapter(
    private val context: Context,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val AUTHORITY = "com.beeper.api"
        const val BASE_URI = "content://$AUTHORITY"
        const val CHATS_PATH = "$BASE_URI/chats"
        const val MESSAGES_PATH = "$BASE_URI/messages"

        const val CHAT_LIMIT_PRIMARY = 500
        const val CHAT_LIMIT_FALLBACK = 100
        const val MESSAGE_LIMIT_INITIAL = 25
        const val MESSAGE_LIMIT_EXPANDED = 100
        const val CACHE_TTL_MS = 15_000L

        // Candidate column names: exact first, then case-insensitive fallback candidates.
        val CHAT_ROOM_ID_CANDIDATES = listOf(
            "roomId", "room_id", "chat_id", "chatId", "id", "_id"
        )
        val CHAT_TITLE_CANDIDATES = listOf(
            "title", "display_name", "displayName", "chat_title", "chatTitle", "name"
        )
        val CHAT_PROTOCOL_CANDIDATES = listOf(
            "protocol", "network", "service", "bridge", "platform"
        )
        val CHAT_TIMESTAMP_CANDIDATES = listOf(
            "timestamp", "last_message_timestamp", "lastMessageTimestamp",
            "date", "updated_at", "updatedAt", "last_activity", "lastActivity"
        )
        val CHAT_SENDER_ENTITY_ID_CANDIDATES = listOf(
            "senderEntityId", "sender_entity_id", "sender_id", "senderId", "sender"
        )
        val CHAT_ONE_TO_ONE_CANDIDATES = listOf(
            "oneToOne", "one_to_one", "is_one_to_one", "isOneToOne",
            "is_direct", "isDirect", "direct"
        )

        val MSG_TIMESTAMP_CANDIDATES = listOf(
            "timestamp", "date", "created_at", "createdAt", "sent_at", "sentAt", "ts"
        )
        val MSG_IS_SENT_BY_ME_CANDIDATES = listOf(
            "isSentByMe", "is_sent_by_me", "sent_by_me", "sentByMe",
            "is_from_me", "isFromMe", "from_me", "fromMe",
            "is_outgoing", "isOutgoing", "outgoing"
        )
        val MSG_SENDER_ENTITY_ID_CANDIDATES = listOf(
            "senderEntityId", "sender_entity_id", "sender_id", "senderId", "sender"
        )
        val MSG_ROOM_ID_CANDIDATES = listOf(
            "roomId", "room_id", "chat_id", "chatId"
        )

        fun resolveColumnIndex(columnNames: Array<String>, candidates: List<String>): Int {
            // 1. Exact case-sensitive match in candidate priority order
            for (candidate in candidates) {
                val exactIdx = columnNames.indexOf(candidate)
                if (exactIdx >= 0) return exactIdx
            }
            // 2. Case-insensitive fallback in candidate priority order
            for (candidate in candidates) {
                val ciIdx = columnNames.indexOfFirst { it.equals(candidate, ignoreCase = true) }
                if (ciIdx >= 0) return ciIdx
            }
            return -1
        }

        fun readSafeBoolean(cursor: Cursor, colIndex: Int): Boolean? {
            if (colIndex < 0 || colIndex >= cursor.columnCount || cursor.isNull(colIndex)) {
                return null
            }
            return when (cursor.getType(colIndex)) {
                Cursor.FIELD_TYPE_INTEGER -> when (cursor.getLong(colIndex)) {
                    1L -> true
                    0L -> false
                    else -> null
                }
                Cursor.FIELD_TYPE_STRING -> when (cursor.getString(colIndex)?.trim()?.lowercase(Locale.ROOT)) {
                    "1", "true" -> true
                    "0", "false" -> false
                    else -> null
                }
                Cursor.FIELD_TYPE_FLOAT -> when (cursor.getDouble(colIndex)) {
                    1.0 -> true
                    0.0 -> false
                    else -> null
                }
                else -> null
            }
        }

        fun readSafeString(cursor: Cursor, colIndex: Int): String? {
            if (colIndex < 0 || colIndex >= cursor.columnCount || cursor.isNull(colIndex)) {
                return null
            }
            return when (cursor.getType(colIndex)) {
                Cursor.FIELD_TYPE_STRING -> cursor.getString(colIndex)
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(colIndex).toString()
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(colIndex).toString()
                else -> null
            }
        }

        fun cursorTypeName(type: Int): String = when (type) {
            Cursor.FIELD_TYPE_NULL -> "null"
            Cursor.FIELD_TYPE_INTEGER -> "integer"
            Cursor.FIELD_TYPE_FLOAT -> "float"
            Cursor.FIELD_TYPE_STRING -> "string"
            Cursor.FIELD_TYPE_BLOB -> "blob"
            else -> "unknown($type)"
        }
    }

    private val cacheLock = Any()
    @Volatile
    private var cachedChats: BeeperChatsSnapshot? = null

    fun invalidateCache() {
        synchronized(cacheLock) {
            cachedChats = null
        }
    }

    fun fetchChats(noCache: Boolean = false): BeeperChatsSnapshot {
        if (!PermissionChecker.isGranted(context, PermissionChecker.PERMISSION_BEEPER_READ)) {
            return BeeperChatsSnapshot(
                chats = emptyList(),
                oneToOneColumnPresent = false,
                observedLimitUsed = 0,
                error = "Beeper READ_PERMISSION not granted"
            )
        }

        val now = clock()
        if (!noCache) {
            val cached = cachedChats
            if (cached != null && cached.error.isEmpty() && (now - cached.fetchedAtMs) < CACHE_TTL_MS) {
                return cached
            }
        }

        val primaryResult = queryChatsWithLimit(CHAT_LIMIT_PRIMARY)
        val finalResult = if (primaryResult.error.isNotEmpty() || primaryResult.chats.isEmpty() && primaryResult.observedLimitUsed == 0) {
            val fallback = queryChatsWithLimit(CHAT_LIMIT_FALLBACK)
            if (fallback.error.isEmpty()) {
                val extraWarning = if (primaryResult.error.isNotEmpty()) {
                    "Beeper /chats rejected limit=$CHAT_LIMIT_PRIMARY (${primaryResult.error}); fell back to limit=$CHAT_LIMIT_FALLBACK"
                } else {
                    "Beeper /chats fell back to limit=$CHAT_LIMIT_FALLBACK"
                }
                fallback.copy(warnings = (fallback.warnings + extraWarning).distinct())
            } else {
                // Return primary error if fallback also failed
                primaryResult
            }
        } else {
            primaryResult
        }

        if (finalResult.error.isEmpty()) {
            synchronized(cacheLock) {
                cachedChats = finalResult
            }
        }
        return finalResult
    }

    private fun queryChatsWithLimit(limit: Int): BeeperChatsSnapshot {
        val uri = Uri.parse("$CHATS_PATH?limit=$limit")
        return safeQuery(
            uri = uri,
            onError = { err ->
                BeeperChatsSnapshot(
                    chats = emptyList(),
                    oneToOneColumnPresent = false,
                    observedLimitUsed = 0,
                    error = err
                )
            }
        ) { cursor ->
            if (cursor == null) {
                return@safeQuery BeeperChatsSnapshot(
                    chats = emptyList(),
                    oneToOneColumnPresent = false,
                    observedLimitUsed = 0,
                    error = "Beeper /chats?limit=$limit returned null cursor"
                )
            }

            val cols = cursor.columnNames ?: emptyArray()
            val roomIdIdx = resolveColumnIndex(cols, CHAT_ROOM_ID_CANDIDATES)
            val titleIdx = resolveColumnIndex(cols, CHAT_TITLE_CANDIDATES)
            val protocolIdx = resolveColumnIndex(cols, CHAT_PROTOCOL_CANDIDATES)
            val tsIdx = resolveColumnIndex(cols, CHAT_TIMESTAMP_CANDIDATES)
            val senderIdx = resolveColumnIndex(cols, CHAT_SENDER_ENTITY_ID_CANDIDATES)
            val oneToOneIdx = resolveColumnIndex(cols, CHAT_ONE_TO_ONE_CANDIDATES)

            val warnings = mutableListOf<String>()
            val oneToOnePresent = oneToOneIdx >= 0
            if (!oneToOnePresent) {
                warnings.add(
                    "Beeper /chats schema missing oneToOne column; direct-chat filtering cannot be guaranteed without guessing"
                )
            }
            if (roomIdIdx < 0) {
                warnings.add("Beeper /chats schema missing roomId column")
            }
            if (titleIdx < 0) {
                warnings.add("Beeper /chats schema missing title column")
            }

            val list = mutableListOf<BeeperChatSummary>()
            while (cursor.moveToNext()) {
                val roomId = readSafeString(cursor, roomIdIdx)?.trim().orEmpty()
                val title = readSafeString(cursor, titleIdx)?.trim().orEmpty()
                if (roomId.isEmpty() && title.isEmpty()) continue

                val protocol = readSafeString(cursor, protocolIdx)?.trim().orEmpty()
                val tsMs = TimestampParser.parseTimestampToMillis(cursor, tsIdx)
                val senderId = readSafeString(cursor, senderIdx)?.trim()
                val oneToOne = if (oneToOnePresent) readSafeBoolean(cursor, oneToOneIdx) else null

                list.add(
                    BeeperChatSummary(
                        roomId = roomId,
                        title = title,
                        protocol = protocol,
                        timestampMs = tsMs,
                        senderEntityId = senderId,
                        oneToOne = oneToOne
                    )
                )
            }

            BeeperChatsSnapshot(
                chats = list,
                oneToOneColumnPresent = oneToOnePresent,
                observedLimitUsed = limit,
                warnings = warnings,
                fetchedAtMs = clock()
            )
        }
    }

    fun lookupMatchingRooms(
        normalizedNameTokens: Set<String>,
        excludedRoomIds: Set<String>,
        direction: Direction,
        includeGroups: Boolean,
        noCache: Boolean
    ): BeeperLookupResult {
        if (normalizedNameTokens.isEmpty()) {
            return BeeperLookupResult(
                events = emptyList(),
                matchedRooms = emptyList(),
                directionSearchExhausted = false,
                warnings = emptyList(),
                error = ""
            )
        }

        val snapshot = fetchChats(noCache = noCache)
        if (snapshot.error.isNotEmpty()) {
            return BeeperLookupResult(
                events = emptyList(),
                matchedRooms = emptyList(),
                directionSearchExhausted = false,
                warnings = snapshot.warnings,
                error = snapshot.error
            )
        }

        val warnings = snapshot.warnings.toMutableList()
        val errors = mutableListOf<String>()

        val matchedRooms = snapshot.chats.filter { chat ->
            if (chat.roomId.isNotEmpty() && chat.roomId in excludedRoomIds) {
                return@filter false
            }
            if (!includeGroups && snapshot.oneToOneColumnPresent) {
                // Only keep confirmed one-to-one rooms when the column exists
                if (chat.oneToOne != true) return@filter false
            }
            Normalizers.matchesAnyToken(chat.title, normalizedNameTokens)
        }

        // Collision warning if multiple distinct normalized chat titles matched
        val distinctTitles = matchedRooms
            .map { Normalizers.normalizeName(it.title) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (distinctTitles.size > 1) {
            warnings.add(
                "Name collision: matched ${distinctTitles.size} distinct chat titles (${matchedRooms.map { it.title }.distinct().joinToString(", ")}). Exclude unwanted rooms if needed."
            )
        }

        val events = mutableListOf<InteractionEvent>()
        var anyDirectionSearchExhausted = false

        // Inspect EVERY matching room across all protocols/networks
        for (room in matchedRooms) {
            if (room.roomId.isBlank()) {
                if (direction == Direction.ANY && room.timestampMs != null) {
                    events.add(
                        InteractionEvent(
                            source = InteractionSource.BEEPER,
                            protocol = room.protocol.ifBlank { "beeper" },
                            direction = Direction.UNKNOWN,
                            matchedTitle = room.title,
                            roomId = "",
                            timestampMs = room.timestampMs
                        )
                    )
                }
                continue
            }

            val roomResult = fetchLatestMatchingMessageForRoom(room, direction)
            if (roomResult.error.isNotEmpty()) {
                errors.add(roomResult.error)
            }
            warnings.addAll(roomResult.warnings)
            if (roomResult.directionSearchExhausted) {
                anyDirectionSearchExhausted = true
            }
            if (roomResult.event != null) {
                events.add(roomResult.event)
            } else if (direction == Direction.ANY && room.timestampMs != null) {
                // Fallback to chat-level timestamp when direction=any and message query returned no rows
                events.add(
                    InteractionEvent(
                        source = InteractionSource.BEEPER,
                        protocol = room.protocol.ifBlank { "beeper" },
                        direction = Direction.UNKNOWN,
                        matchedTitle = room.title,
                        roomId = room.roomId,
                        timestampMs = room.timestampMs
                    )
                )
            }
        }

        return BeeperLookupResult(
            events = events,
            matchedRooms = matchedRooms,
            directionSearchExhausted = anyDirectionSearchExhausted,
            warnings = warnings.distinct(),
            error = errors.distinct().joinToString("; ")
        )
    }

    private data class RoomMessageFetchResult(
        val event: InteractionEvent? = null,
        val directionSearchExhausted: Boolean = false,
        val warnings: List<String> = emptyList(),
        val error: String = ""
    )

    private fun fetchLatestMatchingMessageForRoom(
        room: BeeperChatSummary,
        directionFilter: Direction
    ): RoomMessageFetchResult {
        val batch1 = queryRoomMessages(room, MESSAGE_LIMIT_INITIAL)
        if (batch1.error.isNotEmpty()) {
            return RoomMessageFetchResult(error = batch1.error, warnings = batch1.warnings)
        }

        val best1 = pickNewestForDirection(batch1.events, directionFilter)
        if (best1 != null || directionFilter == Direction.ANY) {
            return RoomMessageFetchResult(event = best1, warnings = batch1.warnings)
        }

        // direction is OUT or IN and nothing matched in the first 25 messages:
        // try one larger batch (limit=100) if Beeper accepts it.
        val batch2 = queryRoomMessages(room, MESSAGE_LIMIT_EXPANDED)
        if (batch2.error.isNotEmpty()) {
            return RoomMessageFetchResult(
                event = null,
                directionSearchExhausted = true,
                warnings = (batch1.warnings + batch2.warnings + "Expanded message fetch (limit=$MESSAGE_LIMIT_EXPANDED) failed: ${batch2.error}").distinct()
            )
        }

        val best2 = pickNewestForDirection(batch2.events, directionFilter)
        return if (best2 != null) {
            RoomMessageFetchResult(event = best2, warnings = (batch1.warnings + batch2.warnings).distinct())
        } else {
            RoomMessageFetchResult(
                event = null,
                directionSearchExhausted = true,
                warnings = (batch1.warnings + batch2.warnings).distinct()
            )
        }
    }

    private data class MessageBatchResult(
        val events: List<InteractionEvent> = emptyList(),
        val rowCount: Int = 0,
        val warnings: List<String> = emptyList(),
        val error: String = ""
    )

    private fun queryRoomMessages(room: BeeperChatSummary, limit: Int): MessageBatchResult {
        val encodedRoomId = Uri.encode(room.roomId)
        val uri = Uri.parse("$MESSAGES_PATH?roomIds=$encodedRoomId&limit=$limit")

        return safeQuery(
            uri = uri,
            onError = { err -> MessageBatchResult(error = err) }
        ) { cursor ->
            if (cursor == null) {
                return@safeQuery MessageBatchResult(
                    error = "Beeper /messages returned null cursor for room ${room.roomId}"
                )
            }

            val cols = cursor.columnNames ?: emptyArray()
            val tsIdx = resolveColumnIndex(cols, MSG_TIMESTAMP_CANDIDATES)
            val sentByMeIdx = resolveColumnIndex(cols, MSG_IS_SENT_BY_ME_CANDIDATES)

            val warnings = mutableListOf<String>()
            if (tsIdx < 0) {
                warnings.add("Beeper /messages schema missing timestamp column")
            }
            if (sentByMeIdx < 0) {
                warnings.add("Beeper /messages schema missing isSentByMe column; direction reported as unknown")
            }

            val events = mutableListOf<InteractionEvent>()
            var rows = 0
            while (cursor.moveToNext()) {
                rows++
                // PRIVACY: Only read timestamp and isSentByMe metadata columns. NEVER read body/text.
                val tsMs = TimestampParser.parseTimestampToMillis(cursor, tsIdx) ?: continue
                val sentByMe = readSafeBoolean(cursor, sentByMeIdx)
                val dir = when (sentByMe) {
                    true -> Direction.OUT
                    false -> Direction.IN
                    null -> Direction.UNKNOWN
                }
                events.add(
                    InteractionEvent(
                        source = InteractionSource.BEEPER,
                        protocol = room.protocol.ifBlank { "beeper" },
                        direction = dir,
                        matchedTitle = room.title,
                        roomId = room.roomId,
                        timestampMs = tsMs
                    )
                )
            }

            MessageBatchResult(
                events = events,
                rowCount = rows,
                warnings = warnings
            )
        }
    }

    private fun pickNewestForDirection(
        events: List<InteractionEvent>,
        directionFilter: Direction
    ): InteractionEvent? {
        return events
            .filter { ev ->
                when (directionFilter) {
                    Direction.ANY -> true
                    Direction.OUT -> ev.direction == Direction.OUT
                    Direction.IN -> ev.direction == Direction.IN
                    Direction.UNKNOWN -> true
                }
            }
            .maxByOrNull { it.timestampMs }
    }

    /**
     * Runs the privacy-safe Schema Inspector against Beeper Android:
     * - Queries `/chats?limit=5` for columns, types, timestamp format, protocol values, and row counts.
     * - Probes `/chats?limit=500`, `/chats?limit=100`, and pagination (`offset=1`) to document limit behavior.
     * - Queries `/messages?roomIds=<firstRoom>&limit=5` for columns, types, timestamp format, and row counts.
     * Never reads or emits any message body or chat text content.
     */
    fun inspectSchema(): List<SchemaEndpointReport> {
        if (!PermissionChecker.isGranted(context, PermissionChecker.PERMISSION_BEEPER_READ)) {
            return listOf(
                SchemaEndpointReport(
                    endpoint = "$CHATS_PATH?limit=5",
                    rowCount = 0,
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "unavailable",
                    error = "Beeper READ_PERMISSION not granted"
                )
            )
        }

        val reports = mutableListOf<SchemaEndpointReport>()
        var firstRoomId: String? = null

        // 1. Inspect /chats?limit=5
        val chatsSampleUri = Uri.parse("$CHATS_PATH?limit=5")
        val chatsReport = safeQuery(
            uri = chatsSampleUri,
            onError = { err ->
                SchemaEndpointReport(
                    endpoint = chatsSampleUri.toString(),
                    rowCount = 0,
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "error",
                    error = err
                )
            }
        ) { cursor ->
            if (cursor == null) {
                return@safeQuery SchemaEndpointReport(
                    endpoint = chatsSampleUri.toString(),
                    rowCount = 0,
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "null_cursor",
                    error = "Provider returned null cursor"
                )
            }
            val cols = cursor.columnNames?.toList().orEmpty()
            val colArray = cols.toTypedArray()
            val roomIdIdx = resolveColumnIndex(colArray, CHAT_ROOM_ID_CANDIDATES)
            val protocolIdx = resolveColumnIndex(colArray, CHAT_PROTOCOL_CANDIDATES)
            val tsIdx = resolveColumnIndex(colArray, CHAT_TIMESTAMP_CANDIDATES)
            val oneToOneIdx = resolveColumnIndex(colArray, CHAT_ONE_TO_ONE_CANDIDATES)

            val types = LinkedHashMap<String, String>()
            cols.forEach { types[it] = "null" }
            val protocols = LinkedHashSet<String>()
            var sampleTsFormat = "none"
            var count = 0

            while (cursor.moveToNext()) {
                count++
                for (i in cols.indices) {
                    val t = cursor.getType(i)
                    if (t != Cursor.FIELD_TYPE_NULL && types[cols[i]] == "null") {
                        types[cols[i]] = cursorTypeName(t)
                    }
                }
                if (firstRoomId == null && roomIdIdx >= 0) {
                    firstRoomId = readSafeString(cursor, roomIdIdx)?.takeIf { it.isNotBlank() }
                }
                if (protocolIdx >= 0) {
                    readSafeString(cursor, protocolIdx)?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let(protocols::add)
                }
                if (sampleTsFormat == "none" && tsIdx >= 0 && !cursor.isNull(tsIdx)) {
                    sampleTsFormat = TimestampParser.describeTimestampFormat(cursor, tsIdx)
                }
            }

            val notes = mutableListOf<String>()
            if (oneToOneIdx < 0) {
                notes.add("WARNING: oneToOne column not detected in /chats schema")
            } else {
                notes.add("Resolved oneToOne column: ${cols[oneToOneIdx]}")
            }
            if (roomIdIdx >= 0) notes.add("Resolved roomId column: ${cols[roomIdIdx]}")
            if (tsIdx >= 0) notes.add("Resolved timestamp column: ${cols[tsIdx]}")
            if (protocolIdx >= 0) notes.add("Resolved protocol column: ${cols[protocolIdx]}")

            SchemaEndpointReport(
                endpoint = chatsSampleUri.toString(),
                rowCount = count,
                columnNames = cols,
                columnTypes = types,
                sampleTimestampFormat = sampleTsFormat,
                protocolValues = protocols.toList(),
                notes = notes
            )
        }
        reports.add(chatsReport)

        // 2. Probe limit & pagination behavior on /chats
        reports.add(probeChatsLimitAndPagination())

        // 3. Inspect /messages?roomIds=<firstRoom>&limit=5
        if (!firstRoomId.isNullOrBlank()) {
            val encodedId = Uri.encode(firstRoomId)
            val msgUri = Uri.parse("$MESSAGES_PATH?roomIds=$encodedId&limit=5")
            val msgReport = safeQuery(
                uri = msgUri,
                onError = { err ->
                    SchemaEndpointReport(
                        endpoint = "$MESSAGES_PATH?roomIds=<firstRoom>&limit=5",
                        rowCount = 0,
                        columnNames = emptyList(),
                        columnTypes = emptyMap(),
                        sampleTimestampFormat = "error",
                        error = err
                    )
                }
            ) { cursor ->
                if (cursor == null) {
                    return@safeQuery SchemaEndpointReport(
                        endpoint = "$MESSAGES_PATH?roomIds=<firstRoom>&limit=5",
                        rowCount = 0,
                        columnNames = emptyList(),
                        columnTypes = emptyMap(),
                        sampleTimestampFormat = "null_cursor",
                        error = "Provider returned null cursor"
                    )
                }
                val cols = cursor.columnNames?.toList().orEmpty()
                val colArray = cols.toTypedArray()
                val tsIdx = resolveColumnIndex(colArray, MSG_TIMESTAMP_CANDIDATES)
                val sentByMeIdx = resolveColumnIndex(colArray, MSG_IS_SENT_BY_ME_CANDIDATES)

                val types = LinkedHashMap<String, String>()
                cols.forEach { types[it] = "null" }
                var sampleTsFormat = "none"
                var count = 0

                while (cursor.moveToNext()) {
                    count++
                    // Only inspect field types (Cursor.getType), NEVER read body/text strings
                    for (i in cols.indices) {
                        val t = cursor.getType(i)
                        if (t != Cursor.FIELD_TYPE_NULL && types[cols[i]] == "null") {
                            types[cols[i]] = cursorTypeName(t)
                        }
                    }
                    if (sampleTsFormat == "none" && tsIdx >= 0 && !cursor.isNull(tsIdx)) {
                        sampleTsFormat = TimestampParser.describeTimestampFormat(cursor, tsIdx)
                    }
                }

                val notes = mutableListOf<String>()
                if (tsIdx >= 0) notes.add("Resolved timestamp column: ${cols[tsIdx]}")
                if (sentByMeIdx >= 0) {
                    notes.add("Resolved isSentByMe column: ${cols[sentByMeIdx]}")
                } else {
                    notes.add("WARNING: isSentByMe column not detected in /messages schema")
                }
                notes.add("Privacy check: message body/text columns were NOT read")

                SchemaEndpointReport(
                    endpoint = "$MESSAGES_PATH?roomIds=<firstRoom>&limit=5",
                    rowCount = count,
                    columnNames = cols,
                    columnTypes = types,
                    sampleTimestampFormat = sampleTsFormat,
                    notes = notes
                )
            }
            reports.add(msgReport)
        } else {
            reports.add(
                SchemaEndpointReport(
                    endpoint = "$MESSAGES_PATH?roomIds=<firstRoom>&limit=5",
                    rowCount = 0,
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "skipped",
                    error = "Skipped /messages probe: no roomId found from /chats?limit=5"
                )
            )
        }

        return reports
    }

    private fun probeChatsLimitAndPagination(): SchemaEndpointReport {
        val notes = mutableListOf<String>()
        var count500 = -1
        var err500 = ""
        safeQuery(
            uri = Uri.parse("$CHATS_PATH?limit=$CHAT_LIMIT_PRIMARY"),
            onError = { err -> err500 = err }
        ) { cursor ->
            if (cursor == null) {
                err500 = "null cursor"
            } else {
                count500 = cursor.count
            }
        }
        if (err500.isEmpty()) {
            notes.add("limit=$CHAT_LIMIT_PRIMARY accepted: returned $count500 rows")
        } else {
            notes.add("limit=$CHAT_LIMIT_PRIMARY failed ($err500)")
        }

        var count100 = -1
        var err100 = ""
        safeQuery(
            uri = Uri.parse("$CHATS_PATH?limit=$CHAT_LIMIT_FALLBACK"),
            onError = { err -> err100 = err }
        ) { cursor ->
            if (cursor == null) {
                err100 = "null cursor"
            } else {
                count100 = cursor.count
            }
        }
        if (err100.isEmpty()) {
            notes.add("limit=$CHAT_LIMIT_FALLBACK accepted: returned $count100 rows")
        } else {
            notes.add("limit=$CHAT_LIMIT_FALLBACK failed ($err100)")
        }

        // Probe offset pagination by comparing first roomId of limit=2 vs limit=2&offset=1
        var firstAt0: String? = null
        var firstAtOffset1: String? = null
        var offsetErr = ""
        safeQuery(
            uri = Uri.parse("$CHATS_PATH?limit=2"),
            onError = { /* ignore */ }
        ) { cursor ->
            if (cursor != null && cursor.moveToFirst()) {
                val roomIdx = resolveColumnIndex(cursor.columnNames ?: emptyArray(), CHAT_ROOM_ID_CANDIDATES)
                firstAt0 = readSafeString(cursor, roomIdx)
            }
        }
        safeQuery(
            uri = Uri.parse("$CHATS_PATH?limit=2&offset=1"),
            onError = { err -> offsetErr = err }
        ) { cursor ->
            if (cursor == null) {
                offsetErr = "null cursor"
            } else if (cursor.moveToFirst()) {
                val roomIdx = resolveColumnIndex(cursor.columnNames ?: emptyArray(), CHAT_ROOM_ID_CANDIDATES)
                firstAtOffset1 = readSafeString(cursor, roomIdx)
            }
        }
        when {
            offsetErr.isNotEmpty() -> notes.add("Pagination probe (offset=1) rejected: $offsetErr")
            firstAt0 != null && firstAtOffset1 != null && firstAt0 != firstAtOffset1 ->
                notes.add("Pagination probe (offset=1): supported (first roomId shifted)")
            firstAt0 != null && firstAtOffset1 == firstAt0 ->
                notes.add("Pagination probe (offset=1): ignored by provider (same first roomId)")
            else -> notes.add("Pagination probe (offset=1): inconclusive (< 2 chats)")
        }

        val reportedCount = if (count500 >= 0) count500 else if (count100 >= 0) count100 else 0
        val combinedErr = listOf(err500, err100).filter { it.isNotEmpty() }.joinToString("; ")
        return SchemaEndpointReport(
            endpoint = "$CHATS_PATH (limit & pagination probe)",
            rowCount = reportedCount,
            columnNames = emptyList(),
            columnTypes = emptyMap(),
            sampleTimestampFormat = "n/a",
            notes = notes,
            error = if (count500 < 0 && count100 < 0) combinedErr else ""
        )
    }

    private fun <T> safeQuery(uri: Uri, onError: (String) -> T, block: (Cursor?) -> T): T {
        return try {
            context.contentResolver.query(uri, null, null, null, null).use { cursor ->
                block(cursor)
            }
        } catch (e: SecurityException) {
            onError("SecurityException: ${e.message ?: "permission denied"}")
        } catch (e: IllegalArgumentException) {
            onError("IllegalArgumentException: ${e.message ?: "invalid URI or argument"}")
        } catch (e: SQLiteException) {
            onError("SQLiteException: ${e.message ?: "database query error"}")
        } catch (e: Exception) {
            onError("${e.javaClass.simpleName}: ${e.message ?: "unexpected error"}")
        }
    }
}
