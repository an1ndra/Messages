package com.anindra.messages.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Google-Messages-like customization store. */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * True when this package has never been replaced by an update: a fresh
     * install ships the redesigned UI and DM Sans, while an installation that
     * has been updated keeps the defaults it started with. An update must not
     * restyle the app under someone who never touched the setting.
     */
    private val firstInstall: Boolean =
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.firstInstallTime == info.lastUpdateTime
        }.getOrDefault(false)

    init {
        // Written once, on a fresh install, so a later update keeps the look the
        // user first saw instead of falling back with the package's age.
        seedFontFor(firstInstall, prefs.getString(KEY_FONT_FAMILY, null))?.let {
            prefs.edit().putString(KEY_FONT_FAMILY, it).apply()
        }
    }

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** Re-reads settings after a restore wrote the preferences directly. */
    fun refresh() { _revision.value++ }

    companion object {
        private const val PREFS_NAME = "messages_settings"

        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val THEME_AMOLED = "amoled"
        const val THEME_DYNAMIC = "dynamic"
        const val THEME_DYNAMIC_AMOLED = "dynamic_amoled"

        const val KEY_THEME = "theme_mode"
        const val KEY_CALENDAR = "calendar_system"
        const val KEY_NOTIFICATIONS = "notifications_enabled"
        const val KEY_SOUNDS = "message_sounds_enabled"
        const val KEY_DELIVERY_REPORTS = "delivery_reports_enabled"
        const val KEY_SIM_SUBSCRIPTION_ID = "sim_subscription_id"
        const val KEY_PINNED_ENABLED = "pinned_enabled"
        const val KEY_ARCHIVING_ENABLED = "archiving_enabled"
        const val KEY_SHOW_ARCHIVED_IN_MAIN = "show_archived_in_main"
        const val KEY_ARCHIVE_LOCK_ENABLED = "archive_lock_enabled"
        const val KEY_APP_ICON_CHOICE_ASKED = "app_icon_choice_asked"
        const val KEY_APP_ICON_CLASSIC = "app_icon_classic"
        const val KEY_ARCHIVE_INBOUND_CHOICE_ASKED = "archive_inbound_choice_asked"
        const val KEY_KEEP_ARCHIVED_ON_INBOUND = "keep_archived_on_inbound"
        const val KEY_SWIPE_ACTIONS_ENABLED = "swipe_actions_enabled"
        const val KEY_BLOCKING_ENABLED = "blocking_enabled"
        const val KEY_RETENTION_TRASH_DAYS = "retention_trash_days"
        const val KEY_RETENTION_SPAM_DAYS = "retention_spam_days"
        const val KEY_RETENTION_ENABLED = "retention_enabled"
        const val KEY_RETENTION_TRASH = "retention_trash"
        const val KEY_RETENTION_KEYWORD = "retention_keyword_messages"
        const val KEY_RETENTION_BLOCKED = "retention_blocked_senders"
        const val KEY_FORWARDING_ENABLED = "forwarding_enabled"
        const val KEY_UNREAD_AT_TOP_ENABLED = "unread_at_top_enabled"
        const val KEY_INBOX_CATEGORIES_ENABLED = "inbox_categories_enabled"
        const val KEY_SCHEDULED_MESSAGES_ENABLED = "scheduled_messages_enabled"
        const val KEY_PINCH_ZOOM = "pinch_zoom_enabled"
        const val KEY_NOTIF_CLEARED_PREFIX = "notif_cleared_"
        const val KEY_BUBBLE_OFF_PREFIX = "bubble_off_"
        const val KEY_DELAYED_SENDING_ENABLED = "delayed_sending_enabled"
        const val KEY_DELAY_SECONDS = "delay_seconds"
        const val KEY_HIGHLIGHT_LINKS = "highlight_links"
        const val KEY_HIDE_LINKS = "hide_links"
        const val KEY_PRIVACY_MODE = "privacy_mode"
        const val KEY_APP_LOCK = "app_lock_enabled"
        const val KEY_FIRST_IMPORT_DONE = "first_import_done"
        const val KEY_PARTICIPANTS_MIGRATED = "participants_migrated"
        const val KEY_ALPHANUMERIC_REPAIR_DONE = "alphanumeric_repair_done"
        const val KEY_FABRICATED_ADDRESS_REPAIR_DONE = "fabricated_address_repair_done"
        const val KEY_GROUP_THREAD_REPAIR_DONE = "group_thread_repair_done"
        const val KEY_MOJIBAKE_REPAIR_DONE = "mojibake_repair_done"
        const val KEY_EUC_KR_REPAIR_DONE = "euc_kr_repair_done"
        const val KEY_CJK_REPAIR_DONE = "cjk_repair_done"
        const val KEY_CP1252_REPAIR_DONE = "cp1252_repair_done"
        const val KEY_PROVIDER_MOJIBAKE_REPAIR_DONE = "provider_mojibake_repair_done"
        const val KEY_REACTION_NOTICE_REPAIR_DONE = "reaction_notice_repair_done"
        const val KEY_REACTION_NOTICE_REPAIR_V2_DONE = "reaction_notice_repair_v2_done"
        const val KEY_PHONE_REGION = "phone_region"
        const val KEY_SEND_SOUND = "send_sound_enabled"
        const val KEY_RECEIVE_SOUND = "receive_sound_enabled"
        const val KEY_NOTIF_ACTION_REPLY = "notif_action_reply"
        const val KEY_NOTIF_ACTION_MARK_READ = "notif_action_mark_read"
        const val KEY_NOTIF_ACTION_DELETE = "notif_action_delete"
        const val KEY_BUBBLE_BACK_CLOSES = "bubble_back_closes"
        const val KEY_SUGGESTED_REPLIES = "suggested_replies_enabled"
        const val KEY_SHOW_SIM_INDICATOR = "show_sim_indicator"
        const val KEY_EMOJI_BUTTON = "emoji_button_enabled"
        const val KEY_SPAM_SCORING_ENABLED = "spam_scoring_enabled"
        const val KEY_EMOJI_RECENTS = "emoji_recents"
        const val KEY_MMS_ENABLED = "mms_enabled"
        const val KEY_PERMANENT_DELETE = "permanent_delete_enabled"
        const val KEY_PERMANENT_DELETE_WARN = "permanent_delete_warn"
        const val KEY_REVERSE_SWIPE = "reverse_swipe_enabled"
        const val KEY_USE_NEW_UI = "use_new_ui"
        const val KEY_DRAFTS_ENABLED = "drafts_enabled"
        const val KEY_SWIPE_LEFT_ACTION = "swipe_left_action"
        const val KEY_SWIPE_RIGHT_ACTION = "swipe_right_action"
        const val KEY_LINK_WARNING = "link_open_warning_enabled"
        const val KEY_FONT_FAMILY = "font_family"
        const val FONT_SYSTEM = "system"

        /**
         * The font a new installation is seeded with, or null to leave whatever
         * is stored alone. Only a fresh install with no stored choice is
         * seeded: an update must not restyle the app under someone who never
         * touched the setting, and an explicit choice always wins.
         */
        internal fun seedFontFor(freshInstall: Boolean, storedFont: String?): String? =
            if (freshInstall && storedFont == null) FONT_DM_SANS else null

        const val FONT_DM_SANS = "dm_sans"
        const val FONT_INTER = "inter"
        const val FONT_FIGTREE = "figtree"
        const val FONT_POPPINS = "poppins"
        const val KEY_BLOCKED_KEYWORDS = "blocked_keywords"
        const val KEY_KEYWORD_ALLOWED_SENDERS = "keyword_allowed_senders"
        const val KEY_CHAT_ZOOM_PREFIX = "chat_zoom_"
        const val KEY_BACKUP_TREE_URI = "backup_tree_uri"
        const val KEY_PERIODIC_BACKUP = "periodic_backup_enabled"
        const val KEY_PERIODIC_BACKUP_INTERVAL = "periodic_backup_interval"
        const val KEY_LAST_BACKUP_AT = "last_backup_at"
        const val KEY_LAST_BACKUP_OK = "last_backup_ok"
        const val KEY_LAST_BACKUP_DETAIL = "last_backup_detail"
        const val KEY_A11Y_ENABLED = "a11y_enabled"
        const val KEY_A11Y_FONT_SCALE = "a11y_font_scale"
        const val KEY_A11Y_BOLD = "a11y_bold"
        const val KEY_A11Y_HIGH_CONTRAST = "a11y_high_contrast"
        const val KEY_A11Y_REDUCE_MOTION = "a11y_reduce_motion"
        const val KEY_A11Y_LARGE_TOUCH = "a11y_large_touch"
        const val A11Y_FONT_DEFAULT = 100
        const val A11Y_FONT_MIN = 85
        const val A11Y_FONT_MAX = 130
        const val DEFAULTS_NOTIFICATIONS = true
        const val DEFAULTS_SOUNDS = true
        const val DEFAULTS_DELIVERY = false
        const val DEFAULTS_SIM_SUBSCRIPTION_ID = -1
        const val DEFAULTS_EMOJI_BUTTON = false
        const val DEFAULTS_UNREAD_AT_TOP = false

        /** Per-conversation key holding that chat's zoom (#348). */
        fun chatZoomKey(conversationId: Long): String = "$KEY_CHAT_ZOOM_PREFIX$conversationId"

        /**
         * The calendar dates render in. Read straight from preferences rather
         * than through a store, because every timestamp on every screen asks
         * for it and a store re-reads the package manager on construction.
         * [CalendarSystem.resolve] makes the choice, so the setting, the
         * subtitle and Diagnostics cannot drift apart.
         */
        fun calendarSystemOf(context: Context, locale: Locale = Locale.getDefault()): CalendarSystem =
            CalendarSystem.resolve(storedCalendarOf(sharedPrefs(context)), locale)

        private fun sharedPrefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        private fun storedCalendarOf(prefs: SharedPreferences): String? =
            prefs.getString(KEY_CALENDAR, CalendarSystem.AUTO.storageValue)
    }

    var themeMode: String
        get() = prefs.getString(KEY_THEME, THEME_SYSTEM) ?: THEME_SYSTEM
        set(v) { prefs.edit().putString(KEY_THEME, v).apply(); _revision.value++ }

    /**
     * The calendar the user picked (#363), which may be [CalendarSystem.AUTO].
     * [calendarSystem] is what that choice actually renders as.
     */
    var calendarChoice: CalendarSystem
        get() = CalendarSystem.fromStorage(storedCalendarOf(prefs))
        set(v) { prefs.edit().putString(KEY_CALENDAR, v.storageValue).apply(); _revision.value++ }

    /** The calendar dates render in; never [CalendarSystem.AUTO]. */
    val calendarSystem: CalendarSystem
        get() = CalendarSystem.resolve(storedCalendarOf(prefs), Locale.getDefault())

    var notificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATIONS, DEFAULTS_NOTIFICATIONS)
        set(v) { prefs.edit().putBoolean(KEY_NOTIFICATIONS, v).apply(); _revision.value++ }

    var soundsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SOUNDS, DEFAULTS_SOUNDS)
        set(v) { prefs.edit().putBoolean(KEY_SOUNDS, v).apply(); _revision.value++ }

    var deliveryReportsEnabled: Boolean
        get() = prefs.getBoolean(KEY_DELIVERY_REPORTS, DEFAULTS_DELIVERY)
        set(v) { prefs.edit().putBoolean(KEY_DELIVERY_REPORTS, v).apply(); _revision.value++ }

    var simSubscriptionId: Int
        get() = prefs.getInt(KEY_SIM_SUBSCRIPTION_ID, DEFAULTS_SIM_SUBSCRIPTION_ID)
        set(v) { prefs.edit().putInt(KEY_SIM_SUBSCRIPTION_ID, v).apply(); _revision.value++ }

    var firstImportDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST_IMPORT_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_FIRST_IMPORT_DONE, v).apply(); _revision.value++ }

    var participantsMigrated: Boolean
        get() = prefs.getBoolean(KEY_PARTICIPANTS_MIGRATED, false)
        set(v) { prefs.edit().putBoolean(KEY_PARTICIPANTS_MIGRATED, v).apply() }

    var alphanumericRepairDone: Boolean
        get() = prefs.getBoolean(KEY_ALPHANUMERIC_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_ALPHANUMERIC_REPAIR_DONE, v).apply() }

    var fabricatedAddressRepairDone: Boolean
        get() = prefs.getBoolean(KEY_FABRICATED_ADDRESS_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_FABRICATED_ADDRESS_REPAIR_DONE, v).apply() }

    /**
     * One-shot: MMS imported before #448 are filed by sender, so a group's
     * messages sit in each member's private chat until they are re-filed.
     */
    var groupThreadRepairDone: Boolean
        get() = prefs.getBoolean(KEY_GROUP_THREAD_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_GROUP_THREAD_REPAIR_DONE, v).apply() }

    /**
     * One-shot: a body that arrived as UTF-8 read through Latin-1 (#652) is
     * already stored, so the rows filed before the fix have to be read again.
     */
    var mojibakeRepairDone: Boolean
        get() = prefs.getBoolean(KEY_MOJIBAKE_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_MOJIBAKE_REPAIR_DONE, v).apply() }

    /**
     * One-shot: a body that arrived as EUC-KR read through Latin-1 (#666) is
     * already stored, so the rows filed before that fix have to be read again.
     * Separate from [mojibakeRepairDone]: installs that ran the UTF-8 pass
     * still need this one.
     */
    var eucKrRepairDone: Boolean
        get() = prefs.getBoolean(KEY_EUC_KR_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_EUC_KR_REPAIR_DONE, v).apply() }

    /**
     * One-shot: a body that arrived as CJK bytes (Shift_JIS, GB2312, Big5)
     * read through Latin-1 is already stored. Separate from the flags above
     * for the same reason: each widening of the repair needs its own pass.
     */
    var cjkRepairDone: Boolean
        get() = prefs.getBoolean(KEY_CJK_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_CJK_REPAIR_DONE, v).apply() }

    /**
     * One-shot: a body that arrived as UTF-8 read through Windows-1252
     * (#670) is already stored, so rows filed before that fix have to be read
     * again. Separate from the flags above for the same reason.
     */
    var cp1252RepairDone: Boolean
        get() = prefs.getBoolean(KEY_CP1252_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_CP1252_REPAIR_DONE, v).apply() }

    /**
     * One-shot: the system provider's own copy of an MMS caption may still
     * carry the mojibake repaired only in this app's database (#696), so other
     * apps and backup tools keep reading the broken text until it is rewritten.
     */
    var providerMojibakeRepairDone: Boolean
        get() = prefs.getBoolean(KEY_PROVIDER_MOJIBAKE_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_PROVIDER_MOJIBAKE_REPAIR_DONE, v).apply() }

    /**
     * One-shot: reaction notices imported as bubbles before the provider path
     * parsed them (#711) are folded into their quoted message once.
     */
    var reactionNoticeRepairDone: Boolean
        get() = prefs.getBoolean(KEY_REACTION_NOTICE_REPAIR_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_REACTION_NOTICE_REPAIR_DONE, v).apply() }

    /**
     * One-shot follow-up for group MMS reaction notices already stored as
     * bubbles before MMS import parsed them (#711).
     */
    var reactionNoticeRepairV2Done: Boolean
        get() = prefs.getBoolean(KEY_REACTION_NOTICE_REPAIR_V2_DONE, false)
        set(v) { prefs.edit().putBoolean(KEY_REACTION_NOTICE_REPAIR_V2_DONE, v).apply() }

    var phoneRegion: String
        get() = prefs.getString(KEY_PHONE_REGION, "") ?: ""
        set(v) { prefs.edit().putString(KEY_PHONE_REGION, v).apply() }

    var pinnedEnabled: Boolean
        get() = prefs.getBoolean(KEY_PINNED_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_PINNED_ENABLED, v).apply(); _revision.value++ }

    var archivingEnabled: Boolean
        get() = prefs.getBoolean(KEY_ARCHIVING_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_ARCHIVING_ENABLED, v).apply(); _revision.value++ }

    var showArchivedInMain: Boolean
        get() = prefs.getBoolean(KEY_SHOW_ARCHIVED_IN_MAIN, false)
        set(v) { prefs.edit().putBoolean(KEY_SHOW_ARCHIVED_IN_MAIN, v).apply(); _revision.value++ }

    var archiveLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_ARCHIVE_LOCK_ENABLED, false)
        set(v) { prefs.edit().putBoolean(KEY_ARCHIVE_LOCK_ENABLED, v).apply(); _revision.value++ }

    val appIconChoiceAsked: Boolean
        get() = prefs.getBoolean(KEY_APP_ICON_CHOICE_ASKED, false)

    val appIconClassic: Boolean
        get() = prefs.getBoolean(KEY_APP_ICON_CLASSIC, false)

    fun saveAppIconChoice(classic: Boolean) {
        prefs.edit()
            .putBoolean(KEY_APP_ICON_CHOICE_ASKED, true)
            .putBoolean(KEY_APP_ICON_CLASSIC, classic)
            .apply()
        _revision.value++
    }

    var blockingEnabled: Boolean
        get() = prefs.getBoolean(KEY_BLOCKING_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_BLOCKING_ENABLED, v).apply(); _revision.value++ }

    var retentionTrashDays: Int
        get() = RetentionPolicy.normalizedDays(
            prefs.getInt(KEY_RETENTION_TRASH_DAYS, RetentionPolicy.DEFAULT_DAYS)
        )
        set(v) {
            prefs.edit().putInt(KEY_RETENTION_TRASH_DAYS, RetentionPolicy.normalizedDays(v)).apply()
            _revision.value++
        }

    /** Covers both Spam & Blocked buckets, which are one folder. */
    var retentionSpamDays: Int
        get() = RetentionPolicy.normalizedDays(
            prefs.getInt(KEY_RETENTION_SPAM_DAYS, RetentionPolicy.DEFAULT_DAYS)
        )
        set(v) {
            prefs.edit().putInt(KEY_RETENTION_SPAM_DAYS, RetentionPolicy.normalizedDays(v)).apply()
            _revision.value++
        }

    var retentionEnabled: Boolean
        get() = prefs.getBoolean(KEY_RETENTION_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_RETENTION_ENABLED, v).apply(); _revision.value++ }

    var retentionTrash: Boolean
        get() = prefs.getBoolean(KEY_RETENTION_TRASH, true)
        set(v) { prefs.edit().putBoolean(KEY_RETENTION_TRASH, v).apply(); _revision.value++ }

    var retentionKeywordMessages: Boolean
        get() = prefs.getBoolean(KEY_RETENTION_KEYWORD, true)
        set(v) { prefs.edit().putBoolean(KEY_RETENTION_KEYWORD, v).apply(); _revision.value++ }

    var retentionBlockedSenders: Boolean
        get() = prefs.getBoolean(KEY_RETENTION_BLOCKED, true)
        set(v) { prefs.edit().putBoolean(KEY_RETENTION_BLOCKED, v).apply(); _revision.value++ }

    var forwardingEnabled: Boolean
        get() = prefs.getBoolean(KEY_FORWARDING_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_FORWARDING_ENABLED, v).apply(); _revision.value++ }

    /**
     * Which settings/chat surface to render. Fresh installs start on the
     * redesigned screens; the pre-redesign views under `ui/legacy` stay
     * reachable through this switch. Both read the same store, so data stays in
     * sync either way.
     */
    var useNewUi: Boolean
        get() = prefs.getBoolean(KEY_USE_NEW_UI, true)
        set(v) { prefs.edit().putBoolean(KEY_USE_NEW_UI, v).apply(); _revision.value++ }

    /** Legacy chat surfaces still gate on this. */
    var draftsEnabled: Boolean
        get() = prefs.getBoolean(KEY_DRAFTS_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_DRAFTS_ENABLED, v).apply(); _revision.value++ }

    /**
     * The legacy master "swipe actions" switch.
     *
     * It is a view over the per-direction actions — the single source of truth —
     * so the legacy and the new settings cannot disagree. Off turns both
     * directions off; on restores the pre-per-direction pair, honouring the
     * legacy reverse setting.
     */
    var swipeActionsEnabled: Boolean
        get() = SwipeAction.anyEnabled(swipeLeftAction, swipeRightAction)
        set(v) {
            val (left, right) = SwipeAction.legacyPair(v, reverseSwipeEnabled)
            swipeLeftAction = left
            swipeRightAction = right
        }

    var reverseSwipeEnabled: Boolean
        get() = prefs.getBoolean(KEY_REVERSE_SWIPE, false)
        set(v) { prefs.edit().putBoolean(KEY_REVERSE_SWIPE, v).apply(); _revision.value++ }

    var unreadAtTopEnabled: Boolean
        get() = prefs.getBoolean(KEY_UNREAD_AT_TOP_ENABLED, DEFAULTS_UNREAD_AT_TOP)
        set(v) { prefs.edit().putBoolean(KEY_UNREAD_AT_TOP_ENABLED, v).apply(); _revision.value++ }

    /** Whether the main screen may offer its category tabs at all. */
    var inboxCategoriesEnabled: Boolean
        get() = prefs.getBoolean(KEY_INBOX_CATEGORIES_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_INBOX_CATEGORIES_ENABLED, v).apply(); _revision.value++ }

    /**
     * Whether pinching a chat scales its text (#348). On by default, and
     * off means the gesture is not installed at all, so a two-finger drag
     * scrolls like any other drag.
     */
    /**
     * The newest message timestamp the user has already dealt with for this
     * conversation: they either dismissed its notification or read it.
     *
     * A boot or an app update re-posts unread conversations so the launcher
     * badge survives, but without this it also resurrects notifications the user
     * swiped away — the #345 follow-up reported exactly that.
     */
    fun notifClearedUpTo(conversationId: Long): Long =
        prefs.getLong(KEY_NOTIF_CLEARED_PREFIX + conversationId, 0L)

    fun markNotifCleared(conversationId: Long, upTo: Long) {
        if (upTo <= notifClearedUpTo(conversationId)) return
        prefs.edit().putLong(KEY_NOTIF_CLEARED_PREFIX + conversationId, upTo).apply()
    }

    /** Whether this conversation's notifications may float as a bubble. */
    fun bubblesFor(conversationId: Long): Boolean =
        !prefs.getBoolean(KEY_BUBBLE_OFF_PREFIX + conversationId, false)

    fun setBubblesFor(conversationId: Long, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BUBBLE_OFF_PREFIX + conversationId, !enabled).apply()
        _revision.value++
    }

    var pinchZoomEnabled: Boolean
        get() = prefs.getBoolean(KEY_PINCH_ZOOM, true)
        set(v) { prefs.edit().putBoolean(KEY_PINCH_ZOOM, v).apply(); _revision.value++ }

    var scheduledMessagesEnabled: Boolean
        get() = prefs.getBoolean(KEY_SCHEDULED_MESSAGES_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_SCHEDULED_MESSAGES_ENABLED, v).apply(); _revision.value++ }

    var delayedSendingEnabled: Boolean
        get() = prefs.getBoolean(KEY_DELAYED_SENDING_ENABLED, false)
        set(v) { prefs.edit().putBoolean(KEY_DELAYED_SENDING_ENABLED, v).apply(); _revision.value++ }

    var highlightLinks: Boolean
        get() = prefs.getBoolean(KEY_HIGHLIGHT_LINKS, true)
        set(v) {
            val editor = prefs.edit().putBoolean(KEY_HIGHLIGHT_LINKS, v)
            if (!v) editor.putBoolean(KEY_LINK_WARNING, false)
            editor.apply()
            _revision.value++
        }

    var hideLinks: Boolean
        get() = prefs.getBoolean(KEY_HIDE_LINKS, false)
        set(v) {
            val editor = prefs.edit().putBoolean(KEY_HIDE_LINKS, v)
            if (v) {
                editor.putBoolean(KEY_HIGHLIGHT_LINKS, false)
                editor.putBoolean(KEY_LINK_WARNING, false)
            }
            editor.apply()
            _revision.value++
        }

    var privacyModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_PRIVACY_MODE, false)
        set(v) { prefs.edit().putBoolean(KEY_PRIVACY_MODE, v).apply(); _revision.value++ }

    var appLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK, false)
        set(v) { prefs.edit().putBoolean(KEY_APP_LOCK, v).apply(); _revision.value++ }

    var delaySeconds: Int
        get() = prefs.getInt(KEY_DELAY_SECONDS, 3)
        set(v) { prefs.edit().putInt(KEY_DELAY_SECONDS, v).apply(); _revision.value++ }

    var sendSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_SEND_SOUND, DEFAULTS_SOUNDS)
        set(v) { prefs.edit().putBoolean(KEY_SEND_SOUND, v).apply(); _revision.value++ }

    var receiveSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_RECEIVE_SOUND, DEFAULTS_SOUNDS)
        set(v) { prefs.edit().putBoolean(KEY_RECEIVE_SOUND, v).apply(); _revision.value++ }

    /** Which actions an incoming-message notification offers. All on by default. */
    var notifActionReply: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_ACTION_REPLY, true)
        set(v) { prefs.edit().putBoolean(KEY_NOTIF_ACTION_REPLY, v).apply(); _revision.value++ }

    var notifActionMarkRead: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_ACTION_MARK_READ, true)
        set(v) { prefs.edit().putBoolean(KEY_NOTIF_ACTION_MARK_READ, v).apply(); _revision.value++ }

    var notifActionDelete: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_ACTION_DELETE, true)
        set(v) { prefs.edit().putBoolean(KEY_NOTIF_ACTION_DELETE, v).apply(); _revision.value++ }

    /**
     * Whether Back closes a conversation bubble (#354 follow-up). Off by
     * default: Back inside a bubble returns to the conversation list and leaves
     * the bubble on screen, because closing the chat is what the bubble exists
     * to avoid. Turning it on restores the plain "Back dismisses it" behaviour.
     */
    var bubbleBackCloses: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE_BACK_CLOSES, false)
        set(v) { prefs.edit().putBoolean(KEY_BUBBLE_BACK_CLOSES, v).apply(); _revision.value++ }

    /**
     * One-tap replies above the composer and on the notification (#483). Off by
     * default: a wrong suggestion is worse than none, so the chips are opt-in
     * from Notifications settings, and off removes both places at once.
     */
    var suggestedRepliesEnabled: Boolean
        get() = prefs.getBoolean(KEY_SUGGESTED_REPLIES, false)
        set(v) { prefs.edit().putBoolean(KEY_SUGGESTED_REPLIES, v).apply(); _revision.value++ }

    var showSimIndicator: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SIM_INDICATOR, true)
        set(v) { prefs.edit().putBoolean(KEY_SHOW_SIM_INDICATOR, v).apply(); _revision.value++ }

    var emojiButtonEnabled: Boolean
        get() = prefs.getBoolean(KEY_EMOJI_BUTTON, DEFAULTS_EMOJI_BUTTON)
        set(v) { prefs.edit().putBoolean(KEY_EMOJI_BUTTON, v).apply(); _revision.value++ }

    /**
     * Whether first-time promo senders are filed in the Spam tab by the
     * heuristic scorer. On by default; off restores filing every business
     * sender under Transactions. Filing is a tab, never a block.
     */
    var spamScoringEnabled: Boolean
        get() = prefs.getBoolean(KEY_SPAM_SCORING_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_SPAM_SCORING_ENABLED, v).apply(); _revision.value++ }

    /** Recently used emoji, most recent first; encoded by [EmojiRecents]. */
    var emojiRecents: List<String>
        get() = EmojiRecents.decode(prefs.getString(KEY_EMOJI_RECENTS, null))
        set(v) {
            prefs.edit().putString(KEY_EMOJI_RECENTS, EmojiRecents.encode(v)).apply()
            _revision.value++
        }

    fun recordEmojiRecent(emoji: String) {
        emojiRecents = EmojiRecents.record(emojiRecents, emoji)
    }

    /**
     * Whether the app will send MMS at all.
     *
     * Turning it off leaves text messaging untouched: the composer loses its
     * attach button, its tray and the microphone (a voice note is an MMS
     * attachment). Turning it off turns the emoji setting on so the button
     * fills the empty slot; the user can switch the emoji button off again and
     * the composer will keep it off. Incoming MMS is still received — a
     * picture someone sends is not something the setting should throw away.
     */
    var mmsEnabled: Boolean
        get() = prefs.getBoolean(KEY_MMS_ENABLED, true)
        set(v) { prefs.edit().putBoolean(KEY_MMS_ENABLED, v).apply(); _revision.value++ }

    var permanentDeleteEnabled: Boolean
        get() = prefs.getBoolean(KEY_PERMANENT_DELETE, false)
        set(v) { prefs.edit().putBoolean(KEY_PERMANENT_DELETE, v).apply(); _revision.value++ }

    var permanentDeleteWarn: Boolean
        get() = prefs.getBoolean(KEY_PERMANENT_DELETE_WARN, true)
        set(v) { prefs.edit().putBoolean(KEY_PERMANENT_DELETE_WARN, v).apply(); _revision.value++ }

    val archiveInboundChoiceAsked: Boolean
        get() = prefs.getBoolean(KEY_ARCHIVE_INBOUND_CHOICE_ASKED, false)

    val keepArchivedOnInbound: Boolean
        get() = prefs.getBoolean(KEY_KEEP_ARCHIVED_ON_INBOUND, false)

    fun saveArchiveInboundChoice(keepArchived: Boolean) {
        prefs.edit()
            .putBoolean(KEY_ARCHIVE_INBOUND_CHOICE_ASKED, true)
            .putBoolean(KEY_KEEP_ARCHIVED_ON_INBOUND, keepArchived)
            .apply()
        _revision.value++
    }

    /**
     * Left/right swipe actions. The first read on an install that predates these
     * keys derives them from `swipe_actions_enabled` + `reverse_swipe_enabled`,
     * so upgrading users keep the behaviour they had.
     */
    var swipeLeftAction: SwipeAction
        get() = prefs.getInt(KEY_SWIPE_LEFT_ACTION, -1).takeIf { it >= 0 }?.let(SwipeAction::fromStorage)
            ?: migrateSwipeActions().first
        set(v) { prefs.edit().putInt(KEY_SWIPE_LEFT_ACTION, v.storageValue).apply(); _revision.value++ }

    var swipeRightAction: SwipeAction
        get() = prefs.getInt(KEY_SWIPE_RIGHT_ACTION, -1).takeIf { it >= 0 }?.let(SwipeAction::fromStorage)
            ?: migrateSwipeActions().second
        set(v) { prefs.edit().putInt(KEY_SWIPE_RIGHT_ACTION, v.storageValue).apply(); _revision.value++ }

    /** Writes the derived pair once, then the getters read the new keys. */
    private fun migrateSwipeActions(): Pair<SwipeAction, SwipeAction> {
        val (left, right) = SwipeAction.legacyPair(
            enabled = prefs.getBoolean(KEY_SWIPE_ACTIONS_ENABLED, true),
            reverse = prefs.getBoolean(KEY_REVERSE_SWIPE, false)
        )
        prefs.edit()
            .putInt(KEY_SWIPE_LEFT_ACTION, left.storageValue)
            .putInt(KEY_SWIPE_RIGHT_ACTION, right.storageValue)
            .apply()
        return left to right
    }

    var linkOpenWarningEnabled: Boolean
        get() = prefs.getBoolean(KEY_LINK_WARNING, true)
        set(v) {
            val enabled = v && highlightLinks && !hideLinks
            prefs.edit().putBoolean(KEY_LINK_WARNING, enabled).apply()
            _revision.value++
        }

    var fontFamily: String
        get() = prefs.getString(KEY_FONT_FAMILY, FONT_SYSTEM) ?: FONT_SYSTEM
        set(v) { prefs.edit().putString(KEY_FONT_FAMILY, v).apply(); _revision.value++ }

    var blockedKeywords: Set<String>
        get() = prefs.getStringSet(KEY_BLOCKED_KEYWORDS, emptySet()) ?: emptySet()
        set(v) { prefs.edit().putStringSet(KEY_BLOCKED_KEYWORDS, v).apply(); _revision.value++ }

    /** Senders exempt from keyword blocking (Spam & blocked → Allow sender). */
    var keywordAllowedSenders: Set<String>
        get() = prefs.getStringSet(KEY_KEYWORD_ALLOWED_SENDERS, emptySet()) ?: emptySet()
        set(v) { prefs.edit().putStringSet(KEY_KEYWORD_ALLOWED_SENDERS, v).apply(); _revision.value++ }

    fun isKeywordSenderAllowed(address: String): Boolean =
        KeywordFilter.isSenderAllowed(keywordAllowedSenders, address)

    fun allowKeywordSender(address: String) {
        if (address.isBlank()) return
        val canonical = AddressIdentity.canonical(address, PhoneNumberUtils.region())
        if (isKeywordSenderAllowed(canonical)) return
        keywordAllowedSenders = keywordAllowedSenders + canonical
    }

    fun removeKeywordSender(address: String) {
        keywordAllowedSenders = keywordAllowedSenders.filterNot {
            AddressIdentity.samePerson(it, address)
        }.toSet()
    }

    /** Master switch for accessibility mode; when off every a11y option is ignored. */
    var a11yEnabled: Boolean
        get() = prefs.getBoolean(KEY_A11Y_ENABLED, false)
        set(v) { prefs.edit().putBoolean(KEY_A11Y_ENABLED, v).apply(); _revision.value++ }

    /** App-level text scale as a percentage applied on top of the system font scale. */
    var a11yFontScalePercent: Int
        get() = prefs.getInt(KEY_A11Y_FONT_SCALE, A11Y_FONT_DEFAULT)
        set(v) {
            prefs.edit().putInt(KEY_A11Y_FONT_SCALE, v.coerceIn(A11Y_FONT_MIN, A11Y_FONT_MAX)).apply()
            _revision.value++
        }

    var a11yBold: Boolean
        get() = prefs.getBoolean(KEY_A11Y_BOLD, false)
        set(v) { prefs.edit().putBoolean(KEY_A11Y_BOLD, v).apply(); _revision.value++ }

    var a11yHighContrast: Boolean
        get() = prefs.getBoolean(KEY_A11Y_HIGH_CONTRAST, false)
        set(v) { prefs.edit().putBoolean(KEY_A11Y_HIGH_CONTRAST, v).apply(); _revision.value++ }

    var a11yReduceMotion: Boolean
        get() = prefs.getBoolean(KEY_A11Y_REDUCE_MOTION, false)
        set(v) { prefs.edit().putBoolean(KEY_A11Y_REDUCE_MOTION, v).apply(); _revision.value++ }

    var a11yLargeTouch: Boolean
        get() = prefs.getBoolean(KEY_A11Y_LARGE_TOUCH, false)
        set(v) { prefs.edit().putBoolean(KEY_A11Y_LARGE_TOUCH, v).apply(); _revision.value++ }

    /** Persisted SAF tree URI for backups; empty means the default Documents/Messages. */
    var backupTreeUri: String
        get() = prefs.getString(KEY_BACKUP_TREE_URI, "") ?: ""
        set(v) { prefs.edit().putString(KEY_BACKUP_TREE_URI, v).apply(); _revision.value++ }

    /** Automatic backup on a schedule (issue #290). Off until the user opts in. */
    var periodicBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_PERIODIC_BACKUP, false)
        set(v) { prefs.edit().putBoolean(KEY_PERIODIC_BACKUP, v).apply(); _revision.value++ }

    /** [PeriodicBackupScheduler.INTERVAL_DAILY] or `weekly`. */
    var periodicBackupInterval: String
        get() = prefs.getString(KEY_PERIODIC_BACKUP_INTERVAL, PeriodicBackupScheduler.DEFAULT_INTERVAL)
            ?: PeriodicBackupScheduler.DEFAULT_INTERVAL
        set(v) { prefs.edit().putString(KEY_PERIODIC_BACKUP_INTERVAL, v).apply(); _revision.value++ }

    /** Last completed automatic backup attempt, in epoch millis; 0 if none. */
    var lastBackupAt: Long
        get() = prefs.getLong(KEY_LAST_BACKUP_AT, 0L)
        set(v) { prefs.edit().putLong(KEY_LAST_BACKUP_AT, v).apply(); _revision.value++ }

    /** Whether the last automatic backup attempt succeeded. */
    var lastBackupOk: Boolean
        get() = prefs.getBoolean(KEY_LAST_BACKUP_OK, true)
        set(v) { prefs.edit().putBoolean(KEY_LAST_BACKUP_OK, v).apply(); _revision.value++ }

    /** Outcome detail of the last automatic backup, for diagnostics. */
    var lastBackupDetail: String
        get() = prefs.getString(KEY_LAST_BACKUP_DETAIL, "") ?: ""
        set(v) { prefs.edit().putString(KEY_LAST_BACKUP_DETAIL, v).apply(); _revision.value++ }

    /** The zoom the chat with [conversationId] was last left at (#348), so a
     *  pinch survives leaving the chat and an app restart. */
    fun chatZoomFor(conversationId: Long): Float =
        prefs.getFloat(chatZoomKey(conversationId), 1f)

    fun setChatZoomFor(conversationId: Long, zoom: Float) {
        prefs.edit().putFloat(chatZoomKey(conversationId), zoom).apply()
    }

    /** True when [body] contains any blocked keyword (case-insensitive). */
    fun isKeywordBlocked(body: String): Boolean = KeywordFilter.isBlocked(body, blockedKeywords)
}
