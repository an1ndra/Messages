package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Google Messages paints an unnamed group as two stacked initials, a named
 * group as its own initial, a saved contact as their initial, and a bare
 * number as the silhouette.
 */
class ConversationAvatarSpecTest {

    @Test
    fun anUnnamedGroupStacksTheFirstTwoMembers() {
        val spec = conversationAvatarSpec("Alex, Mom, Bank", "+1555", "", isGroup = true)
        assertTrue(spec.isGroup)
        assertEquals(listOf("A", "M", "B"), spec.initials)
    }

    @Test
    fun aOneToOneContactNameWithACommaIsNotAGroup() {
        val spec = conversationAvatarSpec("McDonald, Fergus", "+1555772010", "")
        assertFalse(spec.isGroup)
        assertEquals(listOf("M"), spec.initials)
        assertEquals("+1555772010", spec.key)
    }

    @Test
    fun onlyRealGroupsAreGroups() {
        assertFalse(conversationIsGroup("", emptyList()))
        assertFalse(conversationIsGroup("", listOf("+1555772010")))
        assertTrue(conversationIsGroup("", listOf("+1555772010", "+1555772011")))
        assertTrue(conversationIsGroup("Weekend", listOf("+1555772010")))
    }

    @Test
    fun theGeneratedMemberListAlsoStacks() {
        // Our groups store the members' names in groupTitle, so the generated
        // title must stack rather than read as a group name.
        val spec = conversationAvatarSpec("Alex", "+1555", "Alex, Mom, Bank")
        assertTrue(spec.isGroup)
        assertEquals(listOf("A", "M", "B"), spec.initials)
    }

    @Test
    fun aNamedGroupUsesItsOwnInitial() {
        val spec = conversationAvatarSpec("Alex, Mom", "+1555", "Weekend")
        assertTrue(spec.isGroup)
        assertEquals(listOf("W"), spec.initials)
    }

    @Test
    fun aContactUsesTheirInitialAndANumberKeepsTheSilhouette() {
        val contact = conversationAvatarSpec("Prize Team", "+1555772010", "")
        assertFalse(contact.isGroup)
        assertEquals(listOf("P"), contact.initials)

        val number = conversationAvatarSpec("+1555772010", "+1555772010", "")
        assertTrue(number.initials.isEmpty())
    }
}
