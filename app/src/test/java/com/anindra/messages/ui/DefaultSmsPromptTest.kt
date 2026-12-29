package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Set-as-default prompt is scoped to an app session, not to the install:
 * switching to another SMS app and opening this one again must offer the role
 * once more instead of staying silent because the prompt was seen before.
 */
class DefaultSmsPromptTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val activity: String by lazy { source("MainActivity.kt") }
    private val settings: String by lazy { source("data/SettingsStore.kt") }

    @Test
    fun thePromptIsNotPinnedByAPersistedInstallFlag() {
        assertFalse(
            "the prompt must not stay hidden after a previous default-SMS role",
            activity.contains("defaultSmsPromptSeen")
        )
        assertFalse(
            "the install-scoped seen flag is dead once the prompt is session-scoped",
            settings.contains("defaultSmsPromptSeen") ||
                settings.contains("KEY_DEFAULT_SMS_PROMPT_SEEN")
        )
        val shown = activity.indexOf("showDefaultSmsDialog = true")
        assertTrue("the prompt is never shown", shown > 0)
        val block = activity.substring(maxOf(0, shown - 800), shown + 400)
        assertTrue(
            "the prompt must be gated by a per-session handled flag",
            block.contains("defaultSmsPromptHandled")
        )
        assertTrue(
            "the per-session flag must survive configuration changes only, not restarts",
            activity.contains("rememberSaveable")
        )
    }

    @Test
    fun thePromptStillChecksBothDefaultSmsSignalsAndOpensTheRoleDialog() {
        val start = activity.indexOf("showDefaultSmsDialog = true")
        val block = activity.substring(maxOf(0, start - 800), start + 400)
        assertTrue(
            "the check must consult RoleManager and the legacy default-SMS package",
            block.contains("RoleManager.ROLE_SMS") &&
                block.contains("Telephony.Sms.getDefaultSmsPackage")
        )
        assertTrue(
            "Set default must still open the system role request",
            activity.contains("roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)")
        )
        assertTrue(
            "the dialog still has the Not now path",
            activity.contains("R.string.lock_not_now")
        )
    }
}
