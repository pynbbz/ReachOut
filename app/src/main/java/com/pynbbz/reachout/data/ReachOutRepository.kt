package com.pynbbz.reachout.data

import com.pynbbz.reachout.domain.BeeperChatSummary
import com.pynbbz.reachout.domain.LastContactResult
import com.pynbbz.reachout.domain.LookupQuery
import com.pynbbz.reachout.domain.Normalizers
import com.pynbbz.reachout.domain.PersonRecord
import com.pynbbz.reachout.domain.ResultMerger
import com.pynbbz.reachout.domain.SchemaEndpointReport
import com.pynbbz.reachout.domain.StaleContactRules
import com.pynbbz.reachout.domain.StaleContactsQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ReachOutRepository(
    val localDataStore: LocalDataStore,
    val beeperAdapter: BeeperSchemaAdapter,
    val contactsAdapter: ContactsAdapter,
    val callLogAdapter: CallLogAdapter,
    val smsAdapter: SmsAdapter,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun lookupLastContact(query: LookupQuery): LastContactResult = withContext(Dispatchers.IO) {
        val rawQuery = query.query.trim()
        val suppliedNormalizedPhones = query.phones
            .map(Normalizers::normalizePhone)
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())

        if (rawQuery.isEmpty() && suppliedNormalizedPhones.isEmpty()) {
            return@withContext LastContactResult.error(
                contactQuery = "",
                message = "Missing required 'query' or 'phone' parameter"
            )
        }

        val people = localDataStore.getPeopleSnapshot()
        val matchedPerson: PersonRecord? = if (rawQuery.isNotEmpty()) {
            people.firstOrNull { Normalizers.personMatchesQuery(it, rawQuery) }
        } else {
            people.firstOrNull { person ->
                person.phones.any { Normalizers.normalizePhone(it) in suppliedNormalizedPhones }
            }
        }

        val baseTokens = Normalizers.buildNormalizedNameTokens(rawQuery, matchedPerson)
        val combinedNormalizedPhones = LinkedHashSet<String>(suppliedNormalizedPhones)
        matchedPerson?.phones?.forEach { p ->
            Normalizers.normalizePhone(p).takeIf { it.isNotEmpty() }?.let(combinedNormalizedPhones::add)
        }

        val excludedRoomIds = matchedPerson?.excludedRoomIds?.toSet().orEmpty()
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        // 1. Expand contacts if enabled
        val expandedNicknames = mutableListOf<String>()
        if (query.expandContacts && baseTokens.isNotEmpty()) {
            val contactExpansion = contactsAdapter.expandContactIdentifiers(baseTokens)
            if (contactExpansion.error.isNotEmpty()) errors.add(contactExpansion.error)
            combinedNormalizedPhones.addAll(contactExpansion.normalizedPhones)
            expandedNicknames.addAll(contactExpansion.nicknames)
        }

        val fullNameTokens = Normalizers.buildNormalizedNameTokens(
            query = rawQuery,
            person = matchedPerson,
            extraNicknames = expandedNicknames
        )

        val candidates = mutableListOf<com.pynbbz.reachout.domain.InteractionEvent>()
        var directionSearchExhausted = false

        // 2. Beeper Android lookup
        val beeperResult = beeperAdapter.lookupMatchingRooms(
            normalizedNameTokens = fullNameTokens,
            excludedRoomIds = excludedRoomIds,
            direction = query.direction,
            includeGroups = query.includeGroups,
            noCache = query.noCache
        )
        candidates.addAll(beeperResult.events)
        warnings.addAll(beeperResult.warnings)
        if (beeperResult.error.isNotEmpty()) errors.add(beeperResult.error)
        if (beeperResult.directionSearchExhausted) directionSearchExhausted = true

        // 3. Carrier Call Log lookup
        if (query.includeCalls) {
            val callResult = callLogAdapter.queryCalls(
                normalizedPhones = combinedNormalizedPhones,
                normalizedNameTokens = fullNameTokens,
                connectedCallsOnly = query.connectedCallsOnly,
                includeMissed = query.includeMissed,
                minCallDurationSec = query.minCallDurationSec
            )
            candidates.addAll(callResult.events)
            if (callResult.error.isNotEmpty()) errors.add(callResult.error)
        }

        // 4. SMS fallback lookup
        if (query.includeSms) {
            val fallbackTitle = matchedPerson?.canonicalName ?: rawQuery
            val smsResult = smsAdapter.querySms(
                normalizedPhones = combinedNormalizedPhones,
                fallbackDisplayTitle = fallbackTitle
            )
            candidates.addAll(smsResult.events)
            if (smsResult.error.isNotEmpty()) errors.add(smsResult.error)
        }

        val contactQueryLabel = rawQuery.ifEmpty { query.phones.joinToString(",") }

        ResultMerger.merge(
            contactQuery = contactQueryLabel,
            candidates = candidates,
            directionFilter = query.direction,
            nowMillis = clock(),
            directionSearchExhausted = directionSearchExhausted,
            errors = errors,
            warnings = warnings,
            matchedPersonId = matchedPerson?.id,
            cadenceDays = matchedPerson?.cadenceDays
        )
    }

    suspend fun findStaleContacts(query: StaleContactsQuery): List<LastContactResult> =
        withContext(Dispatchers.IO) {
            val results = mutableListOf<LastContactResult>()

            if (query.onlySavedPeople) {
                val people = localDataStore.getPeopleSnapshot()
                // Prime Beeper cache once for the batch if noCache is set
                if (query.noCache) {
                    beeperAdapter.fetchChats(noCache = true)
                }
                for (person in people) {
                    val res = lookupLastContact(
                        LookupQuery(
                            query = person.canonicalName,
                            phones = person.phones,
                            direction = query.direction,
                            includeGroups = query.includeGroups,
                            includeCalls = query.includeCalls,
                            includeSms = query.includeSms,
                            connectedCallsOnly = query.connectedCallsOnly,
                            includeMissed = query.includeMissed,
                            minCallDurationSec = query.minCallDurationSec,
                            expandContacts = query.expandContacts,
                            noCache = false // Reuse the freshly primed snapshot within batch
                        )
                    )
                    if (StaleContactRules.isStale(
                            result = res,
                            personCadenceDays = person.cadenceDays,
                            fallbackOlderThanDays = query.olderThanDays,
                            usePersonCadence = query.usePersonCadence
                        )
                    ) {
                        results.add(res)
                    }
                }
            } else {
                val chatsSnapshot = beeperAdapter.fetchChats(noCache = query.noCache)
                val uniqueTargets = chatsSnapshot.chats
                    .filter { chat ->
                        if (chatsSnapshot.oneToOneColumnPresent) chat.oneToOne == true else true
                    }
                    .filter { it.title.isNotBlank() }
                    .distinctBy { Normalizers.normalizeName(it.title) }

                for (chat in uniqueTargets) {
                    val res = lookupLastContact(
                        LookupQuery(
                            query = chat.title,
                            direction = query.direction,
                            includeGroups = false,
                            includeCalls = query.includeCalls,
                            includeSms = query.includeSms,
                            connectedCallsOnly = query.connectedCallsOnly,
                            includeMissed = query.includeMissed,
                            minCallDurationSec = query.minCallDurationSec,
                            expandContacts = query.expandContacts,
                            noCache = false
                        )
                    )
                    if (StaleContactRules.isStale(
                            result = res,
                            personCadenceDays = res.cadenceDays,
                            fallbackOlderThanDays = query.olderThanDays,
                            usePersonCadence = query.usePersonCadence
                        )
                    ) {
                        results.add(res)
                    }
                }
            }

            // Oldest first: never-found (found=false) first, then oldest lastTsMs ascending
            results.sortedWith(
                compareBy<LastContactResult> { it.found }
                    .thenBy { it.lastTsMs }
                    .thenBy { it.contactQuery.lowercase() }
            )
        }

    suspend fun getRecentDirectBeeperChats(noCache: Boolean = true): BeeperChatsSnapshot =
        withContext(Dispatchers.IO) {
            val snap = beeperAdapter.fetchChats(noCache = noCache)
            val filtered = if (snap.oneToOneColumnPresent) {
                snap.chats.filter { it.oneToOne == true }
            } else {
                snap.chats
            }.sortedByDescending { it.timestampMs ?: 0L }
            snap.copy(chats = filtered)
        }

    suspend fun inspectBeeperSchema(): List<SchemaEndpointReport> = withContext(Dispatchers.IO) {
        beeperAdapter.inspectSchema()
    }
}
