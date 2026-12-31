package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The list must not resolve an avatar while composing. One Contacts pass fills
 * the store for every row, and the screen asks for that pass when its addresses
 * change. None of that is visible to a compiler, so it is anchored here.
 */
class ContactPhotoBatchTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val lookup: String by lazy { source("data/ContactLookup.kt") }
    private val repository: String by lazy { source("data/Repository.kt") }
    private val list: String by lazy { source("ui/ConversationsScreen.kt") }

    @Test
    fun theContactIndexCarriesPhotos() {
        assertTrue(
            "the contact index does not project the photo columns",
            lookup.contains("ContactsContract.Contacts.PHOTO_URI") &&
                lookup.contains("ContactsContract.Contacts.PHOTO_ID")
        )
        assertTrue(
            "there is no resolver that also survives a number saved twice",
            Regex("""fun photoFor\(context: Context, number: String\)""").containsMatchIn(lookup)
        )
    }

    @Test
    fun theRepositoryFillsTheStoreInOnePass() {
        assertTrue(
            "Repository has no batch avatar refresh",
            Regex("""fun refreshContactPhotos\(addresses: List<String>\)""")
                .containsMatchIn(repository)
        )
        assertTrue(
            "the batch does not use the shared avatar resolver",
            Regex("""refreshContactPhotos[\s\S]{0,2000}ContactLookup\.photoFor""")
                .containsMatchIn(repository)
        )
        assertTrue(
            "the batch does not write through the photo store",
            Regex("""refreshContactPhotos[\s\S]{0,2000}ContactPhotoStore\.putAll""")
                .containsMatchIn(repository)
        )
    }

    @Test
    fun theListAsksForTheBatchWhenAddressesChange() {
        assertTrue(
            "the list never requests the avatar batch",
            list.contains("vm.refreshContactPhotos(avatarAddresses)")
        )
        assertTrue(
            "the batch is keyed on the message list instead of the addresses",
            Regex(
                """val avatarAddresses = remember\(conversations\) \{\s*conversations\.flatMap \{ listOf\(it\.address\) \+ it\.members \}\s*\}"""
            ).containsMatchIn(list)
        )
    }
}
