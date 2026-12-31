package com.anindra.messages.data

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MojibakeTest {

    /** The body from #652: Wordle's share grid, whose squares arrive as the
     *  Latin-1 reading of their UTF-8 bytes. */
    private val grid = "Wordle 2,002 4/6*\n\n⬛⬛🟨⬛⬛\n🟩🟩⬛⬛🟨"

    /** The body from #304: a bank receipt that arrives as `Ù…Ø±Ù†`. */
    private val receipt = "مبلغ ۱۲۰,۰۰۰ ریال از حساب شما کسر شد"

    private fun mangled(clean: String): String =
        String(clean.toByteArray(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)

    /** The cp1252 read as Android's ICU decoder hands it over: defined bytes
     *  take their printable replacement, undefined ones (0x81, 0x8D, 0x8F,
     *  0x90, 0x9D — common inside emoji) keep their C1 code point. Java's
     *  decoder substitutes U+FFFD for those instead, losing the byte. */
    private fun mangledWindows1252(clean: String): String {
        val extra = mapOf(
            0x80 to '\u20AC', 0x82 to '\u201A', 0x83 to '\u0192', 0x84 to '\u201E',
            0x85 to '\u2026', 0x86 to '\u2020', 0x87 to '\u2021', 0x88 to '\u02C6',
            0x89 to '\u2030', 0x8A to '\u0160', 0x8B to '\u2039', 0x8C to '\u0152',
            0x8E to '\u017D', 0x91 to '\u2018', 0x92 to '\u2019', 0x93 to '\u201C',
            0x94 to '\u201D', 0x95 to '\u2022', 0x96 to '\u2013', 0x97 to '\u2014',
            0x98 to '\u02DC', 0x99 to '\u2122', 0x9A to '\u0161', 0x9B to '\u203A',
            0x9C to '\u0153', 0x9E to '\u017E', 0x9F to '\u0178'
        )
        return clean.toByteArray(StandardCharsets.UTF_8)
            .joinToString("") { extra[it.toInt() and 0xFF]?.toString() ?: (it.toInt() and 0xFF).toChar().toString() }
    }

    @Test
    fun readsAGridOfSquaresAgain() {
        assertEquals(grid, Mojibake.repair(mangled(grid)))
    }

    /** A grid carries no letter to test, so the proof is the C1 controls the
     *  misread leaves behind. It has to fire on those alone. */
    @Test
    fun aGridLeftALoneByTheLetterTestIsStillRepaired() {
        val broken = mangled(grid)
        assertTrue(broken.any { it.code in 0x80..0x9F })
        assertEquals(grid, Mojibake.repair(broken))
    }

    @Test
    fun readsALetterBodyAgain() {
        assertEquals(receipt, Mojibake.repair(mangled(receipt)))
    }

    @Test
    fun repairIsIdempotent() {
        assertEquals(grid, Mojibake.repair(Mojibake.repair(mangled(grid))))
        assertEquals(receipt, Mojibake.repair(Mojibake.repair(mangled(receipt))))
    }

    @Test
    fun leavesCleanTextAlone() {
        assertEquals(grid, Mojibake.repair(grid))
        assertEquals(receipt, Mojibake.repair(receipt))
        assertEquals("Hello world", Mojibake.repair("Hello world"))
        assertEquals("", Mojibake.repair(""))
    }

    /** `E9` alone is not valid UTF-8, so repairing Western text would corrupt a
     *  message rather than rescue one. */
    @Test
    fun leavesWesternTextAlone() {
        assertEquals("Café naïve", Mojibake.repair("Café naïve"))
        assertEquals("Grüße", Mojibake.repair("Grüße"))
    }

    /** Punctuation above Latin-1 with no cp1252 replacement proof is kept. */
    @Test
    fun leavesWesternTextThatHappensToEncodeCleanlyAlone() {
        assertEquals("100% — 50", Mojibake.repair("100% — 50"))
    }

    /** #696: a Western MMS caption read as Latin-1 — `ç` as `Ã§`, an emoji as
     *  its four bytes — carries no C1 control and no non-Latin letter, yet the
     *  lead-plus-continuation shape is not clean Western text. */
    @Test
    fun readsWesternMojibakeAgain() {
        val clean = "François a reçu ça 😀 à Noël"
        val broken = mangled(clean)
        assertEquals(clean, Mojibake.repair(broken))
        assertEquals(clean, Mojibake.repair(Mojibake.repair(broken)))
        assertEquals(clean, Mojibake.repair(clean))
        assertEquals("ç", Mojibake.repair("Ã§"))
        assertEquals("Café naïve", Mojibake.repair("Café naïve"))
    }

    /** A C1 control followed by bytes that are not UTF-8 is not this fault;
     *  the body is kept rather than replaced with U+FFFD. */
    @Test
    fun leavesABodyWhoseBytesAreNotUtf8Alone() {
        val broken = "\u009B\u00FF ti\u009F"
        assertEquals(broken, Mojibake.repair(broken))
    }

    /** #670: a Polish MMS caption arrives as its UTF-8 bytes read through
     *  Windows-1252 — `ł` becomes `Å‚`, `ą` becomes `Ä…`, `ć` `Ä‡`. */
    @Test
    fun readsWindows1252MojibakeAgain() {
        val clean = "Byłeś w Żorach, żądam więcej — ćma śpiewa ósemkę"
        val broken = mangledWindows1252(clean)
        assertTrue(broken.any { it.code > 0xFF })
        assertEquals(clean, Mojibake.repair(broken))
        assertEquals(clean, Mojibake.repair(Mojibake.repair(broken)))
        assertEquals(clean, Mojibake.repair(clean))
    }

    @Test
    fun leavesCleanWindows1252PunctuationAlone() {
        assertEquals("Café — 5 €", Mojibake.repair("Café — 5 €"))
        assertEquals("„Żółć” — 5 €", Mojibake.repair("„Żółć” — 5 €"))
    }

    /** Clean cp1252 punctuation beside an accented letter can happen to spell
     *  valid UTF-8 for a CJK character — `é` (0xE9) followed by `…` (0x85) and
     *  `”` (0x94) is 0xE9 0x85 0x94, U+9154 — so provider write-back must not
     *  rewrite this clean Western body into `caf酔`. */
    @Test
    fun leavesCleanCp1252TextThatLooksLikeUtf8Alone() {
        assertEquals("café…”", Mojibake.repair("café…”"))
        assertEquals("Café … “quoted” — 5 €", Mojibake.repair("Café … “quoted” — 5 €"))
        assertEquals("café…”", Mojibake.repair(Mojibake.repair("café…”")))
    }

    private fun mangledKorean(clean: String): String =
        String(clean.toByteArray(Charset.forName("EUC-KR")), StandardCharsets.ISO_8859_1)

    /** #666: a Korean LMS body arrives as its EUC-KR bytes read one byte per
     *  char. Strict UTF-8 rejects those bytes, so the Korean table is tried. */
    @Test
    fun readsKoreanAgain() {
        val clean = "안녕하세요, 문자를 받았습니다"
        assertEquals(clean, Mojibake.repair(mangledKorean(clean)))
        assertEquals(clean, Mojibake.repair(Mojibake.repair(mangledKorean(clean))))
        assertEquals(clean, Mojibake.repair(clean))
    }

    /** One syllable is not proof: a Western accented letter followed by an
     *  ASCII byte decodes as a single plausible syllable in EUC-KR. */
    @Test
    fun leavesASingleSyllableReadingAlone() {
        val mangled = mangledKorean("밥")
        assertEquals(mangled, Mojibake.repair(mangled))
        assertEquals("Zürichsee", Mojibake.repair("Zürichsee"))
    }

    private fun mangledIn(clean: String, charset: String): String =
        String(clean.toByteArray(Charset.forName(charset)), StandardCharsets.ISO_8859_1)

    /** Runs [block] under [locale], restoring the previous default after. */
    private fun underLocale(locale: java.util.Locale, block: () -> Unit) {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(locale)
        try {
            block()
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    /** Japanese carriers send Shift_JIS: under a Japanese locale the repair
     *  tries that table before EUC-KR can claim the bytes. */
    @Test
    fun readsJapaneseAgain() {
        underLocale(java.util.Locale.JAPANESE) {
            val clean = "こんにちは、元気ですか"
            assertEquals(clean, Mojibake.repair(mangledIn(clean, "Shift_JIS")))
        }
    }

    @Test
    fun readsSimplifiedChineseAgain() {
        underLocale(java.util.Locale.SIMPLIFIED_CHINESE) {
            val clean = "你好，这是中文短信"
            assertEquals(clean, Mojibake.repair(mangledIn(clean, "GB2312")))
        }
    }

    @Test
    fun readsTraditionalChineseAgain() {
        underLocale(java.util.Locale.TRADITIONAL_CHINESE) {
            val clean = "您好，這是繁體中文"
            assertEquals(clean, Mojibake.repair(mangledIn(clean, "Big5")))
        }
    }

    /** The same Japanese bytes outside a Japanese locale are not claimed by
     *  the Korean reading: the tables stay apart by device language. */
    @Test
    fun leavesJapaneseBytesAloneOutsideJapanese() {
        val clean = "こんにちは、元気ですか"
        val mangled = mangledIn(clean, "Shift_JIS")
        assertEquals(mangled, Mojibake.repair(mangled))
    }

    /** A real emoji beside mangled text no longer blocks the repair: the
     *  mappable runs either side of it are judged on their own. */
    @Test
    fun repairsTheRunsBesideARealEmoji() {
        val mixed = "😀 " + mangled("François ça")
        assertEquals("😀 François ça", Mojibake.repair(mixed))
        assertEquals(grid + "🟩", Mojibake.repair(mangled(grid) + "🟩"))
    }

    /** #696 continued: every emoji shape is UTF-8 bytes, so each misread —
     *  Latin-1, cp1252, or twice over — unwinds to the same clean text, and
     *  the clean text itself is a fixed point. */
    @Test
    fun readsEveryEmojiShapeAgain() {
        val clean = "😀 👍🏽 👨‍👩‍👧 🇫🇷 1️⃣ ❤️ ⭐ 🟩 © ™ €"
        assertEquals(clean, Mojibake.repair(mangled(clean)))
        assertEquals(clean, Mojibake.repair(mangledWindows1252(clean)))
        assertEquals(clean, Mojibake.repair(mangled(mangled(clean))))
        assertEquals(clean, Mojibake.repair(clean))
    }

    /** Every fully-qualified emoji in Unicode's emoji-test.txt (single
     *  codepoints, skin tones, ZWJ sequences, flags, keycaps, subdivisions)
     *  survives all three misreads, and clean each one is a fixed point. */
    @Test
    fun readsEveryEmojiInUnicodeAgain() {
        val every = javaClass.getResourceAsStream("/emoji-test-qualified.txt")!!.bufferedReader().readLines()
        assertTrue(every.size > 3000)
        for (emoji in every) {
            assertEquals(emoji, Mojibake.repair(mangled(emoji)))
            assertEquals(emoji, Mojibake.repair(mangledWindows1252(emoji)))
            assertEquals(emoji, Mojibake.repair(mangled(mangled(emoji))))
            assertEquals(emoji, Mojibake.repair(emoji))
        }
        val all = every.joinToString(" ")
        assertEquals(all, Mojibake.repair(mangled(all)))
        assertEquals(all, Mojibake.repair(mangledWindows1252(all)))
        assertEquals(all, Mojibake.repair(all))
    }

    /** A body misread twice needs two passes; clean text is a fixed point,
     *  so iterating cannot drift. */
    @Test
    fun readsDoubleMojibakeAgain() {
        val clean = "François 😀 Noël"
        val twice = mangled(mangled(clean))
        assertEquals(clean, Mojibake.repair(twice))
        assertEquals(clean, Mojibake.repair(clean))
    }
}
