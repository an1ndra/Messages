package com.anindra.messages.ui

import com.anindra.messages.data.PhoneNumberUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** #787: swipe to call on the conversation list, dialing the national number. */
class SwipeToCallTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun read(rel: String) = File(main, rel).readText()

    @Test
    fun swipeActionOffersCallAndDialsNationalNumber() {
        val actions = read("java/com/anindra/messages/data/SwipeAction.kt")
        assertTrue(actions.contains("CALL(6)"))
        val screen = read("java/com/anindra/messages/ui/ConversationsScreen.kt")
        assertTrue(screen.contains("SwipeAction.CALL -> onCall()"))
        assertTrue(screen.contains("onCall = { callWithSwipe(convo) }"))
        assertTrue(screen.contains("Icons.Rounded.Call"))
        assertTrue(screen.contains("SwipeAction.CALL -> R.string.action_call"))
        assertTrue(screen.contains("PhoneNumberUtils.isDialableAddress(address)"))
        assertTrue(screen.contains("Intent.ACTION_DIAL"))
        assertTrue(screen.contains("Uri.parse(\"tel:\$number\")"))
        assertTrue(
            "the dialer gets the national number without the country code",
            screen.contains("PhoneNumberUtils.nationalDigits(address, PhoneNumberUtils.region())")
        )
        assertTrue(
            "the picker offers every SwipeAction entry",
            read("java/com/anindra/messages/ui/InboxSettingsScreen.kt")
                .contains("val options = SwipeAction.entries")
        )
        assertTrue(
            "only groups with more than one member are skipped; a 1:1 has one recipient",
            screen.contains("if (convo.members.size > 1) return")
        )
    }

    @Test
    fun countryCodeIsStrippedForDialing() {
        assertEquals("0777123456", PhoneNumberUtils.nationalDigits("+967777123456", "YE"))
        assertEquals("07911123456", PhoneNumberUtils.nationalDigits("+447911123456", "YE"))
    }

    @Test
    fun everyLocaleHasTheCallLabel() {
        val base = File(main, "res/values/strings_components.xml").readText()
        assertTrue(base.contains("name=\"action_call\""))
        File(main, "res").listFiles { f: File -> f.isDirectory && f.name.startsWith("values-") }
            .orEmpty()
            .forEach { dir ->
                val file = File(dir, "strings_components.xml")
                if (!file.isFile) return@forEach
                assertTrue(
                    "${dir.name} missing action_call",
                    file.readText().contains("name=\"action_call\"")
                )
            }
    }
}
