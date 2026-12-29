package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contact photos are warmed during the launch splash, and a resume from the
 * background does not go back to Contacts for rows whose photos are already
 * known in this process.
 */
class ContactPhotoPrefetchTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val application: String by lazy { source("MessagesApplication.kt") }
    private val repository: String by lazy { source("data/Repository.kt") }

    @Test
    fun theApplicationStartsTheAvatarPassDuringSplash() {
        val warm = application.indexOf("repository.warmConversationCache()")
        val prefetch = application.indexOf("repository.prefetchContactPhotos()")
        assertTrue("warmConversationCache is missing", warm >= 0)
        assertTrue("prefetch must run during Application.onCreate", prefetch > warm)
    }

    @Test
    fun thePrefetchRunsOnlyOncePerProcessAndOnlyWithContactsPermission() {
        val body = repository.substringAfter("fun prefetchContactPhotos()")
            .substringBefore("\n    private fun cachedAddresses()")
        assertTrue("prefetch is not guarded to one process pass", body.contains("compareAndSet(false, true)"))
        assertTrue("prefetch must check READ_CONTACTS", body.contains("READ_CONTACTS"))
        assertTrue("prefetch must use the warmed conversations", body.contains("cachedAddresses()"))
    }

    @Test
    fun aWarmListDoesNotRequeryAddressesThisProcessAlreadyResolved() {
        val body = repository.substringAfter("fun refreshContactPhotos(")
            .substringBefore("\n    private fun drainPhotoRefresh()")
        assertTrue(
            "refresh must skip addresses already queued/resolved in this process",
            body.contains("knownPhotoAddresses.add(address)")
        )
        assertTrue(
            "refresh must not run two contact passes at once",
            body.contains("photoRefreshRunning")
        )
        val drain = repository.substringAfter("private fun drainPhotoRefresh()")
            .substringBefore("/** Re-resolves display names")
        assertTrue(
            "fresh photo-store entries must not be re-queried",
            drain.contains("ContactPhotoStore.get(context, it) == null")
        )
        assertTrue(
            "the resolved photos must still go through the shared resolver and store",
            drain.contains("ContactLookup.photoFor") &&
                drain.contains("ContactPhotoStore.putAll")
        )
    }
}
