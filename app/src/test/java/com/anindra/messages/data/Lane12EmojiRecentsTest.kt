package com.anindra.messages.data

import com.anindra.messages.ui.MessageReactions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L12-03: the emoji grid, the recents list behind it, and the reaction bar
 * drawing on both — most-recent-first, de-duplicated, capped, and with the
 * default bar untouched for a user with no recents.
 */
class Lane12EmojiRecentsTest {

    @Test
    fun recordingMovesToFrontAndDeduplicates() {
        var recents = EmojiRecents.record(emptyList(), "😀")
        recents = EmojiRecents.record(recents, "🚀")
        recents = EmojiRecents.record(recents, "😀")
        assertEquals(listOf("😀", "🚀"), recents)
    }

    @Test
    fun blankEmojiChangesNothing() {
        assertEquals(listOf("😀"), EmojiRecents.record(listOf("😀"), "  "))
    }

    @Test
    fun recentsAreCapped() {
        val many = (0 until EmojiRecents.MAX_RECENTS + 5).map { "😀$it" }
        assertEquals(EmojiRecents.MAX_RECENTS, EmojiRecents.normalize(many).size)
        val recorded = EmojiRecents.record(many, "🚀")
        assertEquals(EmojiRecents.MAX_RECENTS, recorded.size)
        assertEquals("🚀", recorded.first())
    }

    @Test
    fun encodeDecodeRoundTripsSequences() {
        val recents = listOf("👍🏽", "👨‍👩‍👧", "❤️", "🚀")
        assertEquals(recents, EmojiRecents.decode(EmojiRecents.encode(recents)))
    }

    @Test
    fun decodeToleratesMissingStorage() {
        assertEquals(emptyList<String>(), EmojiRecents.decode(null))
        assertEquals(emptyList<String>(), EmojiRecents.decode(""))
    }

    @Test
    fun gridCategoriesAreStableAndDistinct() {
        val ids = EmojiGrid.categories.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertEquals(EmojiGrid.all, EmojiGrid.all.distinct())
        assertTrue(EmojiGrid.all.isNotEmpty())
        EmojiGrid.categories.forEach { category ->
            assertTrue("${category.id} is empty", category.emoji.isNotEmpty())
            assertEquals(category.emoji.distinct(), category.emoji)
        }
    }

    @Test
    fun gridLookupAndRows() {
        assertEquals("smileys", EmojiGrid.category("smileys")?.id)
        assertEquals(null, EmojiGrid.category("nope"))
        val emoji = (0 until 17).map { "😀$it" }
        val rows = EmojiGrid.rows(emoji)
        assertEquals(3, rows.size)
        assertEquals(EmojiGrid.COLUMNS, rows.first().size)
        assertEquals(1, rows.last().size)
    }

    @Test
    fun reactionBarMatchesTheOldBarWithoutRecents() {
        assertEquals(MessageReactions.EMOJI, MessageReactions.barEmojis())
        assertEquals(MessageReactions.BAR_SIZE, MessageReactions.barEmojis().size)
    }

    @Test
    fun reactionBarLeadsWithRecents() {
        val bar = MessageReactions.barEmojis(listOf("🚀", "😀"))
        assertEquals("🚀", bar[0])
        assertEquals("😀", bar[1])
        assertEquals(MessageReactions.BAR_SIZE, bar.size)
        assertEquals(bar.distinct(), bar)
    }

    @Test
    fun recordRecentDelegatesToRecents() {
        assertEquals(listOf("🔥", "😀"), MessageReactions.recordRecent(listOf("😀"), "🔥"))
    }
}
