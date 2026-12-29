package com.pynbbz.reachout.domain

import java.util.Locale

data class ParsedParamsResult(
    val params: Map<String, String> = emptyMap(),
    val error: String? = null
)

/**
 * Safely parses whitelisted query parameters from URL query strings and Android
 * ContentProvider `selection` + `selectionArgs` pairs without ever executing raw SQL.
 */
object QueryParamParser {

    val LAST_CONTACT_KEYS = setOf(
        "query",
        "phone",
        "direction",
        "include_groups",
        "include_calls",
        "include_sms",
        "connected_calls_only",
        "include_missed",
        "min_call_duration_sec",
        "expand_contacts",
        "no_cache"
    )

    val STALE_CONTACTS_KEYS = setOf(
        "older_than_days",
        "direction",
        "only_saved_people",
        "use_person_cadence",
        "include_groups",
        "include_calls",
        "include_sms",
        "connected_calls_only",
        "include_missed",
        "min_call_duration_sec",
        "expand_contacts",
        "no_cache"
    )

    private val FORBIDDEN_SQL_TOKENS = listOf(";", "--", "/*", "*/")
    private val AND_SPLIT_REGEX = Regex("(?i)\\s+AND\\s+")
    private val CONDITION_REGEX = Regex("^([a-zA-Z_][a-zA-Z0-9_]*)\\s*=\\s*(.+)$")

    fun parse(
        uriParams: Map<String, String?>,
        selection: String?,
        selectionArgs: Array<out String>?,
        allowedKeys: Set<String>
    ): ParsedParamsResult {
        val merged = LinkedHashMap<String, String>()

        // 1. Collect whitelisted URI query parameters
        for ((rawKey, rawValue) in uriParams) {
            val key = rawKey.trim().lowercase(Locale.ROOT)
            if (key in allowedKeys && rawValue != null) {
                merged[key] = rawValue
            }
        }

        // 2. Parse selection + selectionArgs if provided
        if (!selection.isNullOrBlank()) {
            val trimmedSelection = stripOuterParens(selection.trim())

            for (bad in FORBIDDEN_SQL_TOKENS) {
                if (trimmedSelection.contains(bad)) {
                    return ParsedParamsResult(
                        error = "Invalid selection syntax: forbidden token '$bad'"
                    )
                }
            }

            val clauses = AND_SPLIT_REGEX.split(trimmedSelection)
            var argIndex = 0
            val args = selectionArgs ?: emptyArray()

            for (rawClause in clauses) {
                val clause = stripOuterParens(rawClause.trim())
                if (clause.isEmpty()) {
                    return ParsedParamsResult(error = "Invalid empty clause in selection")
                }

                val match = CONDITION_REGEX.matchEntire(clause)
                    ?: return ParsedParamsResult(
                        error = "Unsupported selection clause '$clause'. Expected 'key = ?'"
                    )

                val key = match.groupValues[1].lowercase(Locale.ROOT)
                val rhs = match.groupValues[2].trim()

                if (key !in allowedKeys) {
                    return ParsedParamsResult(
                        error = "Unsupported selection parameter '$key'"
                    )
                }

                val value = when {
                    rhs == "?" -> {
                        if (argIndex >= args.size) {
                            return ParsedParamsResult(
                                error = "Missing selectionArg for parameter '$key' at index $argIndex"
                            )
                        }
                        args[argIndex++]
                    }
                    rhs.length >= 2 && rhs.startsWith("'") && rhs.endsWith("'") -> {
                        rhs.substring(1, rhs.length - 1).replace("''", "'")
                    }
                    rhs.length >= 2 && rhs.startsWith("\"") && rhs.endsWith("\"") -> {
                        rhs.substring(1, rhs.length - 1)
                    }
                    !rhs.contains(' ') -> rhs
                    else -> {
                        return ParsedParamsResult(
                            error = "Unsupported value expression '$rhs' for '$key'. Use '?' with selectionArgs."
                        )
                    }
                }

                merged[key] = value
            }
        }

        return ParsedParamsResult(params = merged)
    }

    fun parseBoolean(value: String?, default: Boolean): Boolean {
        if (value == null) return default
        return when (value.trim().lowercase(Locale.ROOT)) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> default
        }
    }

    fun parseInt(value: String?, default: Int, minValue: Int = 0): Int {
        val parsed = value?.trim()?.toIntOrNull() ?: return default
        return if (parsed < minValue) minValue else parsed
    }

    fun toLookupQuery(params: Map<String, String>, settings: AppSettings): LookupQuery {
        return LookupQuery(
            query = params["query"]?.trim().orEmpty(),
            phones = Normalizers.parseCommaSeparatedPhones(params["phone"]),
            direction = Direction.parseFilter(params["direction"]),
            includeGroups = parseBoolean(params["include_groups"], default = false),
            includeCalls = parseBoolean(params["include_calls"], default = true),
            includeSms = parseBoolean(params["include_sms"], default = true),
            connectedCallsOnly = parseBoolean(
                params["connected_calls_only"],
                default = settings.defaultConnectedCallsOnly
            ),
            includeMissed = parseBoolean(
                params["include_missed"],
                default = settings.defaultIncludeMissed
            ),
            minCallDurationSec = parseInt(
                params["min_call_duration_sec"],
                default = settings.defaultMinCallDurationSec,
                minValue = 0
            ),
            expandContacts = parseBoolean(
                params["expand_contacts"],
                default = settings.defaultExpandContacts
            ),
            noCache = parseBoolean(params["no_cache"], default = false)
        )
    }

    fun toStaleContactsQuery(params: Map<String, String>, settings: AppSettings): StaleContactsQuery {
        return StaleContactsQuery(
            olderThanDays = parseInt(params["older_than_days"], default = 14, minValue = 0),
            direction = Direction.parseFilter(params["direction"]),
            onlySavedPeople = parseBoolean(params["only_saved_people"], default = true),
            usePersonCadence = parseBoolean(params["use_person_cadence"], default = false),
            includeGroups = parseBoolean(params["include_groups"], default = false),
            includeCalls = parseBoolean(params["include_calls"], default = true),
            includeSms = parseBoolean(params["include_sms"], default = true),
            connectedCallsOnly = parseBoolean(
                params["connected_calls_only"],
                default = settings.defaultConnectedCallsOnly
            ),
            includeMissed = parseBoolean(
                params["include_missed"],
                default = settings.defaultIncludeMissed
            ),
            minCallDurationSec = parseInt(
                params["min_call_duration_sec"],
                default = settings.defaultMinCallDurationSec,
                minValue = 0
            ),
            expandContacts = parseBoolean(
                params["expand_contacts"],
                default = settings.defaultExpandContacts
            ),
            noCache = parseBoolean(params["no_cache"], default = false)
        )
    }

    private fun stripOuterParens(input: String): String {
        var s = input
        while (s.startsWith("(") && s.endsWith(")")) {
            // Only strip if the opening '(' matches the closing ')'
            var depth = 0
            var matchesWhole = true
            for (i in s.indices) {
                when (s[i]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                if (depth == 0 && i < s.lastIndex) {
                    matchesWhole = false
                    break
                }
            }
            if (matchesWhole && depth == 0) {
                s = s.substring(1, s.length - 1).trim()
            } else {
                break
            }
        }
        return s
    }
}
