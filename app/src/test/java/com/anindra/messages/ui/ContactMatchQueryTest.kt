package com.anindra.messages.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Google Messages matches a word start in the name, not any substring: typing
 * "T" found "Prize Team" and "T1", but not "Dr. Patel Clinic".
 */
class ContactMatchQueryTest {

    @Test
    fun aWordStartMatches() {
        assertTrue(contactMatchesQuery("Prize Team", "+1555772010", "T"))
        assertTrue(contactMatchesQuery("T1", "198", "t"))
        assertTrue(contactMatchesQuery("Dr. Patel Clinic", "+1555773020", "Patel"))
    }

    @Test
    fun anInnerLetterDoesNotMatch() {
        assertFalse(contactMatchesQuery("Dr. Patel Clinic", "+1555773020", "T"))
        assertFalse(contactMatchesQuery("MY-BANK Alerts", "+1555772020", "T"))
        assertFalse(contactMatchesQuery("Rewards Dept", "+1555772030", "T"))
    }

    @Test
    fun digitsStillFindTheNumber() {
        assertTrue(contactMatchesQuery("Alex", "+1555771030", "771"))
        assertFalse(contactMatchesQuery("Alex", "+1555771030", "999"))
        assertTrue(contactMatchesQuery("Anyone", "+1555", ""))
    }

    @Test
    fun aQueryWithLettersIsNotReadAsANumber() {
        // "t1" is a name search. Reading its "1" as a number filter listed every
        // contact whose number contains a 1, which is most of an address book —
        // typing "t1" showed Mom, Nina, Priya, Rewards and Sarah above the very
        // contact it was looking for.
        assertTrue(contactMatchesQuery("T1", "198", "t1"))
        assertFalse(contactMatchesQuery("Mom", "+1555771050", "t1"))
        assertFalse(contactMatchesQuery("Priya Raman", "+1555775010", "t1"))
        assertFalse(contactMatchesQuery("Sarah Chen", "+1555774010", "t1"))
    }

    @Test
    fun aQueryOfDigitsOnlyStillFindsTheNumber() {
        assertTrue(contactMatchesQuery("Mom", "+1555771050", "771050"))
        assertTrue(contactMatchesQuery("T1", "198", "198"))
    }

    @Test
    fun theMatchedWordStartIsTheOnlyHighlightedRun() {
        val team = highlightedName("Prize Team", "T", Color.Red)
        assertEquals("Prize Team", team.text)
        assertEquals(1, team.spanStyles.size)
        assertEquals(6, team.spanStyles.first().start)
        assertEquals(7, team.spanStyles.first().end)

        val t1 = highlightedName("T1", "T", Color.Red)
        assertEquals(0, t1.spanStyles.first().start)
        assertEquals(1, t1.spanStyles.first().end)

        val none = highlightedName("Alex", "T", Color.Red)
        assertTrue(none.spanStyles.isEmpty())
    }

    @Test
    fun anAvatarTakesTheFirstLetterLikeGoogleMessages() {
        assertEquals("P", avatarInitials("Prize Team"))
        assertEquals("T", avatarInitials("T1"))
        assertEquals("A", avatarInitials("Alex"))
        assertEquals("D", avatarInitials("Dr. Patel Clinic"))
        assertEquals(null, avatarInitials(null))
        assertEquals(null, avatarInitials("+1555771030"))
    }
}
