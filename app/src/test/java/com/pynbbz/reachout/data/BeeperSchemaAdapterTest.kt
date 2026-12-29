package com.pynbbz.reachout.data

import com.pynbbz.reachout.domain.BeeperChatSummary
import com.pynbbz.reachout.domain.Direction
import com.pynbbz.reachout.domain.FakeCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeeperSchemaAdapterTest {

    @Test
    fun filtersDeletedMessagesAndKeepsNonDeleted() {
        val cursor = FakeCursor(
            columns = arrayOf("roomId", "timestamp", "isSentByMe", "isDeleted", "type"),
            rows = listOf(
                arrayOf("!room1:beeper", 1_740_000_050_000L, 1, 1, "text"),
                arrayOf("!room1:beeper", 1_740_000_040_000L, 1, "true", "text"),
                arrayOf("!room1:beeper", 1_740_000_030_000L, 0, "1", "text"),
                arrayOf("!room1:beeper", 1_740_000_020_000L, 1, 0, "text"),
                arrayOf("!room1:beeper", 1_740_000_010_000L, 0, "false", "text")
            )
        )

        val parsed = BeeperSchemaAdapter.parseMessagesCursor(
            cursor = cursor,
            requestedRoomId = "!room1:beeper",
            roomProtocol = "whatsapp",
            roomTitle = "Sam"
        )

        assertEquals(5, parsed.rawRowCount)
        assertEquals(3, parsed.skippedDeletedCount)
        assertEquals(2, parsed.events.size)
        assertEquals(1_740_000_020_000L, parsed.events[0].timestampMs)
        assertEquals(Direction.OUT, parsed.events[0].direction)
        assertEquals(1_740_000_010_000L, parsed.events[1].timestampMs)
        assertEquals(Direction.IN, parsed.events[1].direction)
    }

    @Test
    fun skipsRowsWithMismatchedRoomId() {
        val cursor = FakeCursor(
            columns = arrayOf("roomId", "timestamp", "isSentByMe", "isDeleted", "type"),
            rows = listOf(
                arrayOf("!other-room:beeper", 1_740_000_099_000L, 1, 0, "text"),
                arrayOf("!target-room:beeper", 1_740_000_050_000L, 0, 0, "text"),
                arrayOf("!wrong-room:beeper", 1_740_000_080_000L, 0, 0, "text")
            )
        )

        val parsed = BeeperSchemaAdapter.parseMessagesCursor(
            cursor = cursor,
            requestedRoomId = "!target-room:beeper",
            roomProtocol = "gmessages-rcs",
            roomTitle = "Alex"
        )

        assertEquals(2, parsed.skippedMismatchedRoomCount)
        assertEquals(1, parsed.events.size)
        assertEquals("!target-room:beeper", parsed.events[0].roomId)
        assertEquals(1_740_000_050_000L, parsed.events[0].timestampMs)
    }

    @Test
    fun sortsOutOfOrderMessagesDescendingByTimestamp() {
        val cursor = FakeCursor(
            columns = arrayOf("roomId", "timestamp", "isSentByMe", "isDeleted", "type"),
            rows = listOf(
                arrayOf("!r1:beeper", 1_740_000_010_000L, 0, 0, "text"),
                arrayOf("!r1:beeper", 1_740_000_090_000L, 1, 0, "text"),
                arrayOf("!r1:beeper", 1_740_000_050_000L, 0, 0, "text")
            )
        )

        val parsed = BeeperSchemaAdapter.parseMessagesCursor(
            cursor = cursor,
            requestedRoomId = "!r1:beeper",
            roomProtocol = "instagramgo",
            roomTitle = "Jordan"
        )

        assertEquals(
            listOf(1_740_000_090_000L, 1_740_000_050_000L, 1_740_000_010_000L),
            parsed.events.map { it.timestampMs }
        )
        assertEquals(Direction.OUT, parsed.events.first().direction)
    }

    @Test
    fun sortAwarePaginationStopsAt500WhenStrictlyDescending() {
        val requestedOffsets = mutableListOf<Int>()
        val page1Chats = (0 until 500).map { i ->
            BeeperChatSummary(
                roomId = "!room_$i",
                title = "Friend $i",
                protocol = "whatsapp",
                timestampMs = 1_740_000_000_000L - (i * 1_000L),
                senderEntityId = null,
                oneToOne = true
            )
        }

        val snapshot = BeeperSchemaAdapter.paginateChats(
            pageLimit = 500,
            maxTotalRows = 5_000
        ) { _, offset ->
            requestedOffsets.add(offset)
            BeeperChatPage(
                chats = page1Chats,
                rawRowCount = page1Chats.size,
                oneToOneColumnPresent = true
            )
        }

        assertEquals(listOf(0), requestedOffsets)
        assertEquals(1, snapshot.pagesFetched)
        assertTrue(snapshot.chatsTruncatedAt500)
        assertEquals(500, snapshot.chats.size)
        assertEquals("descending", snapshot.timestampOrderAnalysis.orderLabel)
        assertEquals(0, snapshot.timestampOrderAnalysis.outOfOrderAdjacentPairs)
    }

    @Test
    fun sortAwarePaginationContinuesWithOffsetWhenUnsortedAndDeduplicates() {
        val requestedOffsets = mutableListOf<Int>()

        // Page 1 (size 500): has a pinned older row at index 0 breaking strictly non-increasing order
        val page1Chats = (0 until 500).map { i ->
            val ts = if (i == 0) 1_700_000_000_000L else 1_740_000_000_000L - (i * 1_000L)
            BeeperChatSummary(
                roomId = "!room_$i",
                title = "Friend $i",
                protocol = "gmessages-rcs",
                timestampMs = ts,
                senderEntityId = null,
                oneToOne = true
            )
        }

        // Page 2 (size 3, < 500): includes 1 duplicate roomId with newer ts and 2 new rooms
        val page2Chats = listOf(
            BeeperChatSummary(
                roomId = "!room_0", // duplicate with newer timestamp
                title = "Friend 0",
                protocol = "gmessages-rcs",
                timestampMs = 1_750_000_000_000L,
                senderEntityId = null,
                oneToOne = true
            ),
            BeeperChatSummary(
                roomId = "!room_500",
                title = "Friend 500",
                protocol = "whatsapp",
                timestampMs = 1_749_000_000_000L,
                senderEntityId = null,
                oneToOne = true
            ),
            BeeperChatSummary(
                roomId = "!room_501",
                title = "Friend 501",
                protocol = "instagramgo",
                timestampMs = 1_730_000_000_000L,
                senderEntityId = null,
                oneToOne = true
            )
        )

        val snapshot = BeeperSchemaAdapter.paginateChats(
            pageLimit = 500,
            maxTotalRows = 5_000
        ) { _, offset ->
            requestedOffsets.add(offset)
            when (offset) {
                0 -> BeeperChatPage(page1Chats, page1Chats.size, true)
                500 -> BeeperChatPage(page2Chats, page2Chats.size, true)
                else -> BeeperChatPage(emptyList(), 0, true)
            }
        }

        assertEquals(listOf(0, 500), requestedOffsets)
        assertEquals(2, snapshot.pagesFetched)
        assertFalse(snapshot.chatsTruncatedAt500)
        assertEquals(502, snapshot.chats.size) // 500 + 2 new (1 duplicate deduplicated)
        assertEquals("unsorted", snapshot.timestampOrderAnalysis.orderLabel)
        assertTrue(snapshot.timestampOrderAnalysis.outOfOrderAdjacentPairs > 0)
        // Sorted in memory descending by timestampMs
        assertEquals("!room_0", snapshot.chats[0].roomId)
        assertEquals(1_750_000_000_000L, snapshot.chats[0].timestampMs)
        assertEquals("!room_500", snapshot.chats[1].roomId)
    }

    @Test
    fun sortAwarePaginationStopsOnDuplicateOnlyPage() {
        val requestedOffsets = mutableListOf<Int>()

        // Unsorted 500-row page (ascending)
        val same500 = (0 until 500).map { i ->
            BeeperChatSummary(
                roomId = "!dup_$i",
                title = "Dup $i",
                protocol = "whatsapp",
                timestampMs = 1_740_000_000_000L + (i * 1_000L),
                senderEntityId = null,
                oneToOne = true
            )
        }

        val snapshot = BeeperSchemaAdapter.paginateChats(
            pageLimit = 500,
            maxTotalRows = 5_000
        ) { _, offset ->
            requestedOffsets.add(offset)
            BeeperChatPage(same500, same500.size, true)
        }

        // Fetched offset 0, then offset 500 returned 0 new roomIds -> stopped immediately
        assertEquals(listOf(0, 500), requestedOffsets)
        assertEquals(2, snapshot.pagesFetched)
        assertEquals(500, snapshot.chats.size)
        assertTrue(snapshot.warnings.any { it.contains("0 new roomIds") })
    }

    @Test
    fun safeProjectionsExcludeForbiddenContentColumns() {
        val forbidden = setOf("messagePreview", "text_content", "image_path", "video_path", "reactions")
        assertTrue(BeeperSchemaAdapter.CHATS_SAFE_PROJECTION.none { it in forbidden })
        assertTrue(BeeperSchemaAdapter.MESSAGES_SAFE_PROJECTION.none { it in forbidden })
    }
}
