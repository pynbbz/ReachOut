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
import com.pynbbz.reachout.domain.TimestampOrderAnalysis
import com.pynbbz.reachout.domain.TimestampOrderAnalyzer
import com.pynbbz.reachout.domain.TimestampParser
import java.time.Instant
import java.util.Locale

data class BeeperChatPage(
    val chats: List<BeeperChatSummary>,
    val rawRowCount: Int,
    val oneToOneColumnPresent: Boolean,
    val columnNames: List<String> = emptyList(),
    val columnTypes: Map<String, String> = emptyMap(),
    val sampleTimestampFormat: String = "none",
    val warnings: List<String> = emptyList(),
    val error: String = ""
)

data class BeeperChatsSnapshot(
    val chats: List<BeeperChatSummary>,
    val oneToOneColumnPresent: Boolean,
    val observedLimitUsed: Int,
    val pagesFetched: Int = 1,
    val totalRawRowsFetched: Int = chats.size,
    val chatsTruncatedAt500: Boolean = false,
    val timestampOrderAnalysis: TimestampOrderAnalysis = TimestampOrderAnalyzer.analyze(
        chats.map { it.timestampMs }
    ),
    val columnNames: List<String> = emptyList(),
    val columnTypes: Map<String, String> = emptyMap(),
    val sampleTimestampFormat: String = "none",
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

data class ParsedMessagesBatch(
    val events: List<InteractionEvent>,
    val rawRowCount: Int,
    val skippedDeletedCount: Int,
    val skippedMismatchedRoomCount: Int,
    val skippedIgnoredTypeCount: Int,
    val rawTimestamps: List<Long?>,
    val typeCounts: Map<String, Int>,
    val isDeletedCounts: Map<String, Int>,
    val columnNames: List<String>,
    val columnTypes: Map<String, String>,
    val sampleTimestampFormat: String,
    val warnings: List<String>,
    val error: String = ""
)

/**
 * Isolates all read-only access to the experimental Beeper Android provider
 * (`content://com.beeper.api`).
 *
 * PRIVACY CONTRACT:
 * - Strictly read-only (only `ContentResolver.query`, never insert/update/delete).
 * - Uses explicit safe projections omitting `messagePreview`, `text_content`, `image_path`,
 *   `video_path`, and `reactions`, with fallback to `null` projection only on
 *   `IllegalArgumentException` while still NEVER reading forbidden columns.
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
        const val MAX_TOTAL_CHATS = 5_000
        const val MESSAGE_LIMIT_INITIAL = 25
        const val MESSAGE_LIMIT_EXPANDED = 100
        const val SCHEMA_INSPECTOR_MAX_ROOMS = 10
        const val CACHE_TTL_MS = 60_000L

        /**
         * Explicit safe projection for `/chats`. Intentionally omits `messagePreview`.
         */
        val CHATS_SAFE_PROJECTION = arrayOf(
            "roomId",
            "title",
            "senderEntityId",
            "protocol",
            "isMuted",
            "unreadCount",
            "timestamp",
            "oneToOne"
        )

        /**
         * Explicit safe projection for `/messages`.
         * Intentionally omits `text_content`, `image_path`, `video_path`, and `reactions`.
         */
        val MESSAGES_SAFE_PROJECTION = arrayOf(
            "roomId",
            "senderContactId",
            "timestamp",
            "isSentByMe",
            "isDeleted",
            "type",
            "displayName",
            "order"
        )

        /**
         * Lowercased message `type` values to ignore. Starts empty until live Schema Inspector
         * output confirms exact values returned by Beeper.
         */
        val IGNORED_MESSAGE_TYPES: Set<String> = emptySet()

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
        val CHAT_IS_MUTED_CANDIDATES = listOf("isMuted", "is_muted", "muted")
        val CHAT_UNREAD_COUNT_CANDIDATES = listOf("unreadCount", "unread_count")

        val MSG_TIMESTAMP_CANDIDATES = listOf(
            "timestamp", "date", "created_at", "createdAt", "sent_at", "sentAt", "ts"
        )
        val MSG_IS_SENT_BY_ME_CANDIDATES = listOf(
            "isSentByMe", "is_sent_by_me", "sent_by_me", "sentByMe",
            "is_from_me", "isFromMe", "from_me", "fromMe",
            "is_outgoing", "isOutgoing", "outgoing"
        )
        val MSG_IS_DELETED_CANDIDATES = listOf(
            "isDeleted", "is_deleted", "deleted"
        )
        val MSG_TYPE_CANDIDATES = listOf(
            "type", "message_type", "messageType"
        )
        val MSG_SENDER_ENTITY_ID_CANDIDATES = listOf(
            "senderContactId", "sender_contact_id",
            "senderEntityId", "sender_entity_id", "sender_id", "senderId", "sender"
        )
        val MSG_ROOM_ID_CANDIDATES = listOf(
            "roomId", "room_id", "chat_id", "chatId"
        )

        fun resolveColumnIndex(columnNames: Array<String>, candidates: List<String>): Int {
            for (candidate in candidates) {
                val exactIdx = columnNames.indexOf(candidate)
                if (exactIdx >= 0) return exactIdx
            }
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

        fun readSafeInt(cursor: Cursor, colIndex: Int): Int? {
            if (colIndex < 0 || colIndex >= cursor.columnCount || cursor.isNull(colIndex)) {
                return null
            }
            return when (cursor.getType(colIndex)) {
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(colIndex).toInt()
                Cursor.FIELD_TYPE_STRING -> cursor.getString(colIndex)?.trim()?.toIntOrNull()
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

        /**
         * Pure sort-aware pagination engine for `/chats`:
         * - Fetches page 1 at `offset = 0` with `pageLimit` (500).
         * - If page 1 returns `< pageLimit` rows, stops.
         * - If page 1 returns `pageLimit` rows AND timestamps are strictly non-increasing
         *   (no missing timestamps and no adjacent `ts[i+1] > ts[i]`), stops and marks
         *   `chatsTruncatedAt500 = true`.
         * - Otherwise continues fetching with `offset += returnedRowCount` until a page returns
         *   0 rows, `< pageLimit` rows, zero new `roomId`s, or [maxTotalRows] (5000) is reached.
         * - Deduplicates by `roomId` and sorts in memory by `timestampMs` descending.
         */
        fun paginateChats(
            pageLimit: Int = CHAT_LIMIT_PRIMARY,
            maxTotalRows: Int = MAX_TOTAL_CHATS,
            nowMs: Long = System.currentTimeMillis(),
            fetchPage: (limit: Int, offset: Int) -> BeeperChatPage
        ): BeeperChatsSnapshot {
            val page1 = fetchPage(pageLimit, 0)
            if (page1.error.isNotEmpty()) {
                return BeeperChatsSnapshot(
                    chats = emptyList(),
                    oneToOneColumnPresent = false,
                    observedLimitUsed = 0,
                    pagesFetched = 1,
                    totalRawRowsFetched = 0,
                    warnings = page1.warnings,
                    error = page1.error,
                    fetchedAtMs = nowMs
                )
            }

            val allRawRows = ArrayList<BeeperChatSummary>(page1.chats.size)
            allRawRows.addAll(page1.chats)
            val seenRoomIds = LinkedHashSet<String>()
            val dedupedByRoom = LinkedHashMap<String, BeeperChatSummary>()
            val warnings = page1.warnings.toMutableList()

            fun mergeRow(chat: BeeperChatSummary, fallbackIndex: Int): Boolean {
                val key = chat.roomId.ifBlank { "__noroom_${fallbackIndex}_${chat.title}" }
                val isNew = seenRoomIds.add(key)
                val existing = dedupedByRoom[key]
                if (existing == null || (chat.timestampMs ?: Long.MIN_VALUE) > (existing.timestampMs ?: Long.MIN_VALUE)) {
                    dedupedByRoom[key] = chat
                }
                return isNew
            }

            page1.chats.forEachIndexed { idx, chat -> mergeRow(chat, idx) }

            var pagesFetched = 1
            var totalRawFetched = page1.rawRowCount
            var chatsTruncatedAt500 = false

            val page1Order = TimestampOrderAnalyzer.analyze(page1.chats.map { it.timestampMs })

            if (page1.rawRowCount >= pageLimit) {
                if (page1Order.isStrictlyNonIncreasing) {
                    chatsTruncatedAt500 = (pageLimit == CHAT_LIMIT_PRIMARY)
                } else {
                    var offset = page1.rawRowCount
                    while (totalRawFetched < maxTotalRows) {
                        val remainingCap = maxTotalRows - totalRawFetched
                        val nextLimit = minOf(pageLimit, remainingCap)
                        val page = fetchPage(nextLimit, offset)
                        if (page.error.isNotEmpty()) {
                            warnings.add("Pagination stopped at offset=$offset: ${page.error}")
                            break
                        }
                        pagesFetched++
                        warnings.addAll(page.warnings)

                        if (page.rawRowCount <= 0) break

                        allRawRows.addAll(page.chats)
                        var newRoomCount = 0
                        page.chats.forEachIndexed { idx, chat ->
                            if (mergeRow(chat, totalRawFetched + idx)) {
                                newRoomCount++
                            }
                        }
                        totalRawFetched += page.rawRowCount

                        if (newRoomCount == 0) {
                            warnings.add("Pagination stopped at offset=$offset: page returned 0 new roomIds")
                            break
                        }
                        if (page.rawRowCount < nextLimit) {
                            break
                        }
                        offset += page.rawRowCount
                    }
                    if (totalRawFetched >= maxTotalRows) {
                        warnings.add("Pagination reached max safety cap of $maxTotalRows rows")
                    }
                }
            }

            val fullOrderAnalysis = TimestampOrderAnalyzer.analyze(allRawRows.map { it.timestampMs })
            val sortedDeduped = dedupedByRoom.values.sortedWith(
                compareByDescending<BeeperChatSummary> { it.timestampMs ?: Long.MIN_VALUE }
                    .thenBy { it.roomId }
            )

            return BeeperChatsSnapshot(
                chats = sortedDeduped,
                oneToOneColumnPresent = page1.oneToOneColumnPresent,
                observedLimitUsed = pageLimit,
                pagesFetched = pagesFetched,
                totalRawRowsFetched = totalRawFetched,
                chatsTruncatedAt500 = chatsTruncatedAt500,
                timestampOrderAnalysis = fullOrderAnalysis,
                columnNames = page1.columnNames,
                columnTypes = page1.columnTypes,
                sampleTimestampFormat = page1.sampleTimestampFormat,
                warnings = warnings.distinct(),
                fetchedAtMs = nowMs
            )
        }

        /**
         * Pure parser for `/messages` rows:
         * - Skips deleted rows (`isDeleted` == 1 / true / "1" / "true").
         * - Skips rows whose `roomId` (when present) does not match [requestedRoomId].
         * - Skips rows whose lowercased `type` is in [ignoredMessageTypes].
         * - Sorts candidate events in memory by `timestampMs` descending.
         * - NEVER reads `text_content`, `image_path`, `video_path`, or `reactions`.
         */
        fun parseMessagesCursor(
            cursor: Cursor,
            requestedRoomId: String,
            roomProtocol: String,
            roomTitle: String,
            ignoredMessageTypes: Set<String> = IGNORED_MESSAGE_TYPES
        ): ParsedMessagesBatch {
            val cols = cursor.columnNames ?: emptyArray()
            val tsIdx = resolveColumnIndex(cols, MSG_TIMESTAMP_CANDIDATES)
            val sentByMeIdx = resolveColumnIndex(cols, MSG_IS_SENT_BY_ME_CANDIDATES)
            val isDeletedIdx = resolveColumnIndex(cols, MSG_IS_DELETED_CANDIDATES)
            val roomIdIdx = resolveColumnIndex(cols, MSG_ROOM_ID_CANDIDATES)
            val typeIdx = resolveColumnIndex(cols, MSG_TYPE_CANDIDATES)

            val warnings = mutableListOf<String>()
            if (tsIdx < 0) warnings.add("Beeper /messages schema missing timestamp column")
            if (sentByMeIdx < 0) warnings.add("Beeper /messages schema missing isSentByMe column; direction reported as unknown")

            val colTypes = LinkedHashMap<String, String>()
            cols.forEach { colTypes[it] = "null" }
            val typeCounts = LinkedHashMap<String, Int>()
            val isDeletedCounts = LinkedHashMap<String, Int>()
            val rawTimestamps = mutableListOf<Long?>()
            var sampleTsFormat = "none"

            val events = mutableListOf<InteractionEvent>()
            var rawRows = 0
            var skippedDeleted = 0
            var skippedMismatch = 0
            var skippedIgnoredType = 0

            while (cursor.moveToNext()) {
                rawRows++

                // Record inferred column types via Cursor.getType only (never reads body values)
                for (i in cols.indices) {
                    val t = cursor.getType(i)
                    if (t != Cursor.FIELD_TYPE_NULL && colTypes[cols[i]] == "null") {
                        colTypes[cols[i]] = cursorTypeName(t)
                    }
                }

                if (sampleTsFormat == "none" && tsIdx >= 0 && !cursor.isNull(tsIdx)) {
                    sampleTsFormat = TimestampParser.describeTimestampFormat(cursor, tsIdx)
                }

                // Collect metadata stats for Schema Inspector
                if (typeIdx >= 0) {
                    val typeLabel = readSafeString(cursor, typeIdx)?.trim()?.ifEmpty { "(empty)" } ?: "(null)"
                    typeCounts[typeLabel] = (typeCounts[typeLabel] ?: 0) + 1
                }
                if (isDeletedIdx >= 0) {
                    val delLabel = readSafeString(cursor, isDeletedIdx)?.trim()?.ifEmpty { "(empty)" } ?: "(null)"
                    isDeletedCounts[delLabel] = (isDeletedCounts[delLabel] ?: 0) + 1
                }

                val tsMs = TimestampParser.parseTimestampToMillis(cursor, tsIdx)
                rawTimestamps.add(tsMs)

                // Defensive roomId check
                if (roomIdIdx >= 0 && requestedRoomId.isNotEmpty()) {
                    val rowRoomId = readSafeString(cursor, roomIdIdx)?.trim().orEmpty()
                    if (rowRoomId.isNotEmpty() && rowRoomId != requestedRoomId) {
                        skippedMismatch++
                        continue
                    }
                }

                // Filter out deleted messages
                if (isDeletedIdx >= 0 && readSafeBoolean(cursor, isDeletedIdx) == true) {
                    skippedDeleted++
                    continue
                }

                // Filter out ignored message types (currently empty set until verified)
                if (typeIdx >= 0 && ignoredMessageTypes.isNotEmpty()) {
                    val msgType = readSafeString(cursor, typeIdx)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    if (msgType.isNotEmpty() && msgType in ignoredMessageTypes) {
                        skippedIgnoredType++
                        continue
                    }
                }

                if (tsMs == null) continue

                val sentByMe = readSafeBoolean(cursor, sentByMeIdx)
                val dir = when (sentByMe) {
                    true -> Direction.OUT
                    false -> Direction.IN
                    null -> Direction.UNKNOWN
                }

                events.add(
                    InteractionEvent(
                        source = InteractionSource.BEEPER,
                        protocol = roomProtocol.ifBlank { "beeper" },
                        direction = dir,
                        matchedTitle = roomTitle,
                        roomId = requestedRoomId,
                        timestampMs = tsMs
                    )
                )
            }

            // Sort candidate message rows in memory by timestamp descending
            events.sortByDescending { it.timestampMs }

            if (skippedMismatch > 0) {
                warnings.add("Skipped $skippedMismatch message row(s) with mismatched roomId for $requestedRoomId")
            }

            return ParsedMessagesBatch(
                events = events,
                rawRowCount = rawRows,
                skippedDeletedCount = skippedDeleted,
                skippedMismatchedRoomCount = skippedMismatch,
                skippedIgnoredTypeCount = skippedIgnoredType,
                rawTimestamps = rawTimestamps,
                typeCounts = typeCounts,
                isDeletedCounts = isDeletedCounts,
                columnNames = cols.toList(),
                columnTypes = colTypes,
                sampleTimestampFormat = sampleTsFormat,
                warnings = warnings
            )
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
                error = "Beeper READ_PERMISSION not granted",
                fetchedAtMs = clock()
            )
        }

        val now = clock()
        if (!noCache) {
            val cached = cachedChats
            if (cached != null && cached.error.isEmpty() && (now - cached.fetchedAtMs) < CACHE_TTL_MS) {
                return cached
            }
        }

        val primarySnapshot = paginateChats(
            pageLimit = CHAT_LIMIT_PRIMARY,
            maxTotalRows = MAX_TOTAL_CHATS,
            nowMs = clock()
        ) { limit, offset ->
            queryChatsPage(limit = limit, offset = offset)
        }

        val finalResult = if (primarySnapshot.error.isNotEmpty() ||
            (primarySnapshot.chats.isEmpty() && primarySnapshot.observedLimitUsed == 0)
        ) {
            val fallbackSnapshot = paginateChats(
                pageLimit = CHAT_LIMIT_FALLBACK,
                maxTotalRows = MAX_TOTAL_CHATS,
                nowMs = clock()
            ) { limit, offset ->
                queryChatsPage(limit = limit, offset = offset)
            }
            if (fallbackSnapshot.error.isEmpty()) {
                val extraWarning = if (primarySnapshot.error.isNotEmpty()) {
                    "Beeper /chats rejected limit=$CHAT_LIMIT_PRIMARY (${primarySnapshot.error}); fell back to limit=$CHAT_LIMIT_FALLBACK"
                } else {
                    "Beeper /chats fell back to limit=$CHAT_LIMIT_FALLBACK"
                }
                fallbackSnapshot.copy(warnings = (fallbackSnapshot.warnings + extraWarning).distinct())
            } else {
                primarySnapshot
            }
        } else {
            primarySnapshot
        }

        if (finalResult.error.isEmpty()) {
            synchronized(cacheLock) {
                cachedChats = finalResult
            }
        }
        return finalResult
    }

    private fun queryChatsPage(limit: Int, offset: Int): BeeperChatPage {
        val uri = Uri.parse("$CHATS_PATH?limit=$limit&offset=$offset")
        return safeQueryWithProjectionFallback(
            uri = uri,
            safeProjection = CHATS_SAFE_PROJECTION,
            onError = { err ->
                BeeperChatPage(
                    chats = emptyList(),
                    rawRowCount = 0,
                    oneToOneColumnPresent = false,
                    error = err
                )
            }
        ) { cursor, usedFallbackProjection ->
            if (cursor == null) {
                return@safeQueryWithProjectionFallback BeeperChatPage(
                    chats = emptyList(),
                    rawRowCount = 0,
                    oneToOneColumnPresent = false,
                    error = "Beeper /chats?limit=$limit&offset=$offset returned null cursor"
                )
            }

            val cols = cursor.columnNames ?: emptyArray()
            val roomIdIdx = resolveColumnIndex(cols, CHAT_ROOM_ID_CANDIDATES)
            val titleIdx = resolveColumnIndex(cols, CHAT_TITLE_CANDIDATES)
            val protocolIdx = resolveColumnIndex(cols, CHAT_PROTOCOL_CANDIDATES)
            val tsIdx = resolveColumnIndex(cols, CHAT_TIMESTAMP_CANDIDATES)
            val senderIdx = resolveColumnIndex(cols, CHAT_SENDER_ENTITY_ID_CANDIDATES)
            val oneToOneIdx = resolveColumnIndex(cols, CHAT_ONE_TO_ONE_CANDIDATES)
            val isMutedIdx = resolveColumnIndex(cols, CHAT_IS_MUTED_CANDIDATES)
            val unreadIdx = resolveColumnIndex(cols, CHAT_UNREAD_COUNT_CANDIDATES)

            val warnings = mutableListOf<String>()
            if (usedFallbackProjection) {
                warnings.add("Beeper /chats rejected explicit safe projection; fell back to null projection (forbidden columns still unread)")
            }
            val oneToOnePresent = oneToOneIdx >= 0
            if (!oneToOnePresent) {
                warnings.add(
                    "Beeper /chats schema missing oneToOne column; direct-chat filtering cannot be guaranteed without guessing"
                )
            }
            if (roomIdIdx < 0) warnings.add("Beeper /chats schema missing roomId column")
            if (titleIdx < 0) warnings.add("Beeper /chats schema missing title column")

            val colTypes = LinkedHashMap<String, String>()
            cols.forEach { colTypes[it] = "null" }
            var sampleTsFormat = "none"

            val list = mutableListOf<BeeperChatSummary>()
            var rawRowCount = 0
            while (cursor.moveToNext()) {
                rawRowCount++
                for (i in cols.indices) {
                    val t = cursor.getType(i)
                    if (t != Cursor.FIELD_TYPE_NULL && colTypes[cols[i]] == "null") {
                        colTypes[cols[i]] = cursorTypeName(t)
                    }
                }
                if (sampleTsFormat == "none" && tsIdx >= 0 && !cursor.isNull(tsIdx)) {
                    sampleTsFormat = TimestampParser.describeTimestampFormat(cursor, tsIdx)
                }

                // PRIVACY: Only read resolved safe metadata columns. NEVER read messagePreview.
                val roomId = readSafeString(cursor, roomIdIdx)?.trim().orEmpty()
                val title = readSafeString(cursor, titleIdx)?.trim().orEmpty()
                if (roomId.isEmpty() && title.isEmpty()) continue

                val protocol = readSafeString(cursor, protocolIdx)?.trim().orEmpty()
                val tsMs = TimestampParser.parseTimestampToMillis(cursor, tsIdx)
                val senderId = readSafeString(cursor, senderIdx)?.trim()
                val oneToOne = if (oneToOnePresent) readSafeBoolean(cursor, oneToOneIdx) else null
                val isMuted = readSafeBoolean(cursor, isMutedIdx)
                val unreadCount = readSafeInt(cursor, unreadIdx)

                list.add(
                    BeeperChatSummary(
                        roomId = roomId,
                        title = title,
                        protocol = protocol,
                        timestampMs = tsMs,
                        senderEntityId = senderId,
                        oneToOne = oneToOne,
                        isMuted = isMuted,
                        unreadCount = unreadCount
                    )
                )
            }

            BeeperChatPage(
                chats = list,
                rawRowCount = rawRowCount,
                oneToOneColumnPresent = oneToOnePresent,
                columnNames = cols.toList(),
                columnTypes = colTypes,
                sampleTimestampFormat = sampleTsFormat,
                warnings = warnings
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
                if (chat.oneToOne != true) return@filter false
            }
            Normalizers.matchesAnyToken(chat.title, normalizedNameTokens)
        }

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
            if (roomResult.error.isNotEmpty()) errors.add(roomResult.error)
            warnings.addAll(roomResult.warnings)
            if (roomResult.directionSearchExhausted) anyDirectionSearchExhausted = true

            if (roomResult.event != null) {
                events.add(roomResult.event)
            } else if (direction == Direction.ANY && room.timestampMs != null) {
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

    private fun queryRoomMessages(room: BeeperChatSummary, limit: Int): ParsedMessagesBatch {
        val encodedRoomId = Uri.encode(room.roomId)
        val uri = Uri.parse("$MESSAGES_PATH?roomIds=$encodedRoomId&limit=$limit")

        return safeQueryWithProjectionFallback(
            uri = uri,
            safeProjection = MESSAGES_SAFE_PROJECTION,
            onError = { err ->
                ParsedMessagesBatch(
                    events = emptyList(),
                    rawRowCount = 0,
                    skippedDeletedCount = 0,
                    skippedMismatchedRoomCount = 0,
                    skippedIgnoredTypeCount = 0,
                    rawTimestamps = emptyList(),
                    typeCounts = emptyMap(),
                    isDeletedCounts = emptyMap(),
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "error",
                    warnings = emptyList(),
                    error = err
                )
            }
        ) { cursor, usedFallbackProjection ->
            if (cursor == null) {
                return@safeQueryWithProjectionFallback ParsedMessagesBatch(
                    events = emptyList(),
                    rawRowCount = 0,
                    skippedDeletedCount = 0,
                    skippedMismatchedRoomCount = 0,
                    skippedIgnoredTypeCount = 0,
                    rawTimestamps = emptyList(),
                    typeCounts = emptyMap(),
                    isDeletedCounts = emptyMap(),
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "null_cursor",
                    warnings = emptyList(),
                    error = "Beeper /messages returned null cursor for room ${room.roomId}"
                )
            }

            val parsed = parseMessagesCursor(
                cursor = cursor,
                requestedRoomId = room.roomId,
                roomProtocol = room.protocol,
                roomTitle = room.title
            )
            if (usedFallbackProjection) {
                parsed.copy(
                    warnings = (parsed.warnings + "Beeper /messages rejected explicit safe projection; fell back to null projection (body/media/reactions columns still unread)").distinct()
                )
            } else {
                parsed
            }
        }
    }

    private fun pickNewestForDirection(
        events: List<InteractionEvent>,
        directionFilter: Direction
    ): InteractionEvent? {
        // Events are already sorted descending by timestampMs in parseMessagesCursor
        return events.firstOrNull { ev ->
            when (directionFilter) {
                Direction.ANY -> true
                Direction.OUT -> ev.direction == Direction.OUT
                Direction.IN -> ev.direction == Direction.IN
                Direction.UNKNOWN -> true
            }
        }
    }

    /**
     * Upgraded privacy-safe Schema Inspector:
     * 1. Fetches full `/chats` snapshot via sort-aware pagination and reports timestamp order
     *    (`descending`/`ascending`/`unsorted`), out-of-order adjacent pairs, missing/invalid
     *    timestamp count, newest/oldest timestamps, all distinct protocols, total deduplicated
     *    chat count, page count, and `chats_truncated_at_500`.
     * 2. Samples `/messages?roomIds=<id>&limit=25` across up to 10 recent one-to-one rooms
     *    spanning distinct protocols, reporting distinct `type` counts, distinct `isDeleted`
     *    values, per-room timestamp order, and any mismatched `roomId` rows.
     * Never reads `messagePreview`, `text_content`, `image_path`, `video_path`, or `reactions`.
     */
    fun inspectSchema(): List<SchemaEndpointReport> {
        if (!PermissionChecker.isGranted(context, PermissionChecker.PERMISSION_BEEPER_READ)) {
            return listOf(
                SchemaEndpointReport(
                    endpoint = "$CHATS_PATH?limit=$CHAT_LIMIT_PRIMARY&offset=0",
                    rowCount = 0,
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "unavailable",
                    error = "Beeper READ_PERMISSION not granted"
                )
            )
        }

        val reports = mutableListOf<SchemaEndpointReport>()

        // 1. Full /chats snapshot + order analysis
        val snapshot = fetchChats(noCache = true)
        val order = snapshot.timestampOrderAnalysis
        val distinctProtocols = snapshot.chats
            .map { it.protocol.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

        val chatsNotes = mutableListOf<String>()
        chatsNotes.add("Timestamp order: ${order.orderLabel}")
        chatsNotes.add("Out-of-order adjacent pairs: ${order.outOfOrderAdjacentPairs}")
        chatsNotes.add("Missing/invalid timestamps: ${order.missingOrInvalidCount}")
        chatsNotes.add("Newest timestamp: ${formatTimestampForReport(order.newestTimestampMs)}")
        chatsNotes.add("Oldest timestamp: ${formatTimestampForReport(order.oldestTimestampMs)}")
        chatsNotes.add(
            "Deduplicated chats: ${snapshot.chats.size} (raw fetched: ${snapshot.totalRawRowsFetched}, pages: ${snapshot.pagesFetched}, limit: ${snapshot.observedLimitUsed})"
        )
        chatsNotes.add("chats_truncated_at_500: ${snapshot.chatsTruncatedAt500}")
        chatsNotes.add("oneToOne column present: ${snapshot.oneToOneColumnPresent}")
        chatsNotes.add("Privacy check: messagePreview omitted via safe projection")
        chatsNotes.addAll(snapshot.warnings)

        reports.add(
            SchemaEndpointReport(
                endpoint = "$CHATS_PATH (full snapshot analysis)",
                rowCount = snapshot.chats.size,
                columnNames = snapshot.columnNames,
                columnTypes = snapshot.columnTypes,
                sampleTimestampFormat = snapshot.sampleTimestampFormat,
                protocolValues = distinctProtocols,
                notes = chatsNotes,
                error = snapshot.error
            )
        )

        // 2. Sample /messages?roomIds=<id>&limit=25 across up to 10 recent one-to-one rooms spanning distinct protocols
        val sampleRooms = selectRoomsForInspector(snapshot, SCHEMA_INSPECTOR_MAX_ROOMS)
        if (sampleRooms.isEmpty()) {
            reports.add(
                SchemaEndpointReport(
                    endpoint = "$MESSAGES_PATH?roomIds=<sample>&limit=$MESSAGE_LIMIT_INITIAL",
                    rowCount = 0,
                    columnNames = emptyList(),
                    columnTypes = emptyMap(),
                    sampleTimestampFormat = "skipped",
                    error = "Skipped /messages sample: no one-to-one rooms with roomId found"
                )
            )
            return reports
        }

        val aggregatedTypeCounts = LinkedHashMap<String, Int>()
        val aggregatedIsDeletedCounts = LinkedHashMap<String, Int>()
        val mergedColTypes = LinkedHashMap<String, String>()
        var observedColumns: List<String> = emptyList()
        var sampleTsFormat = "none"
        var totalSampledRows = 0
        val sampleNotes = mutableListOf<String>()
        val sampleErrors = mutableListOf<String>()
        val sampledProtocols = LinkedHashSet<String>()
        var mismatchedRoomFlags = 0

        for ((index, room) in sampleRooms.withIndex()) {
            val proto = room.protocol.ifBlank { "unknown" }
            sampledProtocols.add(proto)
            val batch = queryRoomMessages(room, MESSAGE_LIMIT_INITIAL)
            if (batch.error.isNotEmpty()) {
                sampleErrors.add("Room #${index + 1} [$proto] (${room.roomId}): ${batch.error}")
                continue
            }

            totalSampledRows += batch.rawRowCount
            if (observedColumns.isEmpty() && batch.columnNames.isNotEmpty()) {
                observedColumns = batch.columnNames
            }
            for ((col, type) in batch.columnTypes) {
                if (mergedColTypes[col] == null || mergedColTypes[col] == "null") {
                    mergedColTypes[col] = type
                }
            }
            if (sampleTsFormat == "none" && batch.sampleTimestampFormat != "none") {
                sampleTsFormat = batch.sampleTimestampFormat
            }

            for ((t, c) in batch.typeCounts) {
                aggregatedTypeCounts[t] = (aggregatedTypeCounts[t] ?: 0) + c
            }
            for ((d, c) in batch.isDeletedCounts) {
                aggregatedIsDeletedCounts[d] = (aggregatedIsDeletedCounts[d] ?: 0) + c
            }

            val msgOrder = TimestampOrderAnalyzer.analyze(batch.rawTimestamps)
            val mismatchTag = if (batch.skippedMismatchedRoomCount > 0) {
                mismatchedRoomFlags++
                " | WARNING: MISMATCHED roomId rows=${batch.skippedMismatchedRoomCount}"
            } else {
                ""
            }
            sampleNotes.add(
                "Room #${index + 1} [$proto] (${room.roomId}): rows=${batch.rawRowCount}, order=${msgOrder.orderLabel} (outOfOrder=${msgOrder.outOfOrderAdjacentPairs}, missingTs=${msgOrder.missingOrInvalidCount}), deleted=${batch.skippedDeletedCount}$mismatchTag"
            )
        }

        val summaryNotes = mutableListOf<String>()
        summaryNotes.add("Sampled ${sampleRooms.size} one-to-one rooms across ${sampledProtocols.size} distinct protocol(s)")
        val typeSummary = if (aggregatedTypeCounts.isEmpty()) {
            "(none observed)"
        } else {
            aggregatedTypeCounts.entries.sortedByDescending { it.value }
                .joinToString(", ") { "${it.key}=${it.value}" }
        }
        summaryNotes.add("Message type counts: $typeSummary")
        val deletedSummary = if (aggregatedIsDeletedCounts.isEmpty()) {
            "(none observed)"
        } else {
            aggregatedIsDeletedCounts.entries.sortedBy { it.key }
                .joinToString(", ") { "${it.key}=${it.value}" }
        }
        summaryNotes.add("isDeleted distinct values: $deletedSummary")
        summaryNotes.add(
            if (mismatchedRoomFlags == 0) {
                "roomId mismatch check: 0 mismatched rooms detected"
            } else {
                "WARNING: $mismatchedRoomFlags sampled room(s) returned mismatched roomId rows"
            }
        )
        summaryNotes.add("Privacy check: text_content, image_path, video_path, reactions omitted via safe projection")
        summaryNotes.addAll(sampleNotes)

        reports.add(
            SchemaEndpointReport(
                endpoint = "$MESSAGES_PATH?roomIds=<${sampleRooms.size} rooms>&limit=$MESSAGE_LIMIT_INITIAL",
                rowCount = totalSampledRows,
                columnNames = observedColumns,
                columnTypes = mergedColTypes,
                sampleTimestampFormat = sampleTsFormat,
                protocolValues = sampledProtocols.toList(),
                notes = summaryNotes,
                error = sampleErrors.joinToString("; ")
            )
        )

        return reports
    }

    private fun selectRoomsForInspector(
        snapshot: BeeperChatsSnapshot,
        maxRooms: Int
    ): List<BeeperChatSummary> {
        val directRooms = snapshot.chats
            .filter { it.roomId.isNotBlank() }
            .filter { if (snapshot.oneToOneColumnPresent) it.oneToOne == true else true }

        if (directRooms.isEmpty()) return emptyList()

        val selected = mutableListOf<BeeperChatSummary>()
        val selectedIds = HashSet<String>()
        val seenProtocols = HashSet<String>()

        // Pass 1: newest one-to-one room per distinct protocol
        for (room in directRooms) {
            if (selected.size >= maxRooms) break
            val protoKey = room.protocol.trim().lowercase(Locale.ROOT)
            if (seenProtocols.add(protoKey) && selectedIds.add(room.roomId)) {
                selected.add(room)
            }
        }

        // Pass 2: fill remaining slots up to maxRooms with next most recent one-to-one rooms
        for (room in directRooms) {
            if (selected.size >= maxRooms) break
            if (selectedIds.add(room.roomId)) {
                selected.add(room)
            }
        }

        return selected
    }

    private fun formatTimestampForReport(tsMs: Long?): String {
        if (tsMs == null || tsMs <= 0L) return "none"
        return "$tsMs (${Instant.ofEpochMilli(tsMs)})"
    }

    private fun <T> safeQueryWithProjectionFallback(
        uri: Uri,
        safeProjection: Array<String>,
        onError: (String) -> T,
        block: (Cursor?, usedFallbackProjection: Boolean) -> T
    ): T {
        return try {
            try {
                context.contentResolver.query(uri, safeProjection, null, null, null).use { cursor ->
                    block(cursor, false)
                }
            } catch (iae: IllegalArgumentException) {
                // Provider rejected a projected column name -> fall back to null projection
                context.contentResolver.query(uri, null, null, null, null).use { cursor ->
                    block(cursor, true)
                }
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
