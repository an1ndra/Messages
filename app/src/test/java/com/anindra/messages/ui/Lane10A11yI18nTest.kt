package com.anindra.messages.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anindra.messages.data.SettingsStore
import com.anindra.messages.diagnostics.resolvedBackgroundHex
import com.anindra.messages.ui.theme.A11yOptions
import com.anindra.messages.ui.theme.reduceMotionOrSystemDisabled
import com.anindra.messages.widget.scaledSp
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 10 (accessibility & i18n) regressions: per-locale time formatters,
 * ungated font scale, system reduce-motion, high-contrast diagnostics,
 * grapheme initials, large touch targets and scaled widget text.
 * Plural-category parity itself is covered by TranslationParityTest.
 */
class Lane10A11yI18nTest {

    @After
    fun clearCaches() {
        clearDateFormatterCache()
    }

    // --- TimeFormat: no stale top-level locale formatters ------------------

    @Test
    fun timeOnlyFormatterIsCachedPerLocale() {
        clearTimeFormatterCache()
        val resolver = SkeletonResolver { locale, skeleton ->
            when (locale.language) {
                "fr" -> if (skeleton == "HHmm") "HH'h'mm" else "h:mm a"
                else -> if (skeleton == "HHmm") "HH:mm" else "h:mm a"
            }
        }
        val french = timeOnlyFormatter(true, Locale.FRENCH, resolver)
        val english = timeOnlyFormatter(true, Locale.ENGLISH, resolver)
        assertNotEquals(french, english)
        // Same locale + skeleton returns the cached instance; a language
        // change therefore cannot keep formatting in the old language.
        assertSame(french, timeOnlyFormatter(true, Locale.FRENCH, resolver))
        assertSame(english, timeOnlyFormatter(true, Locale.ENGLISH, resolver))
        clearTimeFormatterCache()
        assertNotEquals(french, timeOnlyFormatter(true, Locale.FRENCH, resolver))
    }

    @Test
    fun timeOnlyFormatterFallsBackToTheLiteralPatternWhenTheResolverHasNone() {
        clearTimeFormatterCache()
        val at = ZonedDateTime.of(2026, 1, 1, 13, 5, 0, 0, ZoneId.of("UTC"))
        val formatter = timeOnlyFormatter(true, Locale.US, SkeletonResolver { _, _ -> "" })
        assertEquals("13:05", formatter.format(at))
    }

    @Test
    fun timeSkeletonStripsSeparatorsButKeepsTheClockChoice() {
        assertEquals("HHmm", timeSkeleton(true))
        assertEquals("hmma", timeSkeleton(false))
        assertEquals("HH:mm", timePattern(true))
        assertEquals("h:mm a", timePattern(false))
    }

    @Test
    fun timeFormatSourceHasNoStaleTopLevelLocaleFormatters() {
        val src = mainFile("java/com/anindra/messages/ui/TimeFormat.kt").readText()
        assertFalse(src.contains("private val timeFormat12"))
        assertFalse(src.contains("private val timeFormat24"))
        assertTrue(src.contains("timeCache"))
        assertTrue(src.contains("toLanguageTag()"))
    }

    // --- A11yOptions: font scale is not gated by the master switch ---------

    @Test
    fun fontScaleAppliesEvenWhenAccessibilityModeIsOff() {
        val options = A11yOptions(enabled = false, fontScalePercent = 130)
        assertEquals(1.30f, options.fontScale, 0.0001f)
        // The other options stay gated by the master switch.
        val all = A11yOptions(
            enabled = false, fontScalePercent = 130, bold = true,
            highContrast = true, reduceMotion = true, largeTouchTargets = true
        )
        assertEquals(1.30f, all.fontScale, 0.0001f)
        assertFalse(all.boldEnabled)
        assertFalse(all.highContrastEnabled)
        assertFalse(all.reduceMotionEnabled)
        assertFalse(all.largeTouchTargetsEnabled)
    }

    @Test
    fun fontScaleStillClampsWhenUngated() {
        assertEquals(0.85f, A11yOptions(enabled = false, fontScalePercent = 10).fontScale, 0.0001f)
        assertEquals(1.30f, A11yOptions(enabled = false, fontScalePercent = 500).fontScale, 0.0001f)
    }

    // --- Reduce motion ORs the system animator scale ------------------------

    @Test
    fun reduceMotionOrSystemDisabledCombinesBothSwitches() {
        assertTrue(reduceMotionOrSystemDisabled(reduceMotionEnabled = true, animatorDurationScale = 1f))
        assertTrue(reduceMotionOrSystemDisabled(reduceMotionEnabled = false, animatorDurationScale = 0f))
        assertTrue(reduceMotionOrSystemDisabled(reduceMotionEnabled = true, animatorDurationScale = 0f))
        assertFalse(reduceMotionOrSystemDisabled(reduceMotionEnabled = false, animatorDurationScale = 1f))
        assertFalse(reduceMotionOrSystemDisabled(reduceMotionEnabled = false, animatorDurationScale = 0.5f))
    }

    // --- Diagnostics: resolved colours honour high contrast -----------------

    @Test
    fun diagnosticsResolvedBackgroundHonoursHighContrast() {
        val hc = A11yOptions(enabled = true, highContrast = true)
        assertEquals(
            "#FFFFFF",
            resolvedBackgroundHex(SettingsStore.THEME_LIGHT, systemIsDark = false, a11y = hc)
        )
        assertEquals(
            "#000000",
            resolvedBackgroundHex(SettingsStore.THEME_DARK, systemIsDark = true, a11y = hc)
        )
        // High contrast wins over AMOLED, as schemeFor selects it.
        assertEquals(
            "#000000",
            resolvedBackgroundHex(SettingsStore.THEME_AMOLED, systemIsDark = false, a11y = hc)
        )
        // Default (DISABLED) keeps the previous reporting byte-for-byte.
        assertEquals(
            "#F8F9FC",
            resolvedBackgroundHex(SettingsStore.THEME_LIGHT, systemIsDark = false)
        )
        assertEquals(
            "#131314",
            resolvedBackgroundHex(SettingsStore.THEME_DARK, systemIsDark = true)
        )
    }

    @Test
    fun diagnosticsCallSitesThreadTheStoredA11yOptions() {
        val src = mainFile("java/com/anindra/messages/diagnostics/DiagnosticsReport.kt").readText()
        assertTrue(src.contains("settings.a11yOptions()"))
        assertTrue(Regex("a11y\\s*=\\s*a11y").containsMatchIn(src))
        assertFalse(src.contains("A11yOptions.DISABLED, themeIsDark"))
    }

    // --- Avatar initials: grapheme clusters, locale uppercase ---------------

    @Test
    fun initialsKeepCombiningMarksWhole() {
        assertEquals("E\u0301", BidiText.initials("e\u0301lise", Locale.ENGLISH))
    }

    @Test
    fun initialsUppercaseInTheGivenLocale() {
        assertEquals("\u0130", BidiText.initials("istanbul", Locale.forLanguageTag("tr")))
        assertEquals("I", BidiText.initials("istanbul", Locale.ENGLISH))
    }

    @Test
    fun initialsSkipEmojiAndFlagsToTheFirstLetter() {
        assertEquals("S", BidiText.initials("\uD83D\uDE00sam", Locale.ENGLISH))
        assertEquals("R", BidiText.initials("\uD83C\uDDE6\uD83C\uDDF3raj", Locale.ENGLISH))
    }

    @Test
    fun initialsKeepAnEmojiOnlyNameAsOneWholeGrapheme() {
        val grin = "\uD83D\uDE00"
        assertEquals(grin, BidiText.initials(grin + grin, Locale.ENGLISH))
    }

    @Test
    fun initialsHandleSupplementaryPlaneLetters() {
        // Deseret capital letter: one code point, two UTF-16 chars.
        val deseret = "\uD801\uDC00abc"
        assertEquals("\uD801\uDC00", BidiText.initials(deseret, Locale.ENGLISH))
    }

    @Test
    fun initialsAreNullForBlankNames() {
        assertNull(BidiText.initials(null))
        assertNull(BidiText.initials("  "))
        assertEquals("A", BidiText.initials("alice", Locale.ENGLISH))
    }

    // --- Touch targets -------------------------------------------------------

    @Test
    fun largeTouchTargetsRaiseTheFloor() {
        assertEquals(48.dp, A11y.touchTarget(32.dp, largeTargets = false))
        assertEquals(56.dp, A11y.touchTarget(32.dp, largeTargets = true))
        assertEquals(64.dp, A11y.touchTarget(64.dp, largeTargets = true))
    }

    @Test
    fun accessibilityFontDialogRowsUseTheTouchTargetAndOneRadioSemantics() {
        val src = mainFile("java/com/anindra/messages/ui/AccessibilityScreen.kt").readText()
        assertTrue(src.contains("A11y.touchTarget(48.dp, largeTouch)"))
        assertTrue(src.contains("Role.RadioButton"))
        assertTrue(src.contains("onClick = null"))
    }

    // --- Widget text scaling --------------------------------------------------

    @Test
    fun widgetScaledSpAppliesAndClampsTheAppFontScale() {
        assertEquals(13.sp, scaledSp(13f, 1f))
        assertEquals(16.9.sp, scaledSp(13f, 1.3f))
        assertEquals(16.9.sp, scaledSp(13f, 2f))
        assertEquals(11.05.sp, scaledSp(13f, 0.5f))
    }

    @Test
    fun widgetTextReadsTheStoredFontScale() {
        val ui = mainFile("java/com/anindra/messages/widget/WidgetUi.kt").readText()
        val unread = mainFile("java/com/anindra/messages/widget/UnreadWidget.kt").readText()
        assertTrue(ui.contains("a11yOptions().fontScale"))
        assertTrue(ui.contains("scaledSp(13f, fontScale)"))
        assertTrue(unread.contains("scaledSp(15f, fontScale)"))
        assertTrue(unread.contains("R.plurals.widget_unread_content_description"))
    }

    private fun mainFile(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "app/src/main").isDirectory) dir = dir.parentFile
        return File(dir ?: error("app/src/main not found"), "src/main/$path")
            .takeIf { it.isFile }
            ?: File(dir!!, "app/src/main/$path")
    }
}
