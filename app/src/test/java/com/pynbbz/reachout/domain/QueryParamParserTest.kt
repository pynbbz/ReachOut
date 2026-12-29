package com.pynbbz.reachout.domain

import com.pynbbz.reachout.data.BeeperSchemaAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryParamParserTest {

    @Test
    fun parsesSelectionAndSelectionArgsAndMergesWithUriParams() {
        val parsed = QueryParamParser.parse(
            uriParams = mapOf("include_calls" to "false", "unknown_param" to "ignored"),
            selection = "query = ? AND direction = ?",
            selectionArgs = arrayOf("Sam O'Brien", "out"),
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )

        assertNull(parsed.error)
        assertEquals("Sam O'Brien", parsed.params["query"])
        assertEquals("out", parsed.params["direction"])
        assertEquals("false", parsed.params["include_calls"])
        assertNull(parsed.params["unknown_param"])

        val query = QueryParamParser.toLookupQuery(parsed.params, AppSettings())
        assertEquals("Sam O'Brien", query.query)
        assertEquals(Direction.OUT, query.direction)
        assertEquals(false, query.includeCalls)
        assertEquals(true, query.includeSms)
    }

    @Test
    fun supportsParenthesizedSelectionAndQuotedLiterals() {
        val parsed = QueryParamParser.parse(
            uriParams = emptyMap(),
            selection = "(query = ? AND include_groups = 'true')",
            selectionArgs = arrayOf("Alex"),
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )

        assertNull(parsed.error)
        assertEquals("Alex", parsed.params["query"])
        assertEquals("true", parsed.params["include_groups"])
    }

    @Test
    fun rejectsSqlInjectionUnknownKeysAndMissingSelectionArgs() {
        val sqli = QueryParamParser.parse(
            uriParams = emptyMap(),
            selection = "query = ?; DROP TABLE chats --",
            selectionArgs = arrayOf("Sam"),
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )
        assertNotNull(sqli.error)

        val unknownKey = QueryParamParser.parse(
            uriParams = emptyMap(),
            selection = "body = ?",
            selectionArgs = arrayOf("secret"),
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )
        assertNotNull(unknownKey.error)
        assertTrue(unknownKey.error!!.contains("Unsupported selection parameter"))

        val missingArg = QueryParamParser.parse(
            uriParams = emptyMap(),
            selection = "query = ? AND direction = ?",
            selectionArgs = arrayOf("Sam"),
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )
        assertNotNull(missingArg.error)
        assertTrue(missingArg.error!!.contains("Missing selectionArg"))

        val orClause = QueryParamParser.parse(
            uriParams = emptyMap(),
            selection = "query = 'Sam' OR 1 = 1",
            selectionArgs = null,
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )
        assertNotNull(orClause.error)
    }

    @Test
    fun resolvesBeeperColumnsExactFirstThenCaseInsensitiveFallback() {
        val colsExact = arrayOf("room_id", "roomId", "Display_Name", "ONE_TO_ONE")
        assertEquals(1, BeeperSchemaAdapter.resolveColumnIndex(colsExact, BeeperSchemaAdapter.CHAT_ROOM_ID_CANDIDATES))
        assertEquals(2, BeeperSchemaAdapter.resolveColumnIndex(colsExact, BeeperSchemaAdapter.CHAT_TITLE_CANDIDATES))
        assertEquals(3, BeeperSchemaAdapter.resolveColumnIndex(colsExact, BeeperSchemaAdapter.CHAT_ONE_TO_ONE_CANDIDATES))

        val boolCursor = FakeCursor(
            columns = arrayOf("b_int1", "b_int0", "b_str_true", "b_str_0", "b_invalid"),
            rows = listOf(arrayOf(1, 0, "TRUE", "0", "maybe"))
        )
        boolCursor.moveToFirst()
        assertEquals(true, BeeperSchemaAdapter.readSafeBoolean(boolCursor, 0))
        assertEquals(false, BeeperSchemaAdapter.readSafeBoolean(boolCursor, 1))
        assertEquals(true, BeeperSchemaAdapter.readSafeBoolean(boolCursor, 2))
        assertEquals(false, BeeperSchemaAdapter.readSafeBoolean(boolCursor, 3))
        assertNull(BeeperSchemaAdapter.readSafeBoolean(boolCursor, 4))
    }
}
