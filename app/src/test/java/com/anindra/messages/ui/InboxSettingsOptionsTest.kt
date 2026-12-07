package com.anindra.messages.ui

import com.anindra.messages.R
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Two options the legacy settings offered and the redesigned tree had lost.
 *
 * Both were still read at runtime — drafts by the conversation list, the SIM
 * indicator by the chat rows — but nothing in the new UI could change them, so a
 * user who had turned either off could never turn it back on. They belong with
 * the inbox switches, and the search has to say so.
 */
class InboxSettingsOptionsTest {

    private fun source(relative: String): String {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, relative) }
            .firstOrNull { it.isFile }
            ?: error("$relative not found")
        return file.readText()
    }

    private val inbox: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/InboxSettingsScreen.kt")
    }

    @Test
    fun theInboxScreenOwnsBothSwitches() {
        assertTrue(
            "the Drafts switch is not on the inbox screen",
            inbox.contains("R.string.settings_drafts_title") &&
                inbox.contains("vm.settings.draftsEnabled = it")
        )
        assertTrue(
            "the SIM indicator switch is not on the inbox screen",
            inbox.contains("R.string.settings_sim_indicator") &&
                inbox.contains("vm.settings.showSimIndicator = it")
        )
    }

    @Test
    fun anOptionThatDoesSomethingOtherScreensReadHasASwitch() {
        // The whole point: a setting that is read elsewhere must be writable
        // somewhere in the new tree, or a user can never change it.
        val chat = source("app/src/main/java/com/anindra/messages/ui/ChatScreen.kt")
        assertTrue(
            "nothing reads the SIM indicator any more, so the switch is decorative",
            chat.contains("vm.settings.showSimIndicator")
        )
        val list = source("app/src/main/java/com/anindra/messages/ui/ConversationsScreen.kt")
        assertTrue(
            "nothing reads the drafts setting any more, so the switch is decorative",
            list.contains("draftsEnabled = vm.settings.draftsEnabled") ||
                list.contains("settings.draftsEnabled")
        )
    }

    @Test
    fun theSearchPointsAtTheScreenThatDrawsThem() {
        val inboxRows = SettingsSearch.NEW_OPTIONS
            .filter { it.route == SettingsSearch.Route.INBOX }
            .map { it.rowRes }
        assertTrue(
            "searching Drafts does not lead to the inbox screen",
            inboxRows.contains(R.string.settings_drafts_title)
        )
        assertTrue(
            "searching SIM indicator does not lead to the inbox screen",
            inboxRows.contains(R.string.settings_sim_indicator)
        )
    }
}
