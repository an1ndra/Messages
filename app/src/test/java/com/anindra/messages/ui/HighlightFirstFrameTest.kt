package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OTP and tracking-code highlighting must be part of the bubble's first paint.
 * Resolving it in a `produceState` coroutine painted the plain body first, so
 * opening a chat briefly showed the code unhighlighted before the styled text
 * replaced it.
 */
class HighlightFirstFrameTest {

    private val app: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
    }

    private val chatScreen: String by lazy {
        File(app, "src/main/java/com/anindra/messages/ui/ChatScreen.kt").readText()
    }

    private fun rememberLinkedTextBlock(): String {
        val start = chatScreen.indexOf("private fun rememberLinkedText(")
        assertTrue("rememberLinkedText not found", start >= 0)
        val end = chatScreen.indexOf("private fun styledBody(", start)
        assertTrue("styledBody not found after rememberLinkedText", end > start)
        return chatScreen.substring(start, end)
    }

    @Test
    fun highlightIsResolvedSynchronouslyForTheFirstFrame() {
        val block = rememberLinkedTextBlock()
        assertFalse(
            "rememberLinkedText must not defer styling to produceState",
            block.contains("produceState")
        )
        assertFalse(
            "rememberLinkedText must not hop off the composition thread",
            block.contains("Dispatchers.Default")
        )
        assertTrue(
            "styledBody must be computed inside remember before first paint",
            block.contains("val base = remember(") && block.contains("styledBody(")
        )
    }

    @Test
    fun repeatedDetectionsAreCached() {
        val detector = File(app, "src/main/java/com/anindra/messages/ui/OtpDetector.kt").readText()
        val code = File(app, "src/main/java/com/anindra/messages/ui/CodeDetector.kt").readText()
        assertTrue("OtpDetector must cache body lookups", detector.contains("BoundedCache"))
        assertTrue("CodeDetector must cache body lookups", code.contains("BoundedCache"))
        val body = "Your OTP is 482913"
        assertTrue(OtpDetector.findRanges(body) == OtpDetector.findRanges(body))
    }
}
