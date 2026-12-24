package com.anindra.messages.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.RadioButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.anindra.messages.R

/**
 * Archiving behaviour on its own page (#701): whether archiving exists at
 * all, whether archived chats also show in the main list, and whether
 * archived chats sit behind the device credential. Both new switches are
 * off by default, so the page keeps today's behaviour until turned on.
 */
@Composable
internal fun ArchivingSettingsScreen(
    archiving: Boolean,
    showArchivedInMain: Boolean,
    archiveLock: Boolean,
    keepArchivedOnInbound: Boolean,
    onArchivingChange: (Boolean) -> Unit,
    onShowArchivedInMainChange: (Boolean) -> Unit,
    onArchiveLockChange: (Boolean) -> Unit,
    onKeepArchivedOnInboundChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var locking by remember(archiveLock) { mutableStateOf(archiveLock) }

    SettingsScaffold(
        title = stringResource(R.string.settings_archiving_title),
        onBack = onBack
    ) {
        SettingsGroup {
            SettingsRow(
                position = RowPosition.FIRST,
                title = stringResource(R.string.settings_archiving_title),
                subtitle = stringResource(R.string.settings_archiving_subtitle),
                checked = archiving,
                onChecked = onArchivingChange
            )
            SettingsRow(
                position = RowPosition.MIDDLE,
                title = stringResource(R.string.settings_show_archived_in_main_title),
                subtitle = stringResource(R.string.settings_show_archived_in_main_subtitle),
                checked = showArchivedInMain,
                onChecked = onShowArchivedInMainChange
            )
            SettingsRow(
                position = RowPosition.LAST,
                title = stringResource(R.string.settings_archive_lock_title),
                subtitle = stringResource(R.string.settings_archive_lock_subtitle),
                checked = locking,
                onChecked = { enable ->
                    verifyForArchiveUnlock(context) { verdict ->
                        when (verdict) {
                            AppLockVerdict.Verified -> {
                                locking = enable
                                onArchiveLockChange(enable)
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
            )
        }
        SettingsGroup {
            SettingsRow(
                position = RowPosition.FIRST,
                title = stringResource(R.string.archive_inbound_choice_inbox),
                checked = !keepArchivedOnInbound,
                trailing = { RadioButton(selected = !keepArchivedOnInbound, onClick = null) },
                onClick = { onKeepArchivedOnInboundChange(false) }
            )
            SettingsRow(
                position = RowPosition.LAST,
                title = stringResource(R.string.archive_inbound_choice_archive),
                checked = keepArchivedOnInbound,
                trailing = { RadioButton(selected = keepArchivedOnInbound, onClick = null) },
                onClick = { onKeepArchivedOnInboundChange(true) }
            )
        }
        SettingsFooter(stringResource(R.string.archive_inbound_choice_body))
    }
}
