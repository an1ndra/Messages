package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeActionsFooterTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    @Test
    fun theSwipePageExplainsWhatTheRowsApplyTo() {
        val screen = File(main, "java/com/anindra/messages/ui/SwipeActionsScreen.kt").readText()
        assertTrue(
            "a page of swipe choices needs the Messages-list scope note",
            screen.contains("SettingsFooter(stringResource(R.string.settings_inbox_footer))")
        )
    }
}
