package com.anindra.messages.data

/**
 * The quote-free notice our reactions send (issue #188) is left as an ordinary
 * message on arrival. iOS wraps the quoted text in curly quotes and names some
 * tapbacks in words; Google Messages pads its `<emoji> to “…”` notices with
 * invisible spaces. Those notices are applied to the quoted message, since SMS
 * carries no reaction metadata of its own.
 */
object ReactionFallback {

    data class Parsed(val emoji: String, val snippet: String, val added: Boolean)

    private val REMOVED = Regex("^Removed (\\S+) from (.+)$")
    private val IOS_ADD = Regex("^(Liked|Loved|Disliked|Laughed at|Questioned|Emphasized) (.+)$")
    private val IOS_REMOVE =
        Regex("^Removed (a heart|a like|a dislike|a laugh|an exclamation|a question mark) from (.+)$")
    private val GOOGLE_ADD = Regex("^(\\S+)\\s+to\\s+(.+)$")

    private val IOS_EMOJI = mapOf(
        "Liked" to "👍",
        "Loved" to "❤️",
        "Disliked" to "👎",
        "Laughed at" to "😂",
        "Questioned" to "❓",
        "Emphasized" to "❗",
        "a heart" to "❤️",
        "a like" to "👍",
        "a dislike" to "👎",
        "a laugh" to "😂",
        "an exclamation" to "❗",
        "a question mark" to "❓"
    )

    fun add(emoji: String, snippet: String): String = "Reacted $emoji to $snippet"

    fun remove(emoji: String, snippet: String): String = "Removed $emoji from $snippet"

    /** Null when [body] is an ordinary message or one of our own quote-free notices. */
    fun parse(body: String): Parsed? {
        val text = cleanInvisible(body).trim()
        // Our own quoted notices (#188) and Google's `Removed <emoji> from “…”`.
        REMOVED.matchEntire(text)?.let { m ->
            val emoji = m.groupValues[1]
            if (looksLikeEmoji(emoji)) {
                unquote(m.groupValues[2])?.let { return Parsed(emoji, it, added = false) }
            }
        }
        Regex("^Reacted (\\S+) to (.+)$").matchEntire(text)?.let { m ->
            val emoji = m.groupValues[1]
            if (looksLikeEmoji(emoji)) {
                unquote(m.groupValues[2])?.let { return Parsed(emoji, it, added = true) }
            }
        }
        GOOGLE_ADD.matchEntire(text)?.let { m ->
            val emoji = m.groupValues[1]
            if (looksLikeEmoji(emoji) && emoji.none { it.isLetterOrDigit() }) {
                unquote(m.groupValues[2], curlyOnly = true)
                    ?.let { return Parsed(emoji, it, added = true) }
            }
        }
        IOS_ADD.matchEntire(text)?.let { m ->
            IOS_EMOJI[m.groupValues[1]]?.let { emoji ->
                unquote(m.groupValues[2], curlyOnly = true)
                    ?.let { return Parsed(emoji, it, added = true) }
            }
        }
        IOS_REMOVE.matchEntire(text)?.let { m ->
            IOS_EMOJI[m.groupValues[1]]?.let { emoji ->
                unquote(m.groupValues[2], curlyOnly = true)
                    ?.let { return Parsed(emoji, it, added = false) }
            }
        }
        return null
    }

    /** An emoji is non-ASCII; this keeps a sentence like "Removed you from the
     *  group" from being mistaken for a reaction. */
    private fun looksLikeEmoji(token: String): Boolean = token.any { it.code > 0x7F }

    /** Drops the invisible padding Google Messages puts around its reaction
     *  text, keeping U+200D so ZWJ emoji keep their sequence, and normalises
     *  Unicode spaces so the separators around `to` and inside quotes match. */
    private fun cleanInvisible(body: String): String = buildString(body.length) {
        for (ch in body) {
            when {
                ch == '\u200D' -> append(ch)
                ch == '\u00A0' || ch == '\u2007' || ch == '\u2009' ||
                    ch == '\u200A' || ch == '\u202F' -> append(' ')
                ch.category == CharCategory.FORMAT -> Unit
                else -> append(ch)
            }
        }
    }

    /**
     * Apple wraps the target in curly quotes (“…”), sometimes with spaces just
     * inside them. The named tapbacks only accept those: a plain text like
     * `Loved "Dune"` is the user's own sentence, not a tapback.
     */
    private fun unquote(raw: String, curlyOnly: Boolean = false): String? {
        val s = raw.trim().trim('\u200A', '\u200B', '\u200C', '\u200E', '\u200F')
        if (s.length < 2) return null
        val open = s.first()
        val close = s.last()
        val curly = open == '“' && close == '”'
        val straight = !curlyOnly && open == '"' && close == '"'
        if (!curly && !straight) return null
        return s.substring(1, s.length - 1).trim().ifEmpty { null }
    }

    /**
     * Whether [body] is the message [snippet] was quoted from: whitespace
     * normalised, and the (possibly truncated) snippet a prefix of the body.
     */
    fun matchesBody(body: String, snippet: String): Boolean {
        val wanted = normalizedSnippet(snippet)
        if (wanted.isBlank()) return false
        val text = body.replace(Regex("\\s+"), " ").trim()
        return text.equals(wanted, ignoreCase = true) || text.startsWith(wanted, ignoreCase = true)
    }

    /** The snippet with one matching pair of outer quotes removed, trimmed. */
    fun normalizedSnippet(snippet: String): String {
        var text = cleanInvisible(snippet).trim()
            .trim('\u200E', '\u200F')
        val pairs = listOf(
            "\u201C" to "\u201D",
            "\"" to "\"",
            "\u2018" to "\u2019",
            "'" to "'",
            "\u00AB" to "\u00BB"
        )
        for ((open, close) in pairs) {
            if (text.length > open.length + close.length &&
                text.startsWith(open) && text.endsWith(close)
            ) {
                text = text.substring(open.length, text.length - close.length).trim()
                break
            }
        }
        return text.replace(Regex("\\s+"), " ").trim()
    }
}
