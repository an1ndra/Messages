package com.anindra.messages.data

/**
 * The SMS text one of our devices sends when it reacts, and the parser the
 * receiving device uses to turn it back into a reaction (issue #188, app to
 * app).
 *
 * The format is deliberately English and stable rather than localized: both
 * ends have to agree on it, and a recipient without the app simply reads it. It
 * is quote-free so a plain `sms send` console command can carry it, and the
 * quoted snippet is how the receiver finds the message being reacted to — SMS
 * carries no reply/quote metadata.
 */
object ReactionFallback {

    data class Parsed(val emoji: String, val snippet: String, val added: Boolean)

    private val ADD = Regex("^Reacted (\\S+) to (.+)$")
    private val REMOVED = Regex("^Removed (\\S+) from (.+)$")

    fun add(emoji: String, snippet: String): String = "Reacted $emoji to $snippet"

    fun remove(emoji: String, snippet: String): String = "Removed $emoji from $snippet"

    /** Null when [body] is an ordinary message, not one of our reaction notices. */
    fun parse(body: String): Parsed? {
        ADD.find(body)?.let {
            val emoji = it.groupValues[1]
            if (looksLikeEmoji(emoji)) {
                return Parsed(emoji, normalizedSnippet(it.groupValues[2]), added = true)
            }
        }
        REMOVED.find(body)?.let {
            val emoji = it.groupValues[1]
            if (looksLikeEmoji(emoji)) {
                return Parsed(emoji, normalizedSnippet(it.groupValues[2]), added = false)
            }
        }
        iOSWorded(body)?.let { return it }
        return null
    }

    /**
     * iOS tapbacks arrive as worded sentences wrapping the quoted message in
     * curly quotes (`Loved "…"`, `Removed a question mark from "…"`). The
     * curly quotes are required, so a typed sentence like `Loved "Dune"` in
     * straight quotes is never eaten as a reaction.
     */
    private fun iOSWorded(body: String): Parsed? {
        val added = Regex("^(.+?)\\s+(\\u201C.*\\u201D)$").find(body) ?: return null
        val verb = added.groupValues[1].lowercase()
        val snippet = normalizedSnippet(added.groupValues[2])
        if (snippet.isBlank()) return null
        IOS_ADDED[verb]?.let { return Parsed(it, snippet, added = true) }
        val removed = Regex("^Removed an? (.+?) from\\s+(\\u201C.*\\u201D)$").find(body)
            ?: return null
        val word = removed.groupValues[1].lowercase()
        val removedSnippet = normalizedSnippet(removed.groupValues[2])
        if (removedSnippet.isBlank()) return null
        return IOS_REMOVED[word]?.let { Parsed(it, removedSnippet, added = false) }
    }

    private val IOS_ADDED = mapOf(
        "loved" to "\u2764\uFE0F",
        "liked" to "\uD83D\uDC4D",
        "disliked" to "\uD83D\uDC4E",
        "laughed at" to "\uD83D\uDE02",
        "emphasized" to "\u2757",
        "questioned" to "\u2753"
    )

    private val IOS_REMOVED = IOS_ADDED.entries.associate { (word, emoji) ->
        when (word) {
            "loved" -> "heart" to emoji
            "liked" -> "like" to emoji
            "disliked" -> "dislike" to emoji
            "laughed at" -> "laugh" to emoji
            "emphasized" -> "exclamation" to emoji
            else -> "question mark" to emoji
        }
    }

    /** The snippet with one matching pair of outer quotes removed, trimmed. */
    fun normalizedSnippet(snippet: String): String {
        var text = snippet.trim()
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

    /** An emoji is non-ASCII; this keeps a sentence like "Removed you from the
     *  group" from being mistaken for a reaction. */
    private fun looksLikeEmoji(token: String): Boolean = token.any { it.code > 0x7F }
}
