package com.anindra.messages.i18n

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class TranslationParityTest {

    private val resDir: File by lazy { LocaleCatalog.resDir() }

    private val baseStrings: Map<String, String> by lazy { readStrings(File(resDir, "values")) }

    private val basePlurals: Map<String, Map<String, String>> by lazy {
        readPlurals(File(resDir, "values"))
    }

    /** CLDR plural categories each shipped locale must provide for every
     *  plurals key: full six for Arabic, paucal forms for Russian/Polish,
     *  one/other everywhere else (including the source locale). */
    private fun expectedCategories(tag: String?): Set<String> = when (tag) {
        "ar" -> setOf("zero", "one", "two", "few", "many", "other")
        "ru", "pl" -> setOf("one", "few", "many", "other")
        else -> setOf("one", "other")
    }

    private val localeDirs: List<File> by lazy { LocaleCatalog.localeDirs(resDir) }

    /** Crowdin creates `values-<lang>/` as soon as a language is added to the
     *  project, long before anyone translates it. Those are expected to be empty
     *  and must not fail the build; a locale with any content must be complete. */
    private val translatedDirs: List<File> by lazy { localeDirs.filter { readStrings(it).isNotEmpty() } }

    @Test
    fun shippedLocalesMatchTheDeclaredLocaleConfig() {
        val declared = LocaleCatalog.declaredLocales(resDir) - LocaleCatalog.SOURCE_LANGUAGE
        val shipped = localeDirs.map { LocaleCatalog.tagForDirName(it.name)!! }.toSet()
        assertEquals("locales_config.xml and the values-* directories disagree", declared, shipped)
    }

    @Test
    fun localesDefineEveryBaseKeyAndNothingElse() {
        val problems = mutableListOf<String>()
        for (dir in translatedDirs) {
            val locale = readStrings(dir)
            val missing = baseStrings.keys - locale.keys
            val extra = locale.keys - baseStrings.keys
            if (missing.isNotEmpty()) problems += "${dir.name} missing ${missing.sorted()}"
            if (extra.isNotEmpty()) problems += "${dir.name} unknown ${extra.sorted()}"
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun localesDoNotDefineTheSameKeyTwice() {
        val duplicates = translatedDirs.mapNotNull { dir ->
            val seen = mutableSetOf<String>()
            val dupes = mutableSetOf<String>()
            dir.listFiles { f: File -> f.name.startsWith("strings") && f.extension == "xml" }
                .orEmpty()
                .forEach { file ->
                    file.readText().lineSequence()
                        .mapNotNull { Regex("<(?:string|plurals) name=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
                        .forEach { key -> if (!seen.add(key)) dupes += "$key (${file.name})" }
                }
            dupes.takeIf { it.isNotEmpty() }?.let { "${dir.name} defines ${it.sorted()}" }
        }
        assertEquals(emptyList<String>(), duplicates)
    }

    @Test
    fun localePlaceholdersMatchTheBaseValue() {
        val pattern = Regex("""%\d+\$[sd]""")
        val problems = mutableListOf<String>()
        for (dir in translatedDirs) {
            val locale = readStrings(dir)
            for ((key, base) in baseStrings) {
                val translated = locale[key] ?: continue
                val expected = pattern.findAll(base).map { it.value }.toSet()
                val actual = pattern.findAll(translated).map { it.value }.toSet()
                if (expected != actual) problems += "${dir.name}/$key expected $expected got $actual"
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun newlyTranslatedKeysAreNotLeftInEnglish() {
        val mustBeLocalized = setOf(
            "access_open_conversation", "settings_accessibility_title", "a11y_font_130",
            "settings_advanced_emoji_button", "keywords_title", "keywords_subtitle_count",
            "diagnostics_clip_label", "settings_sim_unknown", "chat_moved_to_spam",
            "chat_select_all", "chat_trash", "message_details_title", "message_status_failed",
            "chat_alphanumeric_notice", "common_continue", "access_blocked",
            "conversations_spam_blocked", "spam_blocked_messages_empty", "spam_message_deleted",
            "notif_you", "crash_report_title", "crash_report_message", "crash_report_clip_label",
            "settings_blocked_numbers_title", "blocked_numbers_empty_message", "blocked_numbers_unblock",
            "settings_retention_title", "settings_retention_action_active", "settings_retention_keep_spam",
            "settings_backup_save_to",
            "settings_backup_saved_location", "settings_import_source_title", "settings_import_sms_ie_failed",
            "trash_reason_blocked", "translation_help",
            "spam_empty", "spam_empty_confirm", "spam_conversation_deleted",
            "spam_conversations_cleared", "spam_messages_cleared",
            "settings_calendar_title", "settings_choose_calendar", "calendar_auto",
            "calendar_gregorian", "calendar_persian", "calendar_hijri", "calendar_hebrew",
            "calendar_buddhist", "calendar_japanese", "calendar_indian", "calendar_coptic",
        )
        assertTrue("base must define the tracked keys", baseStrings.keys.containsAll(mustBeLocalized))
        val problems = mutableListOf<String>()
        for (dir in translatedDirs) {
            val locale = readStrings(dir)
            for (key in mustBeLocalized) {
                if (locale[key] == baseStrings[key]) problems += "${dir.name}/$key still English"
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun localeFilesFollowTheBaseKeyOrder() {
        val problems = mutableListOf<String>()
        for (dir in translatedDirs) {
            dir.listFiles { f: File -> f.name.startsWith("strings") && f.extension == "xml" }
                .orEmpty()
                .forEach { file ->
                    val baseFile = File(resDir, "values/${file.name}")
                    if (!baseFile.exists()) return@forEach
                    val baseOrder = readOrder(baseFile)
                    val actual = readOrder(file)
                    val positions = baseOrder.withIndex().associate { (i, k) -> k to i }
                    val sequence = actual.map { positions[it] ?: -1 }
                    if (sequence != sequence.sorted()) problems += "${dir.name}/${file.name} key order"
                }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun noLocaleStringIsEmptyWhileTheBaseHasText() {
        val problems = mutableListOf<String>()
        for (dir in translatedDirs) {
            val locale = readStrings(dir)
            for ((key, base) in baseStrings) {
                if (base.isNotBlank() && locale[key]?.isBlank() == true) problems += "${dir.name}/$key empty"
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun localesDefineEveryBasePluralsKeyWithTheRequiredCategories() {
        val problems = mutableListOf<String>()
        // The base locale itself: one/other for every plurals key.
        val dirs = listOf(File(resDir, "values")) + translatedDirs
        for (dir in dirs) {
            val tag = LocaleCatalog.tagForDirName(dir.name)
            val localePlurals = readPlurals(dir)
            val missing = basePlurals.keys - localePlurals.keys
            val extra = localePlurals.keys - basePlurals.keys
            if (missing.isNotEmpty()) problems += "${dir.name} missing plurals ${missing.sorted()}"
            if (extra.isNotEmpty()) problems += "${dir.name} unknown plurals ${extra.sorted()}"
            val expected = expectedCategories(tag)
            for ((key, forms) in localePlurals) {
                if (forms.keys != expected) {
                    problems += "${dir.name}/$key categories ${forms.keys.sorted()} != $expected"
                }
                for ((quantity, text) in forms) {
                    if (text.isBlank()) problems += "${dir.name}/$key/$quantity empty"
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun everyPluralFormCarriesTheBasePlaceholders() {
        // Every quantity form is formatted with the same arguments, so each
        // one must carry the placeholders the base `other` form declares.
        val pattern = Regex("""%\d+\$[sd]""")
        val problems = mutableListOf<String>()
        for (dir in translatedDirs) {
            val localePlurals = readPlurals(dir)
            for ((key, baseForms) in basePlurals) {
                val expected = pattern.findAll(baseForms["other"].orEmpty())
                    .map { it.value }.toSet()
                val forms = localePlurals[key] ?: continue
                for ((quantity, text) in forms) {
                    val actual = pattern.findAll(text).map { it.value }.toSet()
                    if (expected != actual) {
                        problems += "${dir.name}/$key/$quantity expected $expected got $actual"
                    }
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun noKeyIsDefinedAsBothStringAndPlurals() {
        val problems = mutableListOf<String>()
        for (dir in listOf(File(resDir, "values")) + translatedDirs) {
            val stringKeys = readStringKeysOnly(dir)
            val both = stringKeys.intersect(readPlurals(dir).keys)
            if (both.isNotEmpty()) problems += "${dir.name} defines ${both.sorted()} twice"
        }
        assertEquals(emptyList<String>(), problems)
    }

    private fun readOrder(file: File): List<String> =
        Regex("<(?:string|plurals) name=\"([^\"]+)\"").findAll(file.readText())
            .map { it.groupValues[1] }.toList()

    private fun readStrings(dir: File): Map<String, String> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        val out = linkedMapOf<String, String>()
        dir.listFiles { f: File -> f.name.startsWith("strings") && f.extension == "xml" }
            .orEmpty()
            .sortedBy { it.name }
            .forEach { file ->
                val doc = factory.newDocumentBuilder().parse(file)
                doc.getElementsByTagName("string").let { nodes ->
                    for (i in 0 until nodes.length) {
                        val el = nodes.item(i) as Element
                        out[el.getAttribute("name")] = el.textContent
                    }
                }
                // A plurals key joins the same key space through its `other`
                // form, so the string parity checks above cover it too; the
                // per-category checks live in the plurals tests.
                doc.getElementsByTagName("plurals").let { nodes ->
                    for (i in 0 until nodes.length) {
                        val el = nodes.item(i) as Element
                        val other = readPluralForms(el)["other"]
                        if (other != null) out.putIfAbsent(el.getAttribute("name"), other)
                    }
                }
            }
        return out
    }

    private fun readStringKeysOnly(dir: File): Set<String> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        val out = mutableSetOf<String>()
        dir.listFiles { f: File -> f.name.startsWith("strings") && f.extension == "xml" }
            .orEmpty()
            .forEach { file ->
                val nodes = factory.newDocumentBuilder().parse(file)
                    .getElementsByTagName("string")
                for (i in 0 until nodes.length) {
                    out += (nodes.item(i) as Element).getAttribute("name")
                }
            }
        return out
    }

    private fun readPluralForms(el: Element): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val items = el.getElementsByTagName("item")
        for (i in 0 until items.length) {
            val item = items.item(i) as Element
            out[item.getAttribute("quantity")] = item.textContent
        }
        return out
    }

    private fun readPlurals(dir: File): Map<String, Map<String, String>> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        val out = linkedMapOf<String, Map<String, String>>()
        dir.listFiles { f: File -> f.name.startsWith("strings") && f.extension == "xml" }
            .orEmpty()
            .sortedBy { it.name }
            .forEach { file ->
                val nodes = factory.newDocumentBuilder().parse(file)
                    .getElementsByTagName("plurals")
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as Element
                    out[el.getAttribute("name")] = readPluralForms(el)
                }
            }
        return out
    }
}
