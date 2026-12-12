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
    private val groupName: String by lazy { source("ui/GroupNameScreen.kt") }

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
            "the picker does not hand its picks to the naming step",
            Regex("""onCreate = \{ addresses ->[\s\S]{0,400}namingAddresses = addresses""")
                .containsMatchIn(activity)
        )
        assertTrue(
            "Back does not return to New conversation",
            Regex("""onBack = \{[\s\S]{0,120}navRoute = \"new\"""").containsMatchIn(activity)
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

    @Test
    fun nextOpensTheNamingStepBeforeTheChat() {
        assertTrue(
            "Next does not remember the picked people",
            Regex("""onCreate = \{ addresses ->[\s\S]{0,400}namingAddresses = addresses[\s\S]{0,120}navRoute = \"group-name\"""").containsMatchIn(activity)
        )
        assertTrue(
            "the naming route does not use the picked people",
            activity.contains("\"group-name\" -> GroupNameScreen(") &&
                activity.contains("addresses = namingAddresses")
        )
        assertTrue(
            "Done does not create the group and save the name",
            Regex("""onDone = \{ name ->[\s\S]{0,160}vm\.createGroup\(namingAddresses\)[\s\S]{0,200}setGroupTitle\(id, name\)""")
                .containsMatchIn(activity)
        )
        assertTrue(
            "Back from the name step does not return to the picker",
            activity.contains("onBack = { navRoute = \"new-group\" }")
        )
        assertTrue(
            "the picker does not take the picks back",
            activity.contains("initialChosen = namingAddresses")
        )
    }

    @Test
    fun theNamingStepMatchesGoogleMessages() {
        assertTrue(
            "the name is not capped at Google Messages' 100 characters",
            Regex("""GROUP_NAME_MAX = 100""").containsMatchIn(groupName)
        )
        assertTrue(
            "the field has no clear control",
            groupName.contains("R.string.group_name_clear")
        )
        assertTrue(
            "the field has no character counter",
            Regex("""R\.string\.group_name_counter,[\s\S]{0,80}name\.length, GROUP_NAME_MAX""")
                .containsMatchIn(groupName)
        )
    }

    @Test
    fun thePickerMatchesTheLiveRowGeometry() {
        assertTrue(
            "the picker rows are not 2dp apart",
            Regex("""verticalArrangement = Arrangement\.spacedBy\(2\.dp\)""").containsMatchIn(newGroup)
        )
        assertTrue(
            "the selected row is not a stadium",
            Regex("""if \(picked\) CircleShape""").containsMatchIn(newGroup)
        )
        // The run's rounding moved into startChatRowShape so the new-chat list
        // and this picker cannot drift: one place says what a first, middle and
        // last row look like.
        assertTrue(
            "the picker no longer uses the shared row shape",
            newGroup.contains("startChatRowShape(index, filtered.size)")
        )
        assertTrue(
            "the first row does not round only its top corners",
            Regex("""index == 0 -> RoundedCornerShape\([\s\S]{0,300}topStart = 14\.dp""")
                .containsMatchIn(newChat)
        )
        assertTrue(
            "the last row does not round only its bottom corners",
            Regex("""index == total - 1 -> RoundedCornerShape\([\s\S]{0,300}bottomStart = 14\.dp""")
                .containsMatchIn(newChat)
        )
        assertTrue(
            "the picker rows do not show initials",
            Regex("""PersonAvatar\([\s\S]{0,160}initials = avatarInitials""").containsMatchIn(newGroup)
        )
        assertTrue(
            "the field loses focus after a pick",
            Regex("""LaunchedEffect\(chosen\)[\s\S]{0,300}fieldFocus\.requestFocus""").containsMatchIn(newGroup)
        )
    }
}
