package com.anindra.messages.ui.legacy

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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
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
import com.anindra.messages.ui.theme.startChatContainer
import com.anindra.messages.ui.theme.startChatContent
import com.anindra.messages.ui.theme.motionSpring
import com.anindra.messages.ui.theme.motionTween
import com.anindra.messages.ui.theme.animateListItem
import com.anindra.messages.AppViewModel
import com.anindra.messages.R
import com.anindra.messages.hideUrls
import com.anindra.messages.data.Conversation
import com.anindra.messages.data.ConversationList
import com.anindra.messages.data.ConversationSearchMatch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.anindra.messages.ui.A11y
import com.anindra.messages.ui.ContactDetails
import com.anindra.messages.ui.PersonAvatar
import com.anindra.messages.ui.BidiText
import com.anindra.messages.ui.phoneKey
import com.anindra.messages.ui.RowSettings
import com.anindra.messages.ui.SettingsLayout
import com.anindra.messages.ui.ConversationHeader
import com.anindra.messages.ui.SkeletonConversationRow
import com.anindra.messages.ui.ProvideShimmer
import com.anindra.messages.ui.LocalNowTick
import com.anindra.messages.ui.LocalScheduledPreview
import com.anindra.messages.ui.formatListTime
import com.anindra.messages.ui.WorkProfileBadge
import com.anindra.messages.ui.UnreadBadge
import com.anindra.messages.ui.SearchFocusRelease

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
    vm: AppViewModel,
    onOpenConversation: (Long, String) -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    /** See the redesigned list: composed behind the chat, so it must not
     *  swallow a bubble's Back when the chat leaves it to the platform. */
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
    // same scheduling preview the redesigned list shows, so a queued message
    // reads identically whichever UI is switched on
    val scheduledAll by vm.scheduledMessages().collectAsStateWithLifecycle(emptyList())
    val scheduledPreview = remember(scheduledAll) {
        scheduledAll.sortedBy { it.timestamp }.associate { it.conversationId to it.body }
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
    var surfacedUnread by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var userScrolledAway by remember { mutableStateOf(false) }
    var unreadSeeded by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val archiveUnlocked by com.anindra.messages.data.ArchiveLockSession.unlocked.collectAsStateWithLifecycle()
    val archiveLockEnabled = vm.settings.archiveLockEnabled
    val archiveSealedNow = archiveLockEnabled && !archiveUnlocked
    var showArchivedState by remember { mutableStateOf(false) }
    val archivedOpen = showArchivedState && !archiveSealedNow
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun promptArchiveUnlock(onOk: () -> Unit) {
        com.anindra.messages.ui.verifyForArchiveUnlock(context) { verdict ->
            when (verdict) {
                com.anindra.messages.ui.AppLockVerdict.Verified -> {
                    com.anindra.messages.data.ArchiveLockSession.grant()
                    onOk()
                }
                com.anindra.messages.ui.AppLockVerdict.NoScreenLock -> Toast.makeText(
                    context,
                    context.getString(com.anindra.messages.R.string.lock_setup_needed),
                    Toast.LENGTH_LONG
                ).show()
                com.anindra.messages.ui.AppLockVerdict.Rejected -> Unit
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
    var lastBackExitAt by remember { mutableLongStateOf(0L) }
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
    val loaded = com.anindra.messages.ui.InboxLoadState.loaded(
        minSkeletonShown = minSkeletonShown,
        conversationsEmitted = conversationsEmitted,
        hasConversations = conversations.isNotEmpty(),
        readSmsAllowed = readSmsAllowed,
        syncDone = syncDone,
        syncProgress = syncProgress
    )
    var sheetConvoId by remember { mutableLongStateOf(-1L) }
    // #340: long-press starts a multi-conversation selection so several threads
    // can be deleted in one go. The redesigned list carries the same bar.
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectionActive = com.anindra.messages.ui.ConversationSelection.isActive(selectedIds)
    val sheetConvo = conversations.find { it.id == sheetConvoId }
    var permanentDeleteTarget by remember { mutableStateOf<Conversation?>(null) }
    // Recompute row-level settings whenever any setting changes (SettingsStore is a
    // singleton, so keying on the object would freeze these at first composition).
    val settingsRevision by vm.settings.revision.collectAsStateWithLifecycle()
    val rowSettings = remember(settingsRevision) {
        RowSettings(
            pinnedEnabled = vm.settings.pinnedEnabled,
            draftsEnabled = vm.settings.draftsEnabled,
            archivingEnabled = vm.settings.archivingEnabled,
            blockingEnabled = vm.settings.blockingEnabled,
            swipeEnabled = vm.settings.swipeActionsEnabled,
            reverseSwipe = vm.settings.reverseSwipeEnabled,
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
    BackHandler(enabled = backHandled && !selectionActive && !searching && !archivedOpen) {
        val now = System.currentTimeMillis()
        if (now - lastBackExitAt < 2000) {
            (context as? Activity)?.finish()
        } else {
            lastBackExitAt = now
            Toast.makeText(context, context.getString(R.string.conversations_press_back_exit), Toast.LENGTH_SHORT).show()
        }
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
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = context.getString(R.string.convo_moved_to_trash),
                actionLabel = context.getString(R.string.action_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) vm.restoreFromTrash(convo.id)
        }
    }

    fun archiveWithUndo(convo: Conversation) {
        fun doArchive() {
            vm.archiveConversation(convo.id)
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = context.getString(com.anindra.messages.R.string.convo_archived),
                    actionLabel = context.getString(com.anindra.messages.R.string.action_undo),
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) vm.unarchiveConversation(convo.id)
            }
        }
        if (archiveLockEnabled) promptArchiveUnlock { doArchive() } else doArchive()
    }

    fun markReadWithUndo(convo: Conversation) {
        val wasUnread = convo.unreadCount > 0
        if (wasUnread) vm.markRead(convo.id) else vm.markUnread(convo.id)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = context.getString(
                    if (wasUnread) R.string.convo_marked_read else R.string.convo_marked_unread
                ),
                actionLabel = context.getString(R.string.action_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) vm.setRead(convo.id, !wasUnread)
        }
    }

    val showArchiving = vm.settings.archivingEnabled
    val unreadAtTop = vm.settings.unreadAtTopEnabled

    val resolved = com.anindra.messages.ui.rememberSearchQueryFilters(
        query, vm.settings.calendarSystem
    )

    val messageMatches = com.anindra.messages.ui.rememberMessageMatches(vm, resolved)
    val messageMatchIds = messageMatches.keys

    val displayed = com.anindra.messages.ui.rememberSearchResults(
        conversations, archivedOpen, resolved, unreadAtTop, rowSettings.hideLinks, messageMatchIds,
        showArchivedInMain = vm.settings.showArchivedInMain,
        archivedSealed = archiveSealedNow
    )
    val sealedIds = displayed
        .filter { com.anindra.messages.data.ArchiveLockGate.isSealed(it.archived, archiveLockEnabled, archiveUnlocked) }
        .map { it.id }
        .toSet()
    val selectableIds = com.anindra.messages.ui.ConversationSelection
        .selectableIds(displayed.map { it.id }, sealedIds)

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
        val increased = displayed.firstOrNull { it.unreadCount > (prev[it.id] ?: 0) }
        surfacedUnread = displayed.associate { it.id to it.unreadCount }
        if (unreadSeeded && increased != null && !userScrolledAway) {
            val idx = displayed.indexOfFirst { it.id == increased.id }
            if (idx >= 0) listState.scrollToItem(idx)
        }
        unreadSeeded = true
    }

    fun toggleSelection(convo: Conversation) {
        if (com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked)) return
        selectedIds = com.anindra.messages.ui.ConversationSelection.toggle(selectedIds, convo.id)
    }

    /** The batch follows the permanent-delete setting like any other delete, so
     *  it may only offer an Undo when it really went to Trash (#610). */
    fun trashSelection() {
        val ids = com.anindra.messages.ui.ConversationSelection
            .trashTargets(selectedIds, selectableIds)
        if (ids.isEmpty()) return
        selectedIds = emptySet()
        ids.forEach { vm.deleteConversation(it) }
        val undoable = com.anindra.messages.ui.BulkDelete
            .undoable(vm.settings.permanentDeleteEnabled)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = context.getString(
                    if (undoable) R.string.convo_moved_to_trash_count
                    else R.string.convo_deleted_count,
                    ids.size
                ),
                actionLabel = if (undoable) context.getString(R.string.action_undo) else null,
                duration = SnackbarDuration.Long
            )
            if (undoable && result == SnackbarResult.ActionPerformed) {
                ids.forEach { vm.restoreFromTrash(it) }
            }
        }
    }

    fun archiveSelection() {
        val ids = com.anindra.messages.ui.ConversationSelection
            .trashTargets(selectedIds, selectableIds)
        if (ids.isEmpty()) return
        fun doArchive() {
            selectedIds = emptySet()
            ids.forEach { vm.archiveConversation(it) }
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = context.getString(com.anindra.messages.R.string.convo_archived_count, ids.size),
                    actionLabel = context.getString(com.anindra.messages.R.string.action_undo),
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) ids.forEach { vm.unarchiveConversation(it) }
            }
        }
        if (archiveLockEnabled) promptArchiveUnlock { doArchive() } else doArchive()
    }

    // A search, a lock re-arm or a delete can remove rows from under the
    // selection; the bar must only ever count selectable rows on screen.
    LaunchedEffect(displayed, archiveLockEnabled, archiveUnlocked) {
        if (archiveSealedNow) {
            showArchivedState = false
            selectedIds = emptySet()
        } else if (selectionActive) {
            selectedIds = com.anindra.messages.ui.ConversationSelection
                .prune(selectedIds, selectableIds)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (!archivedOpen) {
                StartChatFab(expanded = fabExpanded, onClick = onNewChat)
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {

            if (selectionActive) {
                com.anindra.messages.ui.ConversationSelectionBar(
                    selectedCount = selectedIds.size,
                    archivingEnabled = rowSettings.archivingEnabled,
                    onClear = { selectedIds = emptySet() },
                    onDelete = { trashSelection() },
                    onArchive = { archiveSelection() },
                    onSelectAll = {
                        selectedIds = com.anindra.messages.ui.ConversationSelection
                            .selectAll(selectableIds)
                    }
                )
            } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ConversationHeader.HEIGHT)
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
                        IconButton(onClick = onOpenSettings) {
                            PersonAvatar(
                                stringResource(R.string.conversations_me), size = 32.dp,
                                backgroundColor = MaterialTheme.colorScheme.primary,
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
            }

            if (searching) {
                com.anindra.messages.ui.SearchFilterChips(resolved) { kind ->
                    query = resolved.parsed.without(kind)
                }
            }

            syncProgress?.let { progress ->
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = context.getString(R.string.access_loading_messages) },
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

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
                    PersonAvatar(
                        "sms-launcher",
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
                CompositionLocalProvider(
                    LocalNowTick provides nowTick,
                    LocalScheduledPreview provides scheduledPreview
                ) {
                    if (!searching && displayed.isEmpty()) {
                        LaunchedEffect(archivedOpen) {
                            android.util.Log.d("InboxEmpty", "shown archived=$archivedOpen")
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            com.anindra.messages.ui.EmptyFolder(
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
                    LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                        items(displayed, key = { it.id }) { convo ->
                            SwipeableConversationItem(
                                context,
                                modifier = Modifier.animateListItem(this, reduceMotion),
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
                                            promptArchiveUnlock { openConversationFromSearch(convo.id, "") }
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
                                onLongClick = {
                                    if (!com.anindra.messages.data.ArchiveLockGate.isSealed(convo.archived, archiveLockEnabled, archiveUnlocked)) {
                                        sheetConvoId = convo.id
                                    }
                                }
                            )
                        }
                        item(key = "spacer") { Spacer(Modifier.height(96.dp)) }
                    }
                }
            }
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
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    sealed: Boolean = false,
    searchMatch: ConversationSearchMatch? = null
) {
    if (swipeEnabled && !sealed) {
        SwipeConversationItem(
            context, settings, convo, workProfile, onClick, onDelete, onArchive, onLongClick,
            modifier, selected, selectionMode, searchMatch
        )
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

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val endIsDelete = !settings.reverseSwipe

            val bgColor by animateColorAsState(
                targetValue = when (direction) {
                    SwipeToDismissBoxValue.EndToStart ->
                        if (endIsDelete) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.secondaryContainer
                    SwipeToDismissBoxValue.StartToEnd ->
                        if (endIsDelete) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.error
                    else -> Color.Transparent
                },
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
                    .padding(horizontal = 24.dp),
                contentAlignment = when (direction) {
                    SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                    else -> Alignment.CenterStart
                }
            ) {
                when (direction) {
                    SwipeToDismissBoxValue.EndToStart -> {
                        if (endIsDelete) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.access_delete),
                                tint = MaterialTheme.colorScheme.onError
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Archive,
                                contentDescription = stringResource(R.string.access_archive),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    SwipeToDismissBoxValue.StartToEnd -> {
                        if (endIsDelete) {
                            Icon(
                                Icons.Rounded.Archive,
                                contentDescription = stringResource(R.string.access_archive),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.access_delete),
                                tint = MaterialTheme.colorScheme.onError
                            )
                        }
                    }
                    else -> {}
                }
            }
        },
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = true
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
        val endIsDelete = !settings.reverseSwipe
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                if (endIsDelete) onArchive() else onDelete()
                dismissState.snapTo(SwipeToDismissBoxValue.Settled)
            }
            SwipeToDismissBoxValue.EndToStart -> {
                if (endIsDelete) onDelete() else onArchive()
                dismissState.snapTo(SwipeToDismissBoxValue.Settled)
            }
            else -> {}
        }
    }
}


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
    // A group is titled by its members, not by whoever it started with.
    val senderLabel = if (sealed) {
        stringResource(R.string.convo_locked_chat)
    } else {
        ContactDetails.listLabel(
            convo.groupTitle, convo.name, convo.address, BidiText.ltr(convo.display)
        )
    }
    val hasDraft = !sealed && searchMatch == null &&
        settings.draftsEnabled && convo.draft.isNotBlank()
    val draftLabel = if (settings.hideLinks) hideUrls(convo.draft) else convo.draft
    val rawSnippet = searchMatch?.body ?: convo.snippet
    val snippetIsMe = searchMatch?.isMe ?: convo.isMe
    val snippetLabel = if (settings.hideLinks) hideUrls(rawSnippet) else rawSnippet
    val scheduledLabel = LocalScheduledPreview.current[convo.id]
    val previewLabel = if (sealed) {
        stringResource(R.string.convo_locked_archived_snippet)
    } else BidiText.isolateNumberRuns(
        if (searchMatch != null) {
            if (snippetIsMe && snippetLabel.isNotEmpty()) {
                context.getString(R.string.convo_your_prefix) + snippetLabel
            } else {
                snippetLabel
            }
        } else if (hasDraft) {
            context.getString(R.string.chat_draft_prefix) + draftLabel
        } else if (!scheduledLabel.isNullOrBlank()) {
            context.getString(R.string.chat_scheduled_prefix) + scheduledLabel
        } else if (snippetIsMe && snippetLabel.isNotEmpty()) {
            context.getString(R.string.convo_your_prefix) + snippetLabel
        } else {
            snippetLabel
        }
    ).text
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
                PersonAvatar(convo.address)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = senderLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Normal,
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
                        fontWeight = FontWeight.Normal,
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
                    imageVector = if (selected) Icons.Rounded.CheckCircle
                    else Icons.Rounded.RadioButtonUnchecked,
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
            .semantics { contentDescription = context.getString(R.string.access_start_chat) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.width(16.dp))
        Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null, tint = cs.startChatContent)
        if (p > 0.01f) {
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.access_start_chat),
                style = MaterialTheme.typography.labelLarge,
                color = cs.startChatContent,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.width(16.dp))
        }
    }
}


