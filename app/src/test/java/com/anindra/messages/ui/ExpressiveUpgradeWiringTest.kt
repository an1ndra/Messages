package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Compose Material 3 1.5.0 / Compose 1.13 upgrade is a three-part contract
 * that a compiler alone cannot hold:
 *
 *  - the version catalog and both modules' compileSdk have to move together (the
 *    new AARs refuse to build against compileSdk 36);
 *  - the theme has to use the expressive motion scheme, except under reduce
 *    motion, where the standard scheme is the accessible one;
 *  - the hand-rolled or superseded widgets get the stable replacements, and the
 *    undo glyph becomes the mirrored one so RTL points the right way.
 */
class ExpressiveUpgradeWiringTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String = File(root, path).readText()

    private val catalog: String by lazy { source("gradle/libs.versions.toml") }
    private val appBuild: String by lazy { source("app/build.gradle.kts") }
    private val mmsBuild: String by lazy { source("mms/build.gradle.kts") }
    private val theme: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/theme/Theme.kt")
    }
    private val conversations: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/ConversationsScreen.kt")
    }
    private val settings: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/SettingsScreen.kt")
    }
    private val trash: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/TrashScreen.kt")
    }
    private val spam: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/SpamBlockedScreen.kt")
    }

    @Test
    fun theCatalogPinsTheStableComposeBom() {
        assertTrue(
            "the Compose BOM is not the Material 3 1.5.0 release",
            Regex("""composeBom\s*=\s*"2026\.11\.01"""").containsMatchIn(catalog)
        )
    }

    @Test
    fun bothModulesCompileAgainstSdk37Minor2() {
        for ((name, build) in listOf("app" to appBuild, "mms" to mmsBuild)) {
            assertTrue(
                "$name does not compile against SDK 37",
                Regex("""compileSdk\s*=\s*37\b""").containsMatchIn(build)
            )
            assertTrue(
                "$name does not select the 37.2 platform the new AARs ask for",
                Regex("""compileSdkMinor\s*=\s*2\b""").containsMatchIn(build)
            )
        }
    }

    @Test
    fun theThemeUsesTheExpressiveMotionScheme() {
        assertTrue(
            "the theme still calls MaterialTheme instead of MaterialExpressiveTheme",
            theme.contains("MaterialExpressiveTheme(")
        )
        assertTrue(
            "expressive motion is not the default",
            theme.contains("MotionScheme.expressive()")
        )
        assertTrue(
            "reduce motion does not fall back to the standard scheme",
            Regex("""if \(a11y\.reduceMotionEnabled\) MotionScheme\.standard\(\)[\s\S]{0,40}MotionScheme\.expressive\(\)""")
                .containsMatchIn(theme)
        )
    }

    @Test
    fun theSyncBarIsTheWavyIndicator() {
        assertTrue(
            "the sync progress bar is not the stable wavy indicator",
            conversations.contains("LinearWavyProgressIndicator(")
        )
        assertFalse(
            "the old linear indicator is still composed",
            conversations.contains("LinearProgressIndicator(")
        )
    }

    @Test
    fun theBackupSpinnerIsTheWavyIndicator() {
        assertTrue(
            "the backup spinner is not the stable wavy indicator",
            settings.contains("CircularWavyProgressIndicator(")
        )
        assertFalse(
            "the old circular indicator is still composed",
            settings.contains("CircularProgressIndicator(")
        )
    }

    @Test
    fun undoMirrorsUnderRtl() {
        for ((name, screen) in listOf("Trash" to trash, "Spam & Blocked" to spam)) {
            assertTrue(
                "$name does not use the mirrored Undo glyph",
                screen.contains("Icons.AutoMirrored.Rounded.Undo")
            )
            assertFalse(
                "$name still draws Icons.Rounded.Undo",
                screen.contains("Icons.Rounded.Undo")
            )
        }
    }
}
