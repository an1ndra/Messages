package com.anindra.messages.data

object KeywordFilter {
    /** Where an incoming message goes: delivered to the inbox or moved to Trash. */
    enum class Route { INBOX, TRASH }

    /** True when [body] contains any non-blank keyword, case-insensitively,
     *  unless the sender is on the keyword allowlist. */
    fun isBlocked(body: String, keywords: Set<String>, senderAllowed: Boolean = false): Boolean =
        !senderAllowed && matchedKeyword(body, keywords) != null

    /** The first non-blank keyword [body] contains, case-insensitively, or null. */
    fun matchedKeyword(body: String, keywords: Set<String>): String? {
        if (keywords.isEmpty()) return null
        val lower = body.lowercase()
        return keywords.firstOrNull { it.isNotBlank() && lower.contains(it.lowercase()) }
    }

    /** Blocked messages are routed to Trash so they stay recoverable. */
    fun route(body: String, keywords: Set<String>, senderAllowed: Boolean = false): Route =
        if (isBlocked(body, keywords, senderAllowed)) Route.TRASH else Route.INBOX

    /** True when [address] matches any allowed sender, however it is written. */
    fun isSenderAllowed(allowed: Set<String>, address: String): Boolean =
        address.isNotBlank() && allowed.any { AddressIdentity.samePerson(it, address) }
}
