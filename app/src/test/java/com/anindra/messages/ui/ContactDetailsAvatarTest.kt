package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The contact page opened from a chat must draw the same avatar as the list and
 * the chat header, and must not promise the wrong contact action while the
 * lookup is still running.
 *
 * For an alphanumeric sender the page's title is the formatted address, which is
 * a different string from the conversation's own name. Feeding that title to the
 * avatar made it look like a person with a name — "VK-HDFC-T" became the initial
 * "V" — while the list and the chat header drew the silhouette.
 */
class ContactDetailsAvatarTest {

    private val screen: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/ui/ContactDetailsScreen.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("ContactDetailsScreen.kt not found")
    }

    @Test
    fun anAlphanumericSenderKeepsTheSilhouette() {
        // The conversation's own name equals its address, so there is no name to
        // take an initial from.
        assertTrue(
            conversationAvatarSpec("VK-HDFC-T", "VK-HDFC-T", "").initials.isEmpty()
        )
        // What the page used to feed it: the formatted title, which differs from
        // the address and produced the "V".
        assertEquals(
            listOf("V"),
            conversationAvatarSpec("VK HDFC T", "VK-HDFC-T", "").initials
        )
    }

    @Test
    fun thePageDrawsTheConversationsOwnName() {
        assertTrue(
            "the avatar must take the conversation's name, not the painted title",
            screen.contains("name = name,\n                        address = address,")
        )
        assertTrue(
            "the title is still what the header paints",
            screen.contains("text = groupTitleDisplay,")
        )
    }

    @Test
    fun thePageWaitsForTheContactsLookupBeforeItPaints() {
        assertTrue(
            "the body must wait for the lookup, or it draws the wrong action first",
            screen.contains("recipients == null || !contactsLoaded")
        )
        assertTrue(
            "holding the slot with an empty label left a bare icon on screen",
            screen.contains("DetailsLoading(onBack)")
        )
        assertTrue(screen.contains("R.string.action_info"))
        assertTrue(screen.contains("R.string.action_contact"))
    }
}
