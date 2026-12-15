package com.anindra.messages.data

/**
 * Rebuilding a backup's group threads.
 *
 * An MMS record carries one sender, its shipping addresses and the exporting
 * phone's thread id. Every message in a group names the same people, so the
 * union of sender and recipients (minus this device's own numbers) is the
 * group. Dropping our own number matters: an outbound MMS lists us among its
 * recipients, and a group that includes ourselves is not a group.
 */
object ImportGroups {

    /** The people on the thread, order-independent. Empty or one means 1:1. */
    fun members(
        sender: String,
        recipients: List<String>,
        ownNumbers: List<String>
    ): List<String> {
        val own = ownNumbers.map(::token).filter { it.isNotEmpty() }.toSet()
        val people = LinkedHashSet<String>()
        for (raw in listOf(sender) + recipients) {
            val value = raw.trim()
            if (value.isEmpty()) continue
            val t = token(value)
            if (t.isNotEmpty() && t in own) continue
            people += value
        }
        return people.sortedBy(::token)
    }

    /** A stable identity for a participant set, formatting-independent. */
    fun key(members: List<String>): String =
        members.map(::token).sorted().joinToString("\u001f")

    private fun token(address: String): String =
        address.filter(Char::isDigit).ifEmpty { address.trim().lowercase() }
}
