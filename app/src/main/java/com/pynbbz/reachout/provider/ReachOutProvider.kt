package com.pynbbz.reachout.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import com.pynbbz.reachout.ReachOutApp
import com.pynbbz.reachout.domain.AppSettings
import com.pynbbz.reachout.domain.LastContactResult
import com.pynbbz.reachout.domain.QueryParamParser
import com.pynbbz.reachout.domain.SchemaEndpointReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ReachOutProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.pynbbz.reachout.provider"

        const val PATH_LAST_CONTACT = "last_contact"
        const val PATH_STALE_CONTACTS = "stale_contacts"
        const val PATH_SCHEMA = "schema"

        private const val CODE_LAST_CONTACT = 1
        private const val CODE_STALE_CONTACTS = 2
        private const val CODE_SCHEMA = 3

        val LAST_CONTACT_COLUMNS = arrayOf(
            "found",
            "contact_query",
            "matched_title",
            "source",
            "protocol",
            "direction",
            "last_ts_sec",
            "last_ts_ms",
            "elapsed_seconds",
            "days_int",
            "elapsed_human",
            "room_id",
            "phone_number",
            "duration_sec",
            "direction_search_exhausted",
            "error",
            "breakdown_json"
        )

        /**
         * Optional extra columns selectable explicitly via `projection` (`Columns` in Tasker)
         * without altering the default 17-column schema or column order.
         */
        val OPTIONAL_LAST_CONTACT_COLUMNS = setOf("cadence_days")

        val SCHEMA_COLUMNS = arrayOf(
            "endpoint",
            "row_count",
            "column_names",
            "column_types_json",
            "sample_timestamp_format",
            "error"
        )

        private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, PATH_LAST_CONTACT, CODE_LAST_CONTACT)
            addURI(AUTHORITY, PATH_STALE_CONTACTS, CODE_STALE_CONTACTS)
            addURI(AUTHORITY, PATH_SCHEMA, CODE_SCHEMA)
        }

        private val json = Json { encodeDefaults = true }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val ctx = context ?: throw IllegalStateException("Provider context unavailable")
        val container = ReachOutApp.containerFrom(ctx)
        val callingUid = Binder.getCallingUid()

        val settings = runBlocking(Dispatchers.IO) {
            val token = Binder.clearCallingIdentity()
            try {
                container.localDataStore.getSettingsSnapshot()
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }

        verifyCaller(ctx, callingUid, settings)

        val identityToken = Binder.clearCallingIdentity()
        return try {
            when (uriMatcher.match(uri)) {
                CODE_LAST_CONTACT -> handleLastContact(uri, projection, selection, selectionArgs, settings, container)
                CODE_STALE_CONTACTS -> handleStaleContacts(uri, projection, selection, selectionArgs, settings, container)
                CODE_SCHEMA -> handleSchema(projection, container)
                else -> throw IllegalArgumentException("Unsupported URI: $uri")
            }
        } finally {
            Binder.restoreCallingIdentity(identityToken)
        }
    }

    private fun verifyCaller(
        context: android.content.Context,
        callingUid: Int,
        settings: AppSettings
    ) {
        if (callingUid == Process.myUid()) return
        if (callingUid == Process.SHELL_UID && settings.allowAdbShellQueries) return

        val callerPackages = context.packageManager.getPackagesForUid(callingUid) ?: emptyArray()
        val allowedSet = settings.allowedCallerPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        if (callerPackages.any { it in allowedSet }) return

        throw SecurityException(
            "Unauthorized caller UID=$callingUid packages=${callerPackages.joinToString(",")}"
        )
    }

    private fun handleLastContact(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        settings: AppSettings,
        container: com.pynbbz.reachout.AppContainer
    ): Cursor {
        val uriParams = extractUriQueryParams(uri)
        val parsed = QueryParamParser.parse(
            uriParams = uriParams,
            selection = selection,
            selectionArgs = selectionArgs,
            allowedKeys = QueryParamParser.LAST_CONTACT_KEYS
        )

        val result = if (parsed.error != null) {
            LastContactResult.error(
                contactQuery = uriParams["query"].orEmpty(),
                message = parsed.error
            )
        } else {
            val lookupQuery = QueryParamParser.toLookupQuery(parsed.params, settings)
            runBlocking(Dispatchers.IO) {
                container.repository.lookupLastContact(lookupQuery)
            }
        }

        return buildLastContactCursor(listOf(result), projection)
    }

    private fun handleStaleContacts(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        settings: AppSettings,
        container: com.pynbbz.reachout.AppContainer
    ): Cursor {
        val uriParams = extractUriQueryParams(uri)
        val parsed = QueryParamParser.parse(
            uriParams = uriParams,
            selection = selection,
            selectionArgs = selectionArgs,
            allowedKeys = QueryParamParser.STALE_CONTACTS_KEYS
        )

        if (parsed.error != null) {
            return buildLastContactCursor(
                listOf(LastContactResult.error(contactQuery = "", message = parsed.error)),
                projection
            )
        }

        val staleQuery = QueryParamParser.toStaleContactsQuery(parsed.params, settings)
        val results = runBlocking(Dispatchers.IO) {
            container.repository.findStaleContacts(staleQuery)
        }
        return buildLastContactCursor(results, projection)
    }

    private fun handleSchema(
        projection: Array<out String>?,
        container: com.pynbbz.reachout.AppContainer
    ): Cursor {
        val reports = runBlocking(Dispatchers.IO) {
            container.repository.inspectBeeperSchema()
        }
        return buildSchemaCursor(reports, projection)
    }

    private fun extractUriQueryParams(uri: Uri): Map<String, String?> {
        val map = LinkedHashMap<String, String?>()
        for (name in uri.queryParameterNames) {
            map[name] = uri.getQueryParameter(name)
        }
        return map
    }

    private fun buildLastContactCursor(
        results: List<LastContactResult>,
        projection: Array<out String>?
    ): MatrixCursor {
        val columns = resolveProjection(
            requested = projection,
            defaultColumns = LAST_CONTACT_COLUMNS,
            optionalColumns = OPTIONAL_LAST_CONTACT_COLUMNS
        )
        val cursor = MatrixCursor(columns, results.size)

        for (r in results) {
            val rowMap = mapOf<String, Any>(
                "found" to if (r.found) 1 else 0,
                "contact_query" to r.contactQuery,
                "matched_title" to r.matchedTitle,
                "source" to r.source.wireValue,
                "protocol" to r.protocol,
                "direction" to r.direction.wireValue,
                "last_ts_sec" to r.lastTsSec,
                "last_ts_ms" to r.lastTsMs,
                "elapsed_seconds" to r.elapsedSeconds,
                "days_int" to r.daysInt,
                "elapsed_human" to r.elapsedHuman,
                "room_id" to r.roomId,
                "phone_number" to r.phoneNumber,
                "duration_sec" to r.durationSec,
                "direction_search_exhausted" to if (r.directionSearchExhausted) 1 else 0,
                "error" to r.error,
                "breakdown_json" to r.breakdownJson,
                "cadence_days" to (r.cadenceDays ?: 0)
            )
            cursor.addRow(columns.map { col -> rowMap[col] ?: "" }.toTypedArray())
        }
        return cursor
    }

    private fun buildSchemaCursor(
        reports: List<SchemaEndpointReport>,
        projection: Array<out String>?
    ): MatrixCursor {
        val columns = resolveProjection(
            requested = projection,
            defaultColumns = SCHEMA_COLUMNS,
            optionalColumns = emptySet()
        )
        val cursor = MatrixCursor(columns, reports.size)

        for (rep in reports) {
            val errorOrNotes = buildString {
                if (rep.error.isNotEmpty()) append(rep.error)
                if (rep.notes.isNotEmpty()) {
                    if (isNotEmpty()) append(" | ")
                    append(rep.notes.joinToString("; "))
                }
            }
            val rowMap = mapOf<String, Any>(
                "endpoint" to rep.endpoint,
                "row_count" to rep.rowCount,
                "column_names" to rep.columnNames.joinToString(","),
                "column_types_json" to json.encodeToString(rep.columnTypes),
                "sample_timestamp_format" to rep.sampleTimestampFormat,
                "error" to errorOrNotes
            )
            cursor.addRow(columns.map { col -> rowMap[col] ?: "" }.toTypedArray())
        }
        return cursor
    }

    private fun resolveProjection(
        requested: Array<out String>?,
        defaultColumns: Array<String>,
        optionalColumns: Set<String>
    ): Array<String> {
        if (requested.isNullOrEmpty()) return defaultColumns
        val allowedSet = defaultColumns.toSet() + optionalColumns
        val filtered = requested.filter { it in allowedSet }
        return if (filtered.isEmpty()) defaultColumns else filtered.toTypedArray()
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("ReachOutProvider is strictly read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("ReachOutProvider is strictly read-only")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        throw UnsupportedOperationException("ReachOutProvider is strictly read-only")
    }
}
