package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #664: short chats stack from the composer like Google Messages, and an empty
 * inbox or archive explains itself instead of painting a blank page.
 */
class GmChatParityTest {

    private val app: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
    }

    private fun read(rel: String) = File(app, "src/main/$rel").readText()

    @Test
    fun chatTranscriptsAnchorShortContentToTheBottom() {
        val chat = read("java/com/anindra/messages/ui/ChatScreen.kt")
        val bottomAnchored = Regex(
            "verticalArrangement\\s*=\\s*Arrangement\\.spacedBy\\([^\\n]+, Alignment\\.Bottom\\)"
        ).findAll(chat).count()
        assertEquals(
            "both the live chat list and ChatMessageList must anchor short chats to the bottom",
            2,
            bottomAnchored
        )
        assertEquals(
            "no chat LazyColumn may be left on a top/default arrangement",
            bottomAnchored,
            Regex("verticalArrangement\\s*=\\s*Arrangement\\.spacedBy\\(").findAll(chat).count()
        )
    }

    @Test
    fun emptyInboxAndArchiveShowTheirPrompts() {
        val modern = read("java/com/anindra/messages/ui/ConversationsScreen.kt")
        assertTrue(
            "the modern list needs an empty branch for the inbox and archive",
            modern.contains("!searching && scoped.isEmpty()")
        )
        assertTrue(
            "the modern empty branch must use the shared EmptyFolder layout",
            modern.contains("EmptyFolder(")
        )
        assertTrue(
            "the modern empty branch must show the conversation illustration",
            modern.contains("R.drawable.ic_empty_conversations")
        )
        assertTrue(
            "the modern empty branch must name both places",
            modern.contains("R.string.conversations_empty") &&
                modern.contains("R.string.conversations_archived_empty")
        )

        val legacy = read("java/com/anindra/messages/ui/legacy/LegacyConversationsScreen.kt")
        assertTrue(
            "the legacy list needs an empty branch for the inbox and archive",
            legacy.contains("!searching && displayed.isEmpty()")
        )
        assertTrue(
            "the legacy empty branch must use the shared EmptyFolder layout",
            legacy.contains("EmptyFolder(")
        )
        assertTrue(
            "the legacy empty branch must show the conversation illustration",
            legacy.contains("R.drawable.ic_empty_conversations")
        )
        assertTrue(
            "the legacy empty branch must name both places",
            legacy.contains("R.string.conversations_empty") &&
                legacy.contains("R.string.conversations_archived_empty")
        )
    }

    @Test
    fun theEmptyConversationIllustrationIsOurSpikyBlueSpeechBubble() {
        val drawable = File(app, "src/main/res/drawable/ic_empty_conversations.xml")
        assertTrue("the empty conversation drawable is missing", drawable.isFile)
        val text = drawable.readText()
        assertTrue("it must be a vector drawable", text.contains("<vector"))
        assertTrue("the bubble is white with the brand-blue ink",
            text.contains("fillColor=\"#FFFFFFFF\"") &&
                text.contains("strokeColor=\"#FF0B57D0\""))
        assertTrue("the offset periwinkle shadow gives the hand-drawn fill",
            text.contains("fillColor=\"#FF5B7BFF\"") &&
                text.contains("fillAlpha=\"0.55\""))
        assertTrue("three rounded message lines sit on the bubble",
            Regex("""strokeLineCap="round"""").findAll(text).count() >= 4)
        assertFalse("the old person figures are gone", text.contains("strokeWidth=\"2.4\""))
        assertFalse("the old black line art is gone", text.contains("#FF000000"))
    }

    @Test
    fun everyLocaleTranslatesBothPrompts() {
        val res = File(app, "src/main/res")
        val base = File(res, "values/strings_conversations.xml").readText()
        assertTrue(
            "the inbox prompt should match Google Messages",
            base.contains("Once you start a new conversation, you’ll see it listed here")
        )
        assertTrue(base.contains("Archived conversations appear here"))

        res.listFiles { file -> file.isDirectory && file.name.startsWith("values") }
            .orEmpty()
            .forEach { dir ->
                val file = File(dir, "strings_conversations.xml")
                if (!file.isFile) return@forEach
                val text = file.readText()
                listOf("conversations_empty", "conversations_archived_empty").forEach { key ->
                    val value = Regex("""<string name="$key">([^<]*)</string>""")
                        .find(text)?.groupValues?.get(1)
                    assertTrue("${dir.name} is missing $key", value != null)
                    assertTrue("${dir.name} ships a blank $key", !value.isNullOrBlank())
                }
            }
    }
}
