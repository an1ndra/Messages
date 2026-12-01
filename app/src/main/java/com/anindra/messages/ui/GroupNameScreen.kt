package com.anindra.messages.ui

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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.anindra.messages.AppViewModel
import com.anindra.messages.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The keyboard's height without the navigation bar it swallows, so the Done
 * pill sits 16dp above the keys like Google Messages' instead of a nav bar
 * higher.
 */
@Composable
private fun keyboardClearance(): Dp {
    val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return (ime - nav).coerceAtLeast(0.dp)
}

/** Google Messages caps a group name at 100 characters. */
private const val GROUP_NAME_MAX = 100

/**
 * Google Messages' "Add group name" step, shown after Next in the group picker.
 * The name is optional and local to this phone; Done opens the group whether or
 * not it was filled in, and Back does the same rather than stranding a thread
 * that was already created.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupNameScreen(
    vm: AppViewModel,
    conversationId: Long,
    onDone: (String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var name by remember { mutableStateOf("") }
    var recipients by remember { mutableStateOf(emptyList<String>()) }
    var names by remember { mutableStateOf(emptyMap<String, String>()) }
    val nameFocus = remember { FocusRequester() }
    val context = LocalContext.current

    LaunchedEffect(conversationId) {
        recipients = vm.conversationRecipients(conversationId)
        names = withContext(Dispatchers.IO) {
            recipients.associateWith {
                com.anindra.messages.data.ContactLookup.find(context, it)?.displayName.orEmpty()
            }
        }
        nameFocus.requestFocus()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.group_name_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            stringResource(R.string.icon_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize()
            ) {
                Spacer(Modifier.height(72.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Google Messages: two people sit diagonally at 56dp; three
                    // shrink to 48dp and stack as one above a pair.
                    val shown = recipients.take(3)
                    shown.forEachIndexed { index, address ->
                        val x = when (shown.size) {
                            1 -> 0.dp
                            2 -> if (index == 0) (-20).dp else 20.dp
                            else -> when (index) {
                                0 -> 0.dp
                                1 -> (-24).dp
                                else -> 24.dp
                            }
                        }
                        val y = when (shown.size) {
                            1 -> 0.dp
                            2 -> if (index == 0) (-20).dp else 20.dp
                            else -> if (index == 0) (-18).dp else 24.dp
                        }
                        PersonAvatar(
                            address,
                            size = if (shown.size >= 3) 48.dp else 57.dp,
                            initials = avatarInitials(names[address]),
                            modifier = Modifier.offset(x = x, y = y)
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(start = 32.dp, end = 24.dp)
                    ) {
                        BasicTextField(
                            value = name,
                            onValueChange = { name = it.take(GROUP_NAME_MAX) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorationBox = { inner ->
                                if (name.isEmpty()) {
                                    Text(
                                        stringResource(R.string.group_name_field),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    inner()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(nameFocus)
                        )
                        IconButton(onClick = { name = "" }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Rounded.Cancel,
                                contentDescription = stringResource(R.string.group_name_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Google Messages keeps the note's line even while the field
                // is empty; only its pixels are hidden.
                Text(
                    text = if (name.isEmpty()) {
                        stringResource(R.string.group_name_remaining, GROUP_NAME_MAX)
                    } else {
                        stringResource(R.string.group_name_counter, name.length, GROUP_NAME_MAX)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (name.isEmpty()) {
                        Color.Transparent
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 40.dp, top = 6.dp, end = 16.dp)
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.group_name_visibility),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(20.dp),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 16.dp,
                        bottom = keyboardClearance() + 16.dp
                    )
                    .size(width = 72.dp, height = 56.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp)
                        .then(Modifier)
                ) {
                    androidx.compose.foundation.layout.Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { onDone(name.trim()) }
                    ) {
                        Text(
                            stringResource(R.string.common_done),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}
