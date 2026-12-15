package com.anindra.messages.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Undoes a body whose UTF-8 bytes were read as ISO-8859-1, one byte per char.
 *
 * The fault happens upstream — a sender, an MMSC or a gateway reads the bytes
 * through the wrong table — so the text reaches the app already damaged and
 * the only repair left is to recognise the mapping and read it again.
 *
 * Two kinds of damaged body occur. A receipt of letters arrives as `Ù…Ø±Ù†`,
 * and the test is whether the repair turns Latin-1 into a script that is not
 * Latin. A grid of symbols has no letter anywhere to test, so it needs its own
 * proof: those bodies carry C1 control characters (`U+0080`..`U+009F`), which
 * no real text contains, and their presence means the bytes were lifted one
 * per char (#652).
 */
object Mojibake {

    fun repair(text: String): String {
        if (text.isEmpty() || text.any { it.code > 0xFF }) return text
        val repaired = decodeStrict(text.toByteArray(StandardCharsets.ISO_8859_1)) ?: return text
        // Already clean: a body that is pure ASCII, or whose bytes never formed
        // a multi-byte sequence, reads back as itself.
        if (repaired == text) return text
        return when {
            // A letter outside Latin is real text, whatever it looks like.
            isNonLatinLetter(text) -> text
            isNonLatinLetter(repaired) -> repaired
            text.any(::isControl) -> repaired
            else -> text
        }
    }

    /** C1 controls, the bytes `0x80`..`0x9F` of a UTF-8 sequence read one byte
     *  per char. Nothing types these, so seeing one is proof of the mapping. */
    private fun isControl(c: Char): Boolean = c.code in 0x80..0x9F

    /** True for a letter from any script other than Latin, so real Persian,
     *  Cyrillic or CJK text is recognised in either the mangled or the clean form. */
    private fun isNonLatinLetter(text: String): Boolean = text.any { c ->
        Character.isLetter(c) && !isLatinLetter(c)
    }

    /**
     * Latin as Unicode numbers it: Basic Latin, Latin-1 Supplement and Latin
     * Extended-A end at `024F`, and Latin Extended-B is `1E00`..`1EFF`.
     * Bounding the range this way matters — `ª` and `º` are letters sitting in
     * Latin-1 Supplement at `00AA`/`00BA`, well below `00C0`, and Persian
     * receipts produce both, so a range starting at `00C0` reads mangled text
     * as non-Latin and the repair never fires.
     */
    private fun isLatinLetter(c: Char): Boolean =
        c.code < 0x0250 || (c.code in 0x1E00..0x1EFF)

    /** Decodes as UTF-8 or returns null; a malformed sequence must not be
     *  replaced with U+FFFD, which would replace one wrong body with another. */
    private fun decodeStrict(bytes: ByteArray): String? = try {
        val decoder: CharsetDecoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
