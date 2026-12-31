package com.anindra.messages.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** #787: swipe to call on the conversation list, dialing the stored address. */
class SwipeToCallTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun read(rel: String) = File(main, rel).readText()

    @Test
    fun swipeActionOffersCallAndDialsStoredAddress() {
        val actions = read("java/com/anindra/messages/data/SwipeAction.kt")
        assertTrue(actions.contains("CALL(6)"))
        val screen = read("java/com/anindra/messages/ui/ConversationsScreen.kt")
        assertTrue(screen.contains("SwipeAction.CALL -> onCall()"))
        assertTrue(screen.contains("onCall = { callWithSwipe(convo) }"))
        assertTrue(screen.contains("Icons.Rounded.Call"))
        assertTrue(screen.contains("SwipeAction.CALL -> R.string.action_call"))
        assertTrue(screen.contains("PhoneNumberUtils.isDialableAddress(address)"))
        assertTrue(screen.contains("Intent.ACTION_DIAL"))
        assertTrue(screen.contains("Uri.parse(\"tel:\$address\")"))
        assertTrue(
            "the dialer gets the stored address unchanged, like the chat Call button",
            !screen.contains("nationalDigits(address")
        )
        assertTrue(
            "the picker offers every SwipeAction entry",
            read("java/com/anindra/messages/ui/InboxSettingsScreen.kt")
                .contains("val options = SwipeAction.entries")
        )
        assertTrue(
            "only groups with more than one member are skipped; a 1:1 has one recipient",
            screen.contains("if (convo.members.size > 1)")
        )
        assertTrue(
            "swiping a sender that cannot be called explains why instead of failing silently",
            screen.contains("Toast.makeText(context, R.string.convo_cannot_call, Toast.LENGTH_SHORT).show()")
        )
        assertTrue(
            "swiping a group chat explains that it cannot be called",
            screen.contains("Toast.makeText(context, R.string.convo_cannot_call_group, Toast.LENGTH_SHORT).show()")
        )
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
