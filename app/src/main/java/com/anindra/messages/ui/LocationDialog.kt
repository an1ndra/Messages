package com.anindra.messages.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anindra.messages.R

/**
 * The "share your location" dialog.
 *
 * It asks the device for a fix when it opens, shows how good that fix is, and
 * lets the user ask again — instead of filling a text field from whatever stale
 * position the OS happened to hold and calling it "my location". A link is what
 * is sent, so nothing here needs a map or a network.
 *
 * Send stays a tap: a position that leaves the phone on its own is not something
 * a person forgives discovering later.
 */
@Composable
internal fun LocationDialog(
    onDismiss: () -> Unit,
    onSend: (String) -> Unit
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<LocationFixState>(LocationFixState.Idle) }
    var cancel by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun locate() {
        cancel?.invoke()
        cancel = LocationShare.requestFix(context) { state = it }
    }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) locate() else state = LocationFixState.Failed }

    LaunchedEffect(Unit) {
        if (LocationShare.hasPermission(context)) locate()
        else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    DisposableEffect(Unit) {
        onDispose { cancel?.invoke() }
    }

    LocationDialogContent(
        state = state,
        onReload = {
            if (LocationShare.hasPermission(context)) locate()
            else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        },
        onSend = { fix ->
            onSend(LocationShare.geoLink(fix.latitude, fix.longitude))
            onDismiss()
        },
        onDismiss = onDismiss
    )
}

/**
 * The dialog's surface, without the fix request: the states it can be in are
 * plain values, which is what makes it previewable and keeps the acquisition
 * out of the layout.
 */
@Composable
internal fun LocationDialogContent(
    state: LocationFixState,
    onReload: () -> Unit,
    onSend: (LocationFix) -> Unit,
    onDismiss: () -> Unit
) {
    val ready = state as? LocationFixState.Ready
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_location_title)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.chat_location_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(R.string.location_precision_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                LocationStatusCard(state = state, onReload = onReload)
            }
        },
        confirmButton = {
            TextButton(
                enabled = ready != null,
                onClick = { ready?.let { onSend(it.fix) } }
            ) { Text(stringResource(R.string.chat_location_send)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_cancel))
            }
        }
    )
}

/** The coordinates, how good they are, and the one control that asks again. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LocationStatusCard(state: LocationFixState, onReload: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                when (state) {
                    is LocationFixState.Ready -> {
                        val fix = state.fix
                        Text(
                            text = "${LocationFixRules.formatCoordinate(fix.latitude)}, " +
                                LocationFixRules.formatCoordinate(fix.longitude),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (LocationFixRules.isPrecise(fix)) {
                                stringResource(
                                    R.string.location_accuracy,
                                    LocationFixRules.accuracyLabel(fix.accuracyMeters)
                                )
                            } else {
                                stringResource(R.string.location_imprecise)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is LocationFixState.Locating -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LoadingIndicator(
                                modifier = Modifier.size(24.dp)
                            )
                            Column {
                                Text(
                                    stringResource(R.string.location_locating),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                // Reloading keeps the last fix on screen: a
                                // refresh should not take away the coordinates
                                // the user was about to send.
                                Text(
                                    text = state.previous?.let {
                                        "${LocationFixRules.formatCoordinate(it.latitude)}, " +
                                            LocationFixRules.formatCoordinate(it.longitude)
                                    } ?: stringResource(R.string.location_waiting),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    else -> {
                        Text(
                            stringResource(R.string.chat_location_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            IconButton(onClick = onReload) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.location_reload),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
