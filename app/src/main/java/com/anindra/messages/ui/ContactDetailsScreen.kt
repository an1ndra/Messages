package com.anindra.messages.ui

import android.content.ClipData
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import com.anindra.messages.R
import com.anindra.messages.AppViewModel
import kotlinx.coroutines.withContext
import com.anindra.messages.data.SavedContact
import com.anindra.messages.data.ContactLookup
import com.anindra.messages.data.ConversationAttachment

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailsTopBar(onBack: () -> Unit) {
    TopAppBar(
        title = {},
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.icon_back))
            }
        }
    )
}

/**
 * The page while the participant table is still answering: the real app bar,
 * so Back works and the tap does not land on a dead window, but no body. The
 * body depends on whether this is a group, and guessing that from the primary
 * address painted one member's 1:1 page first.
 */
@Composable
internal fun DetailsLoading(onBack: () -> Unit) {
    Scaffold(topBar = { DetailsTopBar(onBack) }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactDetailsScreen(
    vm: AppViewModel,
    conversationId: Long,
onBack: () -> Unit,
    onAddPeople: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState()
) {
    val context = LocalContext.current
    val copyNumber = remember(context) {
        NumberCopy(
            write = { number ->
                com.anindra.messages.data.SensitiveClipboard.copySensitive(
                    context, context.getString(R.string.icon_copy), number
                )
            },
            notify = {
                Toast.makeText(
                    context,
                    context.getString(R.string.chat_copied),
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
    val convo by vm.conversationById(conversationId).collectAsStateWithLifecycle(null)
    val attachments by remember(vm, conversationId) {
        vm.conversationAttachments(conversationId)
    }.collectAsStateWithLifecycle(emptyList())
    var previewAttachment by remember { mutableStateOf<ConversationAttachment?>(null) }
    var playingClip by remember { mutableStateOf<ConversationAttachment?>(null) }
    var showMediaBrowser by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var mediaBrowserTab by remember { mutableStateOf<Int?>(null) }
    var reopenMediaBrowserAfterPreview by remember { mutableStateOf(false) }
    val visualMedia = remember(attachments) {
        attachments.filter { it.mediaType == "image" || it.mediaType == "video" }
    }
    val vmContacts by remember(vm) { vm.contacts }.collectAsStateWithLifecycle(emptyList())
    val workNums = remember(vmContacts) {
        vmContacts.filter { it.workProfile }.map { phoneKey(it.number) }.toSet()
    }
    if (convo == null) {
        DetailsLoading(onBack)
        return
    }
    val address = convo!!.address
    val name = convo!!.name
    val display = BidiText.ltr(convo!!.display)
    val workProfile = phoneKey(address).let { it.isNotEmpty() && it in workNums }

    // A chat's own channel exists only if the user asked for it, and Android
    // keeps that channel's sound — so the switch mirrors the channel rather than
    // a stored copy of the setting. Re-read on resume: the user may have removed
    // it from system settings while this screen was in the background.
    var channelOn by remember(conversationId) {
        mutableStateOf(vm.conversationCustomChannel(conversationId))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, conversationId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                channelOn = vm.conversationCustomChannel(conversationId)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var showBlockDialog by remember { mutableStateOf(false) }
    val settingsRevision by vm.settings.revision.collectAsStateWithLifecycle()
    var bubbleEnabled by remember(settingsRevision) {
        mutableStateOf(vm.settings.bubblesFor(conversationId))
    }
    val mmsEnabled = remember(settingsRevision) { vm.settings.mmsEnabled }
    var numberIsBlocked by remember { mutableStateOf(false) }
    LaunchedEffect(address) { numberIsBlocked = vm.isNumberBlocked(address) }

    val membershipRevision by vm.membershipRevision.collectAsStateWithLifecycle()
    // Null until the participant table has answered. Seeding this with the
    // conversation's primary address made a group render as that one person's
    // 1:1 page for the first frame — avatar, number, Call/Contact, Block —
    // before the real member list arrived and swapped the page.
    var members by remember(conversationId, address) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(conversationId, address, membershipRevision) {
        members = vm.conversationRecipients(conversationId).ifEmpty { listOf(address) }
    }
    val recipients = members
    // Already in Contacts? Then the action opens that person instead of
    // offering to add them a second time. Asked alongside the participant query,
    // and the page waits for both: painting the body first meant drawing
    // "Contact" — the add action — for a saved contact until the answer landed.
    var savedContact by remember(address) { mutableStateOf<SavedContact?>(null) }
    var contactsLoaded by remember(address) { mutableStateOf(false) }
    LaunchedEffect(address) {
        savedContact = withContext(Dispatchers.IO) { ContactLookup.find(context, address) }
        contactsLoaded = true
    }

    if (recipients == null || !contactsLoaded) {
        DetailsLoading(onBack)
        return
    }
    val isGroup = recipients.size > 1
    LaunchedEffect(conversationId, isGroup, recipients.size) {
        android.util.Log.d(
            "ContactDetails",
            "conversation=$conversationId recipients=${recipients.size} group=$isGroup"
        )
    }
    val groupTitle = if (isGroup) {
        vm.conversationGroupTitle(conversationId)
            .ifBlank { ContactDetails.title(name, address, display) }
    } else {
        ContactDetails.title(name, address, display)
    }
    // The name as painted; the raw value is what the editor loads, so the
    // bidi isolates never end up in a name the user types.
    val groupTitleDisplay = if (isGroup) BidiText.groupTitle(groupTitle) else groupTitle
    // The group's own picture, when it has one. Reloaded when the membership
    // revision moves, which is also what a new picture bumps.
    val groupAvatar = if (isGroup) {
        remember(conversationId, membershipRevision) { vm.conversationGroupAvatar(conversationId) }
    } else {
        ""
    }
    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { picked ->
        if (picked != null) vm.setGroupAvatar(conversationId, picked)
    }

    // Edited in place. The pencil sits below the name rather than beside it: a
    // long group name would read an icon next to it as part of the name.
    var renaming by remember { mutableStateOf(false) }
    // The caret lands at the end, not the start: the name here is a generated
    // default the user almost always replaces wholesale, and offset 0 means
    // typing inserts into the middle of it.
    var draft by remember { mutableStateOf(TextFieldValue("")) }

    BackHandler(onBack = onBack)
    BackHandler(enabled = showMediaBrowser) { showMediaBrowser = false }
    BackHandler(enabled = previewAttachment != null) { previewAttachment = null }
    BackHandler(enabled = playingClip != null) { playingClip = null }

    Scaffold(
        topBar = {
            DetailsTopBar(onBack)
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(scrollState)
        ) {
            Spacer(Modifier.height(8.dp))

            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    ConversationAvatar(
                        // The conversation's own name, not the title painted
                        // below it: for an alphanumeric sender the title is the
                        // formatted address, which reads as a different string
                        // and yields an initial ("V" for VK-HDFC-T) where the
                        // list and the chat header draw the silhouette.
                        name = name,
                        address = address,
                        groupTitle = if (isGroup) groupTitle else "",
                        size = 96.dp,
                        photoModel = groupAvatar.takeIf { it.isNotBlank() },
                        memberAddresses = recipients
                    )
                    // Only a group can carry a picture; a 1:1 already draws the
                    // contact's own photo and Contacts owns that.
                    if (isGroup) {
                        Box(
                            modifier = Modifier
                                .offset(x = 2.dp, y = 2.dp)
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable {
                                    avatarPicker.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.PhotoCamera,
                                contentDescription = stringResource(R.string.contact_group_photo),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Inline editing: the name turns into a field in place rather than
                // opening a dialog over the screen.
                if (renaming) {
                    val focusRequester = remember { FocusRequester() }
                    // onFocusChanged emits an initial isFocused=false the moment
                    // the field composes, before requestFocus() has run. Committing
                    // on that would close the field the instant it opened, so only
                    // a blur after it has genuinely held focus counts.
                    var hadFocus by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { focusRequester.requestFocus() }
                    fun commit() {
                        if (!renaming) return
                        renaming = false
                        // Blank clears the override, restoring the derived name.
                        vm.setGroupTitle(conversationId, draft.text)
                    }
                    // Borderless and centred: an outlined box in the middle of the
                    // header reads as a separate dialog-ish thing, and a
                    // left-aligned name would jump when the field takes over.
                    TextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.headlineSmall.copy(
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.Medium
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                            cursorColor = MaterialTheme.colorScheme.primary
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { commit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .focusRequester(focusRequester)
                            .onFocusChanged {
                                if (it.isFocused) hadFocus = true else if (hadFocus) commit()
                            }
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = groupTitleDisplay,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            textDecoration = if (isGroup) TextDecoration.Underline else null
                        )
                        // Only a group has an editable name; a 1:1's title is the
                        // contact's own name and is not ours to change.
                        if (isGroup) {
                            IconButton(onClick = {
                                draft = TextFieldValue(groupTitle, TextRange(groupTitle.length))
                                renaming = true
                            }) {
                                Icon(
                                    Icons.Rounded.Edit,
                                    stringResource(R.string.contact_group_name),
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                // A group has no single number to show. One member's number under a
                // group name reads as though the whole thread belongs to them.
                if (!isGroup) {
                    ContactDetails.subtitle(name, address, display)?.let { number ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = number,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(number) {
                                    detectTapGestures(onLongPress = { copyNumber(address) })
                                }
                                .semantics {
                                    onLongClick(label = context.getString(R.string.icon_copy)) {
                                        copyNumber(address)
                                        true
                                    }
                                }
                        )
                    }
                }
                if (workProfile) {
                    Spacer(Modifier.height(4.dp))
                    WorkProfileBadge()
                }

                Spacer(Modifier.height(16.dp))

                // A group has no single person to call, view or block: the thread is
                // the unit, not any one member. Those actions belong to a 1:1.
                if (!isGroup) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DetailActionButton(
                            icon = Icons.Rounded.Call,
                            label = stringResource(R.string.action_call),
                            onClick = {
                                context.startActivity(
                                    Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:$address"))
                                )
                            }
                        )
                        Spacer(Modifier.width(32.dp))
                        // Saved contacts get a plain profile icon and an "Info"
                        // label, matching Google Messages: the person already
                        // exists, so there is nothing to add.
                        when {
                            savedContact != null -> DetailActionButton(
                                icon = Icons.Rounded.Person,
                                label = stringResource(R.string.action_info),
                                onClick = {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, savedContact!!.viewUri())
                                    )
                                }
                            )
                            else -> DetailActionButton(
                                // Same plain profile icon as the saved case: only the
                                // label says whether this adds or opens the contact.
                                icon = Icons.Rounded.Person,
                                label = stringResource(R.string.action_contact),
                                onClick = {
                                    context.startActivity(
                                        Intent(ContactsContract.Intents.Insert.ACTION).apply {
                                            type = ContactsContract.RawContacts.CONTENT_TYPE
                                            putExtra(ContactsContract.Intents.Insert.PHONE, address)
                                        }
                                    )
                                }
                            )
                        }
                        Spacer(Modifier.width(32.dp))
                        DetailActionButton(
                            icon = Icons.Rounded.Search,
                            label = stringResource(R.string.chat_search),
                            onClick = { showSearch = true }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // One card, not two: notifications and blocking are the same block of
            // per-conversation controls, split by a hairline like Google's.
            GroupedRowList(Modifier.padding(horizontal = SettingsLayout.SCREEN_PADDING)) {
                // One control per chat (#421): the switch says whether the chat
                // owns a channel of its own, and the label opens Android's page
                // for it — off, silent, sound and vibration. The label is inert
                // while off because there is no channel page to open yet.
                DetailCardRow(
                    icon = Icons.Rounded.Notifications,
                    title = stringResource(R.string.contact_notification_profile),
                    // The chevron and the hairline before the switch say the row
                    // also opens something, the way Android Settings marks a row
                    // that both toggles and drills in (#421). They appear only
                    // while the channel exists, because only then is there a
                    // page to open.
                    drillIn = channelOn,
                    trailing = {
                        Switch(
                            checked = channelOn,
                            onCheckedChange = {
                                channelOn = it
                                vm.setConversationCustomChannel(conversationId, it)
                            },
                        )
                    },
                    onClick = if (channelOn) {
                        { vm.openConversationChannelSettings(conversationId) }
                    } else {
                        null
                    }
                )
                DetailCardRow(
                    icon = Icons.Rounded.ChatBubble,
                    title = stringResource(R.string.contact_bubble_conversation),
                    trailing = {
                        Switch(
                            checked = bubbleEnabled,
                            onCheckedChange = {
                                bubbleEnabled = it
                                vm.settings.setBubblesFor(conversationId, it)
                            },
                        )
                    }
                )
                // Blocking one member would block the whole thread, so a group has
                // nothing here to block.
                if (!isGroup) {
                    DetailCardRow(
                        icon = Icons.Rounded.Block,
                        title = stringResource(R.string.contact_block_report),
                        titleColor = MaterialTheme.colorScheme.error,
                        iconColor = MaterialTheme.colorScheme.error,
                        onClick = { showBlockDialog = true }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // The participant count and the participant list are one block too.
            GroupedRowList(Modifier.padding(horizontal = SettingsLayout.SCREEN_PADDING)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = SettingsLayout.ROW_CONTENT_PADDING,
                            vertical = 12.dp
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isGroup) {
                            context.resources.getQuantityString(R.plurals.contact_people_count, recipients.size, recipients.size)
                        } else {
                            stringResource(R.string.contact_one_person)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { onAddPeople() }
                    ) {
                        Icon(
                            Icons.Rounded.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.contact_add_people),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                    // Google Messages lists the people in the card, including
                    // the single contact of a 1:1. The first member is the
                    // conversation itself and cannot be removed; extra group
                    // members keep the only removeParticipant control.
                    recipients.forEachIndexed { index, member ->
                        val savedName = vm.contactNameFor(member)
                        val memberName = savedName ?: if (!isGroup) {
                            ContactDetails.title(name, address, display)
                        } else {
                            null
                        }
                        val memberNumber = when {
                            savedName != null -> formatPhoneNumber(member)
                            !isGroup -> ContactDetails.subtitle(name, address, display)
                            else -> null
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = SettingsLayout.ROW_CONTENT_PADDING,
                                    vertical = 12.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PersonAvatar(member, size = 40.dp)
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    memberName ?: formatPhoneNumber(member),
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (memberNumber != null) {
                                    Text(
                                        memberNumber,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (index > 0) {
                                IconButton(onClick = { vm.removeParticipant(conversationId, member) }) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        stringResource(R.string.contact_remove_people),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

            if (mmsEnabled && attachments.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                if (visualMedia.isNotEmpty()) {
                    ContactImagesCard(
                        media = visualMedia,
                        onOpen = { attachment ->
                            reopenMediaBrowserAfterPreview = false
                            when (attachment.mediaType) {
                                "video" -> playingClip = attachment
                                else -> previewAttachment = attachment
                            }
                        },
                        onOpenAll = {
                            mediaBrowserTab = null
                            showMediaBrowser = true
                        },
                        modifier = Modifier.padding(horizontal = SettingsLayout.SCREEN_PADDING)
                    )
                } else {
                    GroupedRowList(Modifier.padding(horizontal = SettingsLayout.SCREEN_PADDING)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    mediaBrowserTab = null
                                    showMediaBrowser = true
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Audiotrack,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(
                                stringResource(R.string.contact_media_sound),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                attachments.size.toString(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }

    if (showBlockDialog) {
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = { Text(stringResource(R.string.contact_block_report)) },
            text = { DialogText(context.getString(R.string.contact_block_confirm, formatPhoneNumber(address))) },
            confirmButton = {
                TextButton(onClick = {
                    showBlockDialog = false
                    vm.blockNumber(address)
                    numberIsBlocked = true
                }) { Text(stringResource(R.string.contact_block)) }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    if (showMediaBrowser) {
        Dialog(
            onDismissRequest = { showMediaBrowser = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val cs = MaterialTheme.colorScheme
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = cs.background
            ) {
                Scaffold(
                    containerColor = cs.background,
                    topBar = {
                        TopAppBar(
                            title = { Text(stringResource(R.string.contact_media_title)) },
                            navigationIcon = {
                                IconButton(onClick = { showMediaBrowser = false }) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.ArrowBack,
                                        stringResource(R.string.icon_back)
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = cs.background
                            )
                        )
                    }
                ) { inner ->
                    Column(
                        modifier = Modifier
                            .padding(inner)
                            .fillMaxSize()
                    ) {
                        ContactMediaGrid(
                            attachments = attachments,
                            onOpen = { attachment ->
                                // Close the browser dialog before opening the
                                // viewer: stacked Dialog windows can leave the
                                // viewer behind the browser on some devices.
                                // Remember the tab so closing the viewer returns
                                // here, not to contact details.
                                showMediaBrowser = false
                                reopenMediaBrowserAfterPreview = true
                                when (attachment.mediaType) {
                                    "video" -> playingClip = attachment
                                    "image" -> previewAttachment = attachment
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            initialTab = mediaBrowserTab,
                            onTabSelected = { mediaBrowserTab = it }
                        )
                    }
                }
            }
        }
    }

    if (showSearch) {
        val searchMessages by remember(vm, conversationId) {
            vm.messages(conversationId)
        }.collectAsStateWithLifecycle(emptyList())
        val searchHideLinks = remember(settingsRevision) { vm.settings.hideLinks }
        Dialog(
            onDismissRequest = { showSearch = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            ConversationSearchScreen(
                attachments = attachments,
                messages = searchMessages,
                contactName = groupTitleDisplay,
                hideLinks = searchHideLinks,
                onOpenAttachment = { attachment ->
                    reopenMediaBrowserAfterPreview = false
                    showSearch = false
                    when (attachment.mediaType) {
                        "video" -> playingClip = attachment
                        else -> previewAttachment = attachment
                    }
                },
                onOpenMessage = { _, _ ->
                    showSearch = false
                    onBack()
                },
                onDismiss = { showSearch = false }
            )
        }
    }

    previewAttachment?.let { attachment ->
        val imagePages = attachments.filter { it.mediaType == "image" }
        val pageIndex = imagePages.indexOfFirst { it.messageId == attachment.messageId }
        ImagePreview(
            uri = attachment.mediaUri,
            pages = imagePages.map { it.mediaUri },
            pageIndex = pageIndex,
            onPageChange = { index -> imagePages.getOrNull(index)?.let { previewAttachment = it } },
            onSave = { vm.saveMessageImage(attachment.messageId) },
            onDismiss = {
                previewAttachment = null
                if (reopenMediaBrowserAfterPreview) {
                    reopenMediaBrowserAfterPreview = false
                    showMediaBrowser = true
                }
            }
        )
    }

    playingClip?.let { clip ->
        VideoPlayerDialog(
            uri = clip.mediaUri,
            onSave = { vm.saveMessageImage(clip.messageId) },
            onDismiss = {
                playingClip = null
                if (reopenMediaBrowserAfterPreview) {
                    reopenMediaBrowserAfterPreview = false
                    showMediaBrowser = true
                }
            }
        )
    }
}

@Composable
internal fun DetailActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(48.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // A label wider than the icon must not widen the button: the two
            // actions sit in a centred row, so any width change moves both
            // icons (Contact vs Info, or a label that arrives late).
            modifier = Modifier.wrapContentWidth(
                Alignment.CenterHorizontally,
                unbounded = true
            )
        )
    }
}

@Composable
internal fun DetailCardRow(
    icon: ImageVector,
    title: String,
    titleColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    iconColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
    drillIn: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = iconColor
        )
        Spacer(Modifier.width(16.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
            modifier = Modifier.weight(1f)
        )
        if (drillIn) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .width(1.dp)
                        .height(24.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                Spacer(Modifier.width(6.dp))
            }
        }
        trailing?.invoke()
    }
}
