package com.anindra.messages.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reply nudges are removed. The feature had no user request behind it, its
 * Google Messages counterpart was dropped, and it was the source of #604's
 * months-old reminders. These assertions keep the code, the setting and the
 * old background job from creeping back.
 */
class ReplyNudgeRemovalTest {

    private val app: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
    }

    private fun src(path: String) = File(app, path).readText()

    @Test
    fun theNudgeSourcesAreGone() {
        for (path in listOf(
            "src/main/java/com/anindra/messages/data/ReplyNudgePolicy.kt",
            "src/main/java/com/anindra/messages/data/ReplyNudgeScheduler.kt",
            "src/main/java/com/anindra/messages/sms/ReplyNudge.kt",
            "src/test/java/com/anindra/messages/data/ReplyNudgePolicyTest.kt"
        )) {
            assertFalse("$path must not exist", File(app, path).exists())
        }
    }

    @Test
    fun noScreenOrSettingReadsTheFeature() {
        for (path in listOf(
            "src/main/java/com/anindra/messages/data/SettingsStore.kt",
            "src/main/java/com/anindra/messages/data/Repository.kt",
            "src/main/java/com/anindra/messages/ui/AdvancedSubScreens.kt",
            "src/main/java/com/anindra/messages/ui/SettingsSearch.kt"
        )) {
            val source = src(path)
            assertFalse("$path still mentions replyNudge", "replyNudge" in source)
            assertFalse("$path still mentions reply_nudge", "reply_nudge" in source)
            assertFalse("$path still mentions ReplyNudge", "ReplyNudge" in source)
        }
    }

    @Test
    fun anUpgradeDropsTheOldJobCardAndChannel() {
        val application = src("src/main/java/com/anindra/messages/MessagesApplication.kt")
        assertTrue(
            "the queued worker must be cancelled, its class no longer exists",
            "cancelUniqueWork(\"messages-reply-nudge\")" in application
        )
        assertTrue(
            "the one-shot check is cancelled too",
            "cancelUniqueWork(\"messages-reply-nudge-check\")" in application
        )
        assertTrue(
            "a card left in the shade has to go",
            "filter { it.tag == \"nudge\" }" in application
        )
        assertTrue(
            "and the channel it used",
            "deleteNotificationChannel(\"messages_nudge\")" in application
        )
    }
}
