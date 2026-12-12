package com.anindra.messages.ui

import java.text.BreakIterator
import java.util.Locale

/** Render-layer bidi helpers. Inside RTL text (Persian, Arabic, Hebrew) a
 *  number written with separators — or with a leading '+'/'(' — is split into
 *  several directional runs, and Unicode places those runs right-to-left, so
 *  e.g. "+98 999 862 0453" paints as "0453 862 999 98+". Wrapping the run in
 *  left-to-right isolates (U+2066 … U+2069) pins it to LTR order. Purely a
 *  display transform: nothing is persisted. */
object BidiText {
    const val LRI = '\u2066'
    const val PDI = '\u2069'

    private const val NBSP = '\u00A0'
    private const val NON_BREAKING_HYPHEN = '\u2011'

    /** Base direction a message is laid out in. */
    enum class Direction { LTR, RTL }

    /** Digits of every script an SMS actually uses: ASCII, Arabic-Indic
     *  (U+0660..0669) and Extended Arabic-Indic, which is what Persian bank
     *  messages are written in. Java's `\d` is ASCII-only, so a Persian amount
     *  was never recognised as a number and a word like "مانده" could be
     *  reordered into the middle of it (#345). */
    private const val DIGITS = "0-9\u0660-\u0669\u06F0-\u06F9"

    /** A run that starts and ends with a digit, with an optional leading
     *  '-'/'+'/'(' and trailing ')', and any run of digits/separators between.
     *  The Arabic thousands (U+066C) and decimal (U+066B) separators count as
     *  separators, as does the Arabic comma, which some banks use as a
     *  thousands mark.
     *
     *  ':' and '_' are separators too (#345). Without ':' a Mellat stamp like
     *  "1405/07/30 - 16:59" matched only as far as the hour, leaving ":59"
     *  outside the isolate to be reordered — which is why the hour and minute
     *  ended up on opposite sides of the date. '_' is the same bug for
     *  Pasargad ("07/30_04:00").
     *
     *  'x'/'X' and '*' belong in a run as well: a masked card number
     *  ("5022-29xx-xxxx-9227") is digits around Latin letters, whose strong
     *  LTR direction used to split the number into runs that Unicode then
     *  reordered — the sender's own card digits came out jumbled, while the
     *  same text read correctly once selected (#345 follow-up).
     *
     *  Whitespace is horizontal only: a line break ends a run, so one message's
     *  amount is never isolated together with the next line's timestamp. */
    private val NUMBER_RUN =
        Regex("""[-+]?\(?[$DIGITS][$DIGITS \t()./$NBSP,_:\u060C\u066B\u066CxX*-]*[$DIGITS]\)?\**""")

    /** A link, in the two shapes an SMS actually carries: with a scheme or
     *  "www.", or bare like "11r.eu/t" and "l.tpshp.co/3lDXoA". Latin letters
     *  inside a link are strong, so without this a Persian message that ends
     *  on a link was laid out LTR by its own link (#362 follow-up).
     *
     *  This is the direction-side counterpart of `Linkify.WEB_URLS`, which
     *  stays the authority on what is *tappable*; a bare host needs a dot and a
     *  two-letter TLD so abbreviations like "e.g" do not qualify. */
    private val LINK_RUN = Regex(
        "(?i)(?:[a-z][a-z0-9+.\\-]*://|www\\.)\\S*" +
            "|@?(?:[a-z0-9](?:[a-z0-9\\-]*[a-z0-9])?\\.)+[a-z]{2,}(?:/\\S*)?"
    )

    private fun needsIsolation(run: String): Boolean = run.any { !it.isDigit() }

    /** Ranges of [text] that are links — see [LINK_RUN]. */
    fun linkRanges(text: String): List<IntRange> = LINK_RUN.findAll(text).map { it.range }.toList()

    /** A strong direction, or null for everything that is weak — digits (Arab
     *  and Latin alike), spaces, punctuation, emoji. Only letters vote.
     *
     *  Two traps live in that rule (#362 follow-up): emoji are a surrogate
     *  pair, and `Character.getDirectionality(char)` reports a *lone surrogate*
     *  as LTR, so a Persian message ending in 📣 was laid out LTR by its own
     *  emoji; and flags are two regional indicators, which Unicode genuinely
     *  classes L. Both are symbols, so requiring a letter drops them without a
     *  hand-maintained emoji table. Callers must pass a whole code point. */
    private fun strongDirection(codePoint: Int): Direction? {
        if (!Character.isLetter(codePoint)) return null
        return when (Character.getDirectionality(codePoint)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> Direction.LTR
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> Direction.RTL
            else -> null
        }
    }

    /** Unicode P2: the first strong character decides. Links never vote
     *  (#362 follow-up) — a Persian broadcast that ends on "l.tpshp.co/…" is
     *  still Persian — and neither do numbers, punctuation or emoji, so "123
     *  سلام" is RTL and a bare number or URL is LTR.
     *
     *  Applied per line, because that is what Google Messages and Fossify both
     *  do: each paragraph (line) is laid out in the direction its own first
     *  strong character gives, and aligned accordingly, so "18.06" and "11:24
     *  PM" sit at the left of an otherwise Persian bubble (#362). */
    fun firstStrongDirection(text: String): Direction {
        val links = linkRanges(text)
        var l = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            while (l < links.size && links[l].last < i) l++
            if (!(l < links.size && links[l].first <= i)) strongDirection(cp)?.let { return it }
            i += Character.charCount(cp)
        }
        return Direction.LTR
    }

    /** A line of [text] and the direction it is laid out in. */
    class Line internal constructor(val range: IntRange, val direction: Direction)

    /** Every non-empty line of [text] with its own base direction. */
    fun lines(text: String): List<Line> {
        val links = linkRanges(text)
        val out = ArrayList<Line>()
        var start = 0
        while (start <= text.length) {
            val newline = text.indexOf('\n', start)
            val end = if (newline < 0) text.length else newline
            if (end > start) out += Line(start..(end - 1), firstStrongDirection(text, start, end, links))
            if (newline < 0) break
            start = newline + 1
        }
        return out
    }

    private fun firstStrongDirection(
        text: String,
        start: Int,
        end: Int,
        links: List<IntRange>
    ): Direction {
        var l = 0
        var i = start
        while (i < end) {
            val cp = text.codePointAt(i)
            while (l < links.size && links[l].last < i) l++
            if (!(l < links.size && links[l].first <= i)) strongDirection(cp)?.let { return it }
            i += Character.charCount(cp)
        }
        return Direction.LTR
    }

    /** True when a code point in [range] — outside a link, which never votes —
     *  is a letter. Digits, punctuation, emoji and a bare URL do not count, so
     *  a line composed only of them has no direction of its own and is laid out
     *  in whatever the platform's fallback is. */
    private fun hasStrongCharacter(text: String, range: IntRange, links: List<IntRange>): Boolean {
        var l = 0
        var i = range.first
        while (i <= range.last) {
            val cp = text.codePointAt(i)
            while (l < links.size && links[l].last < i) l++
            if (!(l < links.size && links[l].first <= i) && strongDirection(cp) != null) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** [value] as a single LTR run; idempotent. */
    fun ltr(value: String): String {
        if (value.isEmpty() || (value.first() == LRI && value.last() == PDI)) return value
        return "$LRI$value$PDI"
    }

    /** RLI opens a right-to-left isolate, closed by [PDI]. */
    private const val RLI = '\u2067'

    /**
     * A group title is a list of people, and a phone number in that list is a
     * number run: inside an RTL paragraph its leading '+' is a neutral
     * character, so "+12345678, +12345789" painted as "8765431+, 98754321+" —
     * every number broken and the order reversed.
     *
     * Each member is isolated in its own direction, and a title that is
     * entirely left-to-right (numbers, Latin names) is pinned as a whole, so
     * its order survives an RTL paragraph. A title with a Persian or Arabic
     * name is left to the paragraph, where right-to-left order is what the
     * reader expects; each number inside it is still isolated.
     *
     * A title the user typed is formatted the same way — the transform only
     * adds the invisible isolates, it never changes the words. Idempotent.
     */
    fun groupTitle(title: String): String {
        if (title.isBlank()) return title
        if (title.first() in setOf(LRI, RLI) && title.last() == PDI) return title
        val members = title.split(", ").map { it.trim() }.filter { it.isNotEmpty() }
        if (members.isEmpty()) return title
        val joined = members.joinToString(", ") { member(it) }
        val allLtr = members.none { firstStrongDirection(it) == Direction.RTL }
        // The outer pin is what keeps the *order* from flipping; a single
        // member is already isolated by [member]. Wrapped directly rather than
        // through [ltr], which would see the member isolates at both edges and
        // decide the string was already pinned.
        if (allLtr && members.size > 1) return "$LRI$joined$PDI"
        return joined
    }

    private fun member(value: String): String {
        if (value.isEmpty()) return value
        // Digits are read left to right whatever the paragraph does, so a
        // number (or a name holding one) gets a stable isolate.
        if (value.any { it.isDigit() }) return ltr(value)
        return when (firstStrongDirection(value)) {
            Direction.RTL -> "$RLI$value$PDI"
            Direction.LTR -> ltr(value)
        }
    }

    /** Isolated [text] plus a boundary map enabling [remap] of styled ranges. */
    class Isolated internal constructor(
        val text: String,
        private val offsetMap: IntArray,
        /** The base direction of each line of [text], in order. */
        val lines: List<Direction>
    ) {
        /** Maps an inclusive range in the original string to its inclusive
         *  counterpart in [text], absorbing any isolates inserted at its edges. */
        fun remap(range: IntRange): IntRange =
            offsetMap[range.first]..(offsetMap[range.last + 1] - 1)

        /** How many lines are painted right-to-left. */
        val rtlLines: Int get() = lines.count { it == Direction.RTL }
    }

    /** Isolates every number-like run on a line that is laid out RTL, so
     *  "0999 862 0453" or a masked card number keeps its order instead of
     *  being split by the spaces around it, and pins every all-LTR line as one
     *  run so a card mask or a bank timestamp cannot be reordered by the line
     *  next to it. Runs intersecting [excluded] (e.g. digits inside a link) are
     *  left alone, and a number on an LTR line needs no run isolate — the line
     *  is pinned instead.
     *
     *  A line is pinned whenever [lines] calls it LTR and either the message
     *  also has an RTL line, or the line holds no strong character at all. The
     *  second case is not cosmetic: the platform lays such a line out in the
     *  *layout* direction (`TextDirection.Content` resolves to FIRSTSTRONG_RTL
     *  under an RTL locale), so a message whose whole body is
     *  "+21 0123 456 7899" painted "7899 456 0123 21+", while the composer,
     *  which pins explicitly, showed it correctly. Pinning matches the
     *  composer and adds nothing a reader can see.
     *
     *  An isolate fixes order only: the spaces inside it are still ordinary
     *  break opportunities, so a card number could wrap across two lines (#405).
     *  Inside every transformed run, then, a space becomes U+00A0 and a hyphen
     *  U+2011 — both one character for one, so [Isolated.remap] and every span
     *  built on it keep their offsets. The copy paths read the raw body, so
     *  nothing persisted gains these characters.
     *
     *  The line directions here are the rule the platform applies to the
     *  painted text for every line that *has* a strong character, where it is
     *  unambiguous. A line without one is the fallback case, and the platform
     *  answers it from the layout direction — which is why such a line is
     *  pinned rather than trusted. */
    fun isolateNumberRuns(text: String, excluded: List<IntRange> = emptyList()): Isolated {
        val links = linkRanges(text)
        val lines = lines(text)
        val identity = Isolated(text, IntArray(text.length + 1) { it }, lines.map { it.direction })
        val numberRuns = NUMBER_RUN.findAll(text)
            .map { it.range }
            .filter { needsIsolation(text.substring(it)) }
            .filter { r -> excluded.none { e -> r.first <= e.last && e.first <= r.last } }
            .toList()
        val runs = numberRuns
            .filter { r -> lines.firstOrNull { r.first in it.range }?.direction == Direction.RTL }
        val mixed = lines.any { it.direction == Direction.RTL }
        // In a bubble that mixes both, every LTR line is pinned so an RTL
        // neighbour cannot drag it around. In a message with no RTL line at all
        // the pins are for the lines the platform would not lay out LTR on its
        // own — see the note above; a line with a strong character in it is
        // already LTR by the text itself and needs nothing.
        val pinned = lines
            .filter {
                it.direction == Direction.LTR &&
                    (mixed || !hasStrongCharacter(text, it.range, links))
            }
            .map { it.range }
        if (runs.isEmpty() && pinned.isEmpty()) return identity

        val nonBreaking = HashMap<Int, Char>()
        for (r in numberRuns) for (i in r) {
            when (text[i]) {
                ' ' -> nonBreaking[i] = NBSP
                '-' -> nonBreaking[i] = NON_BREAKING_HYPHEN
            }
        }

        val insert = HashMap<Int, MutableList<Char>>()
        for (r in runs) {
            insert.getOrPut(r.first) { ArrayList(1) }.add(LRI)
            insert.getOrPut(r.last + 1) { ArrayList(1) }.add(PDI)
        }
        for (l in pinned) {
            insert.getOrPut(l.first) { ArrayList(1) }.add(LRI)
            insert.getOrPut(l.last + 1) { ArrayList(1) }.add(PDI)
        }

        val offsetMap = IntArray(text.length + 1)
        val sb = StringBuilder(text.length + insert.size * 2)
        var n = 0
        for (o in 0..text.length) {
            offsetMap[o] = n
            var closing = false
            insert[o]?.forEach { m ->
                sb.append(m); n++
                if (m == PDI) closing = true
            }
            if (closing) offsetMap[o] = n
            if (o < text.length) {
                sb.append(nonBreaking[o] ?: text[o]); n++
            }
        }
        return Isolated(sb.toString(), offsetMap, lines.map { it.direction })
    }

    /**
     * A name's avatar initial: the first grapheme cluster holding a letter,
     * uppercased in [locale].
     *
     * The old `firstOrNull { it.isLetter() }?.uppercase()` worked on UTF-16
     * chars, so it split surrogate pairs (a supplementary-plane letter or an
     * emoji), dropped combining marks ("e\u0301" became a bare "E"), and
     * uppercased in whatever locale the default happened to be (Turkish "i"
     * came out as "I"). Grapheme clusters keep ZWJ sequences, skin tones and
     * flags whole; a name with no letter at all (emoji only) keeps its first
     * cluster as-is instead of disappearing into the silhouette.
     */
    fun initials(name: String?, locale: Locale = Locale.getDefault()): String? {
        if (name.isNullOrBlank()) return null
        val breaker = BreakIterator.getCharacterInstance(locale)
        breaker.setText(name)
        var firstGrapheme: String? = null
        var start = breaker.first()
        var end = breaker.next()
        while (end != BreakIterator.DONE) {
            val cluster = name.substring(start, end)
            if (firstGrapheme == null) firstGrapheme = cluster
            var i = 0
            while (i < cluster.length) {
                val cp = cluster.codePointAt(i)
                if (Character.isLetter(cp)) return cluster.uppercase(locale)
                i += Character.charCount(cp)
            }
            start = end
            end = breaker.next()
        }
        return firstGrapheme
    }
}
