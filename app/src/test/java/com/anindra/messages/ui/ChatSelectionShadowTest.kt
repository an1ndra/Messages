package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSelectionShadowTest {

    private val source: String by lazy { sourceOf("com/anindra/messages/ui/ChatScreen.kt") }

    @Test
    fun bubblesDoNotWrapMessageTextInSelectionContainer() {
        val dialogStart = source.indexOf("internal fun TextCopyDialog(")
        val dialogEnd = source.indexOf("internal fun ChatBubble(")
        val selection = source.indexOf("SelectionContainer {")
        assertTrue("TextCopyDialog should keep explicit selectable text", selection in dialogStart until dialogEnd)
        assertEquals(
            "chat bubbles must not allow inline text selection/copy",
            1,
            Regex("\\bSelectionContainer\\s*\\{").findAll(source).count()
        )
    }

    @Test
    fun longPressingABubbleStillSelectsTheMessage() {
        val bubble = source.substringAfter("internal fun ChatBubble(")
            .substringBefore("internal fun MessageRow(")
        assertFalse(bubble.contains("SelectionContainer"))
        assertTrue(bubble.contains("onLongClick = { onLongPress() }"))
    }

    @Test
    fun scheduledAndPreviewRowsAlsoDropSelectionContainer() {
        val preview = source.substringAfter("fun MessageRow(")
            .substringBefore("internal fun VideoBubble(")
        assertFalse("MessageRow must not select text", preview.contains("SelectionContainer"))
        assertTrue(preview.contains("onLongClick = { onLongPress() }"))
    }

    @Test
    fun scrollToLatestActionHasNoShadow() {
        val fab = source.substringAfter("SmallFloatingActionButton(")
            .substringBefore("Icon(")
        assertTrue(fab.contains("elevation = FloatingActionButtonDefaults.elevation("))
        assertTrue(fab.contains("defaultElevation = 0.dp"))
        assertTrue(fab.contains("pressedElevation = 0.dp"))
        assertTrue(fab.contains("focusedElevation = 0.dp"))
        assertTrue(fab.contains("hoveredElevation = 0.dp"))
    }

    private fun sourceOf(relativePath: String): String {
        val workingDir = System.getProperty("user.dir") ?: "."
        var dir: File? = File(workingDir).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/$relativePath")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        throw AssertionError("could not locate $relativePath from $workingDir")
    }
}
