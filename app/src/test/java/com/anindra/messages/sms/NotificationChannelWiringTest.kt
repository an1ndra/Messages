package com.anindra.messages.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wiring for the per-category channels (#339) and the opt-in per-chat channels
 * (#339 follow-up): the schema column, the settings store, the poster and
 * Diagnostics all have to agree, so each side is pinned against the source that
 * owns it.
 */
class NotificationChannelWiringTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun read(relative: String): String = File(main, relative).readText()

    private fun src(name: String) = read("java/com/anindra/messages/$name")

    @Test
    fun posterResolvesTheChannelThroughTheSharedMapping() {
        val s = src("sms/SmsSupport.kt")
        assertTrue("ensureChannels is never called", s.contains("ensureChannels(context)"))
        assertTrue("channelIdFor is never used", s.contains("channelIdFor("))
        assertTrue(
            "the channel mapping is not delegated to NotificationChannels",
            s.contains("NotificationChannels.forMessage")
        )
        assertTrue(
            "the poster never resolves the conversation's channel inputs",
            s.contains("conversationChannelTargetBlocking")
        )
        // A chat posts on its own channel only while that channel exists; the
        // check is what keeps a message alive after the user removes it.
        assertTrue(
            "posting does not check that the chat's channel exists",
            s.contains("conversationChannelExists(context, convoId")
        )
    }

    @Test
    fun staleSoundVariantsAreDeletedPerCategory() {
        assertTrue(
            "stale per-category sound variants are never cleaned up",
            src("sms/SmsSupport.kt").contains("NotificationChannels.categoryVariants(category)")
        )
        assertTrue(
            "legacy single-channel variants are never cleaned up",
            src("sms/SmsSupport.kt").contains("LEGACY_VARIANTS.forEach")
        )
    }

    @Test
    fun channelsAreSeededWithTheActualSoundNotASystemAlias() {
        val s = src("sms/SmsSupport.kt")
        assertTrue(
            "channels are still seeded with the symbolic system URI",
            !s.contains("RingtoneManager.getDefaultUri(")
        )
        assertTrue(
            "the actual sound URI is not resolved",
            s.contains("getActualDefaultRingtoneUri(context")
        )
        assertTrue(
            "a device with no default would seed no sound at all",
            s.contains("?: resourceUri(context, R.raw.notification_sound)")
        )
        // A channel seeded with the alias is never deleted and recreated to
        // "migrate" it: a recreated channel is un-deleted with the same
        // settings, sound included, so the migration changed nothing but
        // cancelled every live notification on the channel (#604).
        assertTrue(
            "the delete-and-recreate sound migration is back",
            !s.contains("replaceAliasedSound")
        )
    }

    @Test
    fun theAppNoLongerStoresATone() {
        // The tone is the channel's, and the channel belongs to the system. A
        // stored copy is the second source of truth that made the app and
        // Android disagree about a chat's sound (#339).
        val store = src("data/SettingsStore.kt")
        assertTrue("the stored tone is back", !store.contains("fun notificationSoundFor("))
        assertTrue("the stored tone is back", !store.contains("fun setNotificationSoundFor("))
        assertTrue("the stored tone is back", !store.contains("NOTIFY_SOUND_"))
        val help = src("sms/SmsSupport.kt")
        assertTrue("the in-app sound preview is back", !help.contains("previewNotificationSound"))
    }

    @Test
    fun thePerConversationSoundColumnStaysForRestores() {
        // Nothing reads the column any more — a chat's tone belongs to its system
        // channel — but backups written before the change still carry it, so the
        // schema and the restore path keep it rather than paying for a migration.
        // Schema and its migrations live in Db since its extraction.
        val schema = src("data/Db.kt")
        assertTrue(
            "fresh schema lost the sound column",
            schema.contains("notifications_enabled INTEGER NOT NULL DEFAULT 1,\n                sound TEXT NOT NULL DEFAULT ''")
        )
        assertTrue(
            "no v29 migration for the sound column",
            schema.contains("ALTER TABLE conversation_notifications ADD COLUMN sound TEXT NOT NULL DEFAULT ''")
        )
    }

    @Test
    fun backupImportCarriesTheConversationSoundButToleratesOldBackups() {
        val repo = src("data/Repository.kt")
        assertTrue(
            "backup import never looks for the sound column",
            repo.contains("backupHasColumn(backup, \"conversation_notifications\", \"sound\")")
        )
        assertTrue(
            "old backups (no sound column) must still import",
            repo.contains("\"conversation_id,notifications_enabled\"")
        )
        assertTrue(
            "sound is not selected on a v29 backup",
            repo.contains("\"conversation_id,notifications_enabled,sound\"")
        )
        assertTrue(
            "backup import never looks for vibration_pattern",
            repo.contains("backupHasColumn(\n                        backup, \"conversation_notifications\", \"vibration_pattern\"")
        )
        assertTrue(
            "v36 vibration patterns must be carried across a restore",
            repo.contains("\"conversation_id,notifications_enabled,sound,vibration_pattern\"")
        )
    }

    @Test
    fun perConversationVibrationPatternIsPersistedAndApplied() {
        val schema = src("data/Db.kt")
        assertTrue(
            "fresh schema lost vibration_pattern",
            schema.contains("vibration_pattern TEXT NOT NULL DEFAULT ''")
        )
        assertTrue(
            "no v36 migration for vibration_pattern",
            schema.contains("ALTER TABLE conversation_notifications ADD COLUMN vibration_pattern")
        )
        val repo = src("data/Repository.kt")
        assertTrue(repo.contains("fun conversationVibrationPatternBlocking("))
        assertTrue(repo.contains("fun setConversationVibrationPatternBlocking("))
        assertTrue(repo.contains("COALESCE(n.vibration_pattern, '')"))
        val activity = read("java/com/anindra/messages/MainActivity.kt")
        assertTrue(activity.contains("fun conversationVibrationPattern("))
        assertTrue(activity.contains("fun setConversationVibrationPattern("))
        val screen = read("java/com/anindra/messages/ui/ContactDetailsScreen.kt")
        assertTrue(screen.contains("R.string.contact_vibration_pattern"))
        assertTrue(screen.contains("VibrationPatternDialog("))
        assertTrue(screen.contains("setConversationVibrationPattern"))
        val manifest = read("AndroidManifest.xml")
        assertTrue("VIBRATE permission is required for notification vibration", manifest.contains("android.permission.VIBRATE"))
    }

    @Test
    fun aConversationChannelIsBuiltFromTheSharedLabelAndStableId() {
        val s = src("sms/SmsSupport.kt")
        assertTrue("no conversation channel builder", s.contains("internal fun ensureConversationChannel("))
        assertTrue("the channel is not titled with the shared chat label", s.contains("channelLabel(target)"))
        assertTrue("the label is not delegated to ContactDetails", s.contains("ContactDetails.listLabel"))
        assertTrue("the category is re-derived outside the shared decision", s.contains("internal fun categoryFor("))
        assertTrue(
            "the channel id is not the stable one",
            s.contains("NotificationChannels.forConversation(") &&
                s.contains("target.vibrationPattern")
        )
        assertTrue(
            "old per-tone channels of a conversation are never deleted",
            s.contains("NotificationChannels.legacyConversationVariants(")
        )
        // The sound is seeded on creation only. An upsert that reset it would
        // overwrite whatever the user chose in Android's own settings.
        val body = s.substringAfter("internal fun ensureConversationChannel(")
            .substringBefore("\n    /** The row Android shows")
        assertTrue(
            "the channel's sound is re-applied on every refresh",
            Regex("""if \(existing == null\) \{[\s\S]{0,500}?setSound\(""").containsMatchIn(body)
        )
        assertTrue(
            "the chat's vibration pattern is not seeded when its channel is created",
            Regex("""if \(existing == null\) \{[\s\S]{0,900}?vibrationPattern = vibration""").containsMatchIn(body)
        )
    }

    @Test
    fun noChannelIsCreatedForAChatTheUserHasNotAskedAbout() {
        // The bulk sync that gave every recent chat a channel is gone: a fresh
        // install must not dump the address book into system notification
        // settings. Only chats that already own a channel are touched.
        val s = src("sms/SmsSupport.kt")
        assertTrue(
            "the launch sync creates channels again",
            !s.contains("recentConversationChannelTargetsBlocking")
        )
        assertTrue(
            "the launch sync does not walk the channels that exist",
            s.contains("?.notificationChannels")
        )
        val app = read("java/com/anindra/messages/MessagesApplication.kt")
        assertTrue(
            "Application.onCreate still creates channels in bulk",
            !app.contains("syncConversationChannels")
        )
        assertTrue(
            "Application.onCreate never reconciles the channels that exist",
            app.contains("syncNotificationChannels")
        )
    }

    @Test
    fun bulkImportsAndTheFirstRunReconcileInsteadOfCreating() {
        val activity = read("java/com/anindra/messages/MainActivity.kt")
        assertTrue(
            "a bulk import still creates channels",
            !activity.contains("syncConversationChannels")
        )
        val requery = activity.indexOf("repo.requeryFromSystem()")
        assertTrue("the first-run import is gone", requery >= 0)
        val afterRequery = activity.indexOf("reconcileAsync(this)", requery)
        assertTrue("the first-run import leaves stale channels behind", afterRequery > requery)
        // The restore and sms-ie paths still clean up after themselves.
        assertTrue(
            "a restored/imported database never reconciles its channels",
            Regex("syncChannelsAfterBulkImport\\(\\)").findAll(activity).count() >= 3
        )
    }

    @Test
    fun theLaunchSyncAndSettingsReconciliationAreWired() {
        assertTrue(
            "changing a category sound does not reconcile existing channels",
            read("java/com/anindra/messages/ui/AdvancedSubScreens.kt").contains("reconcileAsync(")
        )
        assertTrue(
            "a permanently deleted conversation keeps its channel",
            read("java/com/anindra/messages/MainActivity.kt")
                .contains("deleteConversationChannels")
        )
        val repo = src("data/Repository.kt")
        assertTrue(repo.contains("fun conversationChannelTargetBlocking("))
        assertTrue(repo.contains("fun liveConversationIdsBlocking("))
        assertTrue(
            "emptying the trash leaves channels behind",
            read("java/com/anindra/messages/MainActivity.kt").contains("pruneConversationChannels")
        )
    }

    @Test
    fun diagnosticsListsEveryCreatedChannel() {
        val report = src("diagnostics/DiagnosticsReport.kt")
        assertTrue(report.contains("NotificationHelper.createdChannels(context)"))
        assertTrue(report.contains("Channels:"))
    }

    @Test
    fun theViewModelTogglesAndOpensTheChatsChannel() {
        val activity = read("java/com/anindra/messages/MainActivity.kt")
        assertTrue(activity.contains("fun conversationCustomChannel("))
        assertTrue(activity.contains("fun setConversationCustomChannel("))
        assertTrue(
            "there is no way to reach the chat's page in system settings",
            activity.contains("Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS")
        )
        assertTrue(
            "the system page is opened without the chat's channel id",
            activity.contains("Settings.EXTRA_CHANNEL_ID")
        )
        assertTrue(
            "the per-chat sound is still stored in the app",
            !activity.contains("fun setConversationNotificationSound(")
        )
    }

    @Test
    fun contactDetailsHandsTheSettingToTheSystem() {
        val screen = read("java/com/anindra/messages/ui/ContactDetailsScreen.kt")
        assertTrue(screen.contains("R.string.contact_notification_profile"))
        assertTrue(screen.contains("setConversationCustomChannel"))
        assertTrue(screen.contains("openConversationChannelSettings"))
        // One row, not two (#421): the switch creates the chat's channel and
        // the label opens Android's page for it. "Notifications" read as a master
        // switch for alerts, which it never was.
        assertTrue(
            "the old Notifications switch is back",
            !screen.contains("R.string.contact_notifications")
        )
        val row = screen
            .substringAfter("title = stringResource(R.string.contact_notification_profile)")
            .substringBefore("Icons.Rounded.ChatBubble")
        assertTrue("the merged row lost its switch", row.contains("Switch("))
        assertTrue(
            "the label must only open Android's page once the chat has a channel",
            row.contains("onClick = if (channelOn)")
        )
        // One control per chat: the app keeps no mute of its own, so the second
        // switch and its stored flag are gone (#339 follow-up).
        assertTrue(
            "the app-side per-chat mute is back",
            !screen.contains("setConversationNotificationsEnabled")
        )
        assertTrue(
            "the app-side per-chat mute is back",
            !screen.contains("contact_custom_notifications")
        )
        // No second copy of the tone: the app cannot change a channel's sound
        // once it exists, so a picker here could only disagree with Android.
        assertTrue(
            "the in-app per-chat sound picker is back",
            !screen.contains("contactSoundOptions(context)")
        )
        assertTrue(
            "the in-app per-chat sound picker is back",
            !screen.contains("contact_notification_sound\"")
        )
    }

    @Test
    fun thePosterObeysTheChannelInsteadOfAnAppSideMute() {
        val s = src("sms/SmsSupport.kt")
        assertTrue(
            "the poster reads a stored per-chat mute again",
            !s.contains("getConversationNotificationsEnabledBlocking")
        )
        // Turning the chat's channel off is the mute. The platform drops the
        // notification, but the wake is the app's to decide.
        assertTrue(
            "a muted channel can still light the screen up",
            s.contains("channelImportanceFor(context, channelId) == NotificationManager.IMPORTANCE_NONE")
        )
        assertTrue(
            "the full-screen intent ignores the muted channel",
            s.contains("!silentRepost && !channelMuted && shouldWake(")
        )
        val repo = src("data/Repository.kt")
        assertTrue(
            "the stored mute accessor is back",
            !repo.contains("fun setConversationNotificationsEnabled(")
        )
        assertTrue(
            "the stored mute reader is back",
            !repo.contains("fun getConversationNotificationsEnabledBlocking(")
        )
    }

    @Test
    fun theThreeCategoryChannelsExistFromTheFirstLaunch() {
        // The reporter's summary: install the app and the three category
        // channels are there. They are created at launch, not on the first
        // message — but nothing per-chat is created with them.
        val app = read("java/com/anindra/messages/MessagesApplication.kt")
        val ensure = app.indexOf("ensureChannels(")
        assertTrue("the category channels are never created at launch", ensure >= 0)
        assertTrue(
            "the launch pass must not rebuild a channel the user quieted",
            app.contains("recoverDemoted = false")
        )
    }

    @Test
    fun theDownloadNoticeHasItsOwnSwitchesInSystemSettings() {
        // #613: the spinner came back on every unlock with no way to silence it.
        // Its channels are created with the message categories, so the switch is
        // there before the first download — and they keep the ids the earlier
        // builds used, or a user who already quieted one would get it back at
        // full importance with a second entry beside it.
        val channels = src("sms/NotificationChannels.kt")
        assertTrue(
            "the download channel ids are not the ones already on disk",
            channels.contains("const val MMS_DOWNLOAD = \"mms_download\"") &&
                channels.contains("const val MMS_DOWNLOAD_FAILED = \"mms_download_failed\"")
        )
        val support = src("sms/SmsSupport.kt")
        assertTrue(
            "the download channels are never created with the categories",
            support.contains("ensureDownloadChannels(context)")
        )
        assertTrue(
            "a download notice is never cleaned up with the message channels at launch",
            support.contains("internal fun ensureDownloadChannels(context: Context)")
        )
        val notice = src("sms/MmsDownloadNotice.kt")
        assertTrue(
            "the notice names its channel itself instead of asking the shared owner",
            notice.contains("NotificationChannels.MMS_DOWNLOAD") &&
                notice.contains("NotificationChannels.MMS_DOWNLOAD_FAILED")
        )
        assertFalse(
            "a hardcoded channel id here would not be the one the user sees in settings",
            notice.contains("\"mms_download\"")
        )
    }

    @Test
    fun everyLocaleDefinesTheNewKeys() {
        val keys = listOf(
            "notification_channel_direct_title",
            "notification_channel_group_title",
            "notification_channel_unknown_title",
            "notification_channel_mms_download_title",
            "notification_channel_mms_download_desc",
            "notification_channel_mms_download_failed_title",
            "notification_channel_mms_download_failed_desc",
            "notification_channel_convo_desc",
            "contact_notification_profile",
            "settings_notif_manage_channels",
            "settings_notif_manage_channels_subtitle",
            "contact_vibration_pattern",
            "contact_vibration_default",
            "contact_vibration_short",
            "contact_vibration_double",
            "contact_vibration_long",
            "contact_vibration_heartbeat",
            "contact_vibration_custom",
            "contact_vibration_hint",
            "contact_vibration_invalid"
        )
        val baseText = File(main, "res/values").listFiles { f -> f.name.startsWith("strings") }
            .orEmpty().joinToString("\n") { it.readText() }
        keys.forEach { key ->
            assertTrue("base values missing $key", baseText.contains("name=\"$key\""))
        }
        File(main, "res").listFiles { f -> f.isDirectory && f.name.startsWith("values-") }
            .orEmpty()
            .filter { it.listFiles { f -> f.name.startsWith("strings") }?.isNotEmpty() == true }
            .forEach { dir ->
                val text = dir.listFiles { f -> f.name.startsWith("strings") }
                    .orEmpty().joinToString("\n") { it.readText() }
                keys.forEach { key ->
                    assertTrue("${dir.name} missing $key", text.contains("name=\"$key\""))
                }
            }
    }
}
