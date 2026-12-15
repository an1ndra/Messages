package com.anindra.messages.data

object KeywordFilter {
    /** Where an incoming message goes: delivered to the inbox or moved to Trash. */
    enum class Route { INBOX, TRASH }

    /** True when [body] contains any non-blank keyword, case-insensitively. */
    fun isBlocked(body: String, keywords: Set<String>): Boolean =
        matchedKeyword(body, keywords) != null

    /** The first non-blank keyword [body] contains, case-insensitively, or null. */
    fun matchedKeyword(body: String, keywords: Set<String>): String? {
        if (keywords.isEmpty()) return null
        val lower = body.lowercase()
        return keywords.firstOrNull { it.isNotBlank() && lower.contains(it.lowercase()) }
    }

    /** Blocked messages are routed to Trash so they stay recoverable. */
    fun route(body: String, keywords: Set<String>): Route =
        if (isBlocked(body, keywords)) Route.TRASH else Route.INBOX
}
