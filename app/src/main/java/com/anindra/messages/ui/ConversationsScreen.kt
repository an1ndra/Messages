package com.anindra.messages.ui

import android.Manifest
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.Motion
import com.anindra.messages.ui.theme.motionSpring
import com.anindra.messages.ui.theme.motionTween
import com.anindra.messages.ui.theme.animateListItem
import com.anindra.messages.ui.theme.startChatContainer
import com.anindra.messages.ui.theme.startChatContent
import com.anindra.messages.AppViewModel
import com.anindra.messages.R
import com.anindra.messages.hideUrls
import com.anindra.messages.data.Conversation
import com.anindra.messages.data.ConversationSearchMatch
import com.anindra.messages.data.InboxCategory
import com.anindra.messages.data.PhoneNumberUtils
import com.anindra.messages.data.StarredMessage
import com.anindra.messages.data.ConversationList
import com.anindra.messages.data.SwipeAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
    vm: AppViewModel,
    onOpenConversation: (Long, String) -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    /**
     * The list is composed behind the chat even while the chat is showing, so
     * its Back handler would otherwise answer a bubble's Back (and swallow it)
     * when the chat has handed that decision to the platform (#441).
     */
    backHandled: Boolean = true
) {
    val reduceMotion = LocalReduceMotion.current
    val conversationsState by remember(vm) {
        vm.conversations.map { it as List<Conversation>? }
    }.collectAsStateWithLifecycle(
        initialValue = if (vm.hasLoadedOnce || vm.settings.firstImportDone) vm.cachedConversations else null
    )
    val conversationsEmitted = conversationsState != null
    val conversations = conversationsState.orEmpty()
    val scheduledAll by vm.scheduledMessages().collectAsStateWithLifecycle(emptyList())
    val scheduledPreview = remember(scheduledAll) {
        scheduledAll
            .sortedBy { it.timestamp }
            .associate { it.conversationId to it.body }
    }
    val contacts by remember(vm) { vm.contacts }.collectAsStateWithLifecycle(emptyList())
    val workNums = remember(contacts) {
        contacts.filter { it.workProfile }.map { phoneKey(it.number) }.toSet()
    }
    // Recreated on empty→loaded so the list opens at the top (no restored offset, no anchor jump).
    val listState = remember(conversations.isNotEmpty()) { LazyListState(0, 0) }
    // GM behavior: the stringResource(R.string.access_start_chat) pill collapses to an icon-only FAB as soon as
    // the list scrolls away from the top, and re-expands when it returns.
    val fabExpanded = remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        }
    }.value
    // Past a screen or two of rows, a shortcut back to the top earns its place.
    val backToTop = remember(listState) {
        derivedStateOf { BackToTop.visible(listState.firstVisibleItemIndex) }
    }.value
    val scope = rememberCoroutineScope()
    var surfacedUnread by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var userScrolledAway by remember { mutableStateOf(false) }
    var unreadSeeded by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchScope by remember { mutableStateOf(SearchScope.All) }
    val archiveUnlocked by com.anindra.messages.data.ArchiveLockSession.unlocked.collectAsStateWithLifecycle()
    val archiveLockEnabled = vm.settings.archiveLockEnabled
    val archiveSealedNow = archiveLockEnabled && !archiveUnlocked
    var showArchivedState by remember { mutableStateOf(false) }
    val archivedOpen = showArchivedState && !archiveSealedNow
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    fun promptArchiveUnlock(onOk: () -> Unit) {
        verifyForArchiveUnlock(context) { verdict ->
            when (verdict) {
                AppLockVerdict.Verified -> {
                    com.anindra.messages.data.ArchiveLockSession.grant()
                    onOk()
                }
                AppLockVerdict.NoScreenLock -> Toast.makeText(
                    context,
                    context.getString(R.string.lock_setup_needed),
                    Toast.LENGTH_LONG
                ).show()
                AppLockVerdict.Rejected -> Unit
            }
        }
    }
    fun leaveArchived() {
        showArchivedState = false
        com.anindra.messages.data.ArchiveLockSession.clear()
    }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val openConversationFromSearch = remember(focusManager, keyboardController, onOpenConversation) {
        SearchFocusRelease(focusManager, keyboardController, onOpenConversation)
    }
    val syncDone by vm.initialSyncDone.collectAsStateWithLifecycle()
    val syncProgress by vm.initialSyncProgress.collectAsStateWithLifecycle()
    // live SMS access state (re-checked on resume)
    var readSmsAllowed by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            readSmsAllowed =
                context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Relative list timestamps ("Now", "5 min") must age while the screen is
    // visible; tick every 30s (and immediately on resume) to recompose them.
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            nowTick = System.currentTimeMillis()
            while (true) {
                kotlinx.coroutines.delay(30_000L)
                nowTick = System.currentTimeMillis()
            }
        }
    }
    val readSmsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        readSmsAllowed = granted
        if (granted) vm.requeryFromSystem()
    }
    var minSkeletonShown by rememberSaveable {
        mutableStateOf(vm.hasLoadedOnce || vm.settings.firstImportDone)
    }
    // skeleton stays while importing; denied SMS access ends it (panel takes over)
    // "First import done" is persisted, so an update that re-imports (or a
    // migration that rewrites threads) still starts with it true: trusting the
    // flag alone skipped the skeleton and left a blank list on screen while the
    // work ran. A sync in flight keeps the skeleton and its progress bar.
    // The list shows the moment there is anything to show. The skeleton is for
    // an inbox that is still being filled for the first time — not for the
    // background re-sync every launch runs, which used to hold a full inbox
    // behind a skeleton for as long as the import took.
    val loaded = InboxLoadState.loaded(
        minSkeletonShown = minSkeletonShown,
        conversationsEmitted = conversationsEmitted,
        hasConversations = conversations.isNotEmpty(),
        readSmsAllowed = readSmsAllowed,
        syncDone = syncDone,
        syncProgress = syncProgress
    )
    var sheetConvoId by remember { mutableLongStateOf(-1L) }
    val sheetConvo = conversations.find { it.id == sheetConvoId }
    // The owner's own picture, behind a long press on the top bar's avatar.
    var ownerSheetOpen by remember { mutableStateOf(false) }
    val ownerStore = remember { com.anindra.messages.data.OwnerAvatarStore.forContext(context) }
    val ownerRevision = ownerStore.revision
    val deviceProfilePhoto by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { resolveOwnerPhotoUri(context) }
    }
    val ownerPhoto = remember(ownerRevision) { ownerStore.custom() }
    val ownerAvatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { picked ->
        if (picked != null) {
            // The picker hands back a URI the user chose. Read only an image
            // from a content URI outside private storage, then store the
            // app's own PNG copy (#522/#523, CodeQL #527/#528).
            com.anindra.messages.data.OwnerAvatarImage.readContent(context, picked)
                ?.let { ownerStore.put(it) }
        }
        ownerSheetOpen = false
    }
    // #340: long-press starts a multi-conversation selection so several threads
    // can be deleted in one go, like the message-level selection inside a chat.
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectionActive = ConversationSelection.isActive(selectedIds)
    var permanentDeleteTarget by remember { mutableStateOf<Conversation?>(null) }
    // Recompute row-level settings whenever any setting changes (SettingsStore is a
    // singleton, so keying on the object would freeze these at first composition).
    val settingsRevision by vm.settings.revision.collectAsStateWithLifecycle()
    val leftSwipe = vm.settings.swipeLeftAction != SwipeAction.OFF
    val rightSwipe = vm.settings.swipeRightAction != SwipeAction.OFF
    val rowSettings = remember(settingsRevision) {
        RowSettings(
            pinnedEnabled = vm.settings.pinnedEnabled,
            draftsEnabled = vm.settings.draftsEnabled,
            archivingEnabled = vm.settings.archivingEnabled,
            blockingEnabled = vm.settings.blockingEnabled,
            swipeEnabled = leftSwipe || rightSwipe,
            swipeLeftAction = vm.settings.swipeLeftAction,
            swipeRightAction = vm.settings.swipeRightAction,
            hideLinks = vm.settings.hideLinks
        )
    }

    LaunchedEffect(Unit) {
        if (!minSkeletonShown) {
            kotlinx.coroutines.delay(400)
            minSkeletonShown = true
        }
    }
    LaunchedEffect(loaded) {
        if (loaded) {
            if (!vm.hasLoadedOnce) vm.hasLoadedOnce = true
            android.util.Log.d(
                "InboxLoad",
                "loaded conversations=${conversations.size} emitted=$conversationsEmitted"
            )
        }
    }
    // Only a real scroll gesture counts; idle anchor shifts must not flip this.
    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(
                listState.isScrollInProgress,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset
            )
        }.collect { (scrolling, index, offset) ->
            if (scrolling) userScrolledAway = !(index == 0 && offset == 0)
        }
    }
    BackHandler(enabled = backHandled && selectionActive) {
        selectedIds = emptySet()
    }
    BackHandler(enabled = backHandled && !selectionActive && searching) {
        searching = false
        query = ""
    }
    BackHandler(enabled = backHandled && !selectionActive && !searching && archivedOpen) {
        leaveArchived()
    }
    // One Back from the inbox closes the app: no "press again to exit", which
    // only ever made the first press look like it did nothing.
    BackHandler(enabled = backHandled && !selectionActive && !searching && !archivedOpen) {
        (context as? Activity)?.finish()
    }

    // #374: one snackbar, LIFO. Queuing showSnackbar per swipe showed the oldest
    // action's Undo and restored the wrong chat; only the newest entry is shown,
    // and closing the snackbar closes the whole undo window.
    val undoStack = remember { UndoStack<UndoEntry>() }
    val undoRequests = remember { Channel<Unit>(Channel.CONFLATED) }
    val undoLabel = context.getString(R.string.action_undo)
    LaunchedEffect(undoRequests) {
        var showing: Job? = null
        while (true) {
            undoRequests.receive()
            showing?.cancelAndJoin()
            val entry = undoStack.peek() ?: continue
            showing = launch {
                val undo = entry.undo
                val result = snackbarHostState.showSnackbar(
                    message = entry.message,
                    actionLabel = if (undo == null) null else undoLabel,
                    duration = SnackbarDuration.Long
                )
                if (undo != null && result == SnackbarResult.ActionPerformed) {
                    undoStack.pop()
                    undo()
                    // Reveal the next entry so repeated Undo keeps walking back.
                    undoRequests.trySend(Unit)
                } else {
                    undoStack.clear()
                }
            }
        }
    }

    fun showUndo(message: String, undo: () -> Unit) {
        undoStack.push(UndoEntry(message, undo))
        undoRequests.trySend(Unit)
    }

    /** Reports a result that has nothing to undo, so no action button is drawn. */
    fun showNotice(message: String) {
        undoStack.push(UndoEntry(message, null))
        undoRequests.trySend(Unit)
    }

    fun moveToTrash(convo: Conversation) {
        if (vm.settings.permanentDeleteEnabled) {
            if (vm.settings.permanentDeleteWarn) {
                permanentDeleteTarget = convo
            } else {
                vm.deleteConversation(convo.id)
            }
            return
        }
        vm.deleteConversation(convo.id)
        showUndo(context.getString(R.string.convo_moved_to_trash)) { vm.restoreFromTrash(convo.id) }
    }

    fun archiveWithUndo(convo: Conversation) {
        fun doArchive() {
            vm.archiveConversation(convo.id)
            showUndo(context.getString(R.string.convo_archived)) { vm.unarchiveConversation(convo.id) }
        }
        if (archiveLockEnabled) promptArchiveUnlock { doArchive() } else doArchive()
    }

    fun markReadWithUndo(convo: Conversation) {
        val wasUnread = convo.unreadCount > 0
        if (wasUnread) vm.markRead(convo.id) else vm.markUnread(convo.id)
        showUndo(
            context.getString(if (wasUnread) R.string.convo_marked_read else R.string.convo_marked_unread)
        ) { vm.setRead(convo.id, !wasUnread) }
    }

    fun pinWithUndo(convo: Conversation) {
        val wasPinned = convo.pinned
        if (wasPinned) vm.unpin(convo.id) else vm.togglePin(convo.id)
        showUndo(
            context.getString(if (wasPinned) R.string.convo_unpinned else R.string.convo_pinned)
        ) { vm.setPinned(convo.id, !wasPinned) }
    }

    fun blockWithUndo(convo: Conversation) {
        vm.blockNumber(convo.address)
        showUndo(context.getString(R.string.convo_blocked)) { vm.unblockNumber(convo.address) }
    }

    fun callWithSwipe(convo: Conversation) {
        if (convo.members.size > 1) {
            Toast.makeText(context, R.string.convo_cannot_call_group, Toast.LENGTH_SHORT).show()
            return
        }
        val address = convo.address.trim()
        if (!PhoneNumberUtils.isDialableAddress(address)) {
            Toast.makeText(context, R.string.convo_cannot_call, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$address")))
        } catch (_: Exception) {
            Toast.makeText(context, R.string.convo_cannot_call, Toast.LENGTH_SHORT).show()
        }
    }

    val showArchiving = vm.settings.archivingEnabled
    val unreadAtTop = vm.settings.unreadAtTopEnabled

    val resolved = rememberSearchQueryFilters(query, vm.settings.calendarSystem)

    // Starred search obeys Archive Lock: while the archive session is sealed,
    // bookmarked messages from archived chats are not even queried into rows.
    val starredIncludeArchived =
        com.anindra.messages.data.ArchiveLockGate.allowsArchived(archiveLockEnabled, archiveUnlocked)
    val starredHits by remember(resolved, rowSettings.hideLinks, starredIncludeArchived) {
        vm.starredMessages(
            resolved.text,
            rowSettings.hideLinks,
            resolved.messageFilters,
            includeArchived = starredIncludeArchived
        )
    }.collectAsStateWithLifecycle(emptyList())

    val messageMatches = rememberMessageMatches(vm, resolved)
    val messageMatchIds = messageMatches.keys

    val displayed = rememberSearchResults(
        conversations, archivedOpen, resolved, unreadAtTop, rowSettings.hideLinks, messageMatchIds,
        showArchivedInMain = vm.settings.showArchivedInMain,
        archivedSealed = archiveSealedNow
    )
    val sealedIds = displayed
        .filter { com.anindra.messages.data.ArchiveLockGate.isSealed(it.archived, archiveLockEnabled, archiveUnlocked) }
        .map { it.id }
        .toSet()
    val selectableIds = ConversationSelection.selectableIds(displayed.map { it.id }, sealedIds)

    // A thread is classified once, when the list first sees it, and stored; the
    // tab only ever filters what is already there.
    LaunchedEffect(conversations) { vm.classifyInboxCategories(conversations) }
    // One Contacts pass for every row, so no avatar runs its own lookup while
    // composing. Keyed on the addresses: a new message must not re-scan.
    val avatarAddresses = remember(conversations) {
        conversations.flatMap { listOf(it.address) + it.members }
    }
    LaunchedEffect(avatarAddresses) { vm.refreshContactPhotos(avatarAddresses) }
    LaunchedEffect(vm.settings.inboxCategoriesEnabled) {
        if (!vm.settings.inboxCategoriesEnabled) vm.inboxCategory = null
    }
    val categorized = vm.inboxCategory?.let { tab -> displayed.filter { it.category == tab.key } }
        ?: displayed
    // The conversation-list scopes narrow `displayed`; Starred swaps the list
    // for message rows entirely (see the list branch below). Contacts looks at
    // who the chat is with, Messages at what was said. A `from:` filter has
    // already narrowed `displayed` itself, so the scopes only add their own
    // rule on top of it.
    val scoped = when {
        !searching -> categorized
        searchScope == SearchScope.Unread -> displayed.filter { it.unreadCount > 0 }
        searchScope == SearchScope.Contacts -> displayed.filter {
            it.name.contains(resolved.text, ignoreCase = true) ||
                it.address.contains(resolved.text, ignoreCase = true) ||
                it.display.contains(resolved.text, ignoreCase = true)
        }
        searchScope == SearchScope.Messages -> displayed.filter {
            val snippet = if (rowSettings.hideLinks) hideUrls(it.snippet) else it.snippet
            snippet.contains(resolved.text, ignoreCase = true) || it.id in messageMatchIds
        }
        else -> displayed
    }

    // Reveal a new unread only while the user is still at the top.
    LaunchedEffect(displayed) {
        if (archivedOpen || query.isNotBlank()) {
            surfacedUnread = displayed.associate { it.id to it.unreadCount }
            unreadSeeded = true
            return@LaunchedEffect
        }
        // Seed on the first real emission; the empty one is just the initial query.
        if (displayed.isEmpty()) return@LaunchedEffect
        val prev = surfacedUnread
        val increased = ConversationList.newlyUnread(displayed, prev)
        surfacedUnread = displayed.associate { it.id to it.unreadCount }
        if (unreadSeeded && increased != null && !userScrolledAway) {
            val idx = displayed.indexOfFirst { it.id == increased.id }
            if (idx >= 0) listState.scrollToItem(idx)
        }
        unreadSeeded = true
    }

    fun toggleSelection(convo: Conversation) {
        if (com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked)) return
        selectedIds = ConversationSelection.toggle(selectedIds, convo.id)
    }

    /** The batch follows the permanent-delete setting like any other delete, so
     *  it may only offer an Undo when it really went to Trash (#610). */
    fun trashSelection() {
        val ids = ConversationSelection.trashTargets(selectedIds, selectableIds)
        if (ids.isEmpty()) return
        selectedIds = emptySet()
        ids.forEach { vm.deleteConversation(it) }
        if (BulkDelete.undoable(vm.settings.permanentDeleteEnabled)) {
            showUndo(context.getString(R.string.convo_moved_to_trash_count, ids.size)) {
                ids.forEach { vm.restoreFromTrash(it) }
            }
        } else {
            showNotice(context.getString(R.string.convo_deleted_count, ids.size))
        }
    }

    fun archiveSelection() {
        val ids = ConversationSelection.trashTargets(selectedIds, selectableIds)
        if (ids.isEmpty()) return
        fun doArchive() {
            selectedIds = emptySet()
            ids.forEach { vm.archiveConversation(it) }
            showUndo(context.getString(R.string.convo_archived_count, ids.size)) {
                ids.forEach { vm.unarchiveConversation(it) }
            }
        }
        if (archiveLockEnabled) promptArchiveUnlock { doArchive() } else doArchive()
    }

    // A search, an archive-view switch, a lock re-arm or a delete can remove
    // rows from under the selection; the bar must only ever count selectable
    // rows that exist on screen.
    LaunchedEffect(displayed, archiveLockEnabled, archiveUnlocked) {
        if (archiveSealedNow) {
            showArchivedState = false
            selectedIds = emptySet()
        } else if (selectionActive) {
            selectedIds = ConversationSelection.prune(selectedIds, selectableIds)
        }
    }

    val revealAtPx = with(LocalDensity.current) { 72.dp.toPx() }
    // A downward drag the list has nothing left to consume means it is already
    // at the top: that is the pull that reveals the tabs.
    val pullToReveal = remember(vm, revealAtPx, vm.settings.inboxCategoriesEnabled) {
        object : NestedScrollConnection {
            private var pulled = 0f
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || vm.inboxCategoriesRevealed ||
                    !vm.settings.inboxCategoriesEnabled
                ) {
                    return Offset.Zero
                }
                if (available.y <= 0f) {
                    pulled = 0f
                    return Offset.Zero
                }
                pulled += available.y
                if (pulled >= revealAtPx) {
                    pulled = 0f
                    vm.inboxCategoriesRevealed = true
                }
                return Offset.Zero
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (!archivedOpen) {
                StartChatFab(expanded = fabExpanded, onClick = onNewChat)
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().nestedScroll(pullToReveal)) {

            if (selectionActive) {
                ConversationSelectionBar(
                    selectedCount = selectedIds.size,
                    archivingEnabled = rowSettings.archivingEnabled,
                    onClear = { selectedIds = emptySet() },
                    onDelete = { trashSelection() },
                    onArchive = { archiveSelection() },
                    onSelectAll = {
                        selectedIds = ConversationSelection.selectAll(selectableIds)
                    }
                )
            } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ConversationHeader.HEIGHT)
                    // The back arrow sits where the settings TopAppBar puts
                    // it (4dp outer padding), not at the list's 16dp inset.
                    .padding(horizontal = if (searching || archivedOpen) 4.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (searching) {
                    IconButton(onClick = { searching = false; query = "" }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.icon_close_search))
                    }
                    val focusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focusRequester.requestFocus() }
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.conversations_search)) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.weight(1f).offset(x = (-12).dp).focusRequester(focusRequester)
                    )
                } else {
                    if (archivedOpen) {
                        IconButton(onClick = { leaveArchived() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.icon_back_to_inbox))
                        }
                        Text(
                            stringResource(R.string.conversations_archived),
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Text(
                            stringResource(R.string.conversations_messages),
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.weight(1f)
                        )
                        if (showArchiving) {
                            IconButton(onClick = {
                                if (com.anindra.messages.data.ArchiveLockGate.allowsArchived(archiveLockEnabled, archiveUnlocked)) {
                                    showArchivedState = true
                                } else {
                                    promptArchiveUnlock { showArchivedState = true }
                                }
                            }) {
                                Icon(Icons.Rounded.Archive, stringResource(R.string.conversations_archived))
                            }
                        }
                        IconButton(onClick = { searching = true }) {
                            Icon(Icons.Outlined.Search, stringResource(R.string.icon_search))
                        }
                        val haptics = LocalHapticFeedback.current
                        val ownerLabel = stringResource(R.string.owner_avatar_title)
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    onClick = onOpenSettings,
                                    onLongClickLabel = ownerLabel,
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        ownerSheetOpen = true
                                    }
                                )
                                .semantics { contentDescription = ownerLabel },
                            contentAlignment = Alignment.Center
                        ) {
                            OwnerAvatar(
                                size = 32.dp,
                                backgroundColor = MaterialTheme.colorScheme.primary,
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
            }

            // Part of the same frame as the header swap on purpose: growing it
            // in afterwards moved the whole list a second time, which read as
            // the screen jumping twice on the way into search.
            if (searching) {
                SearchScopeChips(
                    selected = searchScope,
                    onSelect = { searchScope = it }
                )
                // What the query was understood to filter by, removable with a
                // tap; a plain query draws nothing here.
                SearchFilterChips(resolved) { kind ->
                    query = resolved.parsed.without(kind)
                }
            }

            // Hidden until the list is pulled down: the tabs are a thing you
            // ask for, and the state lives in the view model, so it survives a
            // trip to a chat or settings and is gone after a restart.
            AnimatedVisibility(
                visible = vm.settings.inboxCategoriesEnabled &&
                    vm.inboxCategoriesRevealed && !searching && !archivedOpen,
                enter = fadeIn(motionTween(reduceMotion, Motion.DURATION_SHORT4)) +
                    expandVertically(
                        animationSpec = motionSpring(reduceMotion),
                        expandFrom = Alignment.Top
                    ),
                exit = fadeOut(motionTween(reduceMotion, Motion.DURATION_SHORT4)) +
                    shrinkVertically(
                        animationSpec = motionSpring(reduceMotion),
                        shrinkTowards = Alignment.Top
                    )
            ) {
                InboxCategoryChips(
                    selected = vm.inboxCategory,
                    onSelect = { vm.inboxCategory = it },
                    onDismiss = {
                        vm.inboxCategory = null
                        vm.inboxCategoriesRevealed = false
                    }
                )
            }

            syncProgress?.let { progress ->
                LinearWavyProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = context.getString(R.string.access_loading_messages) },
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            val railToday = stringResource(R.string.time_today)
            val railYesterday = stringResource(R.string.time_yesterday)
            val railLabel: (Int) -> String = { idx ->
                val ts = if (searching && searchScope == SearchScope.Starred) {
                    starredHits.getOrNull(idx)?.timestamp
                } else {
                    scoped.getOrNull(idx)?.timestamp
                }
                if (ts == null) "" else railDateLabel(
                    ts,
                    nowTick,
                    railToday,
                    railYesterday,
                    com.anindra.messages.data.SettingsStore.calendarSystemOf(context)
                )
            }

            // Swapped, not cross-faded: this surface holds the whole list, and
            // fading it draws every row twice at partial alpha — which reads as
            // the list blinking when the skeleton is replaced or a chat is
            // closed back into it.
            if (!loaded) {
                ProvideShimmer {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(8, key = { "skeleton_$it" }) { SkeletonConversationRow() }
                        item(key = "spacer") { Spacer(Modifier.height(96.dp)) }
                    }
                }
            } else if (!readSmsAllowed && conversations.isEmpty()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    OwnerAvatar(
                        size = 72.dp,
                        backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.height(20.dp))
                    Text(
                        stringResource(R.string.conversations_allow_sms_access),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.conversations_sms_permission),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { readSmsPermissionLauncher.launch(Manifest.permission.READ_SMS) }) {
                        Text(stringResource(R.string.conversations_allow_access))
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { vm.requeryFromSystem() }) {
                        Text(stringResource(R.string.conversations_retry_loading))
                    }
                    TextButton(onClick = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }) {
                        Text(stringResource(R.string.conversations_open_settings))
                    }
                }
            } else {
                if (searching && searchScope == SearchScope.Starred) {
                    if (starredHits.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                stringResource(R.string.starred_empty),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.starred_empty_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                                items(starredHits, key = { "star_${it.messageId}" }) { hit ->
                                    StarredHitRow(
                                        hit = hit,
                                        now = nowTick,
                                        onClick = {
                                            if (com.anindra.messages.data.ArchiveLockGate.isSealed(hit.archived, archiveLockEnabled, archiveUnlocked)) {
                                                promptArchiveUnlock {
                                                    openConversationFromSearch(hit.conversationId, hit.body)
                                                }
                                            } else {
                                                openConversationFromSearch(hit.conversationId, hit.body)
                                            }
                                        }
                                    )
                                }
                                item(key = "spacer") { Spacer(Modifier.height(96.dp)) }
                            }
                            FastScrollRail(
                                listState = listState,
                                labelForIndex = railLabel,
                                reduceMotion = reduceMotion,
                                modifier = Modifier.align(Alignment.CenterEnd)
                            )
                        }
                    }
                } else CompositionLocalProvider(
                    LocalNowTick provides nowTick,
                    LocalScheduledPreview provides scheduledPreview
                ) {
                    if (searching && scoped.isEmpty() &&
                        searchScope != SearchScope.Starred
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                stringResource(
                                    if (searchScope == SearchScope.Unread) {
                                        R.string.search_scope_unread_empty
                                    } else {
                                        R.string.search_scope_no_results
                                    }
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else if (!searching && scoped.isEmpty()) {
                        LaunchedEffect(archivedOpen) {
                            android.util.Log.d("InboxEmpty", "shown archived=$archivedOpen")
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            EmptyFolder(
                                text = stringResource(
                                    if (archivedOpen) R.string.conversations_archived_empty
                                    else R.string.conversations_empty
                                ),
                                illustration = androidx.compose.ui.res.painterResource(
                                    R.drawable.ic_empty_conversations
                                )
                            )
                        }
                    } else
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(scoped, key = { _, convo -> convo.id }) { index, convo ->
                            SwipeableConversationItem(
                                context,
                                modifier = Modifier
                                    .spreadRow(index)
                                    .animateListItem(this, reduceMotion),
                                settings = rowSettings,
                                swipeEnabled = rowSettings.swipeEnabled && !archivedOpen && !selectionActive &&
                                    !com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked),
                                convo = convo,
                                workProfile = workNums.contains(phoneKey(convo.address)),
                                showArchived = archivedOpen,
                                sealed = com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked),
                                selected = convo.id in selectedIds,
                                selectionMode = selectionActive,
                                searchMatch = if (searching) messageMatches[convo.id] else null,
                                onClick = {
                                    if (com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked)) {
                                        if (!selectionActive) {
                                            promptArchiveUnlock {
                                                openConversationFromSearch(convo.id, "")
                                            }
                                        }
                                    } else if (selectionActive) {
                                        toggleSelection(convo)
                                    } else {
                                        openConversationFromSearch(
                                            convo.id,
                                            if (searching) ConversationList.handoffQuery(convo, query) else ""
                                        )
                                    }
                                },
                                onDelete = { moveToTrash(convo) },
                                onArchive = { archiveWithUndo(convo) },
                                onToggleRead = { markReadWithUndo(convo) },
                                onTogglePin = { pinWithUndo(convo) },
                                onBlock = { blockWithUndo(convo) },
                                onCall = { callWithSwipe(convo) },
                                onLongClick = {
                                    if (!com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked)) {
                                        sheetConvoId = convo.id
                                    }
                                }
                            )
                        }
                        item(key = "spacer") { Spacer(Modifier.height(96.dp)) }
                    }
                    FastScrollRail(
                        listState = listState,
                        labelForIndex = railLabel,
                        reduceMotion = reduceMotion,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                    }
                }
            }
        }
    }

    // Middle of the bottom edge, over the list: the FAB slot would place it at
    // the end and pad it, which is not the middle of the screen.
    AnimatedVisibility(
        visible = backToTop && !archivedOpen,
        enter = BackToTop.enter(reduceMotion),
        exit = BackToTop.exit(reduceMotion),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = 24.dp)
    ) {
        BackToTopFab(onClick = { scope.launch { listState.animateScrollToItem(0) } })
    }
    }

    if (ownerSheetOpen) {
        OwnerProfileSheet(onDismiss = { ownerSheetOpen = false }) {
            OwnerProfileSheetContent(
                preview = com.anindra.messages.data.OwnerAvatarStore.resolve(
                    custom = ownerPhoto,
                    deviceProfile = deviceProfilePhoto,
                ),
                hasCustom = ownerPhoto != null,
                onAdd = {
                    ownerAvatarPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemove = {
                    ownerStore.clear()
                    ownerSheetOpen = false
                },
            )
        }
    }

    if (sheetConvo != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { sheetConvoId = -1L },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 32.dp)
            ) {
                Text(
                    text = if (sheetConvo.name == sheetConvo.address) BidiText.ltr(sheetConvo.display) else sheetConvo.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                if (archivedOpen) {
                    SheetActionRow(Icons.Rounded.Archive, stringResource(R.string.sheet_unarchive), MaterialTheme.colorScheme.primary) {
                        sheetConvoId = -1L; vm.unarchiveConversation(sheetConvo.id)
                    }
                } else {
                    if (rowSettings.pinnedEnabled) {
                        SheetActionRow(
                            Icons.Rounded.PushPin,
                            if (sheetConvo.pinned) stringResource(R.string.sheet_unpin) else stringResource(R.string.sheet_pin),
                            MaterialTheme.colorScheme.primary
                        ) { sheetConvoId = -1L; vm.togglePin(sheetConvo.id) }
                    }
                    if (rowSettings.archivingEnabled) {
                        SheetActionRow(Icons.Rounded.Archive, stringResource(R.string.sheet_archive), MaterialTheme.colorScheme.primary) {
                            sheetConvoId = -1L; archiveWithUndo(sheetConvo)
                        }
                    }
                    val unread = sheetConvo.unreadCount > 0
                    SheetActionRow(
                        if (unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread,
                        stringResource(
                            if (unread) R.string.sheet_mark_read else R.string.sheet_mark_unread
                        ),
                        MaterialTheme.colorScheme.primary
                    ) { sheetConvoId = -1L; markReadWithUndo(sheetConvo) }
                    SheetActionRow(
                        Icons.Rounded.SelectAll,
                        stringResource(R.string.sheet_multi_select),
                        MaterialTheme.colorScheme.primary
                    ) {
                        sheetConvoId = -1L
                        selectedIds = setOf(sheetConvo.id)
                    }
                    SheetActionRow(Icons.Rounded.Delete, stringResource(R.string.sheet_delete), MaterialTheme.colorScheme.error) {
                        sheetConvoId = -1L; moveToTrash(sheetConvo)
                    }
                    if (rowSettings.blockingEnabled) {
                        SheetActionRow(Icons.Rounded.Block, stringResource(R.string.sheet_block), MaterialTheme.colorScheme.error) {
                            sheetConvoId = -1L; vm.blockNumber(sheetConvo.address)
                        }
                    }
                }
            }
        }
    }

    permanentDeleteTarget?.let { convo ->
        PermanentDeleteConfirmDialog(
            onConfirm = { dontShowAgain ->
                if (dontShowAgain) vm.settings.permanentDeleteWarn = false
                permanentDeleteTarget = null
                vm.deleteConversation(convo.id)
            },
            onDismiss = { permanentDeleteTarget = null }
        )
    }
}

@Composable
internal fun SwipeableConversationItem(
    context: android.content.Context,
    settings: RowSettings,
    swipeEnabled: Boolean,
    convo: Conversation,
    workProfile: Boolean,
    showArchived: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onArchive: () -> Unit = {},
    onToggleRead: () -> Unit = {},
    onTogglePin: () -> Unit = {},
    onBlock: () -> Unit = {},
    onCall: () -> Unit = {},
    onLongClick: () -> Unit = {},
    selected: Boolean = false,
    selectionMode: Boolean = false,
    sealed: Boolean = false,
    searchMatch: ConversationSearchMatch? = null,
    modifier: Modifier = Modifier
) {
    if (swipeEnabled && !sealed) {
        SwipeConversationItem(context, settings, convo, workProfile, onClick, onDelete, onArchive, onToggleRead, onTogglePin, onBlock, onCall, onLongClick, modifier, selected, selectionMode, searchMatch)
    } else {
        ConversationRow(
            modifier = modifier,
            context = context,
            settings = settings,
            convo = convo,
            workProfile = workProfile,
            showArchived = showArchived,
            onClick = onClick,
            onDelete = onDelete,
            onArchive = onArchive,
            onLongClick = onLongClick,
            selected = selected,
            selectionMode = selectionMode,
            sealed = sealed,
            searchMatch = searchMatch
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeConversationItem(
    context: android.content.Context,
    settings: RowSettings,
    convo: Conversation,
    workProfile: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onArchive: () -> Unit,
    onToggleRead: () -> Unit,
    onTogglePin: () -> Unit,
    onBlock: () -> Unit,
    onCall: () -> Unit = {},
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    searchMatch: ConversationSearchMatch? = null
) {
    var dismissStateRef: SwipeToDismissBoxState? = null
    val dismissState = rememberSwipeToDismissBoxState(
        positionalThreshold = { total -> total * SettingsLayout.SWIPE_COMMIT_FRACTION },
        confirmValueChange = { value ->
            value == SwipeToDismissBoxValue.Settled ||
                    (dismissStateRef?.progress ?: 0f) >= SettingsLayout.SWIPE_COMMIT_FRACTION
        }
    )
    dismissStateRef = dismissState
    // Compose's settle values follow the layout's start/end edges, so in RTL
    // StartToEnd is a leftward drag. The configured actions are physical.
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val action = dragSwipeAction(
                direction, settings.swipeLeftAction, settings.swipeRightAction
            )
            val revealed = dragRevealedSide(direction)
            val iconAtPhysicalLeft = revealed == RevealSide.LEFT

            val bgColor by animateColorAsState(
                targetValue = action.background(),
                animationSpec = motionTween(
                    reduceMotion = LocalReduceMotion.current,
                    durationMs = Motion.DURATION_SHORT4
                ),
                label = stringResource(R.string.access_swipe_background)
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = SettingsLayout.SWIPE_ICON_INSET),
                // Compose's CenterStart/CenterEnd are logical, so the physical
                // side the drag uncovered has to be translated back (#408).
                contentAlignment = when {
                    iconAtPhysicalLeft && isRtl -> Alignment.CenterEnd
                    iconAtPhysicalLeft -> Alignment.CenterStart
                    isRtl -> Alignment.CenterStart
                    else -> Alignment.CenterEnd
                }
            ) {
                if (action != SwipeAction.OFF) {
                    Icon(
                        imageVector = action.icon(unread = convo.unreadCount > 0),
                        contentDescription = stringResource(action.a11yLabelRes(convo.unreadCount > 0)),
                        tint = action.iconTint()
                    )
                }
            }
        },
        // A direction set to OFF must not be swipeable at all, not just inert.
        enableDismissFromStartToEnd = swipeActionFor(
            travelsRight = SwipeToDismissBoxValue.StartToEnd.travelsRight(isRtl),
            settings.swipeLeftAction, settings.swipeRightAction
        ) != SwipeAction.OFF,
        enableDismissFromEndToStart = swipeActionFor(
            travelsRight = SwipeToDismissBoxValue.EndToStart.travelsRight(isRtl),
            settings.swipeLeftAction, settings.swipeRightAction
        ) != SwipeAction.OFF
    ) {
        ConversationRow(
            context = context,
            settings = settings,
            convo = convo,
            workProfile = workProfile,
            showArchived = false,
            onClick = onClick,
            onDelete = onDelete,
            onArchive = onArchive,
            onLongClick = onLongClick,
            selected = selected,
            selectionMode = selectionMode,
            searchMatch = searchMatch
        )
    }

    LaunchedEffect(dismissState.currentValue) {
        when (settledSwipeAction(
            dismissState.currentValue, isRtl,
            settings.swipeLeftAction, settings.swipeRightAction
        )) {
            SwipeAction.ARCHIVE -> onArchive()
            SwipeAction.DELETE -> onDelete()
            SwipeAction.MARK_READ_UNREAD -> onToggleRead()
            SwipeAction.PIN -> onTogglePin()
            SwipeAction.BLOCK -> onBlock()
            SwipeAction.CALL -> onCall()
            SwipeAction.OFF -> {}
        }
        if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
            dismissState.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
}

@Composable
private fun SwipeAction.background() = when (this) {
    SwipeAction.ARCHIVE -> MaterialTheme.colorScheme.secondaryContainer
    SwipeAction.DELETE -> MaterialTheme.colorScheme.error
    SwipeAction.MARK_READ_UNREAD -> MaterialTheme.colorScheme.primary
    SwipeAction.PIN -> MaterialTheme.colorScheme.tertiaryContainer
    SwipeAction.BLOCK -> MaterialTheme.colorScheme.errorContainer
    SwipeAction.CALL -> MaterialTheme.colorScheme.primaryContainer
    SwipeAction.OFF -> Color.Transparent
}

@Composable
private fun SwipeAction.iconTint() = when (this) {
    SwipeAction.ARCHIVE -> MaterialTheme.colorScheme.onSecondaryContainer
    SwipeAction.DELETE -> MaterialTheme.colorScheme.onError
    SwipeAction.MARK_READ_UNREAD -> MaterialTheme.colorScheme.onPrimary
    SwipeAction.PIN -> MaterialTheme.colorScheme.onTertiaryContainer
    SwipeAction.BLOCK -> MaterialTheme.colorScheme.onErrorContainer
    SwipeAction.CALL -> MaterialTheme.colorScheme.onPrimaryContainer
    SwipeAction.OFF -> Color.Transparent
}

private fun SwipeAction.icon(unread: Boolean): ImageVector = when (this) {
    SwipeAction.ARCHIVE -> Icons.Rounded.Archive
    SwipeAction.DELETE -> Icons.Rounded.Delete
    // Flips with the row so the icon always says what will happen.
    SwipeAction.MARK_READ_UNREAD ->
        if (unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread
    SwipeAction.PIN -> Icons.Rounded.PushPin
    SwipeAction.BLOCK -> Icons.Rounded.Block
    SwipeAction.CALL -> Icons.Rounded.Call
    SwipeAction.OFF -> Icons.Rounded.Archive
}

/**
 * A mock conversation row showing what a swipe in [direction] will look like.
 * Shares [background], [icon] and [iconTint] with the real gesture, so the
 * preview cannot drift from the behaviour it advertises.
 */
@Composable
fun SwipeActionPreview(direction: SwipeDirection, action: SwipeAction) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The gesture is physical: a leftward finger slides the row left and
    // uncovers its right edge in every layout direction. Logical Start/End
    // placement mirrored this preview in RTL, so it advertised the block on the
    // side the real swipe would *not* reveal, and the action read as swapped.
    val side = direction.revealedSide()
    val blockOnPhysicalRight = side == RevealSide.RIGHT
    // A logical start in this layout: the first child of the Row.
    val blockFirstInRow = blockOnPhysicalRight == isRtl
    val shape = RoundedCornerShape(SettingsLayout.PREVIEW_RADIUS)
    val radius = SettingsLayout.PREVIEW_RADIUS
    // Round only the corners on the physical edge the block hugs.
    val roundStart = blockOnPhysicalRight == isRtl
    val blockShape = if (roundStart) {
        RoundedCornerShape(topStart = radius, bottomStart = radius)
    } else {
        RoundedCornerShape(topEnd = radius, bottomEnd = radius)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(SettingsLayout.PREVIEW_HEIGHT)
            .clip(shape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
    ) {
        if (blockFirstInRow) {
            IconBlock(action, blockShape, onPhysicalRight = blockOnPhysicalRight, isRtl = isRtl)
        }
        // The mock row takes the slack so the colour block always sits flush
        // against the edge the swipe uncovers.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = SettingsLayout.PREVIEW_GAP)
        ) {
            Box(
                Modifier
                    .size(SettingsLayout.PREVIEW_AVATAR)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f))
            )
            Spacer(Modifier.width(SettingsLayout.PREVIEW_GAP))
            Column {
                Box(
                    Modifier
                        .width(128.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .width(96.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
        if (!blockFirstInRow) {
            IconBlock(action, blockShape, onPhysicalRight = blockOnPhysicalRight, isRtl = isRtl)
        }
    }
}

/**
 * The revealed colour block with the action's icon. Hidden when there is no
 * action. The icon hugs the row's physical outer edge, matching the real
 * gesture.
 */
@Composable
private fun RowScope.IconBlock(
    action: SwipeAction,
    shape: Shape,
    onPhysicalRight: Boolean,
    isRtl: Boolean
) {
    if (action == SwipeAction.OFF) {
        Spacer(Modifier.width(SettingsLayout.PREVIEW_BLOCK_WIDTH))
        return
    }
    val hugStart = onPhysicalRight == isRtl
    Box(
        modifier = Modifier
            .width(SettingsLayout.PREVIEW_BLOCK_WIDTH)
            .fillMaxHeight()
            .clip(shape)
            .background(action.background()),
        contentAlignment = if (hugStart) Alignment.CenterStart else Alignment.CenterEnd
    ) {
        Icon(
            imageVector = action.icon(unread = false),
            contentDescription = null,
            tint = action.iconTint(),
            modifier = Modifier
                .padding(horizontal = SettingsLayout.SWIPE_ICON_INSET)
                .size(SettingsLayout.SWIPE_ICON_SIZE)
        )
    }
}

/** Spoken label for the action; [unread] picks the read/unread wording. */
fun SwipeAction.labelRes(unread: Boolean = false): Int = when (this) {
    SwipeAction.ARCHIVE -> R.string.access_archive
    // Matches the long-press sheet: this app has no separate trash feature, so
    // the delete action is always labelled "Delete".
    SwipeAction.DELETE -> R.string.sheet_delete
    // Settings name the action, not its current effect on the row, so the
    // summary stays neutral. The swipe background uses a11yLabelRes() instead.
    SwipeAction.MARK_READ_UNREAD -> R.string.swipe_action_mark_read
    SwipeAction.PIN -> R.string.swipe_action_pin
    SwipeAction.BLOCK -> R.string.swipe_action_block
    SwipeAction.CALL -> R.string.action_call
    SwipeAction.OFF -> R.string.swipe_action_off
}

/** Spoken label for a swipe background, which flips with the row's read state. */
fun SwipeAction.a11yLabelRes(unread: Boolean): Int = when (this) {
    SwipeAction.MARK_READ_UNREAD ->
        if (unread) R.string.access_mark_read else R.string.access_mark_unread
    else -> labelRes()
}

internal data class RowSettings(
    val pinnedEnabled: Boolean,
    /** Legacy rows gate on these; the redesigned list treats them as always on. */
    val draftsEnabled: Boolean = true,
    val reverseSwipe: Boolean = false,
    val archivingEnabled: Boolean,
    val blockingEnabled: Boolean,
    val swipeEnabled: Boolean,
    val swipeLeftAction: SwipeAction = SwipeAction.ARCHIVE,
    val swipeRightAction: SwipeAction = SwipeAction.DELETE,
    val hideLinks: Boolean = false
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationRow(
    modifier: Modifier = Modifier,
    context: android.content.Context,
    settings: RowSettings,
    convo: Conversation,
    workProfile: Boolean,
    showArchived: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit = {},
    onArchive: () -> Unit = {},
    onLongClick: () -> Unit = {},
    selected: Boolean = false,
    selectionMode: Boolean = false,
    sealed: Boolean = false,
    searchMatch: ConversationSearchMatch? = null
) {
    val now = LocalNowTick.current
    val senderLabel = if (sealed) {
        stringResource(R.string.convo_locked_chat)
    } else {
        ContactDetails.listLabel(
            convo.groupTitle, convo.name, convo.address, BidiText.ltr(convo.display)
        )
    }
    val hasDraft = !sealed && searchMatch == null &&
        settings.draftsEnabled && convo.draft.isNotBlank()
    val scheduledLabel = LocalScheduledPreview.current[convo.id]
    val previewLabel = if (sealed) {
        stringResource(R.string.convo_locked_archived_snippet)
    } else {
        ConversationPreview.text(
            convo,
            settings.hideLinks,
            scheduledLabel,
            context.getString(R.string.chat_draft_prefix),
            context.getString(R.string.chat_scheduled_prefix),
            context.getString(R.string.convo_your_prefix),
            draftsShown = settings.draftsEnabled,
            searchMatch = searchMatch
        )
    }
    val a11yLabel = A11y.describe(
        senderLabel,
        previewLabel,
        formatListTime(convo.timestamp, now, context),
        if (convo.unreadCount > 0) context.resources.getQuantityString(R.plurals.access_unread, convo.unreadCount, convo.unreadCount) else null,
        if (convo.pinned && settings.pinnedEnabled) context.getString(R.string.access_pinned) else null,
        if (selectionMode && selected) context.getString(R.string.contact_selected) else null
    )
    Box(modifier = modifier.fillMaxWidth()) {
        val pinnedTint = when {
            selected && selectionMode -> MaterialTheme.colorScheme.surfaceContainerHighest
            convo.pinned && settings.pinnedEnabled ->
                MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.6f)
            else -> MaterialTheme.colorScheme.background
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .clearAndSetSemantics {
                    contentDescription = a11yLabel
                    role = Role.Button
                    onClick(label = context.getString(R.string.access_open_conversation)) {
                        onClick()
                        true
                    }
                    onLongClick(label = context.getString(R.string.access_conversation_options)) {
                        onLongClick()
                        true
                    }
                }
                .combinedClickable(
                    onClickLabel = context.getString(R.string.access_open_conversation),
                    onClick = onClick,
                    onLongClick = onLongClick
                )
                .background(pinnedTint)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (sealed) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = stringResource(R.string.convo_locked_chat),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                ConversationAvatar(
                    name = convo.name,
                    address = convo.address,
                    groupTitle = convo.groupTitle,
                    photoModel = convo.groupAvatar.takeIf { it.isNotBlank() },
                    memberAddresses = convo.members
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = senderLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (convo.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (sealed) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = stringResource(R.string.convo_archived_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (convo.pinned && settings.pinnedEnabled) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Rounded.PushPin,
                            contentDescription = stringResource(R.string.access_pinned),
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (workProfile) {
                        Spacer(Modifier.width(4.dp))
                        WorkProfileBadge()
                    }
                }
                Spacer(Modifier.height(2.dp))
                if (hasDraft) {
                    Text(
                        text = previewLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = previewLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (convo.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (convo.unreadCount > 0) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatListTime(convo.timestamp, now, context),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (convo.unreadCount > 0) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                if (convo.unreadCount > 0) UnreadBadge(convo.unreadCount) else Spacer(Modifier.height(20.dp))
            }
            if (selectionMode) {
                Spacer(Modifier.width(12.dp))
                Icon(
                    imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

private enum class ConversationAction {
    Pin, Unpin, Archive, Unarchive, Delete, Block
}

@Composable
internal fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}

/**
 * GM-style stringResource(R.string.access_start_chat) button: an extended pill while the list is at the top,
 * morphing to an icon-only rounded square as soon as the list scrolls away.
 * The label never wraps: it is clipped by the shrinking width, so "chat"
 * disappears first and "Start" last.
 */
@Composable
internal fun StartChatFab(
    expanded: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val collapsedSize = 56.dp
    // Natural expanded-pill width, captured from the first layout pass (px).
    var naturalWidthPx by remember { mutableIntStateOf(0) }
    val progress = remember { Animatable(if (expanded) 1f else 0f) }
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(expanded) {
        progress.animateTo(
            if (expanded) 1f else 0f,
            motionSpring(reduceMotion)
        )
    }
    val p = progress.value
    val naturalWidthDp = with(LocalDensity.current) { naturalWidthPx.toDp() }
    Row(
        modifier = Modifier
            .height(collapsedSize)
            .then(
                if (naturalWidthPx <= 0) Modifier.widthIn(min = collapsedSize)
                else Modifier.width(lerp(collapsedSize, naturalWidthDp, p))
            )
            .onSizeChanged { if (naturalWidthPx <= 0) naturalWidthPx = it.width }
            .clip(RoundedCornerShape(16.dp))
            .background(cs.startChatContainer)
            .clickable(onClick = onClick)
            .semantics { contentDescription = context.getString(R.string.access_start_chat) }
            // Padding, not spacers: a spacer can be squeezed to zero while the
            // pill animates, leaving the label flush against the clipped edge
            // (the RTL report showed the text touching the pill's end). At the
            // collapsed 56dp width this leaves exactly the 24dp icon.
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null, tint = cs.startChatContent)
        if (p > 0.01f) {
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.access_start_chat),
                style = MaterialTheme.typography.labelLarge,
                // The pill is a secondary container, so its content has to be
                // the matching "on" role: primary on secondaryContainer is not a
                // pair Material defines, and a wallpaper palette can make the
                // two nearly the same darkness (the FAB read as black).
                color = cs.startChatContent,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}


/** One inbox result; [undo] is null when the action cannot be taken back. */
private class UndoEntry(val message: String, val undo: (() -> Unit)?)


/** Home-search scopes (#394). All/Unread filter conversations; Starred lists
 *  the bookmarked messages themselves. More scopes (Links, Images) slot in
 *  here without touching the row. */
internal enum class SearchScope(val labelRes: Int) {
    All(R.string.search_scope_all),
    Contacts(R.string.search_scope_contacts),
    Messages(R.string.search_scope_messages),
    Unread(R.string.search_scope_unread),
    Starred(R.string.search_scope_starred)
}

/** The inbox tabs: the same Material 3 filter chips as the search scopes, one
 *  row, single select, "All" first so nothing is ever hidden by default. */
@Composable
internal fun InboxCategoryChips(
    selected: InboxCategory?,
    onSelect: (InboxCategory?) -> Unit,
    onDismiss: () -> Unit = {}
) {
    val dismissAtPx = with(LocalDensity.current) { CategoryRowDismiss.THRESHOLD.toPx() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(onDismiss) {
                var dragged = 0f
                var dismissed = false
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = { dragged = 0f },
                    onDragCancel = { dragged = 0f }
                ) { _, dragAmount ->
                    dragged += dragAmount
                    if (!dismissed && CategoryRowDismiss.reached(dragged, dismissAtPx)) {
                        dismissed = true
                        onDismiss()
                    }
                }
            }
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        InboxCategoryChip(
            label = stringResource(R.string.inbox_category_all),
            selected = selected == null,
            onClick = { onSelect(null) }
        )
        InboxCategory.entries.forEach { category ->
            InboxCategoryChip(
                label = stringResource(category.labelRes),
                selected = selected == category,
                onClick = { onSelect(category) }
            )
        }
    }
}

internal val InboxCategory.labelRes: Int
    get() = when (this) {
        InboxCategory.PERSONAL -> R.string.inbox_category_personal
        InboxCategory.TRANSACTIONS -> R.string.inbox_category_transactions
        InboxCategory.OTP -> R.string.inbox_category_otp
        InboxCategory.SPAM -> R.string.inbox_category_spam
    }

@Composable
internal fun InboxCategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = RoundedCornerShape(8.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
        )
    )
}

/** Material 3 filter chips: one row, single select, 32dp tall. */
@Composable
internal fun SearchScopeChips(selected: SearchScope, onSelect: (SearchScope) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SearchScope.entries.forEach { scope ->
            FilterChip(
                selected = scope == selected,
                onClick = { onSelect(scope) },
                label = { Text(stringResource(scope.labelRes)) },
                shape = RoundedCornerShape(8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            )
        }
    }
}

/** One bookmarked message under the Starred scope: who, what, and when. */
@Composable
internal fun StarredHitRow(hit: StarredMessage, now: Long, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PersonAvatar(hit.address, size = 40.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hit.chatName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatListTime(hit.timestamp, now, context),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (hit.locked) "\u2022\u2022\u2022\u2022" else hit.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Filled.Star,
                    contentDescription = stringResource(R.string.chat_message_starred),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}
