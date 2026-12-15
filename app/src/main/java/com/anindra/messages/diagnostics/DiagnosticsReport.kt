package com.anindra.messages.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.app.KeyguardManager
import android.app.NotificationManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.Telephony
import android.telephony.TelephonyManager
import android.view.Display
import com.anindra.messages.crash.CrashAppInfo
import com.anindra.messages.crash.CrashDeviceInfo
import com.anindra.messages.crash.CrashReporter
import com.anindra.messages.sms.NotificationHelper
import com.anindra.messages.data.BackupHealth
import com.anindra.messages.data.CalendarSystem
import com.anindra.messages.data.DownloadsStore
import com.anindra.messages.data.SettingsStore
import com.anindra.messages.data.SimCard
import com.anindra.messages.data.SimCards
import com.anindra.messages.data.TransferEntry
import com.anindra.messages.data.TransferLog
import com.anindra.messages.data.TransferLogStore
import com.anindra.messages.data.TransferOperation
import com.anindra.messages.ui.BackToTop
import com.anindra.messages.ui.DateStyle
import com.anindra.messages.ui.formatDate
import com.anindra.messages.ui.theme.A11yOptions
import com.anindra.messages.ui.theme.a11yOptions
import com.anindra.messages.ui.theme.schemeFor
import com.anindra.messages.ui.theme.startChatContainer
import com.anindra.messages.ui.theme.startChatContent
import com.anindra.messages.ui.theme.startChatPage
import com.anindra.messages.ui.theme.themeIsDark
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class PermissionState(
    val name: String,
    val granted: Boolean
)

/**
 * The voice-note facts a text dump can assert: what the recorder produces, how
 * long the carrier lets it run, and how large the newest note actually was.
 */
data class VoiceNoteDetails(
    val mime: String = "",
    val maxSeconds: Int = 0,
    val carrierCapBytes: Int = 0,
    val lastBytes: Long = 0,
    val lastUri: String = ""
) {
    fun summary(): String =
        if (mime.isBlank()) "unavailable"
        else "$mime, up to ${maxSeconds}s (carrier cap ${carrierCapBytes}B)"

    fun lastLine(): String = when {
        lastBytes > 0 -> "$lastBytes B ${lastUri.takeIf { it.isNotBlank() }?.let { "($it)" } ?: ""}".trim()
        else -> "none"
    }
}

/**
 * Imported versus provider MMS shape, for reports like "only one picture of
 * four showed" (#398).
 *
 * [multiPart] and [maxParts] come from the message store: one provider MMS is
 * several message rows there, so a picture that is stored but not drawn shows
 * up as rows > 1. [parts] is the newest provider MMS with two or more parts, so
 * "the provider only had one part" and "we lost the others" look different.
 */
data class MmsDetails(
    val rows: Int = 0,
    val multiPart: Int = 0,
    val maxParts: Int = 0,
    val providerId: Long = 0,
    val scanned: Int = 0,
    val parts: List<String> = emptyList(),
    /**
     * Group conversations and the provider thread the newest one is filed under
     * (#448). Read from the conversation tables and the column the import
     * writes, so a script can assert that a group MMS was recognised as a group
     * from a `uiautomator` dump instead of a screenshot.
     */
    val groups: String = "",
    /**
     * One sentence per announced MMS that has not been fetched yet (#613).
     *
     * The activity trace below says what each transfer reported; this says what
     * it means: still trying, or stopped and why. Both come from the owners of
     * that state — the provider rows and the download budget — so the report
     * cannot describe a message the app has given up on as if it were in flight.
     */
    val downloads: List<String> = emptyList()
) {
    fun storeLine(): String =
        "$rows row(s), $multiPart from multi-part MMS" +
            if (maxParts > 1) " (max $maxParts row(s))" else ""

    fun groupLine(): String = groups.ifBlank { "none" }

    fun providerLines(): List<String> = when {
        providerId > 0 -> listOf("Provider MMS: newest multi-part #$providerId, ${parts.size} part(s)") +
            parts.map { "  $it" }
        scanned > 0 -> listOf("Provider MMS: no multi-part MMS among the newest $scanned")
        else -> listOf("Provider MMS: unreadable")
    }
}

data class AppDetails(
    val defaultSms: Boolean,
    val permissions: List<PermissionState>,
    val locale: String,
    val timeZone: String,
    val themeMode: String,
    /**
     * The calendar dates render in (#363), as "persian (automatic)" or
     * "gregorian (chosen explicitly)". Reading the same [CalendarSystem.resolve]
     * the screens render through is what stops this line from claiming a
     * calendar the app is not drawing.
     */
    val calendar: String = "",
    /**
     * One fixed instant rendered in the resolved calendar. Timestamps on screen
     * depend on the messages and the clock, which makes them awkward to assert;
     * this constant does not, so a script can pin Jalali/Hijri rendering from a
     * text dump.
     */
    val calendarSample: String = "",
    /**
     * The page colour the theme mode actually resolves to, as #RRGGBB.
     *
     * The stored mode string on its own does not say what is on screen: a
     * theme that was wired up to fall through to the dark scheme would still
     * report "amoled" here while painting #131314. Reporting the resolved
     * colour makes that visible without a screenshot.
     */
    val resolvedBackground: String = "",
    /** The "Start chat" pill's content on its container, as "#RRGGBB on #RRGGBB". */
    val resolvedStartChat: String = "",
    /**
     * The page the start-chat flow paints, as #RRGGBB. Reported apart from the
     * theme's page so a screen that fell back to a lighter surface shows it.
     */
    val resolvedStartChatPage: String = "",
    /** The silhouette ink an avatar resolves to under the current scheme. */
    val resolvedAvatarInk: String = "",
    /** The edge the back-to-top shortcut animates in from, as the button declares it. */
    val backToTopEntry: String = "",
    val notificationsEnabled: Boolean,
    /**
     * What the voice-note recorder writes and how long it may run.
     *
     * Read from the same policy the recorder enforces and the same carrier cap
     * the send path checks, so the report cannot claim a limit that is not the
     * one in force. The size of the newest note is included because a recording
     * has no text a UI dump could show.
     */
    val voiceNote: VoiceNoteDetails = VoiceNoteDetails(),
    val fontFamily: String = "",
    val sendSound: Boolean = false,
    val receiveSound: Boolean = false,
    val privacyMode: Boolean = false,
    val appLock: Boolean = false,
    val drafts: Boolean = false,
    val blockedKeywords: Int = 0,
    val accessibilityMode: Boolean = false,
    val a11yFontScale: Int = 100,
    val a11yBold: Boolean = false,
    val a11yHighContrast: Boolean = false,
    val a11yReduceMotion: Boolean = false,
    val a11yLargeTouch: Boolean = false,
    /**
     * Live state of the incoming-message wake chain, so a screen that stayed
     * asleep can be attributed to the app or to the device config without a
     * screenshot. Reads the same permission and channel the notifier does.
     */
    val fullScreenIntentGranted: Boolean = false,
    val channelImportance: Int = 0,
    val channelImportanceLabel: String = "",
    /**
     * Every channel this app has created, as "id=importance". Read from the
     * NotificationManager rather than re-derived, so the list cannot claim a
     * channel the poster did not actually make.
     */
    val channels: List<String> = emptyList(),
    /**
     * Bubble readiness (#354), read back from the platform: the channels whose
     * live settings allow bubbles, and the conversation shortcuts the shortcut
     * service actually holds. A notification cannot float without both, so the
     * reason a bubble is missing is visible here instead of guessed at.
     */
    val bubblesEnabled: Boolean = false,
    val bubbleChannels: List<String> = emptyList(),
    val bubbleShortcuts: List<String> = emptyList(),
    /** What each published shortcut draws, so a contact edit is readable as text. */
    val bubbleIcons: List<String> = emptyList(),
    val keyguardLocked: Boolean = false,
    val wakeEligible: Boolean = false
)

data class DeviceExtra(
    val release: String = "",
    val codename: String = "",
    val incremental: String = "",
    val securityPatch: String = "",
    val baseOs: String = "",
    val device: String = "",
    val product: String = "",
    val hardware: String = "",
    val board: String = "",
    val bootloader: String = "",
    val id: String = "",
    val display: String = "",
    val type: String = "",
    val tags: String = "",
    val host: String = "",
    val user: String = "",
    val abis: String = "",
    val abis32: String = "",
    val abis64: String = "",
    val buildTime: Long = 0L,
    val isEmulator: Boolean = false,
    val kernel: String = "",
    val vmVersion: String = "",
    val processors: Int = 0,
    val fontScale: Float = 1f
)

data class AppExtra(
    val packageName: String = "",
    val targetSdk: Int = 0,
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L
)

data class SystemInfo(
    val memoryTotalBytes: Long = 0L,
    val memoryAvailBytes: Long = 0L,
    val lowMemory: Boolean = false,
    val heapMaxBytes: Long = 0L,
    val heapUsedBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
    val storageFreeBytes: Long = 0L,
    val batteryLevel: Int = -1,
    val batteryCharging: Boolean = false,
    val dbSizeBytes: Long = 0L,
    val conversationCount: Int = 0,
    val messageCount: Int = 0,
    val pendingCrashReports: Int = 0
)

data class BackupHealthInfo(
    val enabled: Boolean = false,
    val lastAt: Long = 0L,
    val lastOk: Boolean = true,
    val detail: String = "",
    val retryPending: Boolean = false,
    val interval: String = ""
)

data class DisplayModeInfo(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float
)

data class DisplayInfo(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
    val densityDpi: Int,
    val configDensityDpi: Int,
    val preferredModeId: Int,
    val supportedModes: List<DisplayModeInfo>
)

data class DiagnosticsData(
    val device: CrashDeviceInfo,
    val app: CrashAppInfo,
    val appDetails: AppDetails,
    val deviceExtra: DeviceExtra = DeviceExtra(),
    val appExtra: AppExtra = AppExtra(),
    val system: SystemInfo = SystemInfo(),
    val selectedSubId: Int,
    val phoneStateGranted: Boolean,
    val multiSim: Boolean,
    val phoneCount: Int,
    val sims: List<SimCard>,
    val display: DisplayInfo,
    val timestamp: Long,
    /** MMS carrier-config values per subscriptionId; see SimMmsProbe.carrierFacts. */
    val mmsFacts: Map<Int, List<String>> = emptyMap(),
    /** Imported versus provider MMS shape; see [MmsDetails]. */
    val mms: MmsDetails = MmsDetails(),
    /**
     * Recent MMS stack events, oldest first.
     *
     * Read from the recorder the `:mms` stack writes to, never re-derived: the
     * question "did the send reach the transport, and what did the carrier
     * answer?" has exactly one answer, and a report that recomputed it would
     * eventually contradict the log.
     */
    val mmsTrace: List<String> = emptyList(),
    /**
     * Recent import/export runs, newest last.
     *
     * Read from [TransferLogStore] rather than recomputed: a report that
     * re-derived an import's outcome would eventually disagree with the log the
     * user is looking at.
     */
    val transfers: List<TransferEntry> = emptyList(),
    /** Automatic-backup health, read from the settings the worker writes. */
    val backupHealth: BackupHealthInfo = BackupHealthInfo()
)

object DiagnosticsReport {
    const val FILE_NAME = "messages-diagnostics.txt"

    /**
     * 2026-10-26T12:00Z. A constant instant, not "now": the sample line reports
     * how the chosen calendar formats a date, and a date that moves with the
     * clock cannot be asserted. On a UTC phone it is 1405-08-04 Jalali and
     * 1448-05-15 Umm al-Qura.
     */
    private const val CALENDAR_SAMPLE_MILLIS = 1_793_016_000_000L

    fun format(data: DiagnosticsData): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(data.timestamp))
        return buildString {
            appendLine("Messages diagnostics report")
            appendLine("Time: $time")
            appendLine()
            appendLine("--- App ---")
            appendLine("Version: ${data.app.versionName} (${data.app.versionCode})")
            appendLine("Package: ${data.appExtra.packageName}")
            appendLine("Target SDK: ${data.appExtra.targetSdk}")
            appendLine("First install: ${date(data.appExtra.firstInstallTime)}")
            appendLine("Last update: ${date(data.appExtra.lastUpdateTime)}")
            appendLine("Default SMS handler: ${data.appDetails.defaultSms}")
            appendLine("Locale: ${data.appDetails.locale}")
            appendLine("Time zone: ${data.appDetails.timeZone}")
            appendLine("Theme mode: ${data.appDetails.themeMode}")
            appendLine("Calendar: ${data.appDetails.calendar}")
            appendLine("Calendar sample: ${data.appDetails.calendarSample}")
            appendLine("Resolved page colour: ${data.appDetails.resolvedBackground}")
            appendLine("Resolved start-chat page: ${data.appDetails.resolvedStartChatPage}")
            appendLine("Resolved Start chat colours: ${data.appDetails.resolvedStartChat}")
            if (data.appDetails.backToTopEntry.isNotBlank()) {
                appendLine("Back-to-top entry: ${data.appDetails.backToTopEntry}")
            }
            // The rule is the same for every theme, so this line is the same for
            // every theme: it states the rule rather than reporting a per-mode
            // value that would make two identical builds look different.
            appendLine("Avatar ink: ${data.appDetails.resolvedAvatarInk} on the fixed GM palette")
            appendLine("Font: ${data.appDetails.fontFamily}")
            appendLine("Accessibility mode: ${data.appDetails.accessibilityMode}")
            if (data.appDetails.accessibilityMode) {
                appendLine("  Font scale: ${data.appDetails.a11yFontScale}%")
                appendLine("  Bold text: ${data.appDetails.a11yBold}")
                appendLine("  High contrast: ${data.appDetails.a11yHighContrast}")
                appendLine("  Reduce motion: ${data.appDetails.a11yReduceMotion}")
                appendLine("  Larger touch targets: ${data.appDetails.a11yLargeTouch}")
            }
            appendLine("Notifications enabled: ${data.appDetails.notificationsEnabled}")
            appendLine("Full-screen intent: ${if (data.appDetails.fullScreenIntentGranted) "granted" else "denied"}")
            appendLine("Voice note: ${data.appDetails.voiceNote.summary()}")
            appendLine("Last voice note: ${data.appDetails.voiceNote.lastLine()}")
            appendLine("Channel importance: ${data.appDetails.channelImportanceLabel}")
            if (data.appDetails.channels.isEmpty()) {
                appendLine("Channels: none created yet")
            } else {
                appendLine("Channels:")
                data.appDetails.channels.forEach { appendLine("  $it") }
            }
            appendLine("Bubbles enabled: ${if (data.appDetails.bubblesEnabled) "yes" else "no"}")
            if (data.appDetails.bubbleChannels.isEmpty()) {
                appendLine("Bubbles: no channel allows them")
            } else {
                appendLine("Bubbles: allowed by ${data.appDetails.bubbleChannels.joinToString()}")
            }
            if (data.appDetails.bubbleShortcuts.isEmpty()) {
                appendLine("Bubble shortcuts: none published")
            } else {
                appendLine("Bubble shortcuts: ${data.appDetails.bubbleShortcuts.joinToString()}")
                appendLine("Bubble icons: ${data.appDetails.bubbleIcons.joinToString()}")
            }
            appendLine("Keyguard locked: ${if (data.appDetails.keyguardLocked) "yes" else "no"}")
            appendLine("Wake screen for new messages: ${if (data.appDetails.wakeEligible) "will wake" else "headsup only"}")
            if (!data.appDetails.fullScreenIntentGranted) {
                appendLine("  A denied full-screen intent means no app can wake this screen for a message.")
                appendLine("  Check Settings > Notifications for a full-screen/full app access toggle.")
            } else if (!data.appDetails.wakeEligible) {
                appendLine("  Waking is also gated by the channel importance and Do Not Disturb above.")
            }
            appendLine("Send sound: ${data.appDetails.sendSound}")
            appendLine("Receive sound: ${data.appDetails.receiveSound}")
            appendLine("Privacy mode: ${data.appDetails.privacyMode}")
            appendLine("App lock: ${data.appDetails.appLock}")
            appendLine("Drafts: ${data.appDetails.drafts}")
            appendLine("Blocked keywords: ${data.appDetails.blockedKeywords}")
            appendLine("Permissions:")
            data.appDetails.permissions.forEach { p ->
                appendLine("  ${p.name}: ${if (p.granted) "granted" else "denied"}")
            }
            appendLine()
            appendLine("--- Device ---")
            appendLine("Android: ${data.deviceExtra.release} (SDK ${data.device.sdkInt}, codename ${data.deviceExtra.codename})")
            appendLine("Incremental: ${data.deviceExtra.incremental}")
            appendLine("Security patch: ${data.deviceExtra.securityPatch}")
            appendLine("Base OS: ${data.deviceExtra.baseOs}")
            appendLine("Model: ${data.device.manufacturer} ${data.device.model} (${data.device.brand})")
            appendLine("Device: ${data.deviceExtra.device}")
            appendLine("Product: ${data.deviceExtra.product}")
            appendLine("Hardware: ${data.deviceExtra.hardware}")
            appendLine("Board: ${data.deviceExtra.board}")
            appendLine("Bootloader: ${data.deviceExtra.bootloader}")
            appendLine("Build ID: ${data.deviceExtra.id}")
            appendLine("Build display: ${data.deviceExtra.display}")
            appendLine("Build type: ${data.deviceExtra.type}")
            appendLine("Build tags: ${data.deviceExtra.tags}")
            appendLine("Build host: ${data.deviceExtra.host}")
            appendLine("Build user: ${data.deviceExtra.user}")
            appendLine("ABIs: ${data.deviceExtra.abis}")
            appendLine("ABIs 32: ${data.deviceExtra.abis32}")
            appendLine("ABIs 64: ${data.deviceExtra.abis64}")
            appendLine("Build time: ${date(data.deviceExtra.buildTime)}")
            appendLine("Emulator: ${data.deviceExtra.isEmulator}")
            appendLine("Kernel: ${data.deviceExtra.kernel}")
            appendLine("Java VM: ${data.deviceExtra.vmVersion}")
            appendLine("CPU cores: ${data.deviceExtra.processors}")
            appendLine("Font scale: ${data.deviceExtra.fontScale}")
            appendLine("Fingerprint: ${data.device.fingerprint}")
            appendLine()
            appendLine("--- System ---")
            appendLine("Memory: ${mb(data.system.memoryAvailBytes)} / ${mb(data.system.memoryTotalBytes)} MB free")
            appendLine("Low memory: ${data.system.lowMemory}")
            appendLine("App heap: ${mb(data.system.heapUsedBytes)} / ${mb(data.system.heapMaxBytes)} MB used")
            appendLine("Storage: ${mb(data.system.storageFreeBytes)} / ${mb(data.system.storageTotalBytes)} MB free")
            appendLine("Battery: ${data.system.batteryLevel}% (${if (data.system.batteryCharging) "charging" else "discharging"})")
            appendLine()
            appendLine("--- Data ---")
            appendLine("Conversations: ${data.system.conversationCount}")
            appendLine("Messages: ${data.system.messageCount}")
            appendLine("Database size: ${kb(data.system.dbSizeBytes)} KB")
            appendLine("Pending crash reports: ${data.system.pendingCrashReports}")
            appendLine()
            appendLine("--- Transfers ---")
            if (data.transfers.isEmpty()) {
                appendLine("No imports or exports recorded")
            } else {
                data.transfers.takeLast(5).forEach { t ->
                    appendLine(
                        "${date(t.timestamp)} ${if (t.operation == TransferOperation.EXPORT) "export" else "import"} " +
                            "(${t.format}, ${t.mode}): ${if (t.succeeded) "ok" else "FAILED"} — ${t.detail}"
                    )
                    if (t.added > 0 || t.skipped > 0) {
                        appendLine("  added=${t.added} seen=${t.seen} skipped=${t.skipped}")
                    }
                    t.conflicts.forEach { (reason, count) -> appendLine("  conflict: $reason = $count") }
                }
                appendLine("Recorded runs: ${data.transfers.size} of ${TransferLog.MAX_ENTRIES} kept")
            }
            appendLine()
            appendLine("--- Backup ---")
            appendLine("Periodic backup: ${if (data.backupHealth.enabled) data.backupHealth.interval else "off"}")
            appendLine(
                "Last automatic backup: ${date(data.backupHealth.lastAt)} " +
                    "${if (data.backupHealth.lastOk) "ok" else "FAILED"}"
            )
            if (data.backupHealth.detail.isNotBlank()) {
                appendLine("  detail: ${data.backupHealth.detail}")
            }
            appendLine("Retry pending: ${data.backupHealth.retryPending}")
            appendLine()
            appendLine("--- SIM ---")
            appendLine("READ_PHONE_STATE granted: ${data.phoneStateGranted}")
            appendLine("Multi-SIM: ${data.multiSim}, phoneCount: ${data.phoneCount}")
            appendLine("Selected subscriptionId: ${data.selectedSubId}")
            if (data.sims.isEmpty()) {
                appendLine("Active subscriptions: none")
            } else {
                data.sims.forEach { s ->
                    appendLine("Subscription ${s.subscriptionId}:")
                    appendLine("  slotIndex: ${s.slotIndex}")
                    appendLine("  carrierName: ${s.carrierName ?: "null"}")
                    appendLine("  displayName: ${s.displayName ?: "null"}")
                    appendLine("  mccMnc: ${s.mccMnc ?: "null"}")
                    appendLine("  countryIso: ${s.countryIso ?: "null"}")
                    appendLine("  embedded: ${s.embedded}")
                    appendLine("  MMS carrier config:")
                    data.mmsFacts[s.subscriptionId].orEmpty().forEach {
                        appendLine("    $it")
                    }
                }
            }
            appendLine()
            appendLine("--- MMS ---")
            appendLine("Imported: ${data.mms.storeLine()}")
            data.mms.providerLines().forEach { appendLine(it) }
            appendLine("Groups: ${data.mms.groupLine()}")
            appendLine()
            appendLine("--- MMS downloads ---")
            if (data.mms.downloads.isEmpty()) {
                appendLine("Nothing is waiting to be downloaded.")
            } else {
                data.mms.downloads.forEach { appendLine(it) }
            }
            appendLine()
            appendLine("--- MMS activity ---")
            if (data.mmsTrace.isEmpty()) {
                appendLine("No MMS events recorded this session.")
            } else {
                data.mmsTrace.forEach { appendLine("  $it") }
            }
            appendLine()
            appendLine("--- Display ---")
            appendLine("Current mode: id=${data.display.modeId} ${data.display.width}x${data.display.height} @ ${data.display.refreshRate}Hz")
            appendLine("Density: ${data.display.densityDpi}dpi (config ${data.display.configDensityDpi}dpi)")
            appendLine("Preferred display mode id: ${data.display.preferredModeId}")
            appendLine("Supported modes:")
            data.display.supportedModes.forEach { m ->
                appendLine("  id=${m.modeId} ${m.width}x${m.height} @ ${m.refreshRate}Hz")
            }
        }
    }

    private fun date(millis: Long): String =
        if (millis <= 0) "unknown"
        else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))

    private fun mb(bytes: Long): Long = bytes / (1024 * 1024)

    private fun kb(bytes: Long): Long = bytes / 1024

    private fun isEmulator(): Boolean =
        Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.lowercase().contains("emulator") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic")) ||
            Build.PRODUCT == "google_sdk" ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu")

    fun collect(
        context: Context,
        selectedSubId: Int,
        settings: SettingsStore,
        conversationCount: Int,
        messageCount: Int,
        voiceNote: VoiceNoteDetails = VoiceNoteDetails(),
        mms: MmsDetails = MmsDetails()
    ): String {
        val phoneStateGranted = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val tm = context.getSystemService(TelephonyManager::class.java)
        val sims = SimCards.load(context)

        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        val displayInfo = DisplayInfo(
            modeId = mode?.modeId ?: -1,
            width = mode?.physicalWidth ?: 0,
            height = mode?.physicalHeight ?: 0,
            refreshRate = mode?.refreshRate ?: 0f,
            densityDpi = context.resources.displayMetrics.densityDpi,
            configDensityDpi = context.resources.configuration.densityDpi,
            preferredModeId = (context as? android.app.Activity)?.window?.attributes?.preferredDisplayModeId ?: 0,
            supportedModes = display?.supportedModes?.map {
                DisplayModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
            } ?: emptyList()
        )

        val phoneCount = if (Build.VERSION.SDK_INT >= 30) {
            phoneCountForSdk(30, tm?.activeModemCount, null)
        } else {
            val subscriptionManager =
                context.getSystemService(android.telephony.SubscriptionManager::class.java)
            phoneCountForSdk(
                29, null,
                subscriptionManager?.activeSubscriptionInfoCountMax
            )
        }

        val dbFile = context.getDatabasePath("messages.db")
        val stat = try { StatFs(context.filesDir.path) } catch (_: Exception) { null }
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        val runtime = Runtime.getRuntime()
        val battery = context.getSystemService(BatteryManager::class.java)
        val packageInfo = try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
        } catch (_: Exception) {
            null
        }

        return format(
            DiagnosticsData(
                device = CrashReporter.deviceInfo(),
                app = CrashReporter.appInfo(context),
                appDetails = appDetails(context, settings, voiceNote),
                deviceExtra = DeviceExtra(
                    release = Build.VERSION.RELEASE ?: "",
                    codename = Build.VERSION.CODENAME ?: "",
                    incremental = Build.VERSION.INCREMENTAL ?: "",
                    securityPatch = Build.VERSION.SECURITY_PATCH ?: "",
                    baseOs = Build.VERSION.BASE_OS ?: "",
                    device = Build.DEVICE ?: "",
                    product = Build.PRODUCT ?: "",
                    hardware = Build.HARDWARE ?: "",
                    board = Build.BOARD ?: "",
                    bootloader = Build.BOOTLOADER ?: "",
                    id = Build.ID ?: "",
                    display = Build.DISPLAY ?: "",
                    type = Build.TYPE ?: "",
                    tags = Build.TAGS ?: "",
                    host = Build.HOST ?: "",
                    user = Build.USER ?: "",
                    abis = Build.SUPPORTED_ABIS?.joinToString(", ") ?: "",
                    abis32 = Build.SUPPORTED_32_BIT_ABIS?.joinToString(", ") ?: "",
                    abis64 = Build.SUPPORTED_64_BIT_ABIS?.joinToString(", ") ?: "",
                    buildTime = Build.TIME,
                    isEmulator = isEmulator(),
                    kernel = System.getProperty("os.version") ?: "",
                    vmVersion = System.getProperty("java.vm.version") ?: "",
                    processors = Runtime.getRuntime().availableProcessors(),
                    fontScale = context.resources.configuration.fontScale
                ),
                appExtra = AppExtra(
                    packageName = context.packageName,
                    targetSdk = context.applicationInfo.targetSdkVersion,
                    firstInstallTime = packageInfo?.firstInstallTime ?: 0L,
                    lastUpdateTime = packageInfo?.lastUpdateTime ?: 0L
                ),
                system = SystemInfo(
                    memoryTotalBytes = memory.totalMem,
                    memoryAvailBytes = memory.availMem,
                    lowMemory = memory.lowMemory,
                    heapMaxBytes = runtime.maxMemory(),
                    heapUsedBytes = runtime.totalMemory() - runtime.freeMemory(),
                    storageTotalBytes = stat?.totalBytes ?: 0L,
                    storageFreeBytes = stat?.availableBytes ?: 0L,
                    batteryLevel = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1,
                    batteryCharging = battery?.isCharging ?: false,
                    dbSizeBytes = if (dbFile != null && dbFile.exists()) dbFile.length() else 0L,
                    conversationCount = conversationCount,
                    messageCount = messageCount,
                    pendingCrashReports = CrashReporter.pending(context).size
                ),
                selectedSubId = selectedSubId,
                phoneStateGranted = phoneStateGranted,
                multiSim = phoneCount > 1,
                phoneCount = phoneCount,
                sims = sims,
                display = displayInfo,
                timestamp = System.currentTimeMillis(),
                mmsFacts = sims.associate { s ->
                    s.subscriptionId to
                        com.anindra.messages.sms.SimMmsProbe.carrierFacts(context, s.subscriptionId)
                },
                mms = mms,
                mmsTrace = com.anindra.messages.sms.MmsFacade.trace().map { it.toString() },
                transfers = TransferLogStore.read(context),
                backupHealth = BackupHealthInfo(
                    enabled = settings.periodicBackupEnabled,
                    lastAt = settings.lastBackupAt,
                    lastOk = settings.lastBackupOk,
                    detail = settings.lastBackupDetail,
                    retryPending = BackupHealth.isRetryDue(
                        settings.periodicBackupEnabled,
                        settings.lastBackupAt,
                        settings.lastBackupOk
                    ),
                    interval = settings.periodicBackupInterval
                )
            )
        )
    }

    private fun importanceLabel(importance: Int): String =
        when (importance) {
            NotificationManager.IMPORTANCE_NONE -> "0 (none)"
            NotificationManager.IMPORTANCE_MIN -> "1 (min)"
            NotificationManager.IMPORTANCE_LOW -> "2 (low)"
            NotificationManager.IMPORTANCE_DEFAULT -> "3 (default)"
            NotificationManager.IMPORTANCE_HIGH -> "4 (high)"
            NotificationManager.IMPORTANCE_MAX -> "5 (max)"
            else -> "$importance (unknown)"
        }

    private fun fullScreenIntentGranted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.USE_FULL_SCREEN_INTENT) ==
            PackageManager.PERMISSION_GRANTED

    private fun appDetails(
        context: Context,
        settings: SettingsStore,
        voiceNote: VoiceNoteDetails
    ): AppDetails {
        val defaultSms = try {
            val rm = context.getSystemService(RoleManager::class.java)
            (rm?.isRoleHeld(RoleManager.ROLE_SMS) ?: false) ||
                Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        } catch (_: Exception) {
            false
        }
        val permissions = listOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS
        ).map {
            PermissionState(
                it.substringAfterLast('.'),
                context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            )
        }
        val a11y = settings.a11yOptions()
        return AppDetails(
            defaultSms = defaultSms,
            permissions = permissions,
            locale = Locale.getDefault().toString(),
            timeZone = TimeZone.getDefault().id,
            themeMode = settings.themeMode,
            calendar = if (settings.calendarChoice == CalendarSystem.AUTO) {
                "${settings.calendarSystem.storageValue} (automatic)"
            } else {
                "${settings.calendarSystem.storageValue} (chosen explicitly)"
            },
            calendarSample = formatDate(
                CALENDAR_SAMPLE_MILLIS,
                DateStyle.DayWithYear,
                settings.calendarSystem,
                Locale.getDefault(),
                java.time.ZoneOffset.UTC
            ),
            resolvedBackground = resolvedBackgroundHex(
                settings.themeMode,
                systemIsDark(),
                // The same wallpaper scheme the app renders through, so a
                // dynamic build reports the colour it actually paints.
                com.anindra.messages.ui.theme.dynamicSchemeOrNull(
                    context, settings.themeMode, themeIsDark(settings.themeMode, systemIsDark())
                ),
                a11y = a11y
            ),
            resolvedStartChat = resolvedStartChatHex(
                settings.themeMode,
                systemIsDark(),
                com.anindra.messages.ui.theme.dynamicSchemeOrNull(
                    context, settings.themeMode, themeIsDark(settings.themeMode, systemIsDark())
                ),
                a11y = a11y
            ),
            resolvedStartChatPage = resolvedStartChatPageHex(
                settings.themeMode,
                systemIsDark(),
                com.anindra.messages.ui.theme.dynamicSchemeOrNull(
                    context, settings.themeMode, themeIsDark(settings.themeMode, systemIsDark())
                )
            ),
            resolvedAvatarInk = resolvedAvatarInkHex(
                settings.themeMode,
                systemIsDark(),
                com.anindra.messages.ui.theme.dynamicSchemeOrNull(
                    context, settings.themeMode, themeIsDark(settings.themeMode, systemIsDark())
                ),
                a11y = a11y
            ),
            backToTopEntry = BackToTop.ENTRY_DESCRIPTION,
            notificationsEnabled = settings.notificationsEnabled,
            voiceNote = voiceNote,
            fontFamily = settings.fontFamily,
            sendSound = settings.sendSoundEnabled,
            receiveSound = settings.receiveSoundEnabled,
            privacyMode = settings.privacyModeEnabled,
            appLock = settings.appLockEnabled,
            drafts = true,
            blockedKeywords = settings.blockedKeywords.size,
            accessibilityMode = settings.a11yEnabled,
            a11yFontScale = settings.a11yFontScalePercent,
            a11yBold = settings.a11yBold,
            a11yHighContrast = settings.a11yHighContrast,
            a11yReduceMotion = settings.a11yReduceMotion,
            a11yLargeTouch = settings.a11yLargeTouch,
            fullScreenIntentGranted = fullScreenIntentGranted(context),
            channelImportance = NotificationHelper.channelImportance(context),
            channelImportanceLabel = importanceLabel(NotificationHelper.channelImportance(context)),
            channels = NotificationHelper.createdChannels(context)
                .map { "${it.first}=${importanceLabel(it.second)}" },
            bubblesEnabled = NotificationHelper.bubblesAllowed(context),
            bubbleChannels = NotificationHelper.bubbleChannels(context),
            bubbleShortcuts = com.anindra.messages.sms.NotificationBubble.publishedShortcutIds(context),
            bubbleIcons = com.anindra.messages.sms.NotificationBubble.publishedShortcutIcons(context),
            keyguardLocked = context.getSystemService(KeyguardManager::class.java)
                ?.isKeyguardLocked == true,
            wakeEligible = NotificationHelper.shouldWake(
                settings,
                context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            )
        )
    }
}

internal fun phoneCountForSdk(sdkInt: Int, activeModemCount: Int?, maxSubscriptions: Int?): Int =
    if (sdkInt >= 30) activeModemCount ?: 0 else maxSubscriptions ?: 0

/**
 * The page colour a theme mode resolves to, as #RRGGBB, mirroring the branch
 * MessagesTheme uses. [systemIsDark] stands in for `isSystemInDarkTheme()`,
 * which is composable-only and cannot be called from here.
 *
 * Kept in step with Theme.kt deliberately: a theme wired up to fall through to
 * the dark scheme would still store "amoled", and this is what would show it.
 */
/**
 * The page colour a theme mode resolves to, as #RRGGBB.
 *
 * Deliberately built on the same [schemeFor] the app renders through, rather
 * than repeating the branch: a second copy here would keep reporting black
 * after the theme itself stopped selecting it, which is exactly the failure
 * the regression script exists to catch.
 */
internal fun resolvedBackgroundHex(
    mode: String,
    systemIsDark: Boolean,
    dynamic: androidx.compose.material3.ColorScheme? = null,
    a11y: A11yOptions = A11yOptions.DISABLED
): String = resolvedRoleHex(mode, systemIsDark, dynamic, a11y) { it.background }

/**
 * The page the start-chat flow (New conversation, New group, Name this group)
 * resolves to, through the same [com.anindra.messages.ui.theme.startChatPage]
 * role those screens paint with. Reported separately from the theme's page so a
 * screen that fell back to a lighter surface shows up here as a different hex.
 */
internal fun resolvedStartChatPageHex(
    mode: String,
    systemIsDark: Boolean,
    dynamic: androidx.compose.material3.ColorScheme? = null,
    a11y: A11yOptions = A11yOptions.DISABLED
): String = resolvedRoleHex(mode, systemIsDark, dynamic, a11y) { it.startChatPage }

/** One scheme role as #RRGGBB, so the report cannot format colours two ways. */
private fun resolvedRoleHex(
    mode: String,
    systemIsDark: Boolean,
    dynamic: androidx.compose.material3.ColorScheme?,
    a11y: A11yOptions,
    role: (androidx.compose.material3.ColorScheme) -> androidx.compose.ui.graphics.Color
): String {
    val color = role(
        schemeFor(mode, a11y, themeIsDark(mode, systemIsDark), dynamic)
    )
    // Compose's Color channels are Floats in 0..1, not the packed ARGB Int, so
    // each has to be scaled and rounded before it can be formatted as hex.
    fun channel(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    return "#%02X%02X%02X".format(channel(color.red), channel(color.green), channel(color.blue))
}

/**
 * The start-chat action pair as "#RRGGBB on #RRGGBB", read through the same
 * [startChatContent]/[startChatContainer] the Start chat FAB, the "Create group"
 * pill and "Next" paint with. A wallpaper palette can hand back a dark container
 * and a dark primary, which is legible in no screenshot-free way except by
 * checking the pair's contrast here.
 */
internal fun resolvedStartChatHex(
    mode: String,
    systemIsDark: Boolean,
    dynamic: androidx.compose.material3.ColorScheme? = null,
    a11y: A11yOptions = A11yOptions.DISABLED
): String {
    val scheme = schemeFor(
        mode, a11y, themeIsDark(mode, systemIsDark), dynamic
    )
    fun channel(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    fun hex(c: androidx.compose.ui.graphics.Color) =
        "#%02X%02X%02X".format(channel(c.red), channel(c.green), channel(c.blue))
    return "${hex(scheme.startChatContent)} on ${hex(scheme.startChatContainer)}"
}

/**
 * The silhouette ink an avatar paints with, resolved through the same
 * [com.anindra.messages.ui.avatarGlyphInk] the avatar itself uses — a second
 * copy of the night-mode branch here is how a report starts disagreeing with
 * what was drawn.
 */
internal fun resolvedAvatarInkHex(
    mode: String,
    systemIsDark: Boolean,
    dynamic: androidx.compose.material3.ColorScheme? = null,
    a11y: A11yOptions = A11yOptions.DISABLED
): String {
    val scheme = schemeFor(
        mode, a11y, themeIsDark(mode, systemIsDark), dynamic
    )
    val ink = com.anindra.messages.ui.avatarGlyphInk(scheme)
    fun channel(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    return "#%02X%02X%02X".format(channel(ink.red), channel(ink.green), channel(ink.blue))
}

/** The device's night setting, read without a Context. */
private fun systemIsDark(): Boolean =
    Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
