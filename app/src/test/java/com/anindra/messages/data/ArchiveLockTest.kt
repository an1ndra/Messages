package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveLockTest {

    private fun convo(id: Long, archived: Boolean, block: Boolean = false) = Conversation(
        id = id,
        address = "+1555000$id",
        name = "Name$id",
        snippet = "snippet $id",
        timestamp = id,
        unreadCount = 0,
        isMe = false,
        archived = archived,
        blocked = block
    )

    private val all = listOf(
        convo(1, archived = false),
        convo(2, archived = true),
        convo(3, archived = true, block = true)
    )

    @Test
    fun lockOffAllowsArchivedWithoutAsking() {
        assertTrue(ArchiveLockGate.allowsArchived(archiveLockEnabled = false, sessionUnlocked = false))
        assertFalse(ArchiveLockGate.isSealed(archived = true, archiveLockEnabled = false, sessionUnlocked = false))
    }

    @Test
    fun lockOnAsksUntilTheSessionUnlocks() {
        assertFalse(ArchiveLockGate.allowsArchived(archiveLockEnabled = true, sessionUnlocked = false))
        assertTrue(ArchiveLockGate.allowsArchived(archiveLockEnabled = true, sessionUnlocked = true))
        assertTrue(ArchiveLockGate.isSealed(archived = true, archiveLockEnabled = true, sessionUnlocked = false))
        assertFalse(ArchiveLockGate.isSealed(archived = true, archiveLockEnabled = true, sessionUnlocked = true))
        assertFalse(ArchiveLockGate.isSealed(archived = false, archiveLockEnabled = true, sessionUnlocked = false))
    }

    @Test
    fun defaultsKeepArchivedOutOfTheMainList() {
        val ids = ConversationList.filter(all, showArchived = false, query = "", snippetFor = { it.snippet })
            .map { it.id }
        assertEquals(listOf(1L), ids)
        assertEquals(
            listOf(2L),
            ConversationList.filter(all, showArchived = true, query = "", snippetFor = { it.snippet }).map { it.id }
        )
    }

    @Test
    fun showArchivedInMainKeepsArchivedChatsInTheList() {
        val ids = ConversationList.filter(
            all, showArchived = false, query = "", snippetFor = { it.snippet },
            showArchivedInMain = true
        ).map { it.id }
        assertEquals(listOf(1L, 2L), ids)
    }

    @Test
    fun sealedArchivedChatsDoNotMatchSearch() {
        val sealed = ConversationList.filter(
            all, showArchived = false, query = "Name2", snippetFor = { it.snippet },
            showArchivedInMain = true, archivedSealed = true
        )
        assertTrue(sealed.isEmpty())
        val unlocked = ConversationList.filter(
            all, showArchived = false, query = "Name2", snippetFor = { it.snippet },
            showArchivedInMain = true, archivedSealed = false
        )
        assertEquals(listOf(2L), unlocked.map { it.id })
    }
}
