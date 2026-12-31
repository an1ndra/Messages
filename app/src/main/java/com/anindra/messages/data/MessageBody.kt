package com.anindra.messages.data

/**
 * Message bodies must not carry trailing blank lines: SMS/MMS senders (and some
 * providers) append "\n" separators, which render as an empty gap at the end of
 * a bubble. Interior blank lines are preserved — only trailing newlines and
 * whitespace are removed. Kept pure so it is unit tested.
 */
object MessageBody {
    fun normalize(body: String): String = body.trimEnd()

    /**
     * A body arriving from the network or the provider, cleaned before it is
     * filed. The encoding repair lives here rather than at the bubble so the
     * notification, the list snippet and the OTP tab all read the same text,
     * and a body that already reads correctly is returned untouched.
     */
    fun inbound(body: String): String = normalize(Mojibake.repair(body))
}
