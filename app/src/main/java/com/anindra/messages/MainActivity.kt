package com.anindra.messages

import android.app.Activity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.app.Application
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.app.role.RoleManager
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.app.NotificationManagerCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anindra.messages.data.AddressIdentity
import com.anindra.messages.data.Conversation
import com.anindra.messages.ui.theme.Motion
import com.anindra.messages.ui.theme.motionTween
import com.anindra.messages.R
import androidx.compose.ui.res.stringResource
import com.anindra.messages.data.BlockedMessage
import com.anindra.messages.data.DownloadsStore
import com.anindra.messages.data.MmsSupport
import com.anindra.messages.data.TrashedMessage
import com.anindra.messages.data.Message
import com.anindra.messages.data.MessageSearchFilters
import com.anindra.messages.data.Repository
import com.anindra.messages.sms.NotificationHelper
import com.anindra.messages.data.ForwardPlan
import com.anindra.messages.sms.SmsSender
import com.anindra.messages.share.ShareText
import com.anindra.messages.ui.ChatScreen
import com.anindra.messages.ui.ConversationsScreen
import com.anindra.messages.ui.AddPeopleScreen
import com.anindra.messages.ui.ContactDetailsScreen
import com.anindra.messages.ui.NotificationSettingsScreen
import com.anindra.messages.ui.AutoDeleteSettingsScreen
import com.anindra.messages.ui.LinkSettingsScreen
import com.anindra.messages.ui.InboxSettingsScreen
import com.anindra.messages.ui.LocalSettingsJump
import com.anindra.messages.ui.SettingsJump
import com.anindra.messages.ui.InboxCategoryRulesScreen
import com.anindra.messages.ui.ScheduledMessagesScreen
import com.anindra.messages.ui.NewChatScreen
import com.anindra.messages.ui.GroupNameScreen
import com.anindra.messages.ui.NewGroupScreen
import com.anindra.messages.ui.AboutScreen
import com.anindra.messages.ui.SettingsScreen
import com.anindra.messages.ui.AdvancedSettingsScreen
import com.anindra.messages.ui.AccessibilityScreen
import com.anindra.messages.ui.MmsSupportScreen
import com.anindra.messages.ui.SpamBlockedScreen
import com.anindra.messages.ui.TrashScreen
import com.anindra.messages.ui.TransferLogScreen
import com.anindra.messages.ui.isPhoneNumber
import com.anindra.messages.ui.theme.A11yOptions
import com.anindra.messages.ui.theme.a11yOptions
import com.anindra.messages.ui.theme.MessagesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineExceptionHandler
import com.anindra.messages.crash.CrashReportFormatter
import com.anindra.messages.crash.CrashReporter
import com.anindra.messages.crash.CrashReportStore
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** How long a Contacts change waits before the picker's list is re-read. */
private const val CONTACT_RELOAD_DEBOUNCE_MS = 500L

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo: Repository = (app as MessagesApplication).repository
    val settings = repo.settings

    /** Turning MMS off leaves the plus slot empty, so the emoji button fills it. */
    fun setMmsEnabled(enabled: Boolean) {
        settings.mmsEnabled = enabled
        if (!enabled) settings.emojiButtonEnabled = true
    }
    // A throw escaping a fire-and-forget launch on a bare SupervisorJob reaches
    // the default uncaught handler and kills the process. Record it as a crash
    // report instead, so a failed background write never closes the app. (#281)
    private val scope = CoroutineScope(
        SupervisorJob() +
            CoroutineExceptionHandler { _, throwable ->
                runCatching {
                    CrashReportStore.save(
                        getApplication(),
                        CrashReportFormatter.format(
                            throwable,
                            CrashReporter.deviceInfo(),
                            CrashReporter.appInfo(getApplication()),
                            System.currentTimeMillis()
                        ),
                        System.currentTimeMillis()
                    )
                }
            } +
            Dispatchers.Main
    )

    override fun onCleared() {
        ui.removeCallbacks(contactsReload)
        contactsObserver?.let {
            runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(it) }
        }
        contactsObserver = null
        super.onCleared()
        scope.cancel()
    }

    val contacts = kotlinx.coroutines.flow.MutableStateFlow<List<com.anindra.messages.ui.Contact>>(emptyList())

    val pendingCrashReports =
        androidx.compose.runtime.mutableStateOf<List<java.io.File>>(emptyList())

    val showArchiveInboundChoice = androidx.compose.runtime.mutableStateOf(false)
    val showAppIconChoice = androidx.compose.runtime.mutableStateOf(!settings.appIconChoiceAsked)

    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var contactsObserver: android.database.ContentObserver? = null
    private val contactsReload = Runnable { loadContacts() }

    init {
        loadContacts()
        observeContacts()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            pendingCrashReports.value =
                com.anindra.messages.crash.CrashReporter.pending(app.applicationContext)
        }
    }

    /**
     * Re-reads Contacts when the provider says it changed.
     *
     * The list is otherwise the snapshot taken at launch, and this ViewModel
     * outlives every screen because the chat is a route inside this activity.
     * A contact deleted during the session therefore stayed in New chat and in
     * the Forward picker — reported as "cannot be deleted" — until the process
     * died, while an added one never appeared at all. (#405)
     */
    private fun observeContacts() {
        val resolver = getApplication<Application>().contentResolver
        val observer = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                // One edit reaches this as several changes (the raw contact, then
                // each data row), and each read is a full provider query.
                ui.removeCallbacks(contactsReload)
                ui.postDelayed(contactsReload, CONTACT_RELOAD_DEBOUNCE_MS)
            }
        }
        runCatching {
            resolver.registerContentObserver(
                android.provider.ContactsContract.Contacts.CONTENT_URI, true, observer
            )
            resolver.registerContentObserver(
                android.provider.ContactsContract.Data.CONTENT_URI, true, observer
            )
        }.onFailure {
            return
        }
        contactsObserver = observer
    }

    /** Reads Contacts again after the permission dialog answers. */
    fun reloadContacts() = loadContacts()

    private fun loadContacts() {
        val ctx = getApplication<Application>()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val roster = readContacts(ctx)
            // Every screen collecting this flow recomposes on a new instance, so
            // an unchanged roster is not re-published.
            if (roster != contacts.value) contacts.value = roster
        }
    }

    private fun readContacts(ctx: android.content.Context): List<com.anindra.messages.ui.Contact> {
        val rows = mutableListOf<com.anindra.messages.ui.ContactRow>()
        val enterpriseBase = android.provider.ContactsContract.Directory.ENTERPRISE_DEFAULT

        fun load(uri: android.net.Uri, withContactId: Boolean) {
            val projection = if (withContactId) arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                "contact_id"
            ) else arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            ctx.contentResolver.query(
                uri,
                projection,
                null, null,
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val work = withContactId && c.getLong(2) >= enterpriseBase
                    rows += com.anindra.messages.ui.ContactRow(c.getString(0), c.getString(1), work)
                }
            }
        }

        try {
            load(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI, false)
        } catch (_: Throwable) {
        }

        try {
            // The enterprise URI returns only work-profile contacts, so it is
            // loaded *in addition to* the personal profile. Loading it alone
            // — as this did — dropped every personal contact on API 34+,
            // leaving the picker showing work contacts, or nothing at all.
            // Referencing it below API 34 throws NoSuchFieldError (an Error,
            // not an Exception), hence the SDK guard. (#209)
            if (com.anindra.messages.data.EnterpriseContacts.isSupported(Build.VERSION.SDK_INT)) {
                load(com.anindra.messages.data.EnterpriseContacts.phoneUri(), true)
            }
        } catch (_: Throwable) {
        }
        return com.anindra.messages.ui.ContactRoster.merge(rows)
    }

    val conversations: Flow<List<Conversation>> = repo.conversations()

    /** Saved chats read before the first composition, so a cold relaunch shows the list immediately. */
    val cachedConversations: List<Conversation> get() = repo.cachedConversations()

    /**
     * The inbox tabs are a gesture, not furniture: the chip row is hidden until
     * the user pulls the list down, and the state lives here rather than in the
     * settings file, so it survives moving between chats and settings and is
     * gone after a restart.
     */
    var inboxCategoriesRevealed by mutableStateOf(false)

    /** Which tab the inbox is showing; null is "All". Session state, like the
     *  reveal above. */
    var inboxCategory: com.anindra.messages.data.InboxCategory? by mutableStateOf(null)

    /**
     * Gives every thread without a tab one, and stores it. Called as the list
     * arrives, so a conversation is classified once — on arrival — and a reply
     * to it later cannot move it to a different tab.
     */
    fun classifyInboxCategories(list: List<Conversation>) {
        val pending = list.filter { it.category.isBlank() && it.address.isNotBlank() }
        if (pending.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val rules = repo.categoryRulesBlocking()
            // A sender with an already-categorised thread is not first-time;
            // a brand-new sender's first thread is scored for spam filing.
            val categorisedAddresses = list.filter { it.category.isNotBlank() }
                .map { it.address }.toSet()
            val assignments = pending.associate { convo ->
                convo.id to com.anindra.messages.data.InboxCategoryRules.classify(
                    address = convo.address,
                    body = convo.snippet,
                    hasOtpCode = com.anindra.messages.ui.OtpDetector
                        .findRanges(convo.snippet).isNotEmpty(),
                    // The name fallback is the address itself, so a name that
                    // differs is a saved contact or a group title.
                    savedContact = convo.name.isNotBlank() && convo.name != convo.address,
                    rules = rules,
                    firstTimeSender = convo.address !in categorisedAddresses,
                    spamScoringEnabled = settings.spamScoringEnabled
                ).key
            }
            repo.setConversationCategories(assignments)
        }
    }

    /**
     * The user's filing rules, for the settings screen.
     *
     * Null until the table has been read once: the page used to seed itself with
     * an empty list, so every tab claimed "no rules yet" for as long as the
     * query took, and a rule the user had just written looked lost. Kept eager
     * so coming back to the page shows the last answer at once.
     */
    val categoryRules: StateFlow<List<com.anindra.messages.data.CategoryRule>?> =
        repo.categoryRules()
            .map<List<com.anindra.messages.data.CategoryRule>, List<com.anindra.messages.data.CategoryRule>?> { it }
            .stateIn(scope, SharingStarted.Eagerly, null)

    fun addCategoryRule(
        kind: com.anindra.messages.data.RuleKind,
        pattern: String,
        category: com.anindra.messages.data.InboxCategory
    ) {
        scope.launch(Dispatchers.IO) { repo.addCategoryRule(kind, pattern, category) }
    }

    fun deleteCategoryRule(id: Long) {
        scope.launch(Dispatchers.IO) { repo.deleteCategoryRule(id) }
    }

    /** Emits true after the first system-SMS import of this process completes. */
    val initialSyncDone = repo.initialSyncDone

    /** Null = idle; 0..1 = fraction of pending system SMS imported. */
    val initialSyncProgress = repo.initialSyncProgress

    /** True once this process fully showed the list; suppresses skeleton flash on back-nav. */
    var hasLoadedOnce: Boolean = false

    // Observable theme state; SettingsScreen updates it via setTheme()
    var themeMode: String
        get() = _themeState.value
        set(value) { settings.themeMode = value; _themeState.value = value }

    fun setTheme(mode: String) { themeMode = mode }

    /** Script hook (--ef chat_zoom 1.8): the zoom a chat opens at. 0 means "no
     *  override", so ordinary launches keep the user's setting. A real pinch is
     *  two-finger touch, which adb cannot inject. */
    var debugChatZoom: Float = 0f

    private val _themeState = androidx.compose.runtime.mutableStateOf(settings.themeMode)

    var fontFamily: String
        get() = _fontState.value
        set(value) { settings.fontFamily = value; _fontState.value = value }

    private val _fontState = androidx.compose.runtime.mutableStateOf(settings.fontFamily)

    // Observable accessibility-mode state; AccessibilityScreen updates it.
    val a11y: A11yOptions get() = _a11yState.value

    private val _a11yState = androidx.compose.runtime.mutableStateOf(readA11y())

    private fun readA11y() = settings.a11yOptions()

    private fun refreshA11y() { _a11yState.value = readA11y() }

    var a11yEnabled: Boolean
        get() = _a11yState.value.enabled
        set(value) { settings.a11yEnabled = value; refreshA11y() }

    var a11yFontScalePercent: Int
        get() = _a11yState.value.fontScalePercent
        set(value) { settings.a11yFontScalePercent = value; refreshA11y() }

    var a11yBold: Boolean
        get() = _a11yState.value.bold
        set(value) { settings.a11yBold = value; refreshA11y() }

    var a11yHighContrast: Boolean
        get() = _a11yState.value.highContrast
        set(value) { settings.a11yHighContrast = value; refreshA11y() }

    var a11yReduceMotion: Boolean
        get() = _a11yState.value.reduceMotion
        set(value) { settings.a11yReduceMotion = value; refreshA11y() }

    var a11yLargeTouch: Boolean
        get() = _a11yState.value.largeTouchTargets
        set(value) { settings.a11yLargeTouch = value; refreshA11y() }

    fun addBlockedKeyword(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        settings.blockedKeywords = settings.blockedKeywords + kw
    }

    fun removeBlockedKeyword(keyword: String) {
        settings.blockedKeywords = settings.blockedKeywords - keyword
    }

    fun allowKeywordSender(address: String) {
        settings.allowKeywordSender(address)
    }

    fun removeKeywordSender(address: String) {
        settings.removeKeywordSender(address)
    }

    fun messages(conversationId: Long, limit: Int = Int.MAX_VALUE, offset: Int = 0): Flow<List<Message>> =
        repo.messages(conversationId, limit, offset)

    fun conversationAttachments(conversationId: Long) =
        repo.conversationAttachments(conversationId)

    fun messageCount(conversationId: Long): Int = repo.messageCount(conversationId)

    /** Rows a search-result jump must load to bring [messageId] into the window. */
    suspend fun messageCountNewerThan(conversationId: Long, messageId: Long): Int =
        repo.messageCountNewerThan(conversationId, messageId)

    fun messageCountFlow(conversationId: Long): Flow<Int> = repo.messageCountFlow(conversationId)

    /** Conversations with a hit anywhere in their history, for the home search. */
    fun conversationIdsMatchingMessage(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters? = null
    ): Flow<Set<Long>> =
        repo.conversationIdsMatchingMessage(query, hideLinks, filters)

    /** Per conversation, the newest matching message for the home search row. */
    fun conversationMessageMatches(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters? = null
    ): Flow<Map<Long, com.anindra.messages.data.ConversationSearchMatch?>> =
        repo.conversationMessageMatches(query, hideLinks, filters)

    /** Ids of this conversation's messages a chat search can reach, oldest first. */
    fun messageIdsMatching(conversationId: Long, query: String, hideLinks: Boolean): Flow<List<Long>> =
        repo.messageIdsMatching(conversationId, query, hideLinks)

    fun syncFromSystem() = repo.syncFromSystem()

    fun requeryFromSystem() = repo.requeryFromSystem()

    fun conversationById(id: Long): Flow<Conversation?> =
        repo.conversationByIdFlow(id)

    /** The already-read copy of a conversation, for a header's first frame. */
    fun cachedConversation(id: Long): Conversation? = repo.cachedConversation(id)

    fun markRead(id: Long) = scope.launch { repo.markReadSuspend(id) }

    fun setViewedConversation(id: Long) { repo.viewedConversationId = id }

    fun markUnread(id: Long) = scope.launch { repo.setReadSuspend(id, read = false) }

    /** Restores a read state exactly, which is what an undo needs. */
    fun setRead(id: Long, read: Boolean) = scope.launch { repo.setReadSuspend(id, read) }

    /** Clears unread state, returning how many messages were unread. */
    suspend fun consumeUnread(id: Long): Int = withContext(Dispatchers.IO) {
        val n = repo.conversationByIdSuspend(id)?.unreadCount ?: 0
        if (n > 0) repo.markReadSuspend(id)
        n
    }

    fun deleteConversation(id: Long) = scope.launch {
        if (settings.permanentDeleteEnabled) {
            repo.deleteConversationSuspend(id)
            com.anindra.messages.sms.NotificationHelper.deleteConversationChannels(
                getApplication(), id
            )
        } else {
            repo.trashConversationSuspend(id)
        }
    }

    fun restoreFromTrash(id: Long) = scope.launch { repo.restoreFromTrashSuspend(id) }

    fun deleteForever(id: Long) = scope.launch {
        repo.deleteConversationSuspend(id)
        com.anindra.messages.sms.NotificationHelper.deleteConversationChannels(getApplication(), id)
    }

    fun emptyTrash() = scope.launch {
        repo.emptyTrashSuspend()
        com.anindra.messages.sms.NotificationHelper.pruneConversationChannels(getApplication())
    }

    fun trashedConversations(): Flow<List<Conversation>> = repo.trashedConversations()

    fun trashedMessages(): Flow<List<TrashedMessage>> = repo.trashedMessages()

    fun deleteMessageForever(messageId: Long) =
        scope.launch { repo.deleteMessageForeverSuspend(messageId) }

    fun emptyMessageTrash() = scope.launch { repo.emptyMessageTrashSuspend() }

    fun blockedMessages(): Flow<List<BlockedMessage>> = repo.blockedMessages()

    fun deleteBlockedMessage(messageId: Long) {
        scope.launch(Dispatchers.IO) { repo.deleteBlockedMessage(messageId) }
    }

    fun restoreBlockedMessage(
        conversationId: Long,
        body: String,
        timestamp: Long,
        blockedReason: String
    ) = scope.launch(Dispatchers.IO) {
        repo.restoreBlockedMessage(conversationId, body, timestamp, blockedReason)
    }

    fun deleteBlockedConversation(conversationId: Long, address: String) =
        scope.launch(Dispatchers.IO) { repo.deleteBlockedConversation(conversationId, address) }

    fun deleteAllBlockedMessages() = scope.launch(Dispatchers.IO) { repo.deleteAllBlockedMessages() }

    fun returnBlockedMessageToChat(messageId: Long) =
        scope.launch(Dispatchers.IO) { repo.returnBlockedMessageToChat(messageId) }

    fun restoreBlockedMessageAndAllowSender(messageId: Long, address: String) =
        scope.launch(Dispatchers.IO) {
            settings.allowKeywordSender(address)
            repo.returnBlockedMessageToChat(messageId)
        }

    fun unblockAllNumbers() = scope.launch(Dispatchers.IO) { repo.unblockAllNumbers() }

    fun setArchived(id: Long, archived: Boolean) =
        scope.launch { repo.setArchivedSuspend(id, archived) }

    fun setLocked(messageId: Long, locked: Boolean) =
        scope.launch { repo.setLockedSuspend(messageId, locked) }

    /** Bookmarks or clears messages from the chat's selection toolbar (#394). */
    fun setStarred(messageIds: List<Long>, starred: Boolean) =
        scope.launch { repo.setStarred(messageIds, starred) }

    /** The Starred scope of the home search (#394). */
    fun starredMessages(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters? = null,
        includeArchived: Boolean = true
    ) = repo.starredMessages(query, hideLinks, filters, includeArchived)

    fun deleteMessage(messageId: Long) =
        scope.launch { repo.deleteMessageSuspend(messageId) }

    fun restoreMessage(messageId: Long) =
        scope.launch { repo.restoreMessageSuspend(messageId) }

    fun markAllRead() {
        val ctx = getApplication<android.app.Application>()
        scope.launch {
            repo.markAllReadSuspend()
            // Marking read used to leave the shade untouched, so the
            // notifications for those very messages stayed up (#345 follow-up).
            com.anindra.messages.sms.NotificationHelper.cancelAll(ctx)
        }
    }

    /** Applies FLAG_SECURE immediately so privacy mode toggles without restart. */
    fun setPrivacyMode(activity: Activity, enabled: Boolean) {
        settings.privacyModeEnabled = enabled
        val window = activity.window
        if (enabled) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun setReactions(messageId: Long, reactions: Map<String, Int>) =
        scope.launch { repo.setReactionsSuspend(messageId, reactions) }

    /**
     * The SMS fallback for a local reaction (issue #188). SMS has no reaction
     * field, so the other side only ever sees readable text; it is sent with no
     * stored row so it never shows up as a bubble in this chat.
     */
    fun sendReactionFallback(conversationId: Long, body: String) {
        scope.launch {
            val convo = repo.conversationByIdSuspend(conversationId) ?: return@launch
            if (!isPhoneNumber(convo.address)) return@launch
            // The fallback is a real SMS: never send it to a blocked number or
            // an address that cannot receive replies.
            val recipients = repo.conversationRecipients(conversationId)
                .filter { isPhoneNumber(it) && !isNumberBlocked(it) }
                .ifEmpty {
                    convo.address.takeIf { isPhoneNumber(it) && !isNumberBlocked(it) }
                        ?.let { listOf(it) }
                        ?: emptyList()
                }
            if (recipients.isEmpty()) return@launch
            val subId = settings.simSubscriptionId
            // Attempt every recipient: `any` short-circuits on the first
            // success, so in a group only one person ever got the tapback SMS.
            val results = withContext(Dispatchers.IO) {
                recipients.map { address ->
                    runCatching { SmsSender.sendRaw(getApplication(), address, body, subId) }
                        .getOrElse { false }
                }
            }
            val sent = results.any { it }
            if (!sent) {
                Toast.makeText(
                    getApplication(),
                    getApplication<Application>().getString(R.string.chat_reaction_fallback_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /** Everyone a conversation goes to, primary recipient first. */
    suspend fun conversationRecipients(conversationId: Long): List<String> =
        repo.conversationRecipients(conversationId)

    suspend fun isGroup(conversationId: Long): Boolean = repo.isGroup(conversationId)

    /**
     * Bumped whenever a conversation's membership changes, so screens showing
     * the participant list reload instead of keeping a stale count.
     */
    val membershipRevision = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * Adds people to a conversation, turning it into a group. [onDone] runs once
     * the write has landed, so the caller can navigate to the new group.
     */
    fun addParticipants(
        conversationId: Long,
        addresses: List<String>,
        onDone: () -> Unit = {}
    ) = scope.launch {
        repo.addParticipants(conversationId, addresses)
        membershipRevision.value++
        onDone()
    }

    /** Removes one person. The last remaining recipient cannot be removed. */
    fun removeParticipant(conversationId: Long, address: String) =
        scope.launch {
            repo.removeParticipant(conversationId, address)
            membershipRevision.value++
        }

    /** Contacts name for an address, or null when it is not in Contacts. */
    fun contactNameFor(address: String): String? = repo.contactNameFor(address)

    /** Fills the avatar cache for the list in one Contacts pass. */
    fun refreshContactPhotos(addresses: List<String>) = repo.refreshContactPhotos(addresses)

    /** A group's own name, or blank for a 1:1 conversation. */
    fun conversationGroupTitle(conversationId: Long): String =
        repo.groupTitleBlocking(conversationId)

    /** The picture this group chose, or blank for the generated avatar. */
    fun conversationGroupAvatar(conversationId: Long): String =
        repo.groupAvatarBlocking(conversationId)

    /**
     * Sets (or replaces) a group's picture. The picked URI is copied into the
     * app's files first: a picker grant does not outlive the process, so a URI
     * stored as-is would render once and then go blank.
     */
    fun setGroupAvatar(conversationId: Long, source: android.net.Uri) = scope.launch {
        val previous = repo.groupAvatarBlocking(conversationId)
        val saved = com.anindra.messages.data.GroupAvatarStore.save(
            getApplication(), conversationId, source
        ) ?: return@launch
        repo.setGroupAvatar(conversationId, saved)
        if (previous.isNotBlank() && previous != saved) {
            com.anindra.messages.data.GroupAvatarStore.delete(previous)
        }
        membershipRevision.value++
    }

    /** Renames a group. Blank restores the default name. */
    fun setGroupTitle(conversationId: Long, title: String) =
        scope.launch {
            repo.setGroupTitle(conversationId, title)
            membershipRevision.value++
        }

    fun send(conversationId: Long, body: String, subId: Int = settings.simSubscriptionId) {
        scope.launch { dispatchText(conversationId, body, subId) }
    }

    /**
     * Store a message and hand it to the radio. Everything that puts a row on the
     * wire goes through here: a forwarded message that only got stored stayed
     * "Sending…" forever, because nothing was ever sent.
     */
    private suspend fun dispatchText(conversationId: Long, body: String, subId: Int) {
        val convo = repo.conversationByIdSuspend(conversationId) ?: return
        if (!isPhoneNumber(convo.address)) return
        val recipients = repo.conversationRecipients(conversationId)
            .filter { isPhoneNumber(it) }
            .ifEmpty { listOf(convo.address) }
        // A group text is one message to the whole group. Sent per person, the
        // recipients never see a group and their replies come back private
        // (#448); this is the same rule AOSP, QKSMS and Fossify follow. Where the
        // carrier forbids a group MMS, the per-person SMS below is the fallback.
        if (recipients.size > 1 && settings.mmsEnabled &&
            SmsSender.groupMmsEnabled(getApplication(), subId)
        ) {
            val stored = repo.sendTextAsMms(conversationId, body, subId) ?: return
            if (settings.soundsEnabled) NotificationHelper.playSentSound(getApplication())
            val handedOff = SmsSender.sendMms(
                getApplication(), listOf(stored.id), recipients, emptyList(), subId, body
            )
            if (!handedOff) {
                repo.markMessageStatusSuspend(stored.id, "failed")
                NotificationHelper.showSendFailed(getApplication(), convo.address)
            }
            return
        }
        val stored = repo.sendText(conversationId, body, subId) ?: return
        if (settings.soundsEnabled) NotificationHelper.playSentSound(getApplication())
        // A group is one stored message sent once per recipient. The row is
        // marked failed only when every hand-off failed, since a partial
        // send is still a send.
        val results = recipients.map { address ->
            SmsSender.send(
                getApplication(), stored.id, address, body,
                subId, settings.deliveryReportsEnabled
            )
        }
        // accepted by framework; SmsStatusReceiver confirms sent/failed.
        if (results.isNotEmpty() && results.none { it }) {
            repo.markMessageStatusSuspend(stored.id, "failed")
            NotificationHelper.showSendFailed(getApplication(), convo.address)
        }
    }

    /**
     * Sends one attachment as an MMS. [mediaType] names the kind when the caller
     * already knows it (a recording is audio whatever the resolver says about
     * the cache file); a blank value asks the resolver.
     */
    fun sendMediaMessage(
        conversationId: Long,
        uri: Uri,
        caption: String = "",
        mediaType: String = "",
        onStored: (Boolean) -> Unit = {}
    ) {
        sendMediaAlbum(conversationId, listOf(uri), caption, listOf(mediaType)) { stored ->
            onStored(stored > 0)
        }
    }

    /**
     * Sends several attachments as one MMS.
     *
     * They leave in one PDU and one SMIL slideshow, so a three-picture message
     * arrives as one message rather than three (#364). [onStored] receives how
     * many app rows were written; zero means nothing was stored and the caller
     * should keep whatever it was holding.
     */
    fun sendMediaAlbum(
        conversationId: Long,
        uris: List<Uri>,
        caption: String = "",
        mediaTypes: List<String> = emptyList(),
        onStored: (Int) -> Unit = {}
    ) {
        if (uris.isEmpty()) {
            onStored(0)
            return
        }
        // Every attachment — picture, clip, voice note, contact card — travels as
        // an MMS part, so the setting stops the path rather than the picker: the
        // share sheet and a retry reach this function directly.
        if (!settings.mmsEnabled) {
            Toast.makeText(
                getApplication(), R.string.chat_mms_disabled, Toast.LENGTH_SHORT
            ).show()
            onStored(0)
            return
        }
        scope.launch {
            val convo = repo.conversationByIdSuspend(conversationId)
                ?: return@launch onStored(0)
            if (!isPhoneNumber(convo.address)) return@launch onStored(0)
            // The composer asks before it stages a picture, but the share path
            // reaches this function directly. A block has to stop every
            // attachment, not only the ones picked in the tray.
            if (isNumberBlocked(convo.address)) {
                Toast.makeText(
                    getApplication(), R.string.chat_blocked_send, Toast.LENGTH_SHORT
                ).show()
                return@launch onStored(0)
            }
            val kinds = uris.mapIndexed { index, uri ->
                mediaTypes.getOrNull(index)?.takeIf { it.isNotBlank() } ?: MmsSupport.mediaKind(
                    runCatching {
                        getApplication<Application>().contentResolver.getType(uri)
                    }.getOrNull().orEmpty()
                )
            }
            val stored = repo.sendMediaAlbum(
                conversationId, kinds, uris.map { it.toString() }, caption
            )
            if (stored.isEmpty()) return@launch onStored(0)
            // The rows exist now, so the composer may stop holding the pictures
            // and their caption; the hand-off below only decides the status.
            onStored(stored.size)
            if (settings.soundsEnabled) {
                NotificationHelper.playSentSound(getApplication(), "mms")
            }
            // A group MMS addresses every member in one PDU, unlike SMS which
            // is sent once per person.
            val recipients = repo.conversationRecipients(conversationId)
                .filter { isPhoneNumber(it) }
                .ifEmpty { listOf(convo.address) }
            val handedOff = SmsSender.sendMms(
                getApplication(), stored.map { it.id }, recipients, uris,
                settings.simSubscriptionId, stored.first().body,
                kinds.map { MmsSupport.outgoingMime(it) }
            )
            if (!handedOff) {
                stored.forEach { repo.markMessageStatusSuspend(it.id, "failed") }
                NotificationHelper.showSendFailed(getApplication(), convo.address)
            }
        }
    }

    /** Saves a message attachment (an MMS picture, clip or voice note) to the
     *  gallery, Movies or Music (#235, #364, #461). */
    fun saveMessageImage(messageId: Long) = saveMessageImages(listOf(messageId))

    /**
     * Saves every attachment of the selection: pictures to the gallery, clips to
     * Movies and voice notes to Music (#235, #364, #461). A multi-picture MMS is
     * one bubble backed by a row per picture, so saving only the first row
     * stored one picture and still reported success.
     */
    fun saveMessageImages(messageIds: List<Long>) {
        scope.launch {
            val app = getApplication<Application>()
            val resolver = app.contentResolver
            val messages = messageIds.mapNotNull { repo.messageByIdSuspend(it) }
                .filter { it.mediaUri.isNotBlank() }
            if (messages.isEmpty()) {
                Toast.makeText(app, R.string.chat_image_save_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            var saved = 0
            var allAudio = true
            var allVideo = true
            var allContact = true
            for (msg in messages) {
                val target = MmsSupport.saveTargetFor(msg.mediaType)
                if (target != MmsSupport.SaveTarget.AUDIO) allAudio = false
                if (target != MmsSupport.SaveTarget.VIDEO) allVideo = false
                if (target != MmsSupport.SaveTarget.FILE) allContact = false
                val uri = Uri.parse(msg.mediaUri)
                val bytes = runCatching {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                // A clip's part reports no MIME and has no extension to fall
                // back on, so the target names its type (#461).
                val mime = MmsSupport.mimeForSavedAttachment(
                    msg.mediaUri, runCatching { resolver.getType(uri) }.getOrNull(), target
                )
                val convo = repo.conversationByIdSuspend(msg.conversationId)
                val name = MmsSupport.savedAttachmentName(
                    convo?.name ?: convo?.address ?: "message", msg.timestamp, mime, target
                )
                val ok = bytes != null && bytes.isNotEmpty() &&
                    DownloadsStore.writeMedia(app, name, mime, bytes, target)
                if (ok) saved++
                // The toast is the only evidence a user gets, so the same outcome
                // names itself for the regression script.
                android.util.Log.d(
                    "AttachmentSave",
                    "target=$target mime=$mime name=$name ok=$ok"
                )
            }
            // How many of the selection were written: the toast is chosen from
            // this, and the regression script reads it back instead of a toast
            // it cannot see.
            android.util.Log.d("AttachmentSave", "saved=$saved/${messages.size} contact=$allContact")
            withContext(Dispatchers.Main) {
                val savedAll = saved == messages.size
                val message = when {
                    allContact && savedAll -> R.string.chat_contact_saved
                    allContact -> R.string.chat_contact_save_failed
                    allAudio && savedAll -> R.string.chat_voice_saved
                    allAudio -> R.string.chat_voice_save_failed
                    allVideo && savedAll -> R.string.chat_video_saved
                    allVideo -> R.string.chat_video_save_failed
                    savedAll -> R.string.chat_image_saved
                    else -> R.string.chat_image_save_failed
                }
                Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun retryMessage(messageId: Long, simId: Int = settings.simSubscriptionId) {
        scope.launch {
            val msg = repo.messageByIdSuspend(messageId) ?: return@launch
            val convo = repo.conversationByIdSuspend(msg.conversationId) ?: return@launch
            if (!isPhoneNumber(convo.address)) return@launch
            if (!settings.mmsEnabled && msg.mediaUri.isNotBlank()) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        getApplication(), R.string.chat_mms_disabled, Toast.LENGTH_SHORT
                    ).show()
                }
                return@launch
            }
            repo.markMessageStatusSuspend(messageId, "sending")
            // A deliberate retry supersedes any armed no-data re-send and
            // starts a fresh budget for it (#717).
            com.anindra.messages.sms.MmsSendRecheckScheduler.clear(getApplication(), messageId)
            val recipients = repo.conversationRecipients(msg.conversationId)
                .filter { isPhoneNumber(it) }
                .ifEmpty { listOf(convo.address) }
            val handedOff = when {
                // A group text was stored as one group MMS; retrying it as N SMS
                // would put it back on the wire as the broadcast it is not
                // (#448).
                msg.mediaType == "text" && msg.transport == MmsSupport.TRANSPORT_MMS &&
                    recipients.size > 1 ->
                    SmsSender.sendMms(
                        getApplication(), listOf(messageId), recipients, emptyList(), simId, msg.body
                    )
                msg.mediaType.let { it == "image" || it == "audio" || it == "video" } &&
                    msg.mediaUri.isNotBlank() -> {
                    // A multi-picture message failed as a whole, so retrying one
                    // row of it has to resend every row (#364).
                    val album = if (msg.sysId > 0) repo.messagesBySysId(msg.sysId) else emptyList()
                    val rows = album.filter { it.mediaUri.isNotBlank() }.ifEmpty { listOf(msg) }
                    SmsSender.sendMms(
                        getApplication(), rows.map { it.id }, recipients,
                        rows.map { Uri.parse(it.mediaUri) }, simId,
                        rows.firstOrNull { it.body.isNotBlank() }?.body.orEmpty(),
                        rows.map { MmsSupport.outgoingMime(it.mediaType) }
                    )
                }
                else -> {
                    val results = recipients.map { address ->
                        SmsSender.send(
                            getApplication(), messageId, address, msg.body,
                            simId, settings.deliveryReportsEnabled
                        )
                    }
                    results.isNotEmpty() && results.any { it }
                }
            }
            if (!handedOff) repo.markMessageStatusSuspend(messageId, "failed")
        }
    }

    fun deliveryReportsEnabled() = settings.deliveryReportsEnabled

    /**
     * How long a voice note may run on the current line.
     *
     * Read from the same carrier profile the send path enforces, but budgeted
     * the way the send path budgets it: the PDU header, SMIL and framing come
     * out before the attachment can use the rest ([VoiceNotePolicy.maxSecondsForCarrier]).
     * Using the raw carrier cap here advertised a note that the fitter then
     * rejected as too large.
     */
    /** The raw carrier cap for the selected line, for pre-flight probes. */
    fun carrierMaxMessageSize(): Long = runCatching {
        com.anindra.messages.sms.MmsFacade.profiles(getApplication())
            .of(settings.simSubscriptionId).maxMessageSize()
    }.getOrDefault(com.anindra.messages.data.MmsConfig.DEFAULT_MAX_MESSAGE_SIZE).toLong()

    fun voiceNoteMaxSeconds(): Int {
        val cap = runCatching {
            com.anindra.messages.sms.MmsFacade.profiles(getApplication())
                .of(settings.simSubscriptionId).maxMessageSize()
        }.getOrDefault(com.anindra.messages.data.MmsConfig.DEFAULT_MAX_MESSAGE_SIZE)
        return com.anindra.messages.voice.VoiceNotePolicy.maxSecondsForCarrier(cap)
    }

    fun openOrCreate(address: String, name: String?, onReady: (Long) -> Unit) {
        scope.launch {
            onReady(repo.getOrCreateConversation(address, name))
        }
    }

    /**
     * Adds [addresses] to a conversation from the Add-people picker. People
     * added to a group join that group; people added to a 1:1 start a new group
     * thread, so the private history between the two stays put. [onReady]
     * receives the group's conversation id.
     */
    /** New group: create the thread from the picked people and open it. */
    fun createGroup(addresses: List<String>, onReady: (Long) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val id = repo.createGroup(addresses)
            withContext(Dispatchers.Main) { if (id > 0) onReady(id) }
        }
    }

    fun finishAddPeople(conversationId: Long, addresses: List<String>, onReady: (Long) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val id = if (repo.isGroup(conversationId)) {
                repo.addParticipants(conversationId, addresses)
                membershipRevision.value++
                conversationId
            } else {
                repo.createGroupFrom(conversationId, addresses)
            }
            withContext(Dispatchers.Main) { onReady(id) }
        }
    }

    fun backupDatabase(pin: String, onResult: (com.anindra.messages.data.Repository.ExportResult) -> Unit) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                repo.backupDatabase(getApplication(), pin)
            }
            refreshTransferLog()
            onResult(result)
        }
    }

    fun backupDatabaseUnencrypted(onResult: (com.anindra.messages.data.Repository.ExportResult) -> Unit) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                repo.backupDatabaseUnencrypted(getApplication())
            }
            refreshTransferLog()
            onResult(result)
        }
    }

    private val _transferLog = androidx.compose.runtime.mutableStateOf(
        emptyList<com.anindra.messages.data.TransferEntry>()
    )

    /** Newest last. Reloaded from disk on demand so it survives a restart. */
    val transferLog: androidx.compose.runtime.MutableState<List<com.anindra.messages.data.TransferEntry>>
        get() = _transferLog

    fun refreshTransferLog() {
        scope.launch {
            val entries = withContext(Dispatchers.IO) {
                com.anindra.messages.data.TransferLogStore.read(getApplication())
            }
            _transferLog.value = entries
        }
    }

    /** Same read path as [refreshTransferLog], surfaced to logcat for scripts. */
    fun dumpTransferLog(onReady: (List<com.anindra.messages.data.TransferEntry>) -> Unit) {
        scope.launch {
            val entries = withContext(Dispatchers.IO) {
                com.anindra.messages.data.TransferLogStore.read(getApplication())
            }
            _transferLog.value = entries
            onReady(entries)
        }
    }

    fun clearTransferLog() {
        scope.launch {
            withContext(Dispatchers.IO) {
                com.anindra.messages.data.TransferLogStore.clear(getApplication())
            }
            _transferLog.value = emptyList()
        }
    }

    /**
     * Mirrors the log to logcat under one tag per line.
     *
     * The log screen proves the UI renders it; this proves the *same* runs
     * reached storage, without a screenshot. Reads what the screen reads.
     */
    fun logTransferEntries(entries: List<com.anindra.messages.data.TransferEntry>) {
        if (entries.isEmpty()) {
            android.util.Log.i(TRANSFER_LOG_TAG, "entries=0")
            return
        }
        entries.forEach { entry ->
            android.util.Log.i(
                TRANSFER_LOG_TAG,
                "entry op=${entry.operation} format=${entry.format} mode=${entry.mode} " +
                    "ok=${entry.succeeded} added=${entry.added} seen=${entry.seen} " +
                    "skipped=${entry.skipped} detail=\"${entry.detail}\" " +
                    "conflicts=${entry.conflicts.entries.joinToString(";") { "${it.key}=${it.value}" }}"
            )
        }
        android.util.Log.i(TRANSFER_LOG_TAG, "entries=${entries.size}")
    }

    /** Non-null while an import is running; value = messages processed/target.
     *  MERGE reports rows written so far, REPLACE reports the backup's total
     *  message count before the atomic file swap. */
    val importLoading = androidx.compose.runtime.mutableStateOf<Int?>(null)

    /** A restore or an sms-ie import can add or wipe hundreds of chats at once.
     *  Chats no longer own a channel merely by existing (#339 follow-up), so this
     *  only re-titles the channels that do and drops those of deleted chats. */
    private fun syncChannelsAfterBulkImport() {
        scope.launch(Dispatchers.IO) {
            NotificationHelper.syncNotificationChannels(getApplication())
        }
    }

    /** A restore can bring back hundreds of unread threads that never had a
     *  card here, and the replace modes swap the whole database, so the shade
     *  still holds ids from the old one. Rebuild the badge from the database:
     *  cancel the stale cards, then post one per unread conversation. */
    private fun syncBadgeAfterImport(replaced: Boolean) {
        scope.launch(Dispatchers.IO) {
            val app = getApplication<android.app.Application>()
            if (replaced) NotificationHelper.cancelAll(app)
            NotificationHelper.repostUnread(app, onlyMissing = true)
        }
    }

    fun importDatabase(
        uri: Uri,
        pin: String?,
        mode: com.anindra.messages.data.ImportMode,
        onResult: (com.anindra.messages.data.Repository.ImportResult) -> Unit
    ) {
        importLoading.value = 0
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    repo.importDatabase(getApplication(), uri, pin, mode) { n ->
                        mainHandler.post { importLoading.value = n }
                    }
                }
            } catch (e: Exception) {
                com.anindra.messages.data.Repository.ImportResult.Error("Import error: ${e.message}")
            }
            if (result is com.anindra.messages.data.Repository.ImportResult.Success) {
                syncChannelsAfterBulkImport()
                syncBadgeAfterImport(mode == com.anindra.messages.data.ImportMode.REPLACE)
            }
            importLoading.value = null
            refreshTransferLog()
            onResult(result)
        }
    }

    /** Imports an SMS Import / Export (sms-ie) backup file. [mode] REPLACE wipes
     *  the current history first, matching the Restore option.
     *
     *  The full [Repository.ImportResult] is passed through rather than a
     *  count: collapsing it to an Int is what made "wrong PIN" and "unreadable
     *  file" both surface as one generic toast. */
    fun importQuik(
        uri: Uri,
        mode: com.anindra.messages.data.ImportMode = com.anindra.messages.data.ImportMode.MERGE,
        onResult: (com.anindra.messages.data.Repository.ImportResult) -> Unit
    ) {
        importLoading.value = 0
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    repo.importQuikFrom(getApplication(), uri, mode)
                }.getOrElse { e ->
                    com.anindra.messages.data.Repository.ImportResult.Error(
                        "Import error: ${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
            if (result is com.anindra.messages.data.Repository.ImportResult.Success) {
                syncBadgeAfterImport(mode == com.anindra.messages.data.ImportMode.REPLACE)
            }
            onResult(result)
        }
    }

    fun importSmsIe(
        uri: Uri,
        mode: com.anindra.messages.data.ImportMode = com.anindra.messages.data.ImportMode.MERGE,
        onResult: (com.anindra.messages.data.Repository.ImportResult) -> Unit
    ) {
        importLoading.value = 0
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    repo.importSmsIeFrom(getApplication(), uri, mode)
                }.getOrElse { e ->
                    com.anindra.messages.data.Repository.ImportResult.Error(
                        "Import error: ${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
            if (result is com.anindra.messages.data.Repository.ImportResult.Success) {
                syncChannelsAfterBulkImport()
                syncBadgeAfterImport(mode == com.anindra.messages.data.ImportMode.REPLACE)
            }
            importLoading.value = null
            refreshTransferLog()
            onResult(result)
        }
    }

    fun peekBackupFormat(uri: Uri, onResult: (com.anindra.messages.data.BackupFormat) -> Unit) {        scope.launch {
            val format = withContext(Dispatchers.IO) {
                repo.peekBackupFormat(getApplication(), uri)
            }
            onResult(format)
        }
    }

    fun togglePin(id: Long) = scope.launch {
        val convo = repo.conversationByIdSuspend(id) ?: return@launch
        repo.setPinnedSuspend(id, !convo.pinned)
    }

    fun unpinAll() = scope.launch { repo.unpinAll() }

    fun unpin(id: Long) = scope.launch { repo.setPinnedSuspend(id, false) }

    fun setPinned(id: Long, pinned: Boolean) = scope.launch { repo.setPinnedSuspend(id, pinned) }

    fun archiveConversation(id: Long) = scope.launch {
        repo.setArchivedSuspend(id, true)
        if (!settings.archiveInboundChoiceAsked) {
            showArchiveInboundChoice.value = true
        }
    }

    fun saveArchiveInboundChoice(keepArchived: Boolean) {
        settings.saveArchiveInboundChoice(keepArchived)
        showArchiveInboundChoice.value = false
    }

    fun chooseAppIcon(classic: Boolean) {
        settings.saveAppIconChoice(classic)
        com.anindra.messages.data.AppIcon.apply(getApplication(), classic)
        showAppIconChoice.value = false
    }

    fun unarchiveConversation(id: Long) = scope.launch { repo.setArchivedSuspend(id, false) }

    fun saveDraft(conversationId: Long, draft: String) {
        scope.launch(Dispatchers.IO) { repo.saveDraft(conversationId, draft) }
    }

    /** Leaving a chat: persist the draft first, then trash the conversation if it
     *  ended up with nothing to show. Sequential so the emptiness check sees the
     *  draft we just wrote (and keeps a chat that still has one). */
    fun saveDraftAndMaybeTrash(conversationId: Long, draft: String) {
        scope.launch(Dispatchers.IO) {
            repo.saveDraft(conversationId, draft)
            repo.trashConversationIfEmptySuspend(conversationId)
        }
    }

    fun blockNumber(number: String) {
        scope.launch(Dispatchers.IO) { repo.blockNumber(number) }
    }

    fun unblockNumber(number: String) {
        scope.launch(Dispatchers.IO) { repo.unblockNumber(number) }
    }

    fun isNumberBlocked(number: String): Boolean = repo.isNumberBlocked(number)

    fun blockedNumbers() = repo.blockedNumbers()

    /** Whether this chat has overcome its category channel with one of its own. */
    fun conversationCustomChannel(conversationId: Long): Boolean =
        com.anindra.messages.sms.NotificationHelper
            .conversationChannelExists(getApplication(), conversationId)

    /**
     * Turns this chat's own notification channel on or off. On creates it with
     * the system default tone; off deletes it, so the chat falls back to its
     * category channel instead of going quiet.
     */
    fun setConversationCustomChannel(conversationId: Long, enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            val helper = com.anindra.messages.sms.NotificationHelper
            if (!enabled) {
                helper.deleteConversationChannels(getApplication(), conversationId)
                return@launch
            }
            val target = repo.conversationChannelTargetBlocking(conversationId) ?: return@launch
            helper.ensureConversationChannel(
                getApplication(),
                target,
                repo.settings.receiveSoundEnabled
            )
        }
    }

    /** Opens Android's page for this chat's channel, creating it if needed. */
    fun openConversationChannelSettings(conversationId: Long) {
        scope.launch(Dispatchers.IO) {
            val helper = com.anindra.messages.sms.NotificationHelper
            val target = repo.conversationChannelTargetBlocking(conversationId) ?: return@launch
            val id = helper.ensureConversationChannel(
                getApplication(),
                target,
                repo.settings.receiveSoundEnabled
            )
            withContext(Dispatchers.Main) {
                val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                val app = getApplication<Application>()
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                intent.putExtra(Settings.EXTRA_CHANNEL_ID, id)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { app.startActivity(intent) }
            }
        }
    }

    fun conversationIdForAddress(address: String): Long? = repo.conversationIdForAddress(address)

    /** Stores the forwarded row in the target conversation *and* hands it to
     *  the framework, so SmsStatusReceiver can flip it to sent/failed. Storing
     *  alone would leave it on "Sending…" forever. */
    fun forwardMessage(messageId: Long, targetConversationId: Long) =
        forwardMessages(listOf(messageId), targetConversationId)

    /**
     * Forwards every selected row, one message each.
     *
     * The rows of one provider MMS are forwarded together, as one multi-picture
     * message, even though the selection names each row separately (#364).
     */
    fun forwardMessages(messageIds: List<Long>, targetConversationId: Long) {
        scope.launch {
            val msgs = messageIds.distinct().mapNotNull { repo.messageByIdSuspend(it) }
            if (msgs.isEmpty()) return@launch
            val target = repo.conversationByIdSuspend(targetConversationId) ?: return@launch
            if (!isPhoneNumber(target.address)) return@launch
            // A forward is still a send: a blocked number must not receive the
            // message by picking it from the forward sheet instead of the chat.
            if (isNumberBlocked(target.address)) {
                Toast.makeText(
                    getApplication(), R.string.chat_blocked_send, Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            val subId = settings.simSubscriptionId
            val seen = mutableSetOf<Long>()
            for (msg in msgs) {
                if (msg.sysId > 0 && !seen.add(msg.sysId)) continue
                forwardOne(msg, target, targetConversationId, subId)
            }
        }
    }

    private suspend fun forwardOne(
        msg: Message,
        target: Conversation,
        targetConversationId: Long,
        subId: Int
    ) {
        val text = if (settings.hideLinks) hideUrls(msg.body) else msg.body
        when (val plan = ForwardPlan.of(msg, text)) {
            is ForwardPlan.Sms -> {
                // An attachment with no caption has no text to forward, but
                // it now travels as MMS below. Anything else blank would put
                // an empty SMS on the wire, so drop it.
                if (plan.body.isBlank()) return
                val stored = repo.sendText(targetConversationId, plan.body, subId) ?: return
                handOff(listOf(stored.id), target.address) {
                    SmsSender.send(
                        getApplication(), stored.id, target.address, plan.body,
                        subId, settings.deliveryReportsEnabled
                    )
                }
            }
            is ForwardPlan.Mms -> {
                // The other rows of an album travel with this one; forwarding
                // one of them alone would deliver a single picture of three.
                val album = if (msg.sysId > 0) repo.messagesBySysId(msg.sysId) else emptyList()
                val rows = album.filter { ForwardPlan.of(it, it.body) is ForwardPlan.Mms }
                    .ifEmpty { listOf(msg) }
                val types = rows.map { it.mediaType }
                val uris = rows.map { it.mediaUri }
                val rawCaption = rows.firstOrNull { it.body.isNotBlank() }?.body ?: plan.caption
                val caption = if (settings.hideLinks) hideUrls(rawCaption) else rawCaption
                val stored = repo.sendMediaAlbum(targetConversationId, types, uris, caption)
                if (stored.isEmpty()) return
                handOff(stored.map { it.id }, target.address) {
                    SmsSender.sendMms(
                        getApplication(), stored.map { it.id }, listOf(target.address),
                        uris.map { Uri.parse(it) }, subId, caption,
                        types.map { MmsSupport.outgoingMime(it) }
                    )
                }
            }
        }
    }

    /** Marks the rows failed and notifies when the framework declines the
     *  handoff; on success SmsStatusReceiver confirms sent/failed. Every row of
     *  an album is marked because a refusal happens before any row is linked to
     *  the provider, so the sys_id cascade has nothing to follow. */
    private suspend fun handOff(rowIds: List<Long>, address: String, send: () -> Boolean) {
        if (send()) return
        rowIds.forEach { repo.markMessageStatusSuspend(it, "failed") }
        NotificationHelper.showSendFailed(getApplication(), address)
    }

    fun scheduledMessages() = repo.scheduledMessages()

    fun scheduleMessage(
        address: String,
        body: String,
        timestamp: Long,
        conversationId: Long,
        onResult: (Boolean) -> Unit = {}
    ) {
        scope.launch(Dispatchers.IO) {
            // The repository rejects a blank body or a non-future time by throwing;
            // an uncaught throw here would take the process down, so the caller is
            // told instead. (#281)
            val ok = runCatching {
                val subId = settings.simSubscriptionId
                val id = repo.addScheduledMessage(address, body, timestamp, conversationId, subId)
                com.anindra.messages.sms.ScheduledMessageSender.schedule(
                    getApplication(), id, address, body, subId, timestamp
                )
                com.anindra.messages.sms.ScheduledNotifications.post(
                    getApplication(),
                    com.anindra.messages.data.ScheduledMessage(
                        id = id,
                        address = address,
                        body = body,
                        timestamp = timestamp,
                        conversationId = conversationId,
                        subId = subId
                    )
                )
            }.isSuccess
            withContext(Dispatchers.Main) { onResult(ok) }
        }
    }

    fun cancelScheduledMessage(id: Long) {
        scope.launch(Dispatchers.IO) {
            com.anindra.messages.sms.ScheduledMessageSender.cancel(getApplication(), id)
            com.anindra.messages.sms.ScheduledNotifications.cancel(getApplication(), id)
            repo.deleteScheduledMessage(id)
        }
    }

    /** Body-only edit: keep the time, re-arm the alarm with the new text and
     *  refresh the countdown card (the alarm caches address/body per id). */
    fun editScheduledMessageBody(id: Long, body: String) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val row = repo.scheduledMessageById(id) ?: error("no scheduled message $id")
                repo.updateScheduledMessage(id, row.timestamp, body)
                com.anindra.messages.sms.ScheduledMessageSender.cancel(getApplication(), id)
                com.anindra.messages.sms.ScheduledMessageSender.schedule(
                    getApplication(), id, row.address, body, row.subId, row.timestamp
                )
                com.anindra.messages.sms.ScheduledNotifications.post(
                    getApplication(), row.copy(body = body)
                )
            }
        }
    }

    fun rescheduleMessage(id: Long, timestamp: Long, onResult: (Boolean) -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val row = repo.scheduledMessageById(id) ?: error("no scheduled message $id")
                repo.updateScheduledMessage(id, timestamp)
                // the old alarm is keyed by id, so re-arming replaces it
                com.anindra.messages.sms.ScheduledMessageSender.cancel(getApplication(), id)
                com.anindra.messages.sms.ScheduledMessageSender.schedule(
                    getApplication(), id, row.address, row.body, row.subId, timestamp
                )
                com.anindra.messages.sms.ScheduledNotifications.post(
                    getApplication(), row.copy(timestamp = timestamp)
                )
            }.isSuccess
            withContext(Dispatchers.Main) { onResult(ok) }
        }
    }

    fun exportCrashReports(onReady: (Boolean) -> Unit) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                com.anindra.messages.crash.CrashReporter.exportZipToDownloads(getApplication())
            }
            onReady(ok)
        }
    }

    fun copyCrashReports() {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                com.anindra.messages.crash.CrashReporter.reportText(getApplication())
            }
            com.anindra.messages.data.SensitiveClipboard.copySensitive(
                getApplication<Application>(),
                getApplication<Application>().getString(R.string.crash_report_clip_label),
                text
            )
        }
    }

    fun clearCrashReports() {
        com.anindra.messages.crash.CrashReporter.clear(getApplication())
        pendingCrashReports.value = emptyList()
    }

    fun diagnosticsReport(onReady: (String) -> Unit) {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                com.anindra.messages.diagnostics.DiagnosticsReport.collect(
                    getApplication(),
                    settings.simSubscriptionId,
                    settings,
                    repo.totalConversationCount(),
                    repo.totalMessageCount(),
                    voiceNoteDiagnostics(),
                    mmsDiagnostics()
                )
            }
            onReady(text)
        }
    }

    /** The voice-note line the Diagnostics sheet prints; see [VoiceNoteDetails]. */
    private suspend fun voiceNoteDiagnostics(): com.anindra.messages.diagnostics.VoiceNoteDetails {
        val app = getApplication<Application>()
        val cap = runCatching {
            com.anindra.messages.sms.MmsFacade.profiles(app)
                .of(settings.simSubscriptionId).maxMessageSize()
        }.getOrDefault(com.anindra.messages.data.MmsConfig.DEFAULT_MAX_MESSAGE_SIZE)
        val last = repo.latestVoiceNote()
        val bytes = last?.mediaUri?.takeIf { it.isNotBlank() }?.let { uri ->
            runCatching {
                app.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")
                    ?.use { it.length }
            }.getOrNull() ?: -1L
        } ?: -1L
        return com.anindra.messages.diagnostics.VoiceNoteDetails(
            mime = com.anindra.messages.voice.VoiceNotePolicy.MIME,
            maxSeconds = com.anindra.messages.voice.VoiceNotePolicy.maxSeconds(cap),
            carrierCapBytes = cap,
            lastBytes = bytes,
            lastUri = last?.mediaUri.orEmpty()
        )
    }

    /**
     * The MMS shape for Diagnostics (#398): what the store holds per provider
     * message, and what the newest multi-part provider MMS actually contains.
     * Both halves are read from their owners — the database and the provider —
     * never re-derived from what a bubble drew.
     */
    private suspend fun mmsDiagnostics(): com.anindra.messages.diagnostics.MmsDetails {
        val app = getApplication<Application>()
        val (rows, multi, max) = repo.mmsPartStats()
        val probe = runCatching {
            com.anindra.messages.data.MmsProviderReader(app.contentResolver).newestMultiPart()
        }.getOrNull()
        val groups = repo.groupFacts()
        return com.anindra.messages.diagnostics.MmsDetails(
            rows = rows,
            multiPart = multi,
            maxParts = max,
            providerId = probe?.id ?: 0L,
            scanned = probe?.scanned ?: 20,
            parts = probe?.parts.orEmpty().map { "seq=${it.seq} ${it.mime}" },
            downloads = runCatching {
                com.anindra.messages.sms.MmsDownloader.describePending(app)
            }.getOrElse {
                listOf("The pending downloads could not be read: ${it.message}")
            },
            groups = if (groups.chats == 0) "0 group chat(s)" else
                "${groups.chats} group chat(s), newest thread #${groups.thread} " +
                "with ${groups.members} member(s)" +
                (if (groups.avatar) ", picture set" else "")
        )
    }
}

/** logcat tag the transfer-log dump is written under; see applyTransferLogProbe. */
private const val TRANSFER_LOG_TAG = "TransferLog"

/** What Back does when a bubble is hosting the chat (#354 follow-up). */
internal enum class BubbleBack {
    /** Close the bubble, i.e. the behaviour before the setting existed. */
    FINISH,

    /** Leave the chat for the app's conversation list. */
    SHOW_LIST,

    /** Stay on the chat: a bubble hosts one conversation, so it has no list. */
    STAY
}

internal fun bubbleBackAction(bubbleMode: Boolean, backClosesBubble: Boolean): BubbleBack = when {
    !bubbleMode -> BubbleBack.SHOW_LIST
    backClosesBubble -> BubbleBack.FINISH
    else -> BubbleBack.STAY
}

/**
 * Whether this window answers Back itself. From Android 12 the platform hosts
 * a bubble's chat in a task of its own and collapses the expanded bubble when
 * Back reaches the task root, so consuming Back there is what made the gesture
 * do nothing (#441). Below 12 there is no such interception, and an unhandled
 * Back would finish the chat and take the bubble down with it, so the app keeps
 * the no-op behaviour on those releases.
 */
internal fun bubbleBackHandled(bubbleMode: Boolean, backClosesBubble: Boolean, sdk: Int): Boolean =
    !bubbleMode || backClosesBubble || sdk < Build.VERSION_CODES.S

open class MainActivity : FragmentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants[Manifest.permission.READ_SMS] == true) {
                val repo = (application as MessagesApplication).repository
                if (repo.needsInitialImport) repo.requeryFromSystem()
            }
            // The contacts role is asked for on the screen that needs it, after
            // the ViewModel's first read; without this the new-chat pickers stay
            // empty until a contacts change or a restart (#405 follow-up).
            if (grants[Manifest.permission.READ_CONTACTS] == true) {
                // The list resolves avatars before this screen asks for the
                // address book; a lookup that failed without the permission is
                // not cached any more, but the successful reads before the
                // grant still stored "no photo" for every row. Drop them so the
                // grant is visible without a restart.
                (application as com.anindra.messages.MessagesApplication)
                    .repository.invalidateContactNames()
                androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class.java].reloadContacts()
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                grants[Manifest.permission.POST_NOTIFICATIONS] == false
            ) {
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.notifications_disabled),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }

    private val defaultSmsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // The role dialog has just resolved, either way: whatever it did
            // not hand over silently is asked for now, and only that.
            requestMissingSmsPermissions()
            if (smsRoleHeld()) {
                (application as MessagesApplication).repository.onDefaultSmsRoleGranted()
            }
        }

    private var navRoute by androidx.compose.runtime.mutableStateOf("list")
    // A group created from the New group picker waits on the naming screen
    // before the chat opens.
    /** The people picked in the group picker, carried into the naming step. */
    private var namingAddresses by androidx.compose.runtime.mutableStateOf(listOf<String>())
    private var pendingOpenAddress by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var pendingOpenConversationId by androidx.compose.runtime.mutableStateOf<Long?>(null)
    private var pendingShareBody by androidx.compose.runtime.mutableStateOf("")
    private var pendingShareMedia by androidx.compose.runtime.mutableStateOf<List<Uri>>(emptyList())
    private var stagedMediaProbe by androidx.compose.runtime.mutableStateOf<List<Uri>>(emptyList())

    /**
     * The conversation this window is showing. Held on the activity, not in the
     * composition: the App lock gate stops composing the content when it re-arms
     * on resume, and a remembered id went with it — the chat then came back as a
     * blank conversation with no name (#354).
     */
    private var chatId by androidx.compose.runtime.mutableStateOf(-1L)

    /** The conversation this activity is showing inside a notification bubble, if any. */
    private var bubbleConversationId by androidx.compose.runtime.mutableStateOf<Long?>(null)

    /**
     * The address the bubble was launched for. The conversation id is resolved
     * off the main thread, so a bubble that is closed before that finishes
     * would otherwise leave its notification — and therefore its bubble — up.
     */
    private var bubbleLaunchAddress: String? = null

    /**
     * Whether this window is behind App lock, held in Compose state rather than
     * in a local: the gate turns the setting off when the device has no
     * credential, and the probe that enables it on an emulator lands on the
     * running instance through `onNewIntent`. A value captured once would leave
     * the gate deciding on a setting that no longer exists.
     */
    private var appLockEnabled by androidx.compose.runtime.mutableStateOf(false)

    private fun isBubbleLaunch(intent: Intent?): Boolean =
        intent?.getBooleanExtra(
            com.anindra.messages.sms.NotificationBubble.EXTRA_OPEN_IN_BUBBLE, false
        ) == true

    private var lastResumeTime = 0L
    private var lastDefaultSms: Boolean? = null

    @androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyFakeDualSim(intent)
        applySmsIeProbe(intent)
        applyBackupProbe(intent)
        applyBackupExportProbe(intent)
        applyMmsRecheckProbe(intent)
        applyMmsDownloadProbe(intent)
        applyOwnerAvatarProbe(intent)
        applyTransferLogProbe(intent)
        applyImeProbe(intent)
        enableEdgeToEdge()
        // The role is asked for first; it hands over the whole SMS set on its
        // own, so anything still missing is only asked for once it has had
        // its say. An install that already holds the role has no dialog
        // coming, so its one-time ask (notifications) happens here.
        if (smsRoleHeld()) requestMissingSmsPermissions()

        // The application parks a database written by a newer build (see
        // DatabaseCompatibility.setAside) and starts this one on a fresh file;
        // the notice about what happened is shown over the first screen.
        val newerData = com.anindra.messages.data.DatabaseCompatibility.pendingNotice(this)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val display = window.context.display
            val current = display.mode.let {
                com.anindra.messages.diagnostics.DisplayModeInfo(
                    it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate
                )
            }
            val modes = display.supportedModes.map {
                com.anindra.messages.diagnostics.DisplayModeInfo(
                    it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate
                )
            }
            com.anindra.messages.diagnostics.DisplayModeSelector
                .bestModeId(current, modes)
                ?.let { window.attributes.preferredDisplayModeId = it }
        }

        val bootVm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class.java]
        com.anindra.messages.data.AppIcon.apply(
            applicationContext, bootVm.settings.appIconClassic
        )
        if (intent.getBooleanExtra(EXTRA_APP_ICON_CHANGED, false)) {
            intent.removeExtra(EXTRA_APP_ICON_CHANGED)
            Toast.makeText(this, R.string.app_icon_changed, Toast.LENGTH_SHORT).show()
            android.util.Log.d(
                "AppIcon",
                "changed-notice classic=${bootVm.settings.appIconClassic}"
            )
        }
        if (bootVm.settings.privacyModeEnabled || bootVm.settings.appLockEnabled) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }

        applyAppLockProbe(intent, bootVm)
        applyMmsProbe(intent, bootVm)
        appLockEnabled = bootVm.settings.appLockEnabled

        // Script hooks: --es set_theme dark|light|system|amoled|dynamic, --ez open_settings true, --ez privacy_mode true|false
        // Debug builds only, like every other probe: these extras persistently
        // write settings, and both activities are exported, so without the
        // gate any installed app could flip the user's theme/privacy mode.
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            when (intent.getStringExtra("set_theme")) {
                "dark", "light", "system", "amoled", "dynamic", "dynamic_amoled" -> bootVm.themeMode = intent.getStringExtra("set_theme")!!
            }
            intent.getFloatExtra("chat_zoom", 0f).takeIf { it > 0f }?.let { bootVm.debugChatZoom = it }
        }
        applyPrivacyModeProbe(intent, bootVm)
        applyLockSessionProbe(intent)
        applyWidgetProbe(intent, bootVm)
        if (intent.getBooleanExtra("open_settings", false)) navRoute = "settings"
        com.anindra.messages.widget.WidgetRoute.forExtras(
            intent.getBooleanExtra(com.anindra.messages.widget.WidgetIntents.EXTRA_OPEN_INBOX, false),
            intent.getBooleanExtra(com.anindra.messages.widget.WidgetIntents.EXTRA_OPEN_NEW_MESSAGE, false)
        )?.let { navRoute = it }
        applyConversationRoute(intent)
        if (isBubbleLaunch(intent)) navRoute = "opening"
        applyShareIntent(intent)

        setContent {
            val vm: AppViewModel = viewModel()
            var newerDataNotice by remember { mutableStateOf(newerData) }
            newerDataNotice?.let { notice ->
                com.anindra.messages.ui.NewerDataDialog(
                    notice = notice,
                    onDismiss = {
                        com.anindra.messages.data.DatabaseCompatibility.clearNotice(this@MainActivity)
                        newerDataNotice = null
                    }
                )
            }
            // One prompt per unlocked session, not one per activity (#354
            // follow-up): opening a bubble, sharing a text or rotating the
            // screen used to ask for a fingerprint again.
            var appUnlocked by remember {
                mutableStateOf(
                    com.anindra.messages.data.AppLockGate.allowsContent(
                        appLockEnabled,
                        com.anindra.messages.data.LockSession.isUnlocked()
                    )
                )
            }
            var lockNotAvailable by remember { mutableStateOf(false) }

            // The session can end while this window is open: the screen going off
            // does exactly that, and an activity that is already built is never
            // rebuilt by it. Re-reading the session on resume re-arms the gate.
            // Resume, not the screen-off broadcast itself: flipping this while the
            // window is stopped would put a BiometricPrompt on a paused activity,
            // whose error path finishes — it would take the bubble down with it.
            val lockLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
            DisposableEffect(lockLifecycle) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME &&
                        !com.anindra.messages.data.AppLockGate.allowsContent(
                            appLockEnabled,
                            com.anindra.messages.data.LockSession.isUnlocked()
                        )
                    ) {
                        android.util.Log.d("LockSession", "regate=true")
                        appUnlocked = false
                    }
                }
                lockLifecycle.lifecycle.addObserver(observer)
                onDispose {
                    lockLifecycle.lifecycle.removeObserver(observer)
                }
            }

            if (appLockEnabled && !appUnlocked) {
                LaunchedEffect(Unit) {
                    if (com.anindra.messages.data.LockSession.isUnlocked()) {
                        android.util.Log.d("LockSession", "prompt=skipped")
                        appUnlocked = true
                        return@LaunchedEffect
                    }
                    android.util.Log.d("LockSession", "prompt=shown")
                    // CryptoObject-proven unlock (shared with the Settings
                    // toggle): a bare success callback can be flipped by
                    // UI-hooking, so the session is granted only after the
                    // returned cipher completes a real crypto operation.
                    com.anindra.messages.ui.verifyForAppUnlock(this@MainActivity) { verdict ->
                        when (verdict) {
                            com.anindra.messages.ui.AppLockVerdict.Verified -> {
                                com.anindra.messages.data.LockSession.grant()
                                android.util.Log.d("LockSession", "unlocked=true")
                                appUnlocked = true
                            }
                            com.anindra.messages.ui.AppLockVerdict.Rejected -> finish()
                            com.anindra.messages.ui.AppLockVerdict.NoScreenLock -> {
                                // No credential to verify against (no fingerprint/PIN,
                                // or no auth hardware): the lock could not actually
                                // protect anything, so let this session through
                                // instead of stranding the user behind an inert lock.
                                // Deliberately NOT persisted: a temporary
                                // HW_UNAVAILABLE must not permanently disable App
                                // lock — only the verified Settings toggle may do
                                // that. The gate re-arms next cold start.
                                appLockEnabled = false
                                lockNotAvailable = true
                            }
                        }
                    }
                }
            }

            if (!appUnlocked) {
                if (lockNotAvailable) {
                    MessagesTheme(
            mode = vm.themeMode,
            font = vm.fontFamily,
            a11y = vm.a11y,
        ) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(56.dp)
                                )
                                Spacer(Modifier.height(24.dp))
                                Text(
                                    stringResource(R.string.lock_off),
                                    style = MaterialTheme.typography.headlineSmall,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    stringResource(R.string.lock_error_no_screen_lock),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(32.dp))
                                Button(onClick = {
                                    val lockIntent = Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    try {
                                        startActivity(lockIntent)
                                    } catch (_: android.content.ActivityNotFoundException) {
                                        startActivity(
                                            Intent(Settings.ACTION_SECURITY_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }) { Text(stringResource(R.string.lock_turn_on)) }
                                Spacer(Modifier.height(8.dp))
                                TextButton(onClick = { appUnlocked = true }) { Text(stringResource(R.string.lock_got_it)) }
                            }
                        }
                    }
                }
                return@setContent
            }

            MessagesTheme(
            mode = vm.themeMode,
            font = vm.fontFamily,
            a11y = vm.a11y,
        ) {
                // The home-list query that opened the chat, so the chat can
                // highlight and scroll to the matching message. Null for every
                // other way into a chat (new, scheduled, spam, intent).
                var chatSearchQuery by remember { mutableStateOf<String?>(null) }
                var detailsId by remember { mutableStateOf(-1L) }
                // Where the add-people picker returns to. Opened from a chat it
                // goes back to the chat; from contact details, to the details.
                var addPeopleReturn by remember { mutableStateOf("details") }
                var showDefaultSmsDialog by remember { mutableStateOf(false) }
                var defaultSmsChecked by remember { mutableStateOf(false) }
                var defaultSmsPromptHandled by androidx.compose.runtime.saveable.rememberSaveable {
                    mutableStateOf(false)
                }
                // Hoisted above the AnimatedContent so every settings screen keeps
                // its scroll position when navigating into a nested screen and
                // back; inline remember* state would be rebuilt at 0 on re-entry.
                val settingsScroll = rememberScrollState()
                // Row a search result asked a sub-screen to scroll to and flash.
                var settingsJumpTarget by remember { mutableStateOf<Int?>(null) }
                val advancedScroll = rememberScrollState()
                val accessibilityScroll = rememberScrollState()
                val aboutScroll = rememberScrollState()
                val contactDetailsScroll = rememberScrollState()
                val inboxScroll = rememberScrollState()
                val settingsRevision by vm.settings.revision.collectAsStateWithLifecycle()
                val useNewUi = settingsRevision.let { vm.settings.useNewUi }
                val trashConversationList = rememberLazyListState()
                val trashMessageList = rememberLazyListState()
                val spamConversationList = rememberLazyListState()
                val spamMessageList = rememberLazyListState()

                // Entering Settings from the list starts at the top; returning from
                // a sub-screen keeps the position, so #265 stays fixed.
                var lastRoute by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf("list")
                }
                androidx.compose.runtime.LaunchedEffect(navRoute) {
                    if (com.anindra.messages.ui.ScrollReset.shouldResetToTop(lastRoute, navRoute)) {
                        settingsScroll.scrollTo(0)
                    }
                    lastRoute = navRoute
                }

                // Contacts are asked for at the first screen that needs them,
                // not at launch: a new chat, a contact's details, or adding
                // people to a group. The list renders raw numbers until then,
                // so nothing else has to wait on the answer.
                androidx.compose.runtime.LaunchedEffect(navRoute) {
                    if (navRoute in CONTACTS_ROUTES &&
                        checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                    }
                }

                androidx.compose.runtime.LaunchedEffect(Unit) {
                    if (navRoute != "settings" && !defaultSmsPromptHandled) {
                        kotlinx.coroutines.delay(1500)
                        val roleManager = getSystemService(RoleManager::class.java)
                        val isDefaultSms = roleManager.isRoleHeld(RoleManager.ROLE_SMS) ||
                            Telephony.Sms.getDefaultSmsPackage(this@MainActivity) == packageName
                        if (!isDefaultSms) {
                            // Ask once per app session, not once per install:
                            // switching to Google Messages and coming back has
                            // to offer the role again.
                            defaultSmsPromptHandled = true
                            showDefaultSmsDialog = true
                        }
                    }
                    defaultSmsChecked = true
                }

                fun openConversationEntry(id: Long, archived: Boolean, onOpen: () -> Unit) {
                    val sealed = com.anindra.messages.data.ArchiveLockGate.isSealed(
                        archived = archived,
                        archiveLockEnabled = vm.settings.archiveLockEnabled,
                        sessionUnlocked = com.anindra.messages.data.ArchiveLockSession.isUnlocked()
                    )
                    if (!sealed) {
                        onOpen()
                        return
                    }
                    com.anindra.messages.ui.verifyForArchiveUnlock(this@MainActivity) { verdict ->
                        when (verdict) {
                            com.anindra.messages.ui.AppLockVerdict.Verified -> {
                                com.anindra.messages.data.ArchiveLockSession.grant()
                                onOpen()
                            }
                            com.anindra.messages.ui.AppLockVerdict.NoScreenLock -> {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    getString(R.string.lock_setup_needed),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                if (isBubbleLaunch(intent)) finish() else navRoute = "list"
                            }
                            com.anindra.messages.ui.AppLockVerdict.Rejected -> {
                                if (isBubbleLaunch(intent)) finish() else navRoute = "list"
                            }
                        }
                    }
                }

                androidx.compose.runtime.LaunchedEffect(pendingOpenAddress) {
                    val addr = pendingOpenAddress ?: return@LaunchedEffect
                    val repo = (application as com.anindra.messages.MessagesApplication).repository
                    val (id, archived) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val id = repo.conversationIdForAddress(addr) ?: repo.getOrCreateConversationBlocking(addr)
                        id to (id > 0 && repo.isArchivedBlocking(id))
                    }
                    pendingOpenAddress = null
                    if (id <= 0) {
                        chatId = id
                        chatSearchQuery = null
                        navRoute = "list"
                        return@LaunchedEffect
                    }
                    openConversationEntry(id, archived) {
                        chatId = id
                        chatSearchQuery = null
                        navRoute = "chat"
                        // Keep the bubble's notification alive while this window
                        // hosts it; the chat's own dismissal is deferred.
                        if (isBubbleLaunch(intent)) {
                            bubbleConversationId = id
                            com.anindra.messages.sms.BubbleHost.enter(id)
                        } else {
                            // A full-screen open by address must retire that
                            // conversation's floating bubble too: cancelling by
                            // address hash never reaches the bubble's
                            // conversation-id notification.
                            com.anindra.messages.sms.NotificationHelper
                                .retireBubbleForFullChat(this@MainActivity, id)
                        }
                    }
                }

                androidx.compose.runtime.LaunchedEffect(pendingOpenConversationId) {
                    val id = pendingOpenConversationId ?: return@LaunchedEffect
                    val repo = (application as com.anindra.messages.MessagesApplication).repository
                    val archived = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        repo.isArchivedBlocking(id)
                    }
                    pendingOpenConversationId = null
                    if (id <= 0) {
                        chatId = id
                        chatSearchQuery = null
                        navRoute = "list"
                        return@LaunchedEffect
                    }
                    openConversationEntry(id, archived) {
                        chatId = id
                        chatSearchQuery = null
                        navRoute = "chat"
                        com.anindra.messages.sms.NotificationHelper
                            .retireBubbleForFullChat(this@MainActivity, id)
                    }
                }

                if (showDefaultSmsDialog) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { showDefaultSmsDialog = false },
                        title = {
                            val title = stringResource(R.string.default_sms_title)
                            androidx.compose.material3.Text(
                                title,
                                style = com.anindra.messages.ui.directionalStyle(
                                    androidx.compose.material3.LocalTextStyle.current, title
                                )
                            )
                        },
                        text = {
                            val message = stringResource(R.string.default_sms_message)
                            androidx.compose.material3.Text(
                                message,
                                style = com.anindra.messages.ui.directionalStyle(
                                    androidx.compose.material3.LocalTextStyle.current, message
                                )
                            )
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                showDefaultSmsDialog = false
                                val roleManager = getSystemService(RoleManager::class.java)
                                if (roleManager.isRoleAvailable(RoleManager.ROLE_SMS)) {
                                    defaultSmsLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS))
                                } else {
                                    // Roles are absent on some OEM builds. The legacy
                                    // picker still works there; without this the
                                    // button did nothing at all.
                                    defaultSmsLauncher.launch(
                                        android.content.Intent(
                                            android.provider.Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT
                                        ).putExtra(
                                            android.provider.Telephony.Sms.Intents.EXTRA_PACKAGE_NAME,
                                            packageName
                                        )
                                    )
                                }
                            }) { androidx.compose.material3.Text(stringResource(R.string.default_sms_set)) }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                showDefaultSmsDialog = false
                                // Declining the role leaves the SMS set
                                // ungranted, so it is asked for now rather
                                // than the app staying unusable in silence.
                                requestMissingSmsPermissions()
                            }) {
                                androidx.compose.material3.Text(stringResource(R.string.lock_not_now))
                            }
                        }
                    )
                }

                if (vm.pendingCrashReports.value.isNotEmpty()) {
                    com.anindra.messages.crash.CrashReportDialog(
                        reportCount = vm.pendingCrashReports.value.size,
                        onExportZip = {
                            vm.exportCrashReports { ok ->
                                if (ok) android.widget.Toast.makeText(
                                    this@MainActivity,
                                    getString(R.string.crash_report_saved),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        onCopy = { vm.copyCrashReports() },
                        onDelete = { vm.clearCrashReports() }
                    )
                }

                if (vm.showArchiveInboundChoice.value) {
                    com.anindra.messages.ui.ArchiveInboundChoiceDialog(
                        onBringToInbox = { vm.saveArchiveInboundChoice(false) },
                        onKeepArchived = { vm.saveArchiveInboundChoice(true) }
                    )
                }

                if (vm.showAppIconChoice.value) {
                    com.anindra.messages.ui.AppIconChoiceDialog(
                        onChoose = { classic ->
                            vm.chooseAppIcon(classic)
                            Toast.makeText(
                                this@MainActivity,
                                R.string.app_icon_changed,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }

                // Single back dispatcher for all routes; child screen BackHandlers win.
                // A bubble hosts only the chat: while the chat is still opening
                // it has no handler of its own yet, so this one answers for it
                // through the same rule, or Back looked like it did nothing.
                val bubbleMode = isBubbleLaunch(intent)
                val bubbleBackHandled = bubbleBackHandled(
                    bubbleMode, vm.settings.bubbleBackCloses, Build.VERSION.SDK_INT
                )
                // A bubble whose Back belongs to the platform has no system
                // route to the list, so its toolbar arrow opens it in place.
                val bubbleArrowOpensList: (() -> Unit)? =
                    if (bubbleMode && !vm.settings.bubbleBackCloses) {
                        { navRoute = "list" }
                    } else {
                        null
                    }
                // A full-screen open retires a conversation's floating bubble,
                // but opening from the list inside the bubble is not that: the
                // bubble hosts this window, and cancelling its notification
                // removes it under the app (the bubble "crashes").
                val retireFullChatBubble: (Long) -> Unit = { id ->
                    if (!bubbleMode) com.anindra.messages.sms.NotificationHelper
                        .retireBubbleForFullChat(this@MainActivity, id)
                }
                androidx.activity.compose.BackHandler(
                    enabled = if (bubbleMode) {
                        bubbleBackHandled && navRoute != "chat"
                    } else {
                        navRoute != "list"
                    }
                ) {
                    when (navRoute) {
                        "list" -> navRoute = "chat"
                        "opening" -> when (bubbleBackAction(bubbleMode, vm.settings.bubbleBackCloses)) {
                            BubbleBack.FINISH -> finish()
                            BubbleBack.STAY -> Unit
                            BubbleBack.SHOW_LIST -> navRoute = "list"
                        }
                        "details" -> navRoute = "chat"
                        "add-people" -> navRoute = "details"
                        "transfer-log" -> navRoute = "advanced"
                        "trash" -> navRoute = "settings"
                        "inbox" -> navRoute = "settings"
                        "inbox-rules" -> navRoute = "inbox"
                        "new-group" -> navRoute = "new"
                        "group-name" -> navRoute = "new-group"
                        "notif-settings" -> navRoute = "advanced"
                        "auto-delete" -> navRoute = "advanced"
                        "links" -> navRoute = "advanced"
                        "advanced" -> navRoute = "settings"
                        "about" -> navRoute = "settings"
                        "accessibility" -> navRoute = "advanced"
                        "spam" -> navRoute = "settings"
                        else -> navRoute = "list"
                    }
                }

                val routeDepth = mapOf("list" to 0, "opening" to 0, "chat" to 1, "details" to 2, "new" to 1, "settings" to 1, "trash" to 2, "spam" to 2, "inbox" to 2, "inbox-rules" to 3,
                        "advanced" to 2, "about" to 2, "accessibility" to 3,
                        "new-group" to 2,
                        "group-name" to 2,
                        "notif-settings" to 3, "auto-delete" to 3, "links" to 3,
                        "transfer-log" to 3,
                        "add-people" to 3, "mms-check" to 3, "scheduled" to 2)
                val reduceMotion = vm.a11y.reduceMotionEnabled
                val navSlide = motionTween<IntOffset>(reduceMotion, Motion.DURATION_MEDIUM2)
                val navFade = motionTween<Float>(reduceMotion, Motion.DURATION_SHORT4)

                // #478: a phone keeps the list behind and the route stack over
                // it, the way it always has. At an expanded width the two become
                // peers: the list keeps its own column and the route stack gets
                // the rest, so opening a chat no longer throws the list away.
                val windowSizeClass = calculateWindowSizeClass(this@MainActivity)
                val twoPaneLayout =
                    windowSizeClass.widthSizeClass == WindowWidthSizeClass.Expanded
                val listWeight = 0.4f

                val conversationList: @Composable () -> Unit = {
                    if (useNewUi) ConversationsScreen(
                        vm = vm,
                        onOpenConversation = { id, query ->
                            com.anindra.messages.sms.NotificationHelper
                                .clearConversationNotification(this@MainActivity, id)
                            retireFullChatBubble(id)
                            chatId = id
                            chatSearchQuery = handoffSearchQuery(query)
                            navRoute = "chat"
                        },
                        onNewChat = { navRoute = "new" },
                        onOpenSettings = { navRoute = "settings" },
                        backHandled = bubbleBackHandled,
                    ) else com.anindra.messages.ui.legacy.ConversationsScreen(
                        vm = vm,
                        onOpenConversation = { id, query ->
                            com.anindra.messages.sms.NotificationHelper
                                .clearConversationNotification(this@MainActivity, id)
                            retireFullChatBubble(id)
                            chatId = id
                            chatSearchQuery = handoffSearchQuery(query)
                            navRoute = "chat"
                        },
                        onNewChat = { navRoute = "new" },
                        onOpenSettings = { navRoute = "settings" },
                        backHandled = bubbleBackHandled,
                    )
                }

                val routePane: @Composable (Modifier) -> Unit = { paneModifier ->
                    val jumpRequest = remember(settingsJumpTarget) {
                        settingsJumpTarget?.let { row ->
                            SettingsJump(row) { settingsJumpTarget = null }
                        }
                    }
                    CompositionLocalProvider(LocalSettingsJump provides jumpRequest) {
                    AnimatedContent(
                        targetState = navRoute,
                        transitionSpec = {
                            // Permanent marker: the chat-close regression script reads
                            // this and the teardown line to prove the exit window is
                            // not skipped.
                            android.util.Log.d("NavTransition", "$initialState to $targetState")
                            val from = routeDepth[initialState] ?: 0
                            val to = routeDepth[targetState] ?: 0
                            // A conversation opens as a container: the sheet
                            // inside ChatScreen unrolls and its rows rise while
                            // the screen itself fades in place. Contact details
                            // does the same from the chat bar it belongs to.
                            // Every other route is a page push, played short on
                            // both edges so the pages read as a stack rather
                            // than a carousel.
                            val containerOut =
                                initialState == "chat" || initialState == "details" ||
                                    (initialState == "list" && targetState == "chat")
                            val containerIn =
                                targetState == "chat" || targetState == "details" ||
                                    (targetState == "list" && initialState == "chat")
                            com.anindra.messages.ui.ContainerTransform.run {
                                routeTransition(
                                    reduceMotion = vm.a11y.reduceMotionEnabled,
                                    containerIn = containerIn,
                                    containerOut = containerOut,
                                    forward = to > from,
                                )
                            }
                        },
                        modifier = paneModifier,
                        label = stringResource(R.string.access_nav)
                    ) { target ->
                        if (target == "list") {
                            // A phone draws the list underneath this stack, so
                            // this pane must stay transparent there: an opaque
                            // surface here covered the whole inbox and left the
                            // screen black while the list was still composed
                            // underneath it. Only a split window owns this pane,
                            // and only it gets the empty-state card.
                            if (twoPaneLayout) {
                                androidx.compose.foundation.layout.Box(
                                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.Text(
                                        text = stringResource(R.string.two_pane_empty),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 24.dp)
                                    )
                                }
                            } else {
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize())
                            }
                        } else {
                            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                                when (target) {
                                    "opening" -> androidx.compose.foundation.layout.Box(Modifier.fillMaxSize())
                                    "new" -> NewChatScreen(
                                        vm = vm,
                                        onBack = {
                                            pendingShareBody = ""
                                            pendingShareMedia = emptyList()
                                            navRoute = "list"
                                        },
                                        onPick = { address, name ->
                                            vm.openOrCreate(address, name) { id ->
                                                chatId = id
                                                chatSearchQuery = null
                                                navRoute = "chat"
                                            }
                                        },
                                        onNewGroup = { navRoute = "new-group" }
                                    )
                                    "new-group" -> NewGroupScreen(
                                        vm = vm,
                                        initialChosen = namingAddresses,
                                        onBack = {
                                            namingAddresses = emptyList()
                                            navRoute = "new"
                                        },
                                        onCreate = { addresses ->
                                            // Next only remembers the people: the
                                            // thread is created when the name step
                                            // is finished, so Back can return to
                                            // the picker with the chips still set.
                                            namingAddresses = addresses
                                            navRoute = "group-name"
                                        }
                                    )
                                    "group-name" -> GroupNameScreen(
                                        addresses = namingAddresses,
                                        onDone = { name ->
                                            vm.createGroup(namingAddresses) { id ->
                                                if (name.isNotBlank()) vm.setGroupTitle(id, name)
                                                namingAddresses = emptyList()
                                                chatId = id
                                                chatSearchQuery = null
                                                navRoute = "chat"
                                            }
                                        },
                                        onBack = { navRoute = "new-group" }
                                    )
                                    "settings" -> if (useNewUi) SettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "list" },
                                        onOpenTrash = { navRoute = "trash" },
                                        onOpenAdvanced = { navRoute = "advanced" },
                                        onOpenSpamBlocked = { navRoute = "spam" },
                                        onOpenInbox = { navRoute = "inbox" },
                                        onOpenScheduled = { navRoute = "scheduled" },
                                        onOpenAbout = { navRoute = "about" },
                                        scrollState = settingsScroll
                                    ) else com.anindra.messages.ui.legacy.SettingsScreen(
                                        onOpenRoute = { route -> navRoute = route },
                                        onOpenJumpTarget = { row -> settingsJumpTarget = row },
                                        vm = vm,
                                        onBack = { navRoute = "list" },
                                        onOpenTrash = { navRoute = "trash" },
                                        onOpenAdvanced = { navRoute = "advanced" },
                                        onOpenSpamBlocked = { navRoute = "spam" },
                                        onOpenScheduled = { navRoute = "scheduled" },
                                        onOpenAbout = { navRoute = "about" },
                                        scrollState = settingsScroll
                                    )
                                    "inbox" -> InboxSettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "settings" },
                                        onOpenRules = { navRoute = "inbox-rules" },
                                        scrollState = inboxScroll
                                    )
                                    "inbox-rules" -> InboxCategoryRulesScreen(
                                        vm = vm,
                                        onBack = { navRoute = "inbox" }
                                    )
                                    "advanced" -> if (useNewUi) AdvancedSettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "settings" },
onOpenAccessibility = { navRoute = "accessibility" },
                                        onOpenNotifications = { navRoute = "notif-settings" },
                                        onOpenAutoDelete = { navRoute = "auto-delete" },
                                        onOpenLinks = { navRoute = "links" },
                                        onOpenMmsCheck = { navRoute = "mms-check" },
                                        onOpenTransferLog = { navRoute = "transfer-log" },
                                        onSearchNavigate = { route, row ->
                                            settingsJumpTarget = row
                                            navRoute = route
                                        },
                                        scrollState = advancedScroll
                                    ) else com.anindra.messages.ui.legacy.AdvancedSettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "settings" },
                                        onOpenAccessibility = { navRoute = "accessibility" },
                                        onOpenMmsCheck = { navRoute = "mms-check" },
                                        onOpenTransferLog = { navRoute = "transfer-log" },
                                        searchRow = settingsJumpTarget,
                                        onSearchRowHandled = { settingsJumpTarget = null },
                                    )
                                    "transfer-log" -> TransferLogScreen(
                                        entries = vm.transferLog.value,
                                        onBack = { navRoute = "advanced" },
                                        onClear = { vm.clearTransferLog() }
                                    )
                                    "about" -> AboutScreen(
                                        requestDiagnostics = { onReady -> vm.diagnosticsReport(onReady) },
                                        onBack = { navRoute = "settings" },
                                        scrollState = aboutScroll,
                                        classicIcon = vm.settings.appIconClassic,
                                        onSwitchIcon = {
                                            vm.chooseAppIcon(!vm.settings.appIconClassic)
                                            restartWithIconChangedNotice()
                                        }
                                    )
                                    "scheduled" -> ScheduledMessagesScreen(
                                        vm = vm,
                                        onEditScheduledBody = { id, body -> vm.editScheduledMessageBody(id, body) },
                                        onBack = { navRoute = "settings" },
                                        onOpenChat = { id ->
                                            chatId = id
                                            chatSearchQuery = null
                                            navRoute = "chat"
                                        }
                                    )
                                    "mms-check" -> MmsSupportScreen(
                                        onBack = { navRoute = "advanced" },
                                        mmsEnabled = vm.settings.mmsEnabled,
                                        onMmsEnabledChange = { on -> vm.setMmsEnabled(on) }
                                    )
                                    "notif-settings" -> NotificationSettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "advanced" }
                                    )
                                    "auto-delete" -> AutoDeleteSettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "advanced" }
                                    )
                                    "links" -> LinkSettingsScreen(
                                        vm = vm,
                                        onBack = { navRoute = "advanced" }
                                    )
                                    "accessibility" -> if (useNewUi) AccessibilityScreen(
                                        vm = vm,
                                        onBack = { navRoute = "advanced" },
                                        scrollState = accessibilityScroll
                                    ) else com.anindra.messages.ui.legacy.AccessibilityScreen(
                                        vm = vm,
                                        onBack = { navRoute = "advanced" },
                                        searchRow = settingsJumpTarget,
                                        onSearchRowHandled = { settingsJumpTarget = null },
                                    )
                                    "trash" -> TrashScreen(
                                        vm = vm,
                                        onBack = { navRoute = "settings" },
                                        conversationListState = trashConversationList,
                                        messageListState = trashMessageList
                                    )
                                    "spam" -> SpamBlockedScreen(
                                        vm = vm,
                                        onBack = { navRoute = "settings" },
                                        onOpenConversation = { navRoute = "chat"; chatId = it; chatSearchQuery = null },
                                        conversationListState = spamConversationList,
                                        messageListState = spamMessageList
                                    )
                                    "details" -> ContactDetailsScreen(
                                        vm = vm,
                                        conversationId = detailsId,
                                        onBack = { navRoute = "chat" },
                                        onAddPeople = { addPeopleReturn = "details"; navRoute = "add-people" },
                                        scrollState = contactDetailsScroll
                                    )
                                    "add-people" -> AddPeopleScreen(
                                        vm = vm,
                                        conversationId = detailsId,
                                        onBack = { navRoute = addPeopleReturn },
                                        onDone = { picked ->
                                            // People added to a group join it;
                                            // people added to a 1:1 start a new
                                            // group thread. Either way, land in
                                            // that group's chat — back from there
                                            // goes to the list, never the old 1:1.
                                            vm.finishAddPeople(detailsId, picked) { id ->
                                                if (id > 0) {
                                                    chatId = id
                                                    navRoute = "chat"
                                                }
                                            }
                                        }
                                    )
                                    else -> ChatScreen(
                                        vm = vm,
                                        conversationId = chatId,
                                        searchQuery = chatSearchQuery,
                                        initialDraft = pendingShareBody,
                                        initialMedia = pendingShareMedia,
                                        initialStagedMedia = stagedMediaProbe,
                                        backHandled = bubbleBackHandled,
                                        onOpenConversationList = bubbleArrowOpensList,
                                        onBack = {
                                            pendingShareBody = ""
                                            pendingShareMedia = emptyList()
                                            stagedMediaProbe = emptyList()
                                            // A bubble hosts one conversation, so
                                            // Back stays on the chat unless the
                                            // user asked for the plain "Back
                                            // dismisses it" behaviour (#354
                                            // follow-up).
                                            when (bubbleBackAction(bubbleMode, vm.settings.bubbleBackCloses)) {
                                                BubbleBack.FINISH -> finish()
                                                BubbleBack.SHOW_LIST -> navRoute = "list"
                                                BubbleBack.STAY -> Unit
                                            }
                                        },
                                        // Leaving for contact details consumes the
                                        // search handoff. ChatScreen lives inside
                                        // AnimatedContent and is disposed on the
                                        // route change, so coming back built a fresh
                                        // one that re-read this same query and replayed
                                        // the highlight on the message. Every other
                                        // route out of a chat already clears it.
                                        onOpenDetails = {
                                            detailsId = chatId
                                            chatSearchQuery = null
                                            navRoute = "details"
                                        },
                                        onAddPeople = {
                                            detailsId = chatId
                                            addPeopleReturn = "chat"
                                            navRoute = "add-people"
                                        },
                                        onInitialDraftConsumed = { pendingShareBody = "" },
                                        onInitialMediaConsumed = { pendingShareMedia = emptyList() },
                                        onInitialStagedMediaConsumed = { stagedMediaProbe = emptyList() }
                                    )
                                }
                            }
                        }
                    }
                    }
                }

                if (twoPaneLayout) {
                    androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.weight(listWeight).fillMaxSize()
                        ) { conversationList() }
                        androidx.compose.material3.VerticalDivider()
                        androidx.compose.foundation.layout.Box(
                            Modifier.weight(1f - listWeight).fillMaxSize()
                        ) { routePane(Modifier.fillMaxSize()) }
                    }
                } else {
                    val listProgress = remember { androidx.compose.animation.core.Animatable(1f) }
                    val containerOpening = navRoute == "chat" || navRoute == "details"
                    val rowsReduceMotion = vm.a11y.reduceMotionEnabled
                    LaunchedEffect(containerOpening) {
                        if (rowsReduceMotion) listProgress.snapTo(if (containerOpening) 0f else 1f)
                        else if (containerOpening) listProgress.snapTo(0f)
                        else listProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = motionTween(
                                rowsReduceMotion,
                                com.anindra.messages.ui.ContainerTransform.durationMs(false),
                                Motion.emphasizedDecelerate(rowsReduceMotion)
                            )
                        )
                    }
                    val openedRow by vm.conversations.collectAsState(
                        initial = emptyList<com.anindra.messages.data.Conversation>()
                    )
                    val openedFrom = remember(navRoute, openedRow) {
                        if (containerOpening) openedRow.indexOfFirst { it.id == chatId } else -1
                    }
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            com.anindra.messages.ui.LocalContainerProgress provides listProgress.value,
                            com.anindra.messages.ui.LocalListRowSpread provides
                                com.anindra.messages.ui.ListRowSpread(openedFrom, rowsReduceMotion)
                        ) {
                            conversationList()
                        }
                        routePane(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }

    /** The query to carry from the conversation list into the chat. A number
     *  query identifies the conversation but has no message hit to scroll to or
     *  highlight, so the chat opens on its newest message instead (issue #284). */
    private fun handoffSearchQuery(query: String): String? {
        val q = query.trim()
        return q.takeUnless { it.isBlank() || AddressIdentity.isNumberQuery(it) }
    }

    /** True when this app is the default SMS handler: the role itself, or the
     *  legacy setting on builds whose role manager is unavailable. */
    private fun smsRoleHeld(): Boolean =
        getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true ||
            Telephony.Sms.getDefaultSmsPackage(this) == packageName

    /** Routes that cannot do their job without the address book. */
    private val CONTACTS_ROUTES = setOf("new", "details", "add-people")

    /** Asks for what the default-SMS role did not already hand over: the SMS
     *  set only when the role was declined, notifications where the OS makes
     *  them runtime, and never contacts — those wait for the first screen
     *  that actually needs them. */
    private fun requestMissingSmsPermissions() {
        val needed = com.anindra.messages.data.LaunchPermissions.stillNeeded(
            smsRoleHeld(), Build.VERSION.SDK_INT
        ) { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }

    override fun onResume() {
        super.onResume()
        com.anindra.messages.sms.ForegroundTracker.setAppForeground(true)
        val repo = (application as MessagesApplication).repository
        val isDefaultSms = smsRoleHeld()
        val roleGained = lastDefaultSms == false && isDefaultSms
        lastDefaultSms = isDefaultSms
        // import right away once SMS access appears (default-app role, dialog)
        if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED &&
            repo.needsInitialImport
        ) {
            repo.requeryFromSystem()
            // A fresh install imports the whole history right here — SMS access
            // only exists from this point on — so the channels that already
            // exist for those chats have to be matched up after the import, not
            // at Application.onCreate where the database was still empty (#339).
            com.anindra.messages.sms.NotificationHelper.reconcileAsync(this)
        }
        if (roleGained &&
            checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        ) {
            repo.observeProviderChanges()
            repo.syncFromSystem()
        }
        val now = System.currentTimeMillis()
        if (now - lastResumeTime > 5 * 60_000L) {
            repo.syncFromSystem()
            repo.refreshContactNames()
            // Started here too, because on a fresh install the observer is
            // registered in Application.onCreate only if SMS access was already
            // granted; this covers access granted from the permission dialog.
            repo.observeProviderChanges()
            lastResumeTime = now
        }
        // Registered outside the 5-minute gate: a contact edited while the app is
        // in front must reach the list without a resume, which is what #317 is
        // about.
        repo.observeContactChanges()
        // A SIM swap or carrier change alters the MMS size and image limits, so the
        // cached carrier config is dropped rather than pinned to the old SIM.
        com.anindra.messages.sms.MmsFacade.profiles(this).invalidate()
        // Catch MMS whose WAP push was missed (e.g. the app was not the default
        // handler at the time); they stay announced in the provider until fetched.
        com.anindra.messages.sms.MmsDownloader.requestPending(this)
    }

    override fun onPause() {
        com.anindra.messages.sms.ForegroundTracker.setAppForeground(false)
        super.onPause()
    }

    /**
     * A bubble's notification outlives its host while the bubble is open, so the
     * deferred dismissal happens here: closing the bubble dismisses the
     * notification the chat had already tried to cancel. A configuration change
     * destroys without finishing and the recreated activity registers again,
     * which is why only a real finish releases it.
     */
    override fun onDestroy() {
        if (isFinishing) {
            // Back can land while the conversation id is still being resolved.
            // The bubble is the notification, so finishing without releasing
            // it left the bubble floating on its own (#441).
            val bubbleId = bubbleConversationId ?: bubbleLaunchAddress?.let { address ->
                (application as com.anindra.messages.MessagesApplication).repository
                    .conversationForInboundBlocking(address)
            }
            if (bubbleId != null) {
                com.anindra.messages.sms.BubbleHost.leave(bubbleId)
                com.anindra.messages.sms.NotificationHelper
                    .clearConversationNotification(this, bubbleId)
            }
        }
        super.onDestroy()
    }

    /** Debug builds only: `--ez fake_dual_sim true` makes the app see two fake
     *  SIMs so the dual-SIM UI can be tested on the single-SIM emulator; the
     *  optional `fake_sim_mcc_mnc` / `fake_sim_country_iso` extras retune the
     *  second SIM for provider-specific checks. */
    private fun applyFakeDualSim(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        com.anindra.messages.data.SimCards.setDebugOverride(
            intent.getBooleanExtra("fake_dual_sim", false),
            debuggable,
            intent.getStringExtra("fake_sim_mcc_mnc"),
            intent.getStringExtra("fake_sim_country_iso")
        )
    }

    /** Debug builds only: `--esa mms_stage <uri>,<uri>... --es mms_probe_to
     *  <number>` opens the chat with the media already staged, so the composer's
     *  send and retry path can be asserted on an emulator without a system
     *  photo picker (the comparison AVDs have none). `--esa` is the spelling
     *  that carries several URIs; a single `--es` is accepted as well. */
    private fun applyMmsStageProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val media: List<String> = intent.getStringArrayExtra("mms_stage")?.toList()
            ?: intent.getStringExtra("mms_stage")?.split(',')
            ?: return
        val to = intent.getStringExtra("mms_probe_to") ?: return
        stagedMediaProbe = media
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { android.net.Uri.parse(it) }
        android.util.Log.d("MmsStageProbe", "staged=${stagedMediaProbe.size}")
        pendingOpenAddress = to
    }

    /** Debug builds only: `--es mms_probe <media uri> --es mms_probe_to <number>`
     *  sends a single MMS so the PDU/outbox hand-off can be asserted on an
     *  emulator, which has no MMSC to actually deliver to. */
    private fun applyMmsProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val media = intent.getStringExtra("mms_probe") ?: return
        val to = intent.getStringExtra("mms_probe_to") ?: return
        val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class.java]
        vm.openOrCreate(to, null) { id -> vm.sendMediaMessage(id, android.net.Uri.parse(media)) }
    }

    /** Debug builds only: `--ei mms_recheck_probe <resultCode>` hands the MMS
     *  downloader a synthetic completion result, so the no-data classification
     *  and the deferred re-check can be asserted on an emulator, which has no
     *  MMSC to produce a real one. `[--ei mms_recheck_probe_row <pdu id>]` aims it
     *  at a real row, for a late completion after the row was given up on (#613). */
    private fun applyMmsRecheckProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val code = intent.getIntExtra("mms_recheck_probe", 0)
        if (code == 0) return
        val row = intent.getIntExtra("mms_recheck_probe_row", 0).toLong()
            .takeIf { it > 0 } ?: MMS_RECHECK_PROBE_ROW
        com.anindra.messages.sms.MmsDownloader.onComplete(
            this, "content://mms/$row", code, 0, -1
        )
    }

    private fun restartWithIconChangedNotice() {
        val relaunch = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra(EXTRA_APP_ICON_CHANGED, true)
        }
        android.util.Log.d("AppIcon", "restart-for-icon-change")
        startActivity(relaunch)
        finish()
    }

    private companion object {
        /** A row id no real message uses, so the probe never touches one. */
        const val MMS_RECHECK_PROBE_ROW = 2_147_483_000L
        const val EXTRA_APP_ICON_CHANGED = "app_icon_changed"
    }

    /** Debug builds only: `--ez mms_download_probe true --ei mms_download_probe_row <pdu id>
     *  --ei mms_download_fail_next <n> [--ei mms_download_result <code>]
     *  [--ei mms_download_http <status>] [--ei mms_download_retry_ms <ms>]
     *  [--ei mms_download_notice_ms <ms>]` makes the
     *  next n downloads of that row report a failure instead of reaching the
     *  platform, shortens the retry so the give-up path — three attempts, then
     *  a report instead of a fourth request — fits in one script, and expires the
     *  download notice early so #641's unanswered transfer can be observed. An
     *  emulator has no MMSC and no line, so nothing else can produce a 504. */
    private fun applyMmsDownloadProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        if (!intent.getBooleanExtra("mms_download_probe", false)) return
        val rowId = intent.getIntExtra("mms_download_probe_row", 0).toLong()
        val failures = intent.getIntExtra("mms_download_fail_next", 0)
        val retryMs = intent.getIntExtra("mms_download_retry_ms", -1).toLong()
        val noticeMs = intent.getIntExtra("mms_download_notice_ms", -1).toLong()
        if (rowId <= 0 || (failures <= 0 && retryMs < 0 && noticeMs < 0)) return
        com.anindra.messages.sms.MmsDownloadProbe.arm(
            failures = failures,
            rowId = rowId,
            resultCode = intent.getIntExtra("mms_download_result", 4),
            httpStatus = intent.getIntExtra("mms_download_http", 504),
            retryDelayMs = retryMs,
            noticeTimeoutMs = noticeMs,
        )
    }

    /** Debug builds only: `--es sms_ie_probe <uri>` runs the sms-ie import so
     *  the end-to-end path can be asserted on an emulator (the SAF picker is
     *  not scriptable). */
    /** Debug builds only: `--es backup_probe <uri> [--es backup_probe_pin <pin>]`
     *  runs the backup restore so the end-to-end path can be asserted on an
     *  emulator, where the SAF picker is not scriptable. */
    private fun applyBackupProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val uri = intent.getStringExtra("backup_probe") ?: return
        val pin = intent.getStringExtra("backup_probe_pin")
        val mode = if (intent.getStringExtra("backup_probe_mode") == "merge") {
            com.anindra.messages.data.ImportMode.MERGE
        } else {
            com.anindra.messages.data.ImportMode.REPLACE
        }
        val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class]
        vm.importDatabase(Uri.parse(uri), pin, mode) { result ->
            when (result) {
                is com.anindra.messages.data.Repository.ImportResult.Success ->
                    android.util.Log.i("BackupProbe", "restore ok merged=${result.merged}")
                is com.anindra.messages.data.Repository.ImportResult.Error ->
                    android.util.Log.e("BackupProbe", "restore failed: ${result.message}")
            }
        }
    }

    /** Debug builds only: `--ez backup_export_probe true [--ei backup_fail_first N]`
     *  runs an unencrypted backup so a regression script can observe the retry and
     *  backoff path; N forces the first N destination writes to fail. */
    private fun applyBackupExportProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        if (!intent.getBooleanExtra("backup_export_probe", false)) return
        val failFirst = intent.getIntExtra("backup_fail_first", 0)
        if (failFirst > 0) com.anindra.messages.data.TransferRetry.injectFailures(failFirst)
        val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class]
        vm.backupDatabaseUnencrypted { result ->
            val ok = result is com.anindra.messages.data.Repository.ExportResult.Success
            val attempts = when (result) {
                is com.anindra.messages.data.Repository.ExportResult.Success -> result.attempts
                is com.anindra.messages.data.Repository.ExportResult.Error -> result.attempts
            }
            android.util.Log.i("BackupProbe", "export ok=$ok attempts=$attempts")
        }
    }

    private fun applySmsIeProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val uri = intent.getStringExtra("sms_ie_probe") ?: return
        val mode = if (intent.getStringExtra("sms_ie_probe_mode") == "replace") {
            com.anindra.messages.data.ImportMode.REPLACE
        } else {
            com.anindra.messages.data.ImportMode.MERGE
        }
        val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class]
        vm.importSmsIe(Uri.parse(uri), mode) { result ->
            when (result) {
                is com.anindra.messages.data.Repository.ImportResult.Success ->
                    android.util.Log.i("SmsIeImport", "probe imported count=${result.merged}")
                is com.anindra.messages.data.Repository.ImportResult.Error ->
                    android.util.Log.e("SmsIeImport", "probe failed: ${result.message}")
            }
        }
    }

    /** Debug builds only: `--ei ime_probe_reported_bottom <px>` makes the
     *  composer's inset guard read that number as the platform's reported
     *  IME inset, the way some OEM builds report one far larger than the real
     *  keyboard — the standing way to reproduce that on an emulator whose own
     *  report is honest. `--ei ime_probe_inset_px <px>` applies an exact inset
     *  directly, so a regression script can open/close the keyboard on apksim. */
    private fun applyImeProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        intent.getIntExtra("ime_probe_reported_bottom", 0).takeIf { it > 0 }?.let {
            com.anindra.messages.ui.ImeGuard.debugReportedBottomPx = it
        }
        val applied = intent.getIntExtra("ime_probe_inset_px", -1)
        if (applied >= 0) {
            com.anindra.messages.ui.ImeGuard.debugAppliedBottomPx =
                applied.takeIf { it > 0 }
        }
    }

    /** Debug builds only: `--es owner_avatar_probe <uri>` sets the profile photo
     *  the way the sheet's picker would, and `--ez owner_avatar_clear true`
     *  removes it. The system photo picker cannot be driven from a script, so
     *  this is the only way to assert the avatar end to end on an emulator. */
    private fun applyOwnerAvatarProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val store = com.anindra.messages.data.OwnerAvatarStore.forContext(this)
        if (intent.getBooleanExtra("owner_avatar_clear", false)) {
            store.clear()
            android.util.Log.d("OwnerAvatarProbe", "cleared=${store.custom() ?: "none"}")
            return
        }
        val uri = android.net.Uri.parse(intent.getStringExtra("owner_avatar_probe") ?: return)
        // A debug probe is still an untrusted URI: a content URI must not
        // reach private storage, and a file URI may only name a file this app
        // itself put in its own files directory (#522).
        val bytes = com.anindra.messages.data.OwnerAvatarImage.readProbe(this, uri, filesDir)
        val path = bytes?.let { store.put(it) }
        android.util.Log.d("OwnerAvatarProbe", "saved=${path ?: "failed"}")
    }

    /** Debug builds only: `--es transfer_log_probe` logs the stored runs, so a
     *  regression script can assert on a transfer that the UI drove itself. */
    private fun applyTransferLogProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        if (!intent.getBooleanExtra("transfer_log_probe", false)) return
        val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class]
        vm.dumpTransferLog { entries -> vm.logTransferEntries(entries) }
    }

    /**
     * Debug builds only: `--es lock_session_probe unlock|lock|query` drives the
     * app-lock session, so a script can assert its lifetime without a real
     * biometric prompt (an emulator has no enrolled fingerprint).
     */
    /**
     * Debug builds only: `--es mms_probe off|on` flips the MMS switch, so a
     * regression script can drive the composer without walking the settings
     * tree. It writes the same setting the switch writes.
     */
    private fun applyMmsProbe(intent: Intent, vm: AppViewModel) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        // if/else rather than a `when`: the navigation test reads string-keyed
        // branches as screens, and a probe is not one.
        val probe = intent.getStringExtra("mms_probe")
        if (probe == "off") vm.setMmsEnabled(false)
        if (probe == "on") vm.setMmsEnabled(true)
    }

    private fun applyLockSessionProbe(intent: Intent) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        when (intent.getStringExtra("lock_session_probe")) {
            "unlock" -> {
                com.anindra.messages.data.LockSession.grant()
                android.util.Log.d("LockSessionProbe", "unlocked=true")
            }
            "lock" -> {
                com.anindra.messages.data.LockSession.clear()
                android.util.Log.d("LockSessionProbe", "unlocked=false")
            }
            "query" -> android.util.Log.d(
                "LockSessionProbe",
                "unlocked=${com.anindra.messages.data.LockSession.isUnlocked()}"
            )
        }
    }

    private fun applyPrivacyModeProbe(intent: Intent, vm: AppViewModel) {
        // Debug builds only: this probe persistently writes a privacy setting
        // from an exported activity, so any installed app could otherwise
        // switch Privacy mode off without the user opening Settings.
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        if (intent.hasExtra("privacy_mode")) {
            (application as com.anindra.messages.MessagesApplication).repository.settings.privacyModeEnabled =
                intent.getBooleanExtra("privacy_mode", false)
        }
    }

    /**
     * Debug builds only: `--es app_lock_probe enable|disable` sets App lock
     * without the credential check the settings toggle goes through, so a script
     * can drive the gate on an emulator that has no fingerprint or PIN enrolled.
     * It writes the real setting, exactly as the toggle does — nothing here
     * pretends an authentication happened.
     */
    private fun applyWidgetProbe(intent: Intent, vm: AppViewModel) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        if (!intent.getBooleanExtra("widget_probe", false)) return
        val repository = (application as MessagesApplication).repository
        val unreadAtTop = vm.settings.unreadAtTopEnabled
        val appLock = vm.settings.appLockEnabled
        val privacy = vm.settings.privacyModeEnabled
        // The snapshot query is a blocking DB read, so keep it off the main thread.
        Thread {
            val conversations = kotlinx.coroutines.runBlocking {
                repository.conversations().first()
            }
            android.util.Log.d(
                "WidgetProbe",
                com.anindra.messages.widget.WidgetProbe.line(
                    conversations, unreadAtTop, appLock, privacy
                )
            )
        }.start()
    }

    private fun applyAppLockProbe(intent: Intent, vm: AppViewModel) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val probe = intent.getStringExtra("app_lock_probe") ?: return
        if (probe != "enable" && probe != "disable") return
        val enabled = probe == "enable"
        vm.settings.appLockEnabled = enabled
        appLockEnabled = enabled
        android.util.Log.d("AppLockProbe", "appLockEnabled=$enabled")
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyFakeDualSim(intent)
        applyMmsProbe(intent)
        applyMmsStageProbe(intent)
        applySmsIeProbe(intent)
        applyBackupProbe(intent)
        applyBackupExportProbe(intent)
        applyMmsRecheckProbe(intent)
        applyMmsDownloadProbe(intent)
        applyOwnerAvatarProbe(intent)
        applyTransferLogProbe(intent)
        applyImeProbe(intent)
        val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class.java]
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            when (intent.getStringExtra("set_theme")) {
                "dark", "light", "system", "amoled", "dynamic", "dynamic_amoled" -> vm.themeMode = intent.getStringExtra("set_theme")!!
            }
            intent.getFloatExtra("chat_zoom", 0f).takeIf { it > 0f }?.let { vm.debugChatZoom = it }
        }
        applyPrivacyModeProbe(intent, vm)
        applyAppLockProbe(intent, vm)
        applyLockSessionProbe(intent)
        applyWidgetProbe(intent, vm)
        if (intent.getBooleanExtra("open_settings", false)) navRoute = "settings"
        com.anindra.messages.widget.WidgetRoute.forExtras(
            intent.getBooleanExtra(com.anindra.messages.widget.WidgetIntents.EXTRA_OPEN_INBOX, false),
            intent.getBooleanExtra(com.anindra.messages.widget.WidgetIntents.EXTRA_OPEN_NEW_MESSAGE, false)
        )?.let { navRoute = it }
        applyConversationRoute(intent)
        if (isBubbleLaunch(intent)) navRoute = "opening"
        applyShareIntent(intent)
    }

    /**
     * Opens the chat an intent names. A widget row names its conversation by id,
     * because a group created from a 1:1 keeps that contact's address, and the
     * address route resolves back to the 1:1 thread.
     */
    private fun applyConversationRoute(intent: Intent) {
        val widgetId = intent.getLongExtra(
            com.anindra.messages.widget.WidgetIntents.EXTRA_OPEN_CONVERSATION_ID,
            0L
        )
        if (widgetId > 0L) {
            pendingOpenConversationId = widgetId
            return
        }
        intent.getStringExtra("open_conversation_address")?.let {
            pendingOpenAddress = it
            // The bubble's own notification is the bubble: dismissing it here
            // would close the window this activity was launched into.
            if (!isBubbleLaunch(intent)) {
                com.anindra.messages.sms.NotificationHelper.clearConversationNotification(
                    this@MainActivity, null, it
                )
            }
        }
        if (isBubbleLaunch(intent)) {
            navRoute = "opening"
            bubbleLaunchAddress = intent.getStringExtra("open_conversation_address")
        }
    }

    /**
     * Reads an inbound share (`ACTION_SEND` / `ACTION_SEND_MULTIPLE` / `SENDTO`)
     * and decides where it lands: a named recipient opens straight into that
     * chat, while shared content with no recipient needs a recipient chosen
     * first, so it opens the picker and carries the content to the chat.
     */
    private fun applyShareIntent(intent: Intent) {
        recipientFromIntent(intent)?.let { pendingOpenAddress = it }
        shareBodyFromIntent(intent)?.let { pendingShareBody = it }
        sharedMediaFromIntent(intent)?.let { pendingShareMedia = it }
        val hasContent = pendingShareBody.isNotBlank() || pendingShareMedia.isNotEmpty()
        when {
            pendingOpenAddress != null && navRoute == "list" -> navRoute = "opening"
            pendingOpenAddress == null && hasContent && navRoute == "list" -> navRoute = "new"
        }
    }

    /** Recipient of an external `sms:`/`smsto:`/`mms:`/`mmsto:` launch (the
     *  Contacts "Text" button), or null when the intent carries no address.
     *  Strips the `?body=` query and takes the first of any `;`/`,`-separated
     *  recipients, so the chat opens on the dialed number instead of the list. */
    private fun recipientFromIntent(intent: Intent): String? {
        val data = intent.data ?: return null
        val scheme = data.scheme?.lowercase(java.util.Locale.ROOT) ?: return null
        if (scheme !in setOf("sms", "smsto", "mms", "mmsto")) return null
        val raw = data.schemeSpecificPart?.trimStart('/') ?: return null
        val first = raw.substringBefore('?').split(';', ',').firstOrNull()?.trim().orEmpty()
        val decoded = Uri.decode(first)
        return decoded.ifBlank { null }
    }

    /**
     * Body text supplied by an external share intent.
     *
     * `sms_body` is checked first because that is what every other SMS app
     * reads and the order has to match theirs: an app that fills both it and
     * the `?body=` query means the extra, and we would otherwise take the
     * query's copy. `EXTRA_TEXT` is read on every action, not just
     * `ACTION_SEND` — a bank app firing `SENDTO` puts the receipt there.
     *
     * The result is passed through [ShareText.repairMojibake] because a sender
     * that built its URI from UTF-8 bytes read as Latin-1 hands over a body
     * that is unreadable in any script, and it is sent exactly as received.
     */
    private fun shareBodyFromIntent(intent: Intent): String? {
        val query = intent.data?.encodedQuery
        val text = intent.getStringExtra("sms_body")
            ?: ShareText.bodyFromQuery(query)
            ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        return text?.let(ShareText::repairMojibake)?.trim()?.takeIf { it.isNotBlank() }
    }

    /**
     * Image URIs from a share intent, normalised to something this process can
     * still read later.
     *
     * The grant a share intent carries is tied to *this* task, so it dies with
     * the activity and the copy would be unreadable by the time the user picks
     * a recipient. Every incoming URI is therefore copied into the app's cache
     * immediately and the cache copy is what travels on. `EXTRA_STREAM` is a
     * single Uri under `ACTION_SEND` and a list under `ACTION_SEND_MULTIPLE`;
     * both are accepted, and the clip is honoured when there is no stream extra.
     */
    private fun sharedMediaFromIntent(intent: Intent): List<Uri>? {
        val shared = when (intent.action) {
            // IntentCompat is the version-safe read: the plain getters are
            // deprecated from API 33 and the replacement only exists there.
            Intent.ACTION_SEND ->
                androidx.core.content.IntentCompat
                    .getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let(::listOf)
                    ?: intent.clipDataUris()
            Intent.ACTION_SEND_MULTIPLE ->
                androidx.core.content.IntentCompat
                    .getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipDataUris()
            else -> null
        }?.filter { it.scheme == "content" || it.scheme == "file" }
        if (shared.isNullOrEmpty()) return null
        return shared.mapNotNull(::copyIntoCache).distinct()
    }

    @Suppress("DEPRECATION")
    private fun Intent.clipDataUris(): List<Uri> {
        val clip = clipData ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it)?.uri }
    }

    /**
     * Copies a shared URI into the cache, returning null if it cannot be read.
     *
     * The copy keeps the image's extension. That is load-bearing, not tidiness:
     * the stored URI is handed to Coil, which asks the resolver for a MIME type,
     * and `FileProvider` derives that type *from the file name*. An extensionless
     * copy reports no type, no decoder is chosen, and the bubble renders empty
     * even though the bytes are a perfectly good image — which is exactly what a
     * shared photo did before this was fixed.
     */
    private fun copyIntoCache(uri: Uri): Uri? {
        val dir = java.io.File(cacheDir, "shared").apply { mkdirs() }
        val file = java.io.File(dir, "share-${System.currentTimeMillis()}-${(0..9999).random()}${sharedExtension(uri)}")
        val copied = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { input.copyTo(it) }
                true
            } ?: false
        }.getOrDefault(false)
        if (!copied) {
            file.delete()
            return null
        }
        return androidx.core.content.FileProvider.getUriForFile(
            this, "$packageName.fileprovider", file
        )
    }

    /**
     * Extension for the cache copy, taken from the source URI's own extension
     * and otherwise from the resolved MIME type. Falls back to `.jpg`, matching
     * how the app already names an untyped attachment.
     */
    private fun sharedExtension(uri: Uri): String {
        // A segment with no dot must not become its own "extension"
        // (substringAfterLast returns the whole segment then).
        val segment = uri.lastPathSegment?.substringBefore('?')?.substringBefore('#')
        val fromPath = segment?.takeIf { it.contains('.') }
            ?.substringAfterLast('.', "")?.lowercase()
            ?.takeIf { it.isNotBlank() && it.length <= 5 && it.all(Char::isLetterOrDigit) }
        if (fromPath != null) return ".$fromPath"
        val resolved = runCatching { contentResolver.getType(uri) }.getOrNull()
        return when (MmsSupport.mime(resolved ?: "")) {
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/heic", "image/heif" -> ".heic"
            "image/gif" -> ".gif"
            "image/bmp" -> ".bmp"
            "video/mp4" -> ".mp4"
            "audio/mpeg" -> ".mp3"
            else -> ".jpg"
        }
    }
}
