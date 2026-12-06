package com.anindra.messages.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import com.anindra.messages.R

/**
 * The sheet behind a long press on the top bar's avatar: what the user's own
 * picture is, and the one action that changes it.
 *
 * Content only — the surface lives in [ConversationsScreen] — so it previews
 * without a bottom sheet's window, and the store, the picker and the device
 * profile photo are resolved by the caller that owns the screen.
 *
 * [preview] is the model the avatar already resolves (picked photo, else device
 * profile photo, else null). [hasCustom] is what decides whether removing is an
 * action at all: offering it against a device profile photo would promise to
 * erase something this app cannot touch.
 */
@Composable
fun OwnerProfileSheetContent(
    preview: Any?,
    hasCustom: Boolean,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Spacer(Modifier.height(8.dp))
        if (preview != null) {
            coil3.compose.AsyncImage(
                model = preview,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(112.dp).clip(CircleShape)
            )
        } else {
            PersonAvatar(
                key = stringResource(R.string.conversations_me),
                size = 112.dp,
                // The same two roles the top bar's avatar uses, so the preview
                // is the thing it previews rather than a second palette.
                backgroundColor = MaterialTheme.colorScheme.primary,
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.owner_avatar_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.owner_avatar_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(stringResource(R.string.owner_avatar_add))
        }
        if (hasCustom) {
            TextButton(onClick = onRemove, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.owner_avatar_remove))
            }
        }
    }
}

/** The sheet as the list opens it: a modal panel that swipes away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OwnerProfileSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(
            topStart = 28.dp, topEnd = 28.dp
        ),
    ) {
        content()
    }
}
