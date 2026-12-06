package com.anindra.messages.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anindra.messages.AppViewModel
import com.anindra.messages.R
import com.anindra.messages.ui.theme.groupPickSelected
import com.anindra.messages.ui.theme.startChatChip
import com.anindra.messages.ui.theme.startChatContainer
import com.anindra.messages.ui.theme.startChatContent
import com.anindra.messages.ui.theme.startChatField
import com.anindra.messages.ui.theme.startChatFieldBorder
import com.anindra.messages.ui.theme.startChatListRow
import com.anindra.messages.ui.theme.startChatPage

/**
 * Google Messages' New group step. The title turns into "New group MMS" once a
 * recipient is chosen, the To field says "Anyone else?", the contact list stays
 * visible, and Next is a floating pill at the bottom-right — not a toolbar
 * action. A single person is a chat, so Next only exists at two picks.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewGroupScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onCreate: (List<String>) -> Unit,
    initialChosen: List<String> = emptyList()
) {
    BackHandler(onBack = onBack)
    val contacts by vm.contacts.collectAsState()
    var query by remember { mutableStateOf("") }
    // Back from the naming step returns here with the picks still made.
    var chosen by remember(initialChosen) { mutableStateOf(initialChosen) }
    val fieldFocus = remember { androidx.compose.ui.focus.FocusRequester() }

    // Google Messages keeps the cursor in the To field after a pick, so the
    // next name can be typed without tapping the field again.
    LaunchedEffect(chosen) {
        // The field is rebuilt when the chips branch swaps in; wait for that
        // node to be attached or requestFocus() is a no-op and the keyboard
        // (and the typed query) goes nowhere.
        androidx.compose.runtime.withFrameNanos { }
        runCatching { fieldFocus.requestFocus() }
    }

    fun nameOf(address: String): String =
        contacts.firstOrNull { it.number == address }?.name ?: formatPhoneNumber(address)

    val filtered = contacts.filter { contactMatchesQuery(it.name, it.number, query) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.startChatPage,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (chosen.isEmpty()) R.string.new_group_title
                            else R.string.new_group_mms_title
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            stringResource(R.string.icon_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.startChatPage
                )
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.startChatField,
                    shape = RoundedCornerShape(28.dp),
                    border = MaterialTheme.colorScheme.startChatFieldBorder?.let {
                        androidx.compose.foundation.BorderStroke(1.dp, it)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .heightIn(min = 46.dp)
                ) {
                    if (chosen.isEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .padding(start = 20.dp, end = 18.dp)
                        ) {
                            Text(
                                stringResource(R.string.new_chat_to),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(18.dp))
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    Box {
                                        if (query.isEmpty()) {
                                            Text(
                                                stringResource(R.string.new_group_hint),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        inner()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(fieldFocus)
                            )
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 12.dp)
                        ) {
                            Text(
                                stringResource(R.string.new_chat_to),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            chosen.forEach { address ->
                                Surface(
                                    color = MaterialTheme.colorScheme.startChatChip,
                                    shape = CircleShape
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
                                    ) {
                                        PersonAvatar(
                                            address,
                                            size = 20.dp,
                                            initials = avatarInitials(nameOf(address))
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            nameOf(address),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 110.dp)
                                        )
                                    }
                                }
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    Box {
                                        if (query.isEmpty() && chosen.isNotEmpty()) {
                                            Text(
                                                stringResource(R.string.new_group_anyone_else),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                        inner()
                                    }
                                },
                                modifier = Modifier
                                    .width(140.dp)
                                    .focusRequester(fieldFocus)
                                    // Google Messages drops the last chip on
                                    // backspace when the field is empty.
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown &&
                                            event.key == Key.Backspace &&
                                            query.isEmpty() && chosen.isNotEmpty()
                                        ) {
                                            chosen = chosen.dropLast(1)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                            )
                        }
                    }
                }

                if (query.isBlank()) return@Column

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(filtered, key = { _, contact -> contact.number }) { index, contact ->
                        val picked = contact.number in chosen
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem()
                                .background(
                                    color = if (picked) MaterialTheme.colorScheme.groupPickSelected
                                    else MaterialTheme.colorScheme.startChatListRow,
                                    shape = when {
                                        picked -> CircleShape
                                        filtered.size == 1 -> RoundedCornerShape(14.dp)
                                        // Google Messages rounds the group's outer
                                        // corners only: the first card's top, the
                                        // last card's bottom, and 2dp elsewhere.
                                        index == 0 -> RoundedCornerShape(
                                            topStart = 14.dp,
                                            topEnd = 14.dp,
                                            bottomStart = 2.dp,
                                            bottomEnd = 2.dp
                                        )
                                        index == filtered.lastIndex -> RoundedCornerShape(
                                            topStart = 2.dp,
                                            topEnd = 2.dp,
                                            bottomStart = 14.dp,
                                            bottomEnd = 14.dp
                                        )
                                        else -> RoundedCornerShape(2.dp)
                                    }
                                )
                                .clickable {
                                    if (picked) {
                                        chosen = chosen - contact.number
                                    } else {
                                        chosen = chosen + contact.number
                                        // Clear the query so the next name can be
                                        // typed straight away, like Google Messages.
                                        query = ""
                                    }
                                }
                                .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp)
                        ) {
                            PersonAvatar(
                                contact.number,
                                size = 40.dp,
                                initials = avatarInitials(contact.name)
                            )
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    contact.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    stringResource(R.string.contact_mobile, formatPhoneNumber(contact.number)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (contact.workProfile) {
                                Spacer(Modifier.width(4.dp))
                                WorkProfileBadge()
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    if (picked) Icons.Rounded.CheckCircle
                                    else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = if (picked) stringResource(R.string.contact_selected) else null,
                                    tint = if (picked) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (chosen.size >= 2) {
                Surface(
                    color = MaterialTheme.colorScheme.startChatContainer,
                    contentColor = MaterialTheme.colorScheme.startChatContent,
                    shape = CircleShape,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = keyboardClearance() + 21.dp)
                        .clickable { onCreate(chosen) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text(stringResource(R.string.common_next))
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
                    }
                }
            }
        }
    }
}
