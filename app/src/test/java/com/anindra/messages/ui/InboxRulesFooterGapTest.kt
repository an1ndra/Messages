package com.anindra.messages.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Categories & rules footer used to sit under an unconditional 12dp spacer
 * that was meant to separate sections; after the last section it stacked with
 * the footer's own 6dp gap and left a band above the note. The spacer is now
 * conditional, which is invisible to a compiler and easy to reintroduce.
 */
class InboxRulesFooterGapTest {

    private val screen: String by lazy {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
        File(root, "app/src/main/java/com/anindra/messages/ui/InboxSettingsScreen.kt").readText()
    }

    @Test
    fun theSectionSpacerIsSkippedAfterTheLastSection() {
        assertTrue(
            "the rules screen no longer indexes its sections",
            Regex("""sections\?\.forEachIndexed \{ index, \(category, inTab\) ->""")
                .containsMatchIn(screen)
        )
        assertTrue(
            "the spacer after a rule section is unconditional again",
            Regex("""if \(index != sections\.lastIndex\) Spacer\(Modifier\.height\(12\.dp\)\)""")
                .containsMatchIn(screen)
        )
    }

    @Test
    fun theFooterStillFollowsTheSections() {
        assertTrue(
            "the rules footer is missing",
            Regex("""if \(index != sections\.lastIndex\)[\s\S]{0,120}SettingsFooter\(stringResource\(R\.string\.settings_inbox_rules_footer\)\)""")
                .containsMatchIn(screen)
        )
    }
}
