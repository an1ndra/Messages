package com.anindra.messages.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #780: a provider restore can write thousands of rows while the app is already
 * running its first sync, and two identical incoming SMS can arrive within two
 * minutes. Neither may leave messages missing from the local database.
 *
 * Pinned at the source level because the sync runs against a live
 * ContentResolver, which plain JVM tests do not have.
 */
class ProviderSyncCompletenessTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private val repository: String by lazy {
        File(root, "app/src/main/java/com/anindra/messages/data/Repository.kt").readText()
    }

    @Test
    fun aSyncRequestedDuringARunningPassIsQueuedNotDropped() {
        val sync = repository.substringAfter("fun syncFromSystem()")
            .substringBefore("private data class ProviderSms")
        assertTrue(
            "syncFromSystem must mark a pending pass when a sync is already running",
            sync.contains("syncPending.set(true)") &&
                sync.indexOf("syncPending.set(true)") < sync.indexOf("syncExecutor.execute")
        )
        val finallyBlock = sync.substringAfter("} finally {")
        assertTrue(
            "the finished pass must start the queued pass",
            finallyBlock.contains("syncPending.getAndSet(false)") &&
                finallyBlock.contains("syncFromSystem()")
        )
    }

    @Test
    fun requeryDuringASyncAlsoQueuesTheNextPass() {
        val requery = repository.substringAfter("fun requeryFromSystem()")
            .substringBefore("private fun refreshConversationSnippets")
        assertTrue(
            "requeryFromSystem must not drop a request while a sync is in flight",
            requery.contains("syncRunning || databaseSwapInProgress") &&
                requery.contains("syncPending.set(true)")
        )
    }

    @Test
    fun aDatabaseSwapResumesAnyPendingSync() {
        val endSwap = repository.substringAfter("private fun endDatabaseSwap()")
            .substringBefore("private fun linkProviderId")
        assertTrue(
            "finishing a restore swap must run a sync requested during it",
            endSwap.contains("databaseSwapInProgress = false") &&
                endSwap.contains("syncPending.getAndSet(false)") &&
                endSwap.contains("syncFromSystem()")
        )
    }

    @Test
    fun blankProviderSmsPlaceholdersAreNotImportedAsEmptyBubbles() {
        val full = repository.substringAfter("fun syncFromSystem()")
            .substringBefore("private data class ProviderSms")
        val quick = repository.substringAfter("private fun catchUpRecentProviderSms()")
            .substringBefore("private fun catchUpRecentProviderMms()")
        assertTrue(
            "the full provider walk must skip blank SMS rows",
            full.contains("c.getString(2)?.takeIf { it.isNotBlank() } ?: continue")
        )
        assertTrue(
            "the quick provider catch-up must skip blank SMS rows too",
            quick.contains("c.getString(2)?.takeIf { it.isNotBlank() } ?: continue")
        )
    }

    @Test
    fun onlyOutgoingGroupRowsMayJoinAnExistingMessage() {
        val importer = repository.substringAfter("private fun importProviderSmsBlocking(")
            .substringBefore("private fun repairAlphanumericSenders")
        val joinGuard = importer.indexOf("if (localId == -1L && isMe)")
        val joinWindow = importer.indexOf("ABS(timestamp-?) < 120000")
        assertTrue(
            "the 120s join must be guarded by isMe so repeated incoming SMS stay separate",
            joinGuard in 0 until joinWindow
        )
        assertTrue(
            "the incoming duplicate join must not run for INBOX rows",
            !importer.contains("if (localId == -1L) {\n                        // A group send")
        )
    }
}
