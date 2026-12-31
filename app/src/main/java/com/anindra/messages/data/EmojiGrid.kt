package com.anindra.messages.data

/** One page of the emoji grid. [id] is the stable key a label string keys on. */
data class EmojiCategory(val id: String, val emoji: List<String>)

/**
 * The curated emoji the composer grid offers, beyond the eight the reaction
 * bar carries. This is a deliberate, small, reviewed subset — not the whole
 * Unicode emoji database: every entry renders as itself with no font or
 * asset download, which keeps the feature offline and the APK unchanged.
 */
object EmojiGrid {

    const val COLUMNS = 8

    val categories: List<EmojiCategory> = listOf(
        EmojiCategory(
            "smileys",
            listOf(
                "😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎",
                "🤩", "🥳", "😏", "😌", "😴", "🤔", "🤨", "😐",
                "😑", "🙄", "😬", "🤥", "😔", "😢", "😭", "😤",
                "😱", "😳", "🥺", "😡", "🤯", "🥴", "😷", "🤠"
            ).distinct()
        ),
        EmojiCategory(
            "people",
            listOf(
                "👍", "👎", "👏", "🙌", "🙏", "💪", "👌", "🤌",
                "✌️", "🤞", "👋", "🫶", "❤️", "💔", "💯", "🔥",
                "🎉", "⭐", "✨", "💤", "💢", "💥", "💫", "🫡"
            )
        ),
        EmojiCategory(
            "animals",
            listOf(
                "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼",
                "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🐔",
                "🦄", "🐝", "🦋", "🐢", "🐙", "🦉", "🐴", "🐾"
            )
        ),
        EmojiCategory(
            "food",
            listOf(
                "🍎", "🍌", "🍇", "🍓", "🍔", "🍕", "🌮", "🍩",
                "🍰", "☕", "🍵", "🍺", "🍷", "🥐", "🍿", "🍫",
                "🌶️", "🧀", "🍗", "🍦", "🍪", "🥑", "🍋", "🍒"
            )
        ),
        EmojiCategory(
            "travel",
            listOf(
                "🚗", "🚕", "🚙", "🚌", "🚆", "✈️", "🚀", "⛵",
                "🚲", "🏠", "🏢", "🌍", "🌙", "☀️", "⭐", "🌈",
                "🔥", "❄️", "🌊", "🏖️", "🎢", "🚦", "🗺️", "🧭"
            )
        ),
        EmojiCategory(
            "objects",
            listOf(
                "📱", "💻", "⌚", "📷", "🎧", "🎮", "🎸", "⚽",
                "🏀", "🎾", "🚲", "🎁", "🎈", "🎂", "💡", "📚",
                "✏️", "📌", "🔑", "💰", "💳", "📦", "🔔", "⏰"
            )
        ),
        EmojiCategory(
            "symbols",
            listOf(
                "✅", "❌", "⚠️", "❓", "❗", "💯", "🔴", "🟢",
                "🔵", "🟡", "⬆️", "⬇️", "➡️", "⬅️", "🔄", "♻️",
                "☮️", "✈️", "🚫", "🆗", "🆒", "🆓", "🔝", "🔜"
            )
        )
    )

    /** Every grid emoji, first occurrence winning, for search and tests. */
    val all: List<String> = categories.flatMap { it.emoji }.distinct()

    fun category(id: String): EmojiCategory? = categories.firstOrNull { it.id == id }

    /** [emoji] laid out for a grid of [COLUMNS] columns. */
    fun rows(emoji: List<String>): List<List<String>> = emoji.chunked(COLUMNS)
}

/**
 * Recently used emoji for the composer: most-recent-first, de-duplicated,
 * capped, and encoded as one string a preference can hold. The separator
 * is a control character no emoji contains, so ZWJ sequences and skin-tone
 * modifiers survive the round trip intact.
 */
object EmojiRecents {

    const val MAX_RECENTS = 24

    private const val SEPARATOR = "\u0001"

    fun normalize(recents: List<String>): List<String> =
        recents.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_RECENTS)

    /** [emoji] at the front, its earlier occurrences gone. */
    fun record(recents: List<String>, emoji: String): List<String> {
        val clean = emoji.trim()
        if (clean.isEmpty()) return normalize(recents)
        return normalize(listOf(clean) + recents)
    }

    fun encode(recents: List<String>): String = normalize(recents).joinToString(SEPARATOR)

    fun decode(stored: String?): List<String> =
        stored?.split(SEPARATOR)?.let(::normalize) ?: emptyList()
}
