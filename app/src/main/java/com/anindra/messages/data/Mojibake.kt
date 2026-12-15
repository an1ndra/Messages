package com.anindra.messages.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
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
 * per char (#652). A Korean LMS body arrives the same way but its bytes are
 * EUC-KR, which strict UTF-8 rejects outright; there the proof is Hangul in
 * the EUC-KR reading (#666). The same fault in Japanese or Chinese bytes
 * needs the device language to pick the table: the CJK encodings decode
 * validly into each other, so bytes alone cannot prove which one was meant.
 */
object Mojibake {

    private val EUC_KR: Charset = Charset.forName("EUC-KR")
    private val SHIFT_JIS: Charset = Charset.forName("Shift_JIS")
    private val EUC_JP: Charset = Charset.forName("EUC-JP")
    private val GB2312: Charset = Charset.forName("GB2312")
    private val GBK: Charset = Charset.forName("GBK")
    private val BIG5: Charset = Charset.forName("Big5")

    fun repair(text: String): String {
        if (text.isEmpty() || text.any { it.code > 0xFF }) return text
        val bytes = text.toByteArray(StandardCharsets.ISO_8859_1)
        val repaired = decodeStrict(bytes, StandardCharsets.UTF_8)
        // Already clean: a body that is pure ASCII, or whose bytes never formed
        // a multi-byte sequence, reads back as itself.
        if (repaired != null && repaired != text) {
            return when {
                // A letter outside Latin is real text, whatever it looks like.
                isNonLatinLetter(text) -> text
                isNonLatinLetter(repaired) -> repaired
                text.any(::isControl) -> repaired
                else -> text
            }
        }
        return repairCjk(bytes, text)
    }

    /** CJK bytes read as Latin-1. The device language picks the table:
     *  Korean carriers send EUC-KR (#666), Japanese ones Shift_JIS/EUC-JP,
     *  Chinese ones GB2312/GBK (simplified) or Big5 (traditional). Two
     *  syllables of the expected script are the proof: a Western accented
     *  letter pairs with a following ASCII byte into at most one plausible
     *  syllable in ordinary words, while a CJK phrase is syllables
     *  throughout. Other locales keep the EUC-KR reading (#666). */
    private fun repairCjk(bytes: ByteArray, text: String): String {
        if (isNonLatinLetter(text)) return text
        val locale = java.util.Locale.getDefault()
        val candidates: List<Pair<Charset, (Char) -> Boolean>> = when (locale.language) {
            "ja" -> listOf(SHIFT_JIS to ::isJapanese, EUC_JP to ::isJapanese)
            "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) {
                listOf(BIG5 to ::isHan, GB2312 to ::isHan, GBK to ::isHan)
            } else {
                listOf(GB2312 to ::isHan, GBK to ::isHan, BIG5 to ::isHan)
            }
            else -> listOf(EUC_KR to ::isHangulSyllable)
        }
        for ((charset, expected) in candidates) {
            val repaired = decodeStrict(bytes, charset) ?: continue
            if (repaired.count(expected) >= 2) return repaired
        }
        return text
    }

    private fun isHangulSyllable(c: Char): Boolean = c.code in 0xAC00..0xD7A3

    private fun isJapanese(c: Char): Boolean =
        c.code in 0x3040..0x30FF || c.code in 0xFF66..0xFF9D || c.code in 0x4E00..0x9FFF

    private fun isHan(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF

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

    /** Decodes strict or returns null; a malformed sequence must not be
     *  replaced with U+FFFD, which would replace one wrong body with another. */
    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        val decoder: CharsetDecoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
