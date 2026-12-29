package com.pynbbz.reachout.domain

import java.text.Normalizer
import java.util.Locale

object Normalizers {

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val PUNCTUATION_REGEX = Regex("[^\\p{L}\\p{N}\\s]+")
    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Normalizes a person name, alias, or chat title:
     * lowercase, trim, Unicode NFD decomposition to strip accents,
     * replace punctuation with spaces, and collapse extra whitespace.
     */
    fun normalizeName(input: String?): String {
        if (input.isNullOrBlank()) return ""
        val decomposed = Normalizer.normalize(input.trim(), Normalizer.Form.NFD)
        val noAccents = DIACRITICS_REGEX.replace(decomposed, "")
        val lower = noAccents.lowercase(Locale.ROOT)
        val noPunct = PUNCTUATION_REGEX.replace(lower, " ")
        return WHITESPACE_REGEX.replace(noPunct, " ").trim()
    }

    /**
     * Strips all non-digits and keeps the trailing 10 digits.
     * Short codes or numbers shorter than 10 digits keep their full stripped digit string.
     */
    fun normalizePhone(input: String?): String {
        if (input.isNullOrBlank()) return ""
        val digits = buildString(input.length) {
            for (ch in input) {
                if (ch in '0'..'9') append(ch)
            }
        }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    fun parseCommaSeparatedPhones(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Returns true if [candidateTitle] matches any normalized query/alias token,
     * supporting exact match and partial match (word or substring for tokens >= 2 chars).
     */
    fun matchesAnyToken(candidateTitle: String?, normalizedTokens: Set<String>): Boolean {
        val normalizedCandidate = normalizeName(candidateTitle)
        if (normalizedCandidate.isEmpty() || normalizedTokens.isEmpty()) return false

        for (token in normalizedTokens) {
            if (token.isEmpty()) continue
            if (normalizedCandidate == token) return true
            if (token.length >= 2 && normalizedCandidate.contains(token)) return true
        }
        return false
    }

    /**
     * Checks if a stored [PersonRecord] matches a query string by canonicalName or any alias.
     */
    fun personMatchesQuery(person: PersonRecord, query: String): Boolean {
        val normQuery = normalizeName(query)
        if (normQuery.isEmpty()) return false
        if (normalizeName(person.canonicalName) == normQuery) return true
        return person.aliases.any { normalizeName(it) == normQuery }
    }

    /**
     * Expands a query and optional matched [PersonRecord] + extra contact nicknames into
     * a normalized set of name matching tokens.
     */
    fun buildNormalizedNameTokens(
        query: String,
        person: PersonRecord?,
        extraNicknames: Collection<String> = emptyList()
    ): Set<String> {
        val tokens = LinkedHashSet<String>()
        normalizeName(query).takeIf { it.isNotEmpty() }?.let(tokens::add)
        if (person != null) {
            normalizeName(person.canonicalName).takeIf { it.isNotEmpty() }?.let(tokens::add)
            person.aliases.forEach { alias ->
                normalizeName(alias).takeIf { it.isNotEmpty() }?.let(tokens::add)
            }
        }
        extraNicknames.forEach { nick ->
            normalizeName(nick).takeIf { it.isNotEmpty() }?.let(tokens::add)
        }
        return tokens
    }
}
