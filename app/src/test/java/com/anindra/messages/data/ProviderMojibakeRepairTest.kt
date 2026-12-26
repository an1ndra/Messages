package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The provider's own copy of an inbound body must be repaired, not just this
 * app's database (#696). A backup tool or another SMS app reads
 * `content://sms` and `content://mms`, so leaving mojibake there preserved the
 * bug everywhere except this app.
 */
class ProviderMojibakeRepairTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private val repo: String by lazy {
        File(main, "java/com/anindra/messages/data/Repository.kt").readText()
    }

    @Test
    fun theSyncRepairsProviderSmsAndMmsBodies() {
        val start = repo.indexOf("fun syncFromSystem(")
        assertTrue("syncFromSystem not found", start > 0)
        val body = repo.substring(start, repo.indexOf("\n    private fun ", start + 1))
        assertTrue(
            "SMS bodies collected during sync must be written back to the provider",
            body.contains("repairProviderSmsBodies(providerSmsRepairs)")
        )
        assertTrue(
            "existing complete MMS rows need the one-shot provider repair pass",
            body.contains("repairProviderMmsMojibakeBlocking()")
        )
    }

    @Test
    fun theProviderSmsWriteUsesTheSmsBodyColumn() {
        val start = repo.indexOf("private fun repairProviderSmsBodies(")
        assertTrue("repairProviderSmsBodies not found", start > 0)
        val body = repo.substring(start, repo.indexOf("\n    private fun ", start + 1))
        assertTrue(
            "the provider SMS body column is what backup and other apps read",
            body.contains("android.provider.Telephony.Sms.BODY")
        )
        assertTrue(
            "the provider row is addressed by its system id",
            body.contains("android.provider.Telephony.Sms.CONTENT_URI")
        )
    }

    @Test
    fun theProviderMmsWriteRepairsTextPartsAndSubject() {
        val start = repo.indexOf("private fun repairProviderMmsCaptions(")
        assertTrue("repairProviderMmsCaptions not found", start > 0)
        val body = repo.substring(start, repo.indexOf("\n    private fun ", start + 1))
        assertTrue(
            "a text part is filtered from the parts table",
            body.contains("MmsSupport.mime(mime) != \"text/plain\"")
        )
        assertTrue(
            "the repaired caption is written to the provider's text column and UTF-8",
            body.contains("put(\"text\", fixed)") && body.contains("put(\"chset\", 106)")
        )
        assertTrue(
            "a caption carried in the subject column is repaired too",
            body.contains("put(\"subject\", fixed)")
        )
    }

    @Test
    fun aNewlyImportedMmsAlsoRewritesItsProviderCaption() {
        val start = repo.indexOf("private fun importProviderMmsOnce(")
        assertTrue("importProviderMmsOnce not found", start > 0)
        val body = repo.substring(start, repo.indexOf("\n    fun importDownloadedMms(", start + 1))
        assertTrue(
            "rows imported after the one-shot flag was set still need write-back",
            body.contains("repairProviderMmsCaptions(providerTouched)")
        )
        assertTrue(body.contains("providerTouched += message.id"))
    }

    @Test
    fun aLiveInboundSmsIsStoredCleanInTheProvider() {
        val receiver = File(
            main, "java/com/anindra/messages/sms/SmsReceiver.kt"
        ).readText()
        assertTrue(
            "the inbox insert must use the repaired body, or every live SMS leaves mojibake in the provider",
            receiver.contains("put(Telephony.Sms.BODY, MessageBody.inbound(body))")
        )
    }

    @Test
    fun theProviderPassRunsOnce() {
        assertTrue(
            "the one-shot flag must be persisted so complete MMS rows are not rescanned every sync",
            repo.contains("settings.providerMojibakeRepairDone = true")
        )
        val settings = File(
            main, "java/com/anindra/messages/data/SettingsStore.kt"
        ).readText()
        assertTrue(settings.contains("KEY_PROVIDER_MOJIBAKE_REPAIR_DONE"))
    }
}
