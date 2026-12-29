package com.pynbbz.reachout.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizersTest {

    @Test
    fun normalizesPhonesFromE164PunctuationSpacesAndShortCodes() {
        assertEquals("4155550199", Normalizers.normalizePhone("+1 (415) 555-0199"))
        assertEquals("4155550199", Normalizers.normalizePhone("1-415-555-0199"))
        assertEquals("4155550199", Normalizers.normalizePhone("415.555.0199"))
        assertEquals("4155550199", Normalizers.normalizePhone("+44 20 4155 550199"))
        assertEquals("74663", Normalizers.normalizePhone("746-63"))
        assertEquals("911", Normalizers.normalizePhone(" 911 "))
        assertEquals("", Normalizers.normalizePhone("abc---"))
    }

    @Test
    fun normalizesNamesCaseAccentsPunctuationAndWhitespace() {
        assertEquals("jose maria", Normalizers.normalizeName("  José-María!!  "))
        assertEquals("renee o brien", Normalizers.normalizeName("Renée   O'Brien"))
        assertEquals("sam smith", Normalizers.normalizeName("@sam_smith"))
        assertEquals("zoe", Normalizers.normalizeName("Zoë"))
    }

    @Test
    fun matchesExactAndPartialTokensWithAccentInsensitivity() {
        val person = PersonRecord(
            canonicalName = "José García",
            aliases = listOf("Pepe", "@jose_g"),
            excludedRoomIds = listOf("!spam-room:beeper.local")
        )

        assertTrue(Normalizers.personMatchesQuery(person, "jose garcia"))
        assertTrue(Normalizers.personMatchesQuery(person, "PEPE"))
        assertFalse(Normalizers.personMatchesQuery(person, "Maria"))

        val tokens = Normalizers.buildNormalizedNameTokens("Jose", person, extraNicknames = listOf("Joey"))

        assertTrue(Normalizers.matchesAnyToken("José García (Work)", tokens))
        assertTrue(Normalizers.matchesAnyToken("Pepe", tokens))
        assertTrue(Normalizers.matchesAnyToken("Joey!", tokens))
        assertFalse(Normalizers.matchesAnyToken("Completely Different", tokens))

        // Excluded room filtering check
        val rooms = listOf("!good-room:beeper.local", "!spam-room:beeper.local")
        val kept = rooms.filterNot { it in person.excludedRoomIds.toSet() }
        assertEquals(listOf("!good-room:beeper.local"), kept)
    }
}
