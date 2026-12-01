package com.anindra.messages.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Google Messages' New group path: a row on New conversation opens a separate
 * picker, Next unlocks at two people, and the repository creates the group
 * thread. Each half is invisible to the other, so the wiring is pinned here.
 */
class NewGroupFlowWiringTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val newChat: String by lazy { source("ui/NewChatScreen.kt") }
    private val newGroup: String by lazy { source("ui/NewGroupScreen.kt") }
    private val activity: String by lazy { source("MainActivity.kt") }
    private val repository: String by lazy { source("data/Repository.kt") }

    @Test
    fun newConversationOffersTheGroupRow() {
        assertTrue(
            "New conversation takes no onNewGroup callback",
            Regex("""onNewGroup:\s*\(\)\s*->\s*Unit""").containsMatchIn(newChat)
        )
        assertTrue(
            "there is no Create group action",
            newChat.contains("R.string.contact_create_group") &&
                newChat.contains("Icons.Rounded.GroupAdd")
        )
    }

    @Test
    fun thePickerRequiresTwoPeople() {
        assertTrue(
            "the picker has no Next action",
            Regex("""if \(chosen\.size >= 2\)[\s\S]{0,700}onCreate\(chosen\)""")
                .containsMatchIn(newGroup)
        )
        assertTrue(
            "the picker never collects selections",
            newGroup.contains("chosen + contact.number")
        )
    }

    @Test
    fun theRouteOpensAndCreatesTheGroup() {
        assertTrue(
            "MainActivity has no new-group route",
            activity.contains("\"new-group\" -> NewGroupScreen(")
        )
        assertTrue(
            "New conversation does not navigate to the picker",
            activity.contains("onNewGroup = { navRoute = \"new-group\" }")
        )
        assertTrue(
            "the route does not create a group",
            Regex("""onCreate = \{ addresses ->[\s\S]{0,160}vm\.createGroup\(addresses\)""")
                .containsMatchIn(activity)
        )
        assertTrue(
            "Back does not return to New conversation",
            Regex("""\"new-group\" -> navRoute = \"new\"""").containsMatchIn(activity)
        )
    }

    @Test
    fun theRepositoryCreatesAGroupThread() {
        assertTrue(
            "Repository has no createGroup",
            Regex("""fun createGroup\(addresses: List<String>\): Long""").containsMatchIn(repository)
        )
        assertTrue(
            "createGroup does not refuse a single recipient",
            Regex("""fun createGroup[\s\S]{0,600}wanted\.size < 2""").containsMatchIn(repository)
        )
        assertTrue(
            "createGroup does not add the recipients",
            Regex("""fun createGroup[\s\S]{0,1400}conversation_recipients""").containsMatchIn(repository)
        )
    }
}
