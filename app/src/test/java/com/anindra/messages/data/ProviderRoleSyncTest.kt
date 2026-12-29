package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Switching the default SMS app away to another messenger and back must not
 * leave this app showing stale threads until the full provider walk finishes.
 * Regaining the role triggers a sync immediately, and a non-initial sync first
 * imports only the provider rows above the stored high-water mark and notifies
 * the list before the full reconciliation pass.
 */
class ProviderRoleSyncTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val repository: String by lazy { source("data/Repository.kt") }
    private val activity: String by lazy { source("MainActivity.kt") }
    private val reader: String by lazy { source("data/MmsProviderReader.kt") }

    @Test
    fun regainingTheRoleSyncsWithoutWaitingForTheResumeGate() {
        assertTrue(
            "the role dialog result must trigger the immediate sync",
            activity.contains("repository.onDefaultSmsRoleGranted()")
        )
        assertTrue(
            "resume must detect earning the default SMS role again",
            Regex("""val roleGained = lastDefaultSms == false && isDefaultSms""")
                .containsMatchIn(activity)
        )
        val resume = activity.substringAfter("override fun onResume()")
            .substringBefore("override fun onPause()")
        assertTrue(
            "the role-gained branch must call syncFromSystem before the 5 minute gate",
            resume.indexOf("roleGained") in 0 until resume.indexOf("5 * 60_000L") &&
                resume.substringBefore("5 * 60_000L").contains("repo.syncFromSystem()")
        )
        val roleSync = repository.substringAfter("fun onDefaultSmsRoleGranted(")
            .substringBefore("\n    /**")
        assertTrue(
            "role sync must retry while the SMS grants are still landing",
            roleSync.contains("READ_SMS") && roleSync.contains("postDelayed")
        )
        assertTrue(
            "role sync must register the provider observer and sync",
            roleSync.contains("observeProviderChanges()") && roleSync.contains("syncFromSystem()")
        )
    }

    @Test
    fun aNormalSyncCatchesUpRecentProviderRowsBeforeTheFullWalk() {
        val sync = repository.substringAfter("fun syncFromSystem()")
            .substringBefore("\n    private data class ProviderSms")
        val quick = sync.indexOf("catchUpRecentProviderSms()")
        val full = sync.indexOf("val total = try")
        assertTrue("quick SMS catch-up missing", quick > 0)
        assertTrue("quick MMS catch-up missing", sync.contains("catchUpRecentProviderMms()"))
        assertTrue(
            "quick catch-up must run before the full provider count/read",
            full > quick
        )
        assertTrue(
            "quick catch-up must publish before the rest of sync continues",
            sync.contains("refreshConversationSnippets()") &&
                sync.contains("quick catch-up notified")
        )
    }

    @Test
    fun theSmsCatchUpStartsAboveTheStoredHighWaterMark() {
        val quick = repository.substringAfter("private fun catchUpRecentProviderSms()")
            .substringBefore("private fun catchUpRecentProviderMms()")
        assertTrue(
            "the quick SMS query must start above the stored provider ids",
            quick.contains("COALESCE(MAX(sys_id),0) FROM message_provider_ids") &&
                quick.contains("}>?")
        )
        assertTrue(
            "with no high-water mark the quick pass is bounded to the newest page",
            quick.contains("DESC LIMIT 500")
        )
        assertTrue(
            "the quick SMS pass must reuse the shared importer without progress",
            quick.contains("importProviderSmsBlocking(byAddress, initial = false, reportProgress = false)")
        )
        assertTrue(
            "the full sync must also use the shared importer",
            repository.substringAfter("fun syncFromSystem()").contains(
                "importProviderSmsBlocking(byAddress, initial)"
            )
        )
    }

    @Test
    fun theMmsCatchUpOnlyReadsRowsAboveTheStoredId() {
        val quick = repository.substringAfter("private fun catchUpRecentProviderMms()")
            .substringBefore("private fun importProviderSmsBlocking")
        assertTrue(
            "the quick MMS pass must ask only for rows above the stored id",
            quick.contains("COALESCE(MAX(sys_id),0) FROM message_provider_ids") &&
                quick.contains("importProviderMmsRange(maxKnown)")
        )
        assertTrue(
            "the MMS provider reader must support the lower id bound",
            reader.contains("AND _id>?") && reader.contains("minId")
        )
    }
}
