package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A backup's MMS thread becomes a group when more than one person remains after
 * dropping this device's own numbers, and its identity must not depend on the
 * order or formatting of the addresses.
 */
class ImportGroupsTest {

    @Test
    fun theGroupIsEveryoneButUs() {
        val members = ImportGroups.members(
            sender = "+15550001111",
            recipients = listOf("+15550001111", "+15550002222", "+15550003333", "+15559999999"),
            ownNumbers = listOf("+1 555 999 9999")
        )
        assertEquals(listOf("+15550001111", "+15550002222", "+15550003333"), members)
    }

    @Test
    fun aThreadWithOnePersonStaysOneToOne() {
        val members = ImportGroups.members(
            sender = "+15550001111",
            recipients = listOf("+15550001111", "+15559999999"),
            ownNumbers = listOf("+15559999999")
        )
        assertEquals(listOf("+15550001111"), members)
    }

    @Test
    fun theKeyIgnoresOrderAndSpacing() {
        val a = ImportGroups.members(
            "+15550001111", listOf("+15550001111", "(555) 000-2222"), emptyList()
        )
        val b = ImportGroups.members(
            "+1 555 000 1111", listOf("(555) 000-2222", "+1 555 000 1111"), emptyList()
        )
        assertEquals(ImportGroups.key(a), ImportGroups.key(b))
        assertTrue(ImportGroups.key(a).isNotBlank())
    }
}
