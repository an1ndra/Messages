package com.anindra.messages.sms

import com.anindra.messages.data.Conversation
import com.anindra.messages.data.InboxCategory
import com.anindra.messages.i18n.LocaleCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * App-icon shortcuts (like Google Messages' long-press menu): a static New
 * conversation action plus dynamic shortcuts for the visible pinned/recent
 * chats. Dynamic shortcuts reuse the bubble shortcut ids and privacy-safe
 * picture fingerprints, but open the chat in MainActivity.
 */
class AppShortcutsTest {

    private val main: File by lazy { File(LocaleCatalog.repoRoot(), "app/src/main") }

    private fun read(relative: String): String = File(main, relative).readText()

    private fun conv(
        id: Long,
        name: String,
        archived: Boolean = false,
        blocked: Boolean = false,
        category: String = ""
    ) = Conversation(
        id = id,
        address = "+1555010$id",
        name = name,
        snippet = "hi",
        timestamp = id,
        unreadCount = 0,
        isMe = false,
        archived = archived,
        blocked = blocked,
        category = category
    )

    @Test
    fun staticShortcutMatchesTheNewConversationRoute() {
        val manifest = read("AndroidManifest.xml")
        val shortcut = read("res/xml/shortcuts.xml")
        val icon = read("res/drawable/ic_shortcut_new_conversation.xml")
        val widgetIntents = read("java/com/anindra/messages/widget/WidgetIntents.kt")

        assertTrue(
            "the launcher must register the static shortcut resource",
            Regex("""<meta-data\s+android:name="android\.app\.shortcuts"\s+android:resource="@xml/shortcuts"\s*/>""")
                .containsMatchIn(manifest)
        )
        assertTrue("the static shortcut id is stable", shortcut.contains("android:shortcutId=\"new_conversation\""))
        assertTrue("the label reuses the localized New conversation string", shortcut.contains("@string/new_chat_title"))
        assertTrue("the shortcut draws the plus badge", shortcut.contains("@drawable/ic_shortcut_new_conversation"))
        assertTrue("the plus badge is a self-contained vector", icon.contains("<vector"))
        assertTrue("the static shortcut opens MainActivity", shortcut.contains("android:targetClass=\"com.anindra.messages.MainActivity\""))
        assertTrue("the static shortcut targets this package", shortcut.contains("android:targetPackage=\"com.anindra.messages\""))
        assertTrue(
            "the static shortcut carries the same extra the widget route reads",
            widgetIntents.contains("const val EXTRA_OPEN_NEW_MESSAGE = \"open_new_message\"") &&
                shortcut.contains("android:name=\"open_new_message\"") &&
                shortcut.contains("android:value=\"true\"")
        )
    }

    @Test
    fun dynamicShortcutsOpenChatsAndReuseBubbleIdentity() {
        val src = read("java/com/anindra/messages/sms/AppShortcuts.kt")
        assertTrue("shortcuts must open the chat in the app", src.contains("WidgetIntents.conversation(context, conversation.id)"))
        assertTrue("the platform requires an action on every shortcut intent", src.contains("action = android.content.Intent.ACTION_MAIN"))
        assertTrue("shortcut ids stay shared with bubbles", src.contains("NotificationBubble.shortcutId(conversation.id)"))
        assertTrue("the picture fingerprint stays privacy-safe", src.contains("NotificationBubble.shortcutSignature("))
        assertTrue("the fingerprint is stored under the shared key", src.contains("putString(NotificationBubble.EXTRA_SIGNATURE, signature)"))
        assertTrue("shortcut identity matches the bubble category", src.contains("NotificationBubble.CATEGORY"))
        assertTrue("the avatar comes from the shared conversation icon", src.contains("ConversationAvatar.forAddress(context, conversation.address)"))
        assertTrue("conversation shortcuts carry a person", src.contains(".setPerson("))
        assertTrue("conversation shortcuts stay long-lived", src.contains(".setLongLived(true)"))
        assertTrue("the platform's shortcut list is replaced debounced", src.contains("ShortcutManagerCompat.setDynamicShortcuts(app, merged)"))
        assertTrue("rate-limited publishes are skipped", src.contains("ShortcutManagerCompat.isRateLimitingActive(app)"))
        assertTrue("the dynamic budget accounts for the static shortcut", src.contains("ShortcutManagerCompat.getMaxShortcutCountPerActivity(app)"))
        assertTrue("preserved bubble shortcuts are kept", src.contains("val preserved = current.filter"))
    }

    @Test
    fun startupAndDataChangesRefreshShortcuts() {
        val app = read("java/com/anindra/messages/MessagesApplication.kt")
        val src = read("java/com/anindra/messages/sms/AppShortcuts.kt")
        assertEquals(
            "one refresh on startup and one whenever the repository changes",
            2,
            Regex("""AppShortcuts\.request\(this\)""").findAll(app).count()
        )
        assertTrue("startup refreshes after the inbox cache is warm", app.contains("repository.warmConversationCache()"))
        assertTrue("the refresh is debounced", src.contains("delay(DEBOUNCE_MS)") && src.contains("pending?.cancel()"))
    }

    @Test
    fun hiddenConversationsAreExcludedAndCountIsBounded() {
        assertEquals(4, AppShortcuts.maxDynamicShortcuts(5))
        assertEquals(2, AppShortcuts.maxDynamicShortcuts(3))
        assertEquals(1, AppShortcuts.maxDynamicShortcuts(1))
        assertEquals(4, AppShortcuts.maxDynamicShortcuts(50))

        val rows = listOf(
            conv(1, "Alice"),
            conv(2, "Archived", archived = true),
            conv(3, "Blocked", blocked = true),
            conv(4, "Spam", category = InboxCategory.SPAM.key),
            conv(5, "Bob"),
            conv(6, "Cara")
        )
        assertEquals(
            listOf(1L, 5L),
            AppShortcuts.eligible(rows, 2).map { it.id }
        )
        assertFalse(AppShortcuts.eligible(rows, 10).any { it.archived || it.blocked || it.category == InboxCategory.SPAM.key })
    }

    @Test
    fun newConversationLabelIsLocalizedEverywhere() {
        val values = File(main, "res")
        val locales = values.listFiles { it -> it.isDirectory && it.name.startsWith("values-") }
            .orEmpty()
            .filter { File(it, "strings_conversations.xml").isFile }
        assertEquals(13, locales.size)
        locales.forEach { dir ->
            val strings = File(dir, "strings_conversations.xml").readText()
            assertTrue(
                "${dir.name} must define new_chat_title for the static shortcut",
                strings.contains("name=\"new_chat_title\"")
            )
        }
    }
}
