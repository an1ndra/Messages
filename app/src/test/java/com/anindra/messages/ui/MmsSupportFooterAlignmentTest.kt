package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MmsSupportFooterAlignmentTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    @Test
    fun theMmsFooterUsesTheSameAlignmentAsTheInboxFooter() {
        val advanced = File(main, "java/com/anindra/messages/ui/AdvancedSubScreens.kt").readText()
        val screen = advanced.substringAfter("fun MmsSupportScreen(")
            .substringBefore("private fun mmsCheckSubtitle")
        assertTrue("the MMS page has no footer", screen.contains("SettingsFooter("))
        assertTrue(
            "the MMS footer is still indented to the row text",
            !screen.contains("horizontalPadding = SettingsLayout.ROW_CONTENT_PADDING")
        )
    }
}
