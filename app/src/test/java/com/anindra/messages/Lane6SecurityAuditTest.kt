package com.anindra.messages

import com.anindra.messages.data.BackupCrypto
import com.anindra.messages.data.PeriodicBackupRotation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Lane 6 (security) audit checks.
 *
 * Two groups:
 *  - Fixed in this lane: manifest permissions + data extraction rules,
 *    FileProvider subdirs, BackupCrypto v2 (600k, stored count, 6-digit PIN
 *    for new backups) with v1 decrypt retained, periodic-backup rotation
 *    policy, sensitive-clipboard helper, fail-closed app-lock proof helper.
 *  - Integrator-pending: wiring that lives in files this lane does not own
 *    (MainActivity probes / CryptoObject unlock / FLAG_SECURE for App lock,
 *    and the one `address=` log line in ConversationAvatar). Those asserts
 *    are red until the integrator patches land — see the patch refs in the
 *    lane report. They are kept as tests so the patches cannot be forgotten.
 */
class Lane6SecurityAuditTest {

    private val root: File by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/AndroidManifest.xml").isFile &&
                File(dir, "mms/src/main/AndroidManifest.xml").isFile
            ) {
                return@lazy dir
            }
            dir = dir.parentFile
        }
        error("repo root not found from ${System.getProperty("user.dir")}")
    }

    private val main: File get() = File(root, "app/src/main")

    private fun parse(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun manifest(): Element = parse(File(main, "AndroidManifest.xml"))

    private fun declaredPermissions(rootEl: Element): Map<String, String> {
        val nodes = rootEl.getElementsByTagName("uses-permission")
        return (0 until nodes.length).associate {
            val el = nodes.item(it) as Element
            el.getAttributeNS(ANDROID_NS, "name") to el.getAttributeNS(TOOLS_NS, "node")
        }
    }

    // ---- Manifest + data extraction ---------------------------------------

    @Test
    fun unnecessaryPermissionsAreGone() {
        val perms = declaredPermissions(manifest())
        listOf(
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.WRITE_EXTERNAL_STORAGE",
        ).forEach { p ->
            assertFalse("manifest still declares $p", perms.containsKey(p))
        }
        // SCHEDULE_EXACT_ALARM stays: setAlarmClock on API 31+ requires it
        // (device-verified SecurityException in the Lane 8 reboot script).
        // The sender falls back to inexact alarms when it is not granted.
        assertTrue(
            "scheduled sends need SCHEDULE_EXACT_ALARM declared to be grantable",
            perms.containsKey("android.permission.SCHEDULE_EXACT_ALARM")
        )
        assertTrue(
            "coarse location is the one the attach flow actually requests",
            perms.containsKey("android.permission.ACCESS_COARSE_LOCATION")
        )
        assertEquals(
            "ACCESS_NETWORK_STATE must stay stripped for WorkManager's merged declaration",
            "remove",
            perms["android.permission.ACCESS_NETWORK_STATE"]
        )
    }

    @Test
    fun dataExtractionRulesExcludeEverything() {
        val app = manifest().getElementsByTagName("application").item(0) as Element
        assertEquals(
            "@xml/data_extraction_rules",
            app.getAttributeNS(ANDROID_NS, "dataExtractionRules")
        )
        val rules = File(main, "res/xml/data_extraction_rules.xml").readText()
        listOf("cloud-backup", "device-transfer").forEach { section ->
            assertTrue("data_extraction_rules missing $section", rules.contains("<$section>"))
        }
        listOf("root", "file", "database", "sharedpref", "external").forEach { domain ->
            assertTrue(
                "both sections must exclude domain=$domain",
                rules.split("<device-transfer>").let { parts ->
                    parts.size == 2 &&
                        parts[0].contains("domain=\"$domain\"") &&
                        parts[1].contains("domain=\"$domain\"")
                }
            )
        }
    }

    @Test
    fun bubbleActivityStaysExportedUntilDeviceVerified() {
        // Patch-note guard: flipping to exported=false needs on-device bubble
        // verification first (see manifest comment). If this fails because
        // someone flipped it, the flip must come with that verification.
        val activities = manifest().getElementsByTagName("activity")
        val bubble = (0 until activities.length)
            .map { activities.item(it) as Element }
            .first { it.getAttributeNS(ANDROID_NS, "name") == ".BubbleChatActivity" }
        assertEquals("true", bubble.getAttributeNS(ANDROID_NS, "exported"))
    }

    // ---- FileProvider paths ------------------------------------------------

    @Test
    fun fileProviderServesOnlyExplicitSubdirs() {
        val paths = File(main, "res/xml/file_paths.xml").readText()
        assertFalse(
            "the cache root must not be served wholesale",
            Regex("""<cache-path[^>]*path="\."[^>]*/>""").containsMatchIn(paths)
        )
        listOf(
            "camera/" to "camera", "voice/" to "voice", "shared/" to "shared",
            "vcard/" to "vcard", "notif/" to "notif", "mms-staging/" to "mms",
        ).forEach { (path, name) ->
            assertTrue(
                "file_paths.xml must expose $path as name=$name",
                paths.contains("name=\"$name\"") && paths.contains("path=\"$path\"")
            )
        }
    }

    // ---- BackupCrypto v2 / v1 ---------------------------------------------

    @Test
    fun newBackupsRequireSixDigitsButOldOnesStillDecrypt() {
        assertFalse(BackupCrypto.isValidPin("12345"))
        assertFalse(BackupCrypto.isValidPin("1234"))
        assertFalse(BackupCrypto.isValidPin("12345a"))
        assertFalse(BackupCrypto.isValidPin("12345678901234567"))
        assertTrue(BackupCrypto.isValidPin("123456"))
        assertTrue(BackupCrypto.isValidPin("1234567890123456"))
    }

    @Test
    fun v2HeaderStoresTheIterationCount() {
        val plain = "SQLite format 3\u0000lane6".toByteArray()
        val out = ByteArrayOutputStream()
        BackupCrypto.encryptWithPin(ByteArrayInputStream(plain), out, "123456")
        val bytes = out.toByteArray()
        assertTrue(BackupCrypto.isV2PinMagic(bytes.copyOfRange(0, 4)))
        assertTrue(BackupCrypto.isPinMagic(bytes.copyOfRange(0, 4)))
        val stored = ((bytes[4].toInt() and 0xFF) shl 24) or
            ((bytes[5].toInt() and 0xFF) shl 16) or
            ((bytes[6].toInt() and 0xFF) shl 8) or
            (bytes[7].toInt() and 0xFF)
        assertEquals(BackupCrypto.CURRENT_ITERATIONS.toLong(), stored.toLong())
        assertEquals(600_000L, stored.toLong())

        val back = ByteArrayOutputStream()
        assertTrue(BackupCrypto.decryptWithPin(ByteArrayInputStream(bytes), back, "123456"))
        assertTrue(plain.contentEquals(back.toByteArray()))

        val wrong = ByteArrayOutputStream()
        assertFalse(
            BackupCrypto.decryptWithPin(ByteArrayInputStream(bytes), wrong, "654321")
        )
    }

    @Test
    fun v1BackupsWithFourDigitPinsStillDecrypt() {
        // Build a v1 file exactly as the old format did: MSP\x01 | salt16 | iv12 | ct,
        // PBKDF2-SHA256 at 120k. Decrypt must accept it with the old 4-digit PIN.
        val plain = "SQLite format 3\u0000v1-legacy".toByteArray()
        val salt = ByteArray(16) { (it + 1).toByte() }
        val spec = PBEKeySpec("1234".toCharArray(), salt, 120_000, 256)
        val key = SecretKeySpec(
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,
            "AES"
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val v1 = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte(), 1) +
            salt + cipher.iv + cipher.update(plain) + cipher.doFinal()
        assertTrue(BackupCrypto.isV1PinMagic(v1.copyOfRange(0, 4)))
        assertTrue(BackupCrypto.isPinMagic(v1.copyOfRange(0, 4)))
        val back = ByteArrayOutputStream()
        assertTrue(
            "v1 decrypt regressed",
            BackupCrypto.decryptWithPin(ByteArrayInputStream(v1), back, "1234")
        )
        assertTrue(plain.contentEquals(back.toByteArray()))
    }

    @Test
    fun aFabricatedV2HeaderWithAbsurdIterationsIsRefused() {
        val header = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte(), 2) +
            byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()) +
            ByteArray(64)
        val out = ByteArrayOutputStream()
        assertFalse(
            BackupCrypto.decryptWithPin(ByteArrayInputStream(header), out, "123456")
        )
    }

    // ---- Periodic backup rotation ------------------------------------------

    @Test
    fun rotationKeepsOnlyTheNewestPlaintextCopies() {
        val names = listOf(
            "messages_backup_3000.db",
            "messages_backup_1000.db",
            "messages_backup_5000.enc",
            "messages_backup_2000.db",
            "messages_backup_4000.db",
            "messages_backup_500.db",
            "unrelated.txt",
        )
        assertEquals(
            listOf("messages_backup_1000.db", "messages_backup_500.db"),
            PeriodicBackupRotation.filesToPrune(names).sorted()
        )
        assertFalse(PeriodicBackupRotation.isUnencryptedBackupName("messages_backup_1.enc"))
        assertTrue(PeriodicBackupRotation.isUnencryptedBackupName("messages_backup_1.db"))
    }

    // ---- Clipboard + app-lock proof helpers (source-level) -----------------

    @Test
    fun sensitiveClipboardHelperMarksClipsSensitive() {
        val src = File(
            main,
            "java/com/anindra/messages/data/SensitiveClipboard.kt"
        ).readText()
        assertTrue(src.contains("EXTRA_IS_SENSITIVE"))
        assertTrue(src.contains("fun copySensitive"))
        assertTrue(src.contains("PersistableBundle"))
    }

    @Test
    fun appLockProofFailsClosedWithoutACipher() {
        val src = File(main, "java/com/anindra/messages/ui/AppLockVerification.kt").readText()
        assertTrue("unlock path must reuse the proving prompt", src.contains("verifyForAppUnlock"))
        assertTrue(src.contains("MessageLockCrypto.proveAuth"))
        assertFalse(
            "a missing CryptoObject must not be accepted as proof",
            src.contains("?: true")
        )
        assertTrue(
            "the R+ no-cipher refusal must be present",
            src.contains("Build.VERSION_CODES.R")
        )
    }

    // ---- Log scan ----------------------------------------------------------

    @Test
    fun noLogCallLeaksAnAddressOrABody() {
        val srcRoot = File(main, "java")
        val addressLeak = Regex("""address=\$\{?[A-Za-z_]""")
        val bodyLeak = Regex("""body=\$\{(?!body\.length)""")
        val offenders = mutableListOf<String>()
        srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val lines = file.readLines()
            lines.forEachIndexed { idx, line ->
                if (!Regex("""(?:Log|MmsTrace)\.[diwev]""").containsMatchIn(line)) return@forEachIndexed
                val window = (idx until minOf(idx + 3, lines.size))
                    .joinToString("\n") { lines[it] }
                if (addressLeak.containsMatchIn(window) || bodyLeak.containsMatchIn(window)) {
                    offenders += "${file.relativeTo(root)}:${idx + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Log calls must not interpolate an address or a message body:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }

    // ---- Integrator-pending (files this lane does not own) ------------------

    @Test
    fun mainActivityProbeAndUnlockGatesArePresent() {
        val activity = File(main, "java/com/anindra/messages/MainActivity.kt").readText()
        // L6-01: the privacy-mode probe must be debuggable-gated like every
        // other probe; today applyPrivacyModeProbe has no such guard.
        val probeStart = activity.indexOf("fun applyPrivacyModeProbe")
        assertTrue("applyPrivacyModeProbe not found", probeStart > 0)
        val probeBody = activity.substring(probeStart, probeStart + 600)
        assertTrue(
            "applyPrivacyModeProbe must refuse non-debuggable builds",
            probeBody.contains("FLAG_DEBUGGABLE")
        )
        // L6-02: the app-unlock prompt must go through the CryptoObject proof.
        assertTrue(
            "MainActivity unlock must use verifyForAppUnlock / a proven CryptoObject",
            activity.contains("verifyForAppUnlock") ||
                (activity.contains("CryptoObject") && activity.contains("proveAuth"))
        )
        // L6-09: FLAG_SECURE must also cover App lock, not only privacy mode.
        assertTrue(
            "FLAG_SECURE must cover appLockEnabled as well as privacyModeEnabled " +
                "(e.g. `privacyModeEnabled || appLockEnabled` guarding the addFlags call)",
            Regex("""privacyModeEnabled\s*\|\|\s*[^\n]*appLockEnabled|appLockEnabled\s*\|\|[^\n]*privacyModeEnabled""")
                .containsMatchIn(activity)
        )
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val TOOLS_NS = "http://schemas.android.com/tools"
    }
}
