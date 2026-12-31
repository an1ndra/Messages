package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #683: long-press action sheet can flip a conversation between read and
 * unread, like Telegram's "Mark as unread", and the swipe action's icon shows
 * the effect it will have.
 */
class MarkUnreadSheetTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun read(rel: String) = File(main, rel).readText()

    private val screens = listOf(
        "java/com/anindra/messages/ui/ConversationsScreen.kt",
        "java/com/anindra/messages/ui/legacy/LegacyConversationsScreen.kt"
    )

    @Test
    fun bothSheetsOfferMarkReadAndUnread() {
        screens.forEach { path ->
            val src = read(path)
            assertTrue("$path: sheet has no mark-read label", src.contains("R.string.sheet_mark_read"))
            assertTrue("$path: sheet has no mark-unread label", src.contains("R.string.sheet_mark_unread"))
            assertTrue("$path: sheet has no mark-read icon", src.contains("Icons.Rounded.MarkEmailRead"))
            assertTrue("$path: sheet has no mark-unread icon", src.contains("Icons.Rounded.MarkEmailUnread"))
            assertTrue(
                "$path: the sheet action must toggle read state with undo",
                src.contains("markReadWithUndo(sheetConvo)")
            )
            assertTrue(
                "$path: markReadWithUndo must flip both directions",
                src.contains("vm.markUnread(convo.id)") && src.contains("vm.markRead(convo.id)")
            )
        }
    }

    @Test
    fun theSwipeIconSaysWhatTheSwipeWillDo() {
        val src = read("java/com/anindra/messages/ui/ConversationsScreen.kt")
        assertTrue(
            "an unread row should show the mark-read icon; a read row the mark-unread icon",
            src.contains("if (unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread")
        )
        assertFalse(
            "the read/unread swipe icons were inverted",
            src.contains("if (unread) Icons.Rounded.MarkEmailUnread else Icons.Rounded.MarkEmailRead")
        )
    }

    @Test
    fun theSheetLabelsUseTheShortWording() {
        val base = File(main, "res/values/strings_components.xml").readText()
        assertTrue(base.contains("<string name=\"sheet_mark_read\">Mark read</string>"))
        assertTrue(base.contains("<string name=\"sheet_mark_unread\">Mark unread</string>"))
    }

    @Test
    fun everyLocaleNamesBothSheetActions() {
        val res = File(main, "res")
        res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }
            .orEmpty()
            .forEach { dir ->
                val file = File(dir, "strings_components.xml")
                if (!file.isFile) return@forEach
                val text = file.readText()
                listOf("sheet_mark_read", "sheet_mark_unread").forEach { key ->
                    val value = Regex("""<string name="$key">([^<]*)</string>""")
                        .find(text)?.groupValues?.get(1)
                    assertTrue("${dir.name} is missing $key", value != null)
                    assertTrue("${dir.name} ships a blank $key", !value.isNullOrBlank())
                }
            }
    }
}
