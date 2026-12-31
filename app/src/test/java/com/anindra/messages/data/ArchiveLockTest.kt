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
    fun archivedNotificationsAreRedactedOnlyWhileLockIsOn() {
        assertTrue(ArchiveLockGate.hidesNotification(archived = true, archiveLockEnabled = true))
        assertFalse(ArchiveLockGate.hidesNotification(archived = true, archiveLockEnabled = false))
        assertFalse(ArchiveLockGate.hidesNotification(archived = false, archiveLockEnabled = true))
        assertFalse(ArchiveLockGate.hidesNotification(archived = false, archiveLockEnabled = false))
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

    @Test
    fun archiveSessionChangesAreObservableToComposedScreens() {
        ArchiveLockSession.clear()
        assertFalse(ArchiveLockSession.unlocked.value)
        ArchiveLockSession.grant()
        assertTrue(ArchiveLockSession.isUnlocked())
        assertTrue(ArchiveLockSession.unlocked.value)
        ArchiveLockSession.clear()
        assertFalse(ArchiveLockSession.isUnlocked())
        assertFalse(ArchiveLockSession.unlocked.value)
    }

    @Test
    fun starredSearchCarriesTheArchivedFlagForGating() {
        val repo = java.io.File("").absoluteFile
            .let { f -> generateSequence(f) { it.parentFile }.map { java.io.File(it, "app/src/main") }.firstOrNull { it.isDirectory } }
            ?: error("app/src/main not found")
        val source = java.io.File(repo, "java/com/anindra/messages/data/Repository.kt").readText()
        assertTrue(source.contains("c.archived"))
        assertTrue(source.contains("includeArchived || !archived"))
    }

    @Test
    fun bothConversationListsReadTheLiveArchiveSession() {
        val main = java.io.File("").absoluteFile
            .let { f -> generateSequence(f) { it.parentFile }.map { java.io.File(it, "app/src/main") }.firstOrNull { it.isDirectory } }
            ?: error("app/src/main not found")
        listOf(
            "java/com/anindra/messages/ui/ConversationsScreen.kt",
            "java/com/anindra/messages/ui/legacy/LegacyConversationsScreen.kt"
        ).forEach { path ->
            val source = java.io.File(main, path).readText()
            assertTrue("$path must collect the live archive session", source.contains("ArchiveLockSession.unlocked.collectAsStateWithLifecycle()"))
            assertFalse("$path must not keep a local archive unlock copy", source.contains("var archiveUnlocked by remember"))
            assertTrue("$path must hide sealed rows from selection", source.contains("ConversationSelection\n") || source.contains("ConversationSelection."))
            assertTrue("$path must pass selectable ids to bulk delete", source.contains("trashTargets(selectedIds, selectableIds)"))
        }
    }
}
