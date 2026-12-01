package com.anindra.messages.ui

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
}
