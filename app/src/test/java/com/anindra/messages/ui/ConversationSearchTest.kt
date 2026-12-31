package com.anindra.messages.ui

import com.anindra.messages.R
import com.anindra.messages.data.ConversationAttachment
import com.anindra.messages.data.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The 1:1 contact-details search: a flat inbox-style search header, category
 * chips, and message/text search scoped to that chat. Media chips keep the
 * tile/voice view filtered by caption. Locked messages never surface and Hide
 * links hides URL matches.
 */
class ConversationSearchTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun read(rel: String) = File(main, rel).readText()

    private fun msg(
        id: Long,
        body: String = "",
        mediaType: String = "text",
        mediaUri: String = "",
        starred: Boolean = false,
        locked: Boolean = false,
        isMe: Boolean = false
    ) = Message(
        id = id,
        conversationId = 1,
        body = body,
        timestamp = 1_000L + id,
        isMe = isMe,
        status = "received",
        mediaType = mediaType,
        mediaUri = mediaUri,
        starred = starred,
        locked = locked
    )

    @Test
    fun textSearchMatchesOnlyVisibleMessages() {
        val messages = listOf(
            msg(1, "alpha plan"),
            msg(2, "locked alpha plan", locked = true),
            msg(3, "something else")
        )
        assertEquals(listOf(1L), ConversationSearch.results(messages, "alpha", null, false).map { it.id })
        assertEquals(emptyList<Message>(), ConversationSearch.results(messages, "unknown", null, false))
        assertEquals(emptyList<Message>(), ConversationSearch.results(messages, "", null, false))
    }

    @Test
    fun categoriesFilterByMediaAndLinks() {
        val link = msg(1, "see https://example.com/a")
        val place = msg(2, "https://maps.google.com/place")
        val image = msg(3, "caption", mediaType = "image", mediaUri = "content://mms/part/1")
        val video = msg(4, "", mediaType = "video", mediaUri = "content://mms/part/2")
        val audio = msg(5, "", mediaType = "audio", mediaUri = "content://mms/part/3")
        val starred = msg(6, "starred note", starred = true)
        val all = listOf(link, place, image, video, audio, starred)

        assertEquals(listOf(1L, 2L), ConversationSearch.results(all, "", ConversationSearchCategory.LINKS, false).map { it.id })
        assertEquals(listOf(2L), ConversationSearch.results(all, "", ConversationSearchCategory.PLACES, false).map { it.id })
        assertEquals(listOf(3L), ConversationSearch.results(all, "", ConversationSearchCategory.IMAGES, false).map { it.id })
        assertEquals(listOf(4L), ConversationSearch.results(all, "", ConversationSearchCategory.VIDEOS, false).map { it.id })
        assertEquals(listOf(5L), ConversationSearch.results(all, "", ConversationSearchCategory.SOUND, false).map { it.id })
        assertEquals(listOf(6L), ConversationSearch.results(all, "", ConversationSearchCategory.STARRED, false).map { it.id })
        assertEquals(
            listOf(3L),
            ConversationSearch.results(all, "caption", ConversationSearchCategory.IMAGES, false).map { it.id }
        )
    }

    @Test
    fun locationSharesAreSearchableByDecodedPlaceName() {
        val place = msg(1, "geo:12.9716,77.5946?q=MG+Road")
        val coords = msg(2, "geo:12.97,77.59")
        val mapLink = msg(3, "meet at https://maps.google.com/?q=Central+Park")
        val all = listOf(place, coords, mapLink)
        assertEquals("MG Road", ConversationSearch.placeLabel(place.body))
        assertEquals("12.97, 77.59", ConversationSearch.placeLabel(coords.body))
        assertEquals(
            listOf(1L),
            ConversationSearch.results(all, "MG Road", null, false).map { it.id }
        )
        assertEquals(
            listOf(3L),
            ConversationSearch.results(all, "Central Park", null, false).map { it.id }
        )
        assertEquals(
            listOf(1L, 2L, 3L),
            ConversationSearch.results(all, "", ConversationSearchCategory.PLACES, false).map { it.id }
        )
    }

    @Test
    fun hideLinksRemovesLinkAndPlaceMatches() {
        val link = msg(1, "see https://example.com/a")
        val place = msg(2, "https://maps.google.com/place")
        val all = listOf(link, place)
        assertTrue(ConversationSearch.hasLink(link.body))
        assertTrue(ConversationSearch.hasPlace(place.body))
        assertFalse(ConversationSearch.hasPlace(link.body))
        assertEquals(emptyList<Message>(), ConversationSearch.results(all, "", ConversationSearchCategory.LINKS, true))
        assertEquals(emptyList<Message>(), ConversationSearch.results(all, "example", null, true))
    }

    @Test
    fun contactDetailsOffersSearchOnOneToOneAndOpensTheGmScreen() {
        val screen = read("java/com/anindra/messages/ui/ContactDetailsScreen.kt")
        assertTrue(screen.contains("Icons.Rounded.Search"))
        assertTrue(screen.contains("R.string.chat_search"))
        assertTrue(screen.contains("showSearch = true"))
        assertTrue(screen.contains("ConversationSearchScreen("))
        assertTrue(screen.contains("vm.messages(conversationId)"))
        val search = read("java/com/anindra/messages/ui/ConversationSearchScreen.kt")
        assertTrue(search.contains("surfaceContainerLowest"))
        assertTrue(search.contains("statusBarsPadding()"))
        assertTrue(search.contains("ConversationSearchCategory.entries.forEach"))
        assertTrue(search.contains("horizontalScroll("))
        assertTrue(search.contains("FilterChip("))
        assertTrue(search.contains("BorderStroke("))
        assertTrue("category chips carry icons", search.contains("leadingIcon ="))
        assertTrue(
            "chip icons use the same color as their label",
            search.contains("tint = if (isSelected) cs.onSecondaryContainer else cs.onSurface")
        )
        assertTrue(search.contains("R.string.chat_search_hint"))
        assertTrue(search.contains("BasicTextField("))
        assertTrue(search.contains("padding(start = 6.dp)"))
        assertTrue(search.contains("ConversationSearchCategory.STARRED"))
        assertTrue(search.contains("ConversationSearchCategory.PLACES"))
        assertTrue(search.contains("ContactVoiceRow("))
        assertTrue(search.contains("ContactMediaTile("))
        val chat = read("java/com/anindra/messages/ui/ChatScreen.kt")
        assertTrue("chat opens the same GM search overlay", chat.contains("ConversationSearchScreen("))
        assertTrue("chat has an in-chat search state", chat.contains("chatSearchOpen"))
        assertTrue(chat.contains("onSearch = { chatSearchOpen = true }"))
        assertTrue(chat.contains("jumpMessageId"))
        assertTrue(
            "chat-search viewers must close the search dialog first",
            Regex("""chatSearchOpen = false[\s\S]{0,420}?previewImage = message""")
                .containsMatchIn(chat)
        )
    }

    @Test
    fun linkPreviewsSplitUrlAndHost() {
        val preview = ConversationSearch.linkPreview("see https://www.kotk.example/KOTAKD/HURIEI now")
        assertEquals("https://www.kotk.example/KOTAKD/HURIEI", preview?.url)
        assertEquals("kotk.example", preview?.domain)
        assertEquals(null, ConversationSearch.linkPreview("plain text only"))
        assertEquals(
            "example.com",
            ConversationSearch.linkPreview("see https://example.com")?.domain
        )
    }

    @Test
    fun chatShowsSearchResultsBarAndHighlightsAllMatches() {
        val chat = read("java/com/anindra/messages/ui/ChatScreen.kt")
        assertTrue(chat.contains("ChatSearchResultsBar("))
        assertTrue(chat.contains("matchCount = searchMatches.size"))
        assertTrue(chat.contains("onPrevious = { navigateSearchMatch(-1) }"))
        assertTrue(chat.contains("onNext = { navigateSearchMatch(1) }"))
        assertTrue(chat.contains("inChatQuery = query.trim().takeIf { it.isNotEmpty() }"))
        assertTrue(chat.contains("focusedSearchOverride = message.id"))
        assertTrue("every bubble gets the active query", chat.contains("searchQuery = activeSearch,"))
        assertTrue(
            "matching bubbles are marked for accessibility and assertions",
            chat.contains("MessageSearch.ranges(displayBody, searchQuery).isNotEmpty()")
        )
        assertTrue(chat.contains("tertiaryContainer"))
        assertTrue(chat.contains("SpanStyle(background = searchBackground, color = searchOnBackground)"))
        val search = read("java/com/anindra/messages/ui/ConversationSearchScreen.kt")
        assertTrue(search.contains("onOpenMessage(message, trimmed)"))
        assertTrue("result rows use the settings list group", search.contains("SettingsGroup("))
        assertTrue("result rows use grouped settings cards", search.contains("GroupedRowCard(position, containerColor = cs.background)"))
        assertTrue("result rows keep the settings row height", search.contains("SettingsLayout.rowMinHeight("))
        assertTrue("search header uses the flat inbox header height", search.contains(".height(ConversationHeader.HEIGHT)"))
        assertFalse("category chips stay visible while typing a query", search.contains("if (trimmed.isEmpty())"))
        val counter = read("res/values/strings_chat.xml")
        assertTrue(counter.contains("%1\$d/%2\$d results found"))
        assertTrue("search hint matches the GM screen", counter.contains("Search conversation"))
    }

    @Test
    fun mediaCategoriesSearchCaptionsInTheMediaList() {
        val attachments = listOf(
            ConversationAttachment(1, "image", "content://mms/part/1", 10, false, "Beach holiday"),
            ConversationAttachment(2, "image", "content://mms/part/2", 20, true, ""),
            ConversationAttachment(3, "video", "content://mms/part/3", 30, false, "Beach clip"),
            ConversationAttachment(4, "audio", "content://mms/part/4", 40, false, ""),
            ConversationAttachment(5, "text", "", 50, false, "not media")
        )
        assertEquals(
            listOf(1L),
            ConversationSearch.media(attachments, "holiday", ConversationSearchCategory.IMAGES, false)
                .map { it.messageId }
        )
        assertEquals(
            listOf(1L, 2L),
            ConversationSearch.media(attachments, "", ConversationSearchCategory.IMAGES, false)
                .map { it.messageId }
        )
        assertEquals(
            listOf(3L),
            ConversationSearch.media(attachments, "beach", ConversationSearchCategory.VIDEOS, false)
                .map { it.messageId }
        )
        assertTrue(
            "uncaptioned voice notes have no text to match",
            ConversationSearch.media(attachments, "beach", ConversationSearchCategory.SOUND, false).isEmpty()
        )
        assertEquals(
            listOf(4L),
            ConversationSearch.media(attachments, "", ConversationSearchCategory.SOUND, false)
                .map { it.messageId }
        )
    }

    @Test
    fun categoryLabelsMatchTheMediaBrowserTerminology() {
        assertEquals(R.string.contact_gallery_tab_photos, ConversationSearchCategory.IMAGES.labelRes)
        assertEquals(R.string.contact_media_videos, ConversationSearchCategory.VIDEOS.labelRes)
        assertEquals(R.string.contact_gallery_tab_audio, ConversationSearchCategory.SOUND.labelRes)
    }

    @Test
    fun searchHeaderMatchesTheConversationSearchHeader() {
        val search = read("java/com/anindra/messages/ui/ConversationSearchScreen.kt")
        assertTrue(
            "the search page must paint the same background role as the chat page",
            search.contains("color = cs.background")
        )
        assertTrue(
            "the in-chat search header must use the flat inbox-header height",
            search.contains(".height(ConversationHeader.HEIGHT)")
        )
        assertFalse(
            "the search header must not sit in a rounded pill surface",
            search.contains("color = cs.inputPill") ||
                Regex("""Surface\(\s*shape = RoundedCornerShape\(2[48]\.dp\)""")
                    .containsMatchIn(search)
        )
        assertTrue(
            "media category searches must keep rendering the media list",
            search.contains("ConversationSearch.media(") &&
                search.contains("SearchMediaGrid(mediaItems")
        )
        assertFalse(
            "no hardcoded colours in the search screen",
            Regex("""Color\(0x""").containsMatchIn(search)
        )
    }

    @Test
    fun homeSearchRowsPreviewTheMatchedMessageInsteadOfTheLatestSnippet() {
        val screen = read("java/com/anindra/messages/ui/ConversationsScreen.kt")
        val legacy = read("java/com/anindra/messages/ui/legacy/LegacyConversationsScreen.kt")
        val preview = read("java/com/anindra/messages/ui/ConversationPreview.kt")
        val search = read("java/com/anindra/messages/ui/ConversationSearch.kt")
        val repo = read("java/com/anindra/messages/data/Repository.kt")
        listOf(screen, legacy).forEach { src ->
            assertTrue(src.contains("rememberMessageMatches(vm, resolved)"))
            assertTrue(src.contains("searchMatch = if (searching) messageMatches[convo.id] else null"))
            assertTrue(src.contains("searchMatch = searchMatch"))
        }
        assertTrue(preview.contains("searchMatch?.body ?: conversation.snippet"))
        assertTrue(preview.contains("searchMatch?.isMe ?: conversation.isMe"))
        assertTrue(search.contains("fun rememberMessageMatches("))
        assertTrue(repo.contains("fun conversationMessageMatches("))
        assertTrue("the newest matching message wins", repo.contains("ORDER BY id ASC"))
        assertTrue(
            "a locked filter-only hit never exposes its body",
            repo.contains("if (conversationId !in out) out[conversationId] = null")
        )
    }

    @Test
    fun everyLocaleHasTheNewSearchCategoryStrings() {
        val keys = listOf("search_category_places", "search_category_links")
        val base = File(main, "res/values/strings_conversations.xml").readText()
        keys.forEach { assertTrue("base missing $it", base.contains("name=\"$it\"")) }
        File(main, "res").listFiles { f -> f.isDirectory && f.name.startsWith("values-") }
            .orEmpty()
            .forEach { dir ->
                val file = File(dir, "strings_conversations.xml")
                if (!file.isFile) return@forEach
                keys.forEach { key ->
                    assertTrue("${dir.name} missing $key", file.readText().contains("name=\"$key\""))
                }
            }
    }
}
