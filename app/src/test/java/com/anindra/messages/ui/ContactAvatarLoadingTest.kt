package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A saved contact's photo has to show on the main list, and it has to show
 * without a wait.
 *
 * Two things broke that: the avatar resolved its photo with a bare
 * `phone_lookup`, which rejects spellings the provider stores differently
 * (a leading '+', or a national form against an E.164 contact), and a resume
 * expired every stored URI before re-resolving, so each avatar fell back to
 * its initial until the batch finished.
 */
class ContactAvatarLoadingTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private val components = File(root, "app/src/main/java/com/anindra/messages/ui/Components.kt").readText()
    private val repository = File(root, "app/src/main/java/com/anindra/messages/data/Repository.kt").readText()
    private val lookup = File(root, "app/src/main/java/com/anindra/messages/data/ContactLookup.kt").readText()

    @Test
    fun thePhotoLookupUsesTheNormalisedContactMatch() {
        val resolver = components.substringAfter("private fun resolveContactPhoto")
            .substringBefore("private fun ")
        assertTrue(
            "the avatar must resolve through ContactLookup.photoFor, or it can " +
                "disagree with the list's batch",
            resolver.contains("ContactLookup.photoFor(context, number)")
        )
        assertTrue(
            "the phone_lookup fallback moved into ContactLookup.photoFor",
            lookup.substringAfter("fun photoFor(")
                .substringBefore("private fun providerPhoto(")
                .contains("providerPhoto(context, form)")
        )
    }

    @Test
    fun aResumeKeepsTheOldPhotosUntilTheNewOnesLand() {
        val refresh = repository.substringAfter("fun refreshContactNames()")
            .substringBefore("\n    fun ")
        assertFalse(
            "refreshContactNames must not wipe the stored URIs before re-resolving",
            refresh.contains("ContactPhotoStore.expire(context)")
        )
    }
}
