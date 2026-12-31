package com.anindra.messages.mms.spi

/**
 * What a report may say about the people and servers a message went through.
 *
 * The Diagnostics sheet is written to be pasted into a public issue, so it must
 * not carry anyone's number or the URL that fetches one particular message. Both
 * are reduced instead of dropped, because they are there to answer a real
 * question: the last digits tell a wrong recipient from the right one, and the
 * MMSC host says which carrier endpoint answered. A masked report still answers
 * both; an unmasked one answers them for anyone who reads the thread.
 *
 * Shared by the logcat mirror, the recorder behind Diagnostics and the app's own
 * download log, so the text a developer reads and the text a bug report carries
 * cannot disagree about what is safe to print.
 */
object MmsReportText {

    private const val MASK = "***"

    /**
     * `+15551230000/TYPE=PLMN` becomes `+***0000/TYPE=PLMN`.
     *
     * The type suffix and the leading `+` are what a carrier-mangled address is
     * diagnosed by, so both survive. Anything without enough digits to hide
     * (an alphanumeric sender, a short code) loses all of them.
     */
    fun maskedAddress(value: String): String {
        if (value == SendPduFacts.INSERT_ADDRESS_TOKEN) return value
        val address = value.substringBefore('/')
        val suffix = value.substring(address.length)
        val digits = address.filter { it.isDigit() }
        if (digits.isEmpty()) return MASK + suffix
        val keep = if (digits.length <= 6) 2 else 4
        val plus = if (address.trimStart().startsWith("+")) "+" else ""
        return "$plus$MASK${digits.takeLast(keep)}$suffix"
    }

    /**
     * A fetch URL keeps its scheme, host and port; the path and query — which is
     * what names the message on the carrier's server — do not survive.
     *
     * Anything that is not an http(s) URL is left alone: a part's `cid:` or a
     * relative `smil.xml` is an identifier inside the PDU, not an address on the
     * network, and the submission trace is unreadable without it.
     */
    fun maskedContentLocation(value: String?): String {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return "-"
        val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return MASK
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return raw
        val host = uri.host ?: return MASK
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val dropsSomething = uri.rawPath?.isNotEmpty() == true ||
            uri.rawQuery != null || uri.rawFragment != null
        return "$scheme://$host$port" + if (dropsSomething) "/$MASK" else ""
    }

    /** A comma-joined recipient list, each entry masked. */
    fun maskedRecipients(value: String): String =
        value.split(',').joinToString(",") { maskedAddress(it) }

    private val URL_IN_TEXT = Regex("""https?://[^\s"'<>]+""")
    private val PLUS_NUMBER_IN_TEXT = Regex("""\+\d[\d\s().-]{4,}\d(?:/[A-Za-z][\w=-]*)?""")
    private val BARE_NUMBER_IN_TEXT = Regex("""\b\d{10,}\b""")

    /**
     * Masks the numbers and fetch URLs embedded in a free-text line (a log
     * message, an exception message, a diagnostics report), keeping the line's
     * shape: a `+` number keeps its marker, type suffix and last digits, an
     * http(s) URL keeps scheme, host and port. Already-masked text passes
     * through unchanged, so scrubbing twice does not eat more digits.
     */
    fun scrubbed(value: String): String {
        val withoutUrls = URL_IN_TEXT.replace(value) { match ->
            val token = match.value
            val trailing = token.takeLastWhile { it in ".,;:!?)\"']}" }
            val url = token.dropLast(trailing.length)
            maskedContentLocation(url) + trailing
        }
        val withoutPlus = PLUS_NUMBER_IN_TEXT.replace(withoutUrls) { match ->
            val token = match.value
            if (token.count { it.isDigit() } < 7 || MASK in token) token
            else maskedAddress(
                token.replace(" ", "").replace(".", "").replace("-", "")
                    .replace("(", "").replace(")", "")
            )
        }
        return BARE_NUMBER_IN_TEXT.replace(withoutPlus) { match ->
            val token = match.value
            if (MASK in token) token else maskedAddress(token)
        }
    }
}
