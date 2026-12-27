package com.anindra.messages.ui

import com.anindra.messages.ui.theme.LocalReduceMotion
import com.anindra.messages.ui.theme.animateListItem

import android.widget.Toast
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anindra.messages.AppViewModel
import com.anindra.messages.R
import com.anindra.messages.data.BlockedMessage
import com.anindra.messages.data.Conversation
import kotlinx.coroutines.launch

/** Google-Messages-style "Spam & blocked" folder. Two tabs: blocked
 *  conversations (blocked numbers) and blocked messages (keyword blocks). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpamBlockedScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit = {},
    conversationListState: LazyListState = rememberLazyListState(),
    messageListState: LazyListState = rememberLazyListState()
) {
    BackHandler(onBack = onBack)
    val conversations by vm.conversations.collectAsStateWithLifecycle(emptyList())
    val blockedConversations = remember(conversations) { conversations.filter { it.blocked } }
    val blockedMessages by vm.blockedMessages().collectAsStateWithLifecycle(emptyList())
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showEmptyDialog by remember { mutableStateOf(false) }
    var previewMessage by remember { mutableStateOf<BlockedMessage?>(null) }
    var spamDays by remember(vm.settings.revision) { mutableStateOf(vm.settings.retentionSpamDays) }

    // Same stale-anchor hazard as Trash: emptying a folder must not leave the
    // hoisted state pointing past the end, or a later row is off screen.
    ClampToItemCount(conversationListState, tab == 0, blockedConversations.size)
    ClampToItemCount(messageListState, tab == 1, blockedMessages.size)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.conversations_spam_blocked)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.icon_back))
                    }
                },
                actions = {
                    AutoDeleteDurationAction(
                        days = spamDays,
                        active = vm.settings.retentionEnabled &&
                            (vm.settings.retentionKeywordMessages || vm.settings.retentionBlockedSenders),
                        onPick = { vm.settings.retentionSpamDays = it; spamDays = it }
                    )
                    val canEmpty = if (tab == 0) {
                        blockedConversations.isNotEmpty()
                    } else {
                        blockedMessages.isNotEmpty()
                    }
                    if (canEmpty) {
                        // Icon only, so the label has to live on the icon itself or
                        // TalkBack has nothing to announce. Left at its natural size to
                        // match the auto-delete clock beside it.
                        IconButton(onClick = { showEmptyDialog = true }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.spam_empty),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ExpressiveTabs(
                tabs = listOf(
                    ExpressiveTab(R.string.spam_tab_conversations),
                    ExpressiveTab(R.string.spam_tab_messages)
                ),
                selected = tab,
                onSelect = { tab = it }
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab == 0) {
                    ConversationsTab(
                        blocked = blockedConversations,
                        listState = conversationListState,
                        onOpenConversation = onOpenConversation,
                        onUnblock = { convo ->
                            vm.unblockNumber(convo.address)
                            Toast.makeText(context, context.getString(R.string.chat_number_unblocked), Toast.LENGTH_SHORT).show()
                        },
                        onDelete = { convo ->
                            vm.deleteBlockedConversation(convo.id, convo.address)
                            Toast.makeText(context, context.getString(R.string.spam_conversation_deleted), Toast.LENGTH_SHORT).show()
                        }
                    )
                } else {
                    MessagesTab(
                        messages = blockedMessages,
                        listState = messageListState,
                        onOpenMessage = { previewMessage = it },
                        onDelete = { msg ->
                            vm.deleteBlockedMessage(msg.id)
                            scope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = context.getString(R.string.spam_message_deleted),
                                    actionLabel = context.getString(R.string.action_undo),
                                    duration = SnackbarDuration.Long
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    vm.restoreBlockedMessage(
                                        msg.conversationId, msg.body, msg.timestamp, msg.blockedReason
                                    )
                                }
                            }
                        },
                        onRestore = { msg -> vm.returnBlockedMessageToChat(msg.id) }
                    )
                }
            }
        }
    }

    previewMessage?.let { msg ->
        val sender = if (msg.name == msg.address) BidiText.ltr(formatPhoneNumber(msg.address)) else msg.name
        AlertDialog(
            onDismissRequest = { previewMessage = null },
            title = { Text(sender) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item {
                        Column {
                            Text(
                                text = formatListTime(msg.timestamp, LocalNowTick.current, context),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            SelectionContainer {
                                Text(text = msg.body, style = MaterialTheme.typography.bodyLarge)
                            }
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = {
                                vm.restoreBlockedMessageAndAllowSender(msg.id, msg.address)
                                previewMessage = null
                            }) {
                                Text(stringResource(R.string.spam_allow_sender))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.returnBlockedMessageToChat(msg.id)
                    previewMessage = null
                }) {
                    Text(stringResource(R.string.access_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { previewMessage = null }) {
                    Text(stringResource(R.string.common_close))
                }
            }
        )
    }

    if (showEmptyDialog) {
        val count = if (tab == 0) blockedConversations.size else blockedMessages.size
        AlertDialog(
            onDismissRequest = { showEmptyDialog = false },
            title = { Text(stringResource(R.string.spam_empty)) },
            text = { DialogText(context.resources.getQuantityString(R.plurals.spam_empty_confirm, count, count)) },
            confirmButton = {
                TextButton(onClick = {
                    if (tab == 0) {
                        vm.unblockAllNumbers()
                        Toast.makeText(context, context.getString(R.string.spam_conversations_cleared), Toast.LENGTH_SHORT).show()
                    } else {
                        vm.deleteAllBlockedMessages()
                        Toast.makeText(context, context.getString(R.string.spam_messages_cleared), Toast.LENGTH_SHORT).show()
                    }
                    showEmptyDialog = false
                }) {
                    Text(stringResource(R.string.spam_empty), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
internal fun ConversationsTab(
    blocked: List<Conversation>,
    listState: LazyListState,
    onOpenConversation: (Long) -> Unit,
    onUnblock: (Conversation) -> Unit,
    onDelete: (Conversation) -> Unit
) {
    if (blocked.isEmpty()) {
        EmptyFolder(Icons.Rounded.Block, stringResource(R.string.conversations_spam_blocked_empty))
        return
    }
    val context = LocalContext.current
    val now = LocalNowTick.current
    val reduceMotion = LocalReduceMotion.current
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(blocked, key = { it.id }) { convo ->
            val sender = if (convo.name == convo.address) BidiText.ltr(convo.display) else convo.name
            val blockedLabel = stringResource(R.string.access_blocked)
            Row(
                Modifier
                    .fillMaxWidth()
                    .animateListItem(this, reduceMotion)
                    .semantics(mergeDescendants = true) {
                        contentDescription = A11y.describe(
                            sender, blockedLabel, formatListTime(convo.timestamp, now, context)
                        )
                        role = Role.Button
                        onClick(label = context.getString(R.string.access_open_conversation)) {
                            onOpenConversation(convo.id)
                            true
                        }
                    }
                    .clickable { onOpenConversation(convo.id) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PersonAvatar(convo.address)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = sender,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = formatListTime(convo.timestamp, now, context),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                // Same two ideas as everywhere else: undo puts the conversation
                // back in the inbox, X removes it for good.
                IconButton(onClick = { onUnblock(convo) }) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = stringResource(R.string.chat_unblock),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = { onDelete(convo) }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.common_delete),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
internal fun MessagesTab(
    messages: List<BlockedMessage>,
    listState: LazyListState,
    onOpenMessage: (BlockedMessage) -> Unit,
    onDelete: (BlockedMessage) -> Unit,
    onRestore: (BlockedMessage) -> Unit
) {
    if (messages.isEmpty()) {
        EmptyFolder(Icons.Outlined.DeleteOutline, stringResource(R.string.spam_blocked_messages_empty))
        return
    }
    val context = LocalContext.current
    val now = LocalNowTick.current
    val reduceMotion = LocalReduceMotion.current
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(messages, key = { it.id }) { msg ->
            val sender = if (msg.name == msg.address) BidiText.ltr(formatPhoneNumber(msg.address)) else msg.name
            val time = formatListTime(msg.timestamp, now, context)
            Row(
                Modifier
                    .fillMaxWidth()
                    .animateListItem(this, reduceMotion)
                    .semantics(mergeDescendants = true) {
                        contentDescription = A11y.describe(sender, msg.body, time)
                        role = Role.Button
                        onClick(label = context.getString(R.string.access_open_message)) {
                            onOpenMessage(msg)
                            true
                        }
                    }
                    .clickable { onOpenMessage(msg) }
                    .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PersonAvatar(msg.address)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = sender,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = msg.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = time,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                // X removes the message for good. The undo arrow puts it back in its
                // conversation even if a keyword still matches; "Allow sender" in the
                // preview also adds that sender to the keyword allowlist.
                IconButton(onClick = { onRestore(msg) }) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = stringResource(R.string.action_undo),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = { onDelete(msg) }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.common_delete),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
internal fun EmptyFolder(
    icon: ImageVector? = null,
    text: String,
    illustration: androidx.compose.ui.graphics.painter.Painter? = null
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (illustration != null) {
            Icon(
                illustration,
                contentDescription = null,
                modifier = Modifier.width(216.dp).height(298.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(20.dp))
        } else if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
    }
}
