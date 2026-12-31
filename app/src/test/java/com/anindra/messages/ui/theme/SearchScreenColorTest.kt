package com.anindra.messages.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-chat search page shares the chat page's `background` role with a flat
 * header (no pill), matching the inbox search header. Text and hint roles must
 * stay readable on that page in every shipped scheme; Dynamic follows the same
 * roles by construction.
 */
class SearchScreenColorTest {

    private val schemes: List<Pair<String, ColorScheme>> = listOf(
        "light" to LightColors,
        "dark" to DarkColors,
        "amoled" to AmoledColors,
        "light-high-contrast" to LightHighContrastColors,
        "dark-high-contrast" to DarkHighContrastColors
    )

    @Test
    fun searchTextAndHintStayReadableOnTheChatBackgroundInEveryScheme() {
        for ((name, scheme) in schemes) {
            val text = contrastRatio(scheme.onSurface, scheme.background)
            assertTrue("$name: search text on page is $text:1", text >= 4.5f)
            val hint = contrastRatio(scheme.onSurfaceVariant, scheme.background)
            assertTrue("$name: search hint on page is $hint:1", hint >= 4.5f)
        }
    }

    @Test
    fun amoledSearchUsesTheBlackChatPage() {
        assertEquals(0f, AmoledColors.background.luminance())
        assertTrue(AmoledColors.onSurface.luminance() > 0f)
    }
}
