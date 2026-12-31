package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A number saved on two contacts must still show its picture.
 *
 * The index lookup answers "is this number saved?" and refuses a number found
 * on more than one contact. Reusing that answer for the avatar meant a phone
 * book that keeps the same person twice (a synced copy, a merged raw contact)
 * stored "no photo" for the number and the avatar never reached its
 * `phone_lookup` fallback, even though one of the copies had a picture.
 */
class ContactPhotoResolveTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private val lookup: String by lazy {
        File(root, "app/src/main/java/com/anindra/messages/data/ContactLookup.kt").readText()
    }

    @Test
    fun aPhotoWinsOverAPhotoLessDuplicate() {
        val photo = "content://com.android.contacts/contacts/320/photo"
        assertEquals(
            "the row carrying a picture must win, whatever order the provider " +
                "returns the duplicate contacts in",
            photo to 692L,
            ContactLookup.firstPhoto(listOf(null to null, photo to 692L))
        )
        assertEquals(
            photo to 692L,
            ContactLookup.firstPhoto(listOf(null to 12L, photo to 692L, null to 13L))
        )
    }

    @Test
    fun aNumberWithNoPictureAnywhereStaysUnresolved() {
        assertNull(ContactLookup.firstPhoto(emptyList()))
        assertNull(ContactLookup.firstPhoto(listOf(null to null, null to 13L)))
    }

    @Test
    fun aFailedIndexReadIsNotRemembered() {
        val index = lookup.substringAfter("private fun index(context: Context)")
            .substringBefore("fun scanFor(")
        assertTrue(
            "indexEntries must only be assigned when the provider actually " +
                "answered; a SecurityException before READ_CONTACTS was granted " +
                "otherwise pinned an empty index for the whole process",
            // Block form after dedupe+bucket caching joined this function.
            Regex("""if \(!failed\) \{[\s\S]{0,240}?indexEntries = deduped""").containsMatchIn(index)
        )
        assertTrue(
            "a build that started before invalidateIndex() must not resurrect " +
                "the dropped index (#640)",
            Regex("""if \(indexGeneration == gen\) \{[^}]*indexEntries = deduped""").containsMatchIn(index)
        )
    }
}
