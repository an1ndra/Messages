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
 *
 * A Polish MMS caption arrived as its UTF-8 bytes read through Windows-1252
 * instead of Latin-1 (#670): `ł` became `Å‚`, `ą` became `Ä…`, so the body
 * carried printable quotes and ellipses where the C1 controls would sit.
 * Those cp1252 extras map back to their 0x80..0x9F bytes before the strict
 * UTF-8 read, and their presence is the proof — clean Polish (`ł`, `ą`) is
 * not cp1252-encodable, and clean Western text with `…` or `—` is not UTF-8.
 *
 * A Western MMS caption carries the same Latin-1 misread with no C1 control
 * and no non-Latin letter to prove it — `ç` arrives as `Ã§` (#696) — so a
 * lead-plus-continuation byte pair, strictly decoded, is proof on its own:
 * clean Western text never contains that shape.
 */
object Mojibake {

    private val EUC_KR: Charset = Charset.forName("EUC-KR")
    private val SHIFT_JIS: Charset = Charset.forName("Shift_JIS")
    private val EUC_JP: Charset = Charset.forName("EUC-JP")
    private val GB2312: Charset = Charset.forName("GB2312")
    private val GBK: Charset = Charset.forName("GBK")
    private val BIG5: Charset = Charset.forName("Big5")

    /** Windows-1252's printable replacements for the 0x80..0x9F bytes; the
     *  positions it leaves undefined keep their Latin-1 control values. */
    private val CP1252_EXTRA: Map<Char, Int> = mapOf(
        '\u20AC' to 0x80, '\u201A' to 0x82, '\u0192' to 0x83, '\u201E' to 0x84,
        '\u2026' to 0x85, '\u2020' to 0x86, '\u2021' to 0x87, '\u02C6' to 0x88,
        '\u2030' to 0x89, '\u0160' to 0x8A, '\u2039' to 0x8B, '\u0152' to 0x8C,
        '\u017D' to 0x8E, '\u2018' to 0x91, '\u2019' to 0x92, '\u201C' to 0x93,
        '\u201D' to 0x94, '\u2022' to 0x95, '\u2013' to 0x96, '\u2014' to 0x97,
        '\u02DC' to 0x98, '\u2122' to 0x99, '\u0161' to 0x9A, '\u203A' to 0x9B,
        '\u0153' to 0x9C, '\u017E' to 0x9E, '\u0178' to 0x9F
    )

    fun repair(text: String): String {
        if (text.isEmpty()) return text
        var current = text
        repeat(3) {
            val next = repairOnce(current)
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun repairOnce(text: String): String {
        if (text.any { it.code > 0xFF }) {
            val windows = repairWindows1252(text)
            return if (windows != text) windows else repairRuns(text)
        }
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
                hasUtf8Sequence(text) -> repaired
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

    /** A body that only makes sense as UTF-8 read through Windows-1252: every
     *  character must be cp1252-encodable (clean Polish `ł` or `ż` is not),
     *  at least one must be a cp1252 punctuation replacement, and the bytes
     *  must read back as valid UTF-8 without controls or non-Latin letters. */
    private fun repairWindows1252(text: String): String {
        val bytes = ByteArray(text.length)
        var sawReplacement = false
        for ((i, ch) in text.withIndex()) {
            if (ch.code <= 0xFF) {
                bytes[i] = ch.code.toByte()
            } else {
                val byte = CP1252_EXTRA[ch] ?: return text
                bytes[i] = byte.toByte()
                sawReplacement = true
            }
        }
        if (!sawReplacement) return text
        val repaired = decodeStrict(bytes, StandardCharsets.UTF_8) ?: return text
        if (repaired == text || repaired.any(::isControl)) return text
        if (isNonLatinLetter(repaired)) return text
        return repaired
    }

    /** A UTF-8 lead byte (`Â`..`ô`) followed by a continuation byte, read as
     *  Latin-1 chars. Western accented letters are single bytes, never this
     *  pair shape, so `Ã§` is `ç` misread (#696) rather than text anyone typed;
     *  the strict decode above has already proved the pair is valid UTF-8. */
    private fun hasUtf8Sequence(text: String): Boolean =
        text.zipWithNext().any { (lead, cont) ->
            lead.code in 0xC2..0xF4 && cont.code in 0x80..0xBF
        }

    /** Repair only the byte-mappable runs of a mixed body. One real emoji (or
     *  any other character above U+00FF that is not a cp1252 replacement)
     *  makes the whole body unmappable, but it says nothing about the ASCII
     *  and Latin-1 runs either side of it: each run is judged on its own
     *  proof, exactly as a body of that run alone would be. */
    private fun repairRuns(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (!isByteMappable(text[i])) {
                out.append(text[i])
                i++
                continue
            }
            var j = i
            while (j < text.length && isByteMappable(text[j])) j++
            val run = text.subSequence(i, j).toString()
            out.append(repairRun(run) ?: run)
            i = j
        }
        return out.toString()
    }

    private fun isByteMappable(c: Char): Boolean = c.code <= 0xFF || c in CP1252_EXTRA

    private fun repairRun(run: String): String? {
        if (run.length < 2) return null
        val bytes = ByteArray(run.length)
        var sawReplacement = false
        for ((idx, ch) in run.withIndex()) {
            if (ch.code <= 0xFF) {
                bytes[idx] = ch.code.toByte()
            } else {
                bytes[idx] = CP1252_EXTRA.getValue(ch).toByte()
                sawReplacement = true
            }
        }
        val repaired = decodeStrict(bytes, StandardCharsets.UTF_8) ?: return null
        if (repaired == run || repaired.any(::isControl)) return null
        return when {
            run.any(::isControl) -> repaired
            // Printable cp1252 punctuation followed by an accented letter can
            // spell valid UTF-8 for a CJK character (`café…”` → `caf酔`).
            // Clean Western text must not be rewritten by that accident.
            sawReplacement && isNonLatinLetter(repaired) -> null
            hasUtf8Sequence(run) -> repaired
            sawReplacement -> repaired
            isNonLatinLetter(repaired) && !isNonLatinLetter(run) -> repaired
            else -> null
        }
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
