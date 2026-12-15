package com.anindra.messages.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * The folder holds blocked conversations and blocked messages, so it says
 * "Blocked" in every language.
 *
 * It was called "Spam & Blocked", borrowed from Google Messages, where the folder
 * really has a Spam section fed by spam detection. This app has no spam
 * classification: the two tabs are blocked numbers and keyword-blocked messages,
 * every other string on the screen already says "blocked", and the title was
 * promising a half that does not exist. "Spam" stays the name of the inbox
 * category a rule can file a thread into.
 */
class BlockedFolderLabelTest {

    private val res: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/res") }
            .firstOrNull { it.isDirectory }
            ?: error("app/src/main/res not found")
    }

    private fun value(locale: String, key: String): String? {
        val file = File(res, "$locale/strings_conversations.xml")
        if (!file.isFile) return null
        val match = Regex("""<string name="$key">([^<]*)</string>""").find(file.readText())
        return match?.groupValues?.get(1)
    }

    private val expectedTitles = mapOf(
        "values" to "Blocked",
        "values-ar" to "المحظورة",
        "values-de" to "Blockiert",
        "values-es" to "Bloqueadas",
        "values-fa" to "مسدود",
        "values-fr" to "Bloquées",
        "values-hi" to "ब्लॉक किया गया",
        "values-ja" to "ブロック済み",
        "values-ko" to "차단됨",
        "values-pl" to "Zablokowane",
        "values-pt-rBR" to "Bloqueadas",
        "values-ru" to "Заблокировано",
        "values-zh-rCN" to "已阻止",
        "values-zh-rTW" to "已封鎖",
    )

    @Test
    fun theFolderIsCalledBlockedInEveryLanguage() {
        expectedTitles.forEach { (locale, title) ->
            assertEquals("$locale title", title, value(locale, "conversations_spam_blocked"))
        }
    }

    @Test
    fun noLanguageStillPromisesSpamInTheFolderTitle() {
        // The English word catches the Latin-script locales; the table above
        // catches the rest, so this is the double-check that a translation was
        // not half-renamed.
        expectedTitles.keys.forEach { locale ->
            val title = value(locale, "conversations_spam_blocked").orEmpty()
            assertFalse("$locale still says spam", title.contains("spam", ignoreCase = true))
        }
    }

    @Test
    fun theEmptyStateNamesWhatCanActuallyBeThere() {
        assertEquals("Blocked", value("values", "conversations_spam_blocked"))
        assertEquals(
            "No blocked conversations",
            value("values", "conversations_spam_blocked_empty")
        )
        assertFalse(
            value("values", "conversations_spam_blocked_empty")!!.contains("spam", ignoreCase = true)
        )
    }
}
