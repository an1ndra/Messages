package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A group's composite avatar has to draw each member's own picture, not their
 * initial, when the contact has one.
 *
 * The slots were keyed on the generated title ("Alex, Carlos Diaz" + the
 * initial), which is not a phone number, so every lookup missed and the group
 * showed letters even though both members had photos. Each slot now keys on the
 * member's address and falls back to the old key only when the member list is
 * not available.
 */
class GroupAvatarPhotoTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val components by lazy { source("ui/Components.kt") }
    private val repository by lazy { source("data/Repository.kt") }
    private val model by lazy { source("data/Models.kt") }

    @Test
    fun aSlotDrawsThroughTheMemberAddress() {
        val spec = conversationAvatarSpec("Alex, Carlos Diaz", "+1555771030", "", isGroup = true)
        val members = listOf("+1555771030", "+1555775020")
        assertEquals("+1555771030", groupSlotKey(spec, 0, members))
        assertEquals("+1555775020", groupSlotKey(spec, 1, members))
    }

    @Test
    fun aMissingMemberListKeepsTheOldNameBasedKeys() {
        val spec = conversationAvatarSpec("Alex, Carlos Diaz", "+1555771030", "", isGroup = true)
        assertEquals(spec.key, groupSlotKey(spec, 0, emptyList()))
        assertEquals(spec.key + "C", groupSlotKey(spec, 1, emptyList()))
    }

    @Test
    fun theCompositeIsKeyedOnMembersNotTheTitle() {
        assertTrue(
            "the group slots must resolve through the member list",
            Regex("""fun groupSlotKey\([\s\S]{0,200}?memberAddresses\.getOrNull\(index\)""")
                .containsMatchIn(components)
        )
        assertTrue(
            "the two-circle layout must use the member keys",
            Regex("""spec\.initials\.size == 2[\s\S]{0,600}?groupSlotKey\(spec, 0, memberAddresses\)""")
                .containsMatchIn(components)
        )
        assertTrue(
            "a group's own picture must win over the composite",
            components.indexOf("if (photoModel != null)") <
                components.indexOf("if (spec.initials.size >= 3)")
        )
    }

    @Test
    fun theConversationCarriesItsMembers() {
        assertTrue(
            "Conversation.members is the list the avatar needs",
            model.contains("val members: List<String> = emptyList()")
        )
        assertTrue(
            "the conversation queries must read conversation_recipients",
            repository.contains("conversation_recipients r WHERE r.conversation_id=c.id")
        )
    }

    @Test
    fun everyGroupAvatarIsGivenItsMembers() {
        val list = source("ui/ConversationsScreen.kt")
        val chat = source("ui/ChatScreen.kt")
        val details = source("ui/ContactDetailsScreen.kt")
        assertTrue("the list row must pass the members", list.contains("memberAddresses = convo.members"))
        assertTrue("the chat header must pass the members", chat.contains("memberAddresses = convo?.members.orEmpty()"))
        assertTrue("the details header must pass the members", details.contains("memberAddresses = recipients"))
        assertTrue(
            "the one Contacts pass must warm the members too",
            list.contains("conversations.flatMap { listOf(it.address) + it.members }")
        )
    }
}
