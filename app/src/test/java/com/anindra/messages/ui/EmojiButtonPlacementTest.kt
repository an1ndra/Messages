package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The emoji button belongs with the inbox controls in both settings trees. */
class EmojiButtonPlacementTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun source(relativePath: String): String =
        File(main, "java/com/anindra/messages/$relativePath").readText()

    @Test
    fun theRedesignedInboxScreenOwnsTheEmojiSwitch() {
        val inbox = source("ui/InboxSettingsScreen.kt")
        assertTrue(
            "Inbox settings must draw the emoji switch",
            inbox.contains("R.string.settings_advanced_emoji_button")
        )
        assertTrue(
            "the switch must write the emoji setting",
            inbox.contains("vm.settings.emojiButtonEnabled = it")
        )

        val advanced = source("ui/AdvancedSettingsScreen.kt")
        assertFalse(
            "Advanced settings must no longer draw the emoji switch",
            advanced.contains("R.string.settings_advanced_emoji_button")
        )
    }

    @Test
    fun theLegacyInboxCardOwnsTheEmojiSwitch() {
        val settings = source("ui/legacy/LegacySettingsScreen.kt")
        assertTrue(
            "legacy inbox card must draw the emoji switch",
            settings.contains("R.string.settings_advanced_emoji_button")
        )
        assertTrue(
            "the legacy switch must write the emoji setting",
            settings.contains("vm.settings.emojiButtonEnabled = it")
        )

        val advanced = source("ui/legacy/LegacyAdvancedSettingsScreen.kt")
        assertFalse(
            "legacy Advanced settings must no longer draw the emoji switch",
            advanced.contains("R.string.settings_advanced_emoji_button")
        )
    }

    @Test
    fun settingsSearchSendsEmojiResultsToTheInbox() {
        val search = source("ui/SettingsSearch.kt")
        val legacyCard = search.substringAfter("card(Route.SETTINGS, 2,")
            .substringBefore("card(Route.SETTINGS, 3,")
        assertTrue(
            "legacy search must place emoji in the inbox card",
            legacyCard.contains("R.string.settings_advanced_emoji_button")
        )

        val legacyAdvanced = search.substringAfter("card(Route.ADVANCED, 11,")
            .substringBefore("card(Route.ADVANCED, 12,")
        assertFalse(
            "legacy search must not place emoji in Advanced",
            legacyAdvanced.contains("R.string.settings_advanced_emoji_button")
        )

        val newInbox = search.substringAfter("screen(Route.INBOX, R.string.settings_inbox_title,")
            .substringBefore("screen(Route.INBOX_RULES,")
        assertTrue(
            "redesigned search must place emoji on Inbox settings",
            newInbox.contains("R.string.settings_advanced_emoji_button")
        )

        val newAdvanced = search.substringAfter("screen(Route.ADVANCED, R.string.settings_advanced_title,")
            .substringBefore("screen(Route.NOTIFICATIONS,")
        assertFalse(
            "redesigned search must not place emoji on Advanced",
            newAdvanced.contains("R.string.settings_advanced_emoji_button")
        )
    }
}
