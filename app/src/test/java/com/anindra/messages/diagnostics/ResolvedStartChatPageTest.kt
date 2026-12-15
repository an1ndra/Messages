package com.anindra.messages.diagnostics

import com.anindra.messages.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The New conversation / New group / Name this group pages used to paint
 * `surfaceContainer`, a step lighter than the conversation list's page. They
 * read the list's role now; Diagnostics reports it apart from the theme's page
 * so a screen that falls back again shows up as a different hex.
 */
class ResolvedStartChatPageTest {

    @Test
    fun theFlowOpensOnThePageTheListPaints() {
        listOf(SettingsStore.THEME_LIGHT, SettingsStore.THEME_DARK, SettingsStore.THEME_AMOLED)
            .forEach { mode ->
                assertEquals(
                    "$mode: the start-chat page must be the list's page",
                    resolvedBackgroundHex(mode, systemIsDark = false),
                    resolvedStartChatPageHex(mode, systemIsDark = false)
                )
            }
    }

    @Test
    fun everyModeHasItsOwnPage() {
        assertEquals("#F8F9FC", resolvedStartChatPageHex(SettingsStore.THEME_LIGHT, false))
        assertEquals("#131314", resolvedStartChatPageHex(SettingsStore.THEME_DARK, false))
        assertEquals("#000000", resolvedStartChatPageHex(SettingsStore.THEME_AMOLED, false))
    }

    @Test
    fun theHexIsTheReportedShape() {
        listOf("system", "light", "dark", "amoled").forEach { mode ->
            val hex = resolvedStartChatPageHex(mode, true)
            assertTrue(
                "$mode -> $hex is not #RRGGBB",
                Regex("^#[0-9A-F]{6}$").matches(hex)
            )
        }
    }
}
