package com.anindra.messages.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.anindra.messages.R
import com.anindra.messages.ui.theme.AppMarkBlue
import com.anindra.messages.ui.theme.AppMarkGradientEnd
import com.anindra.messages.ui.theme.AppMarkGradientStart

/**
 * The app's own icon drawn inside a square plate. Shared by the first-run
 * chooser and the About screen so the two never drift from the launcher mark.
 */
@Composable
internal fun AppIconArt(
    classic: Boolean,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(percent = 24)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (classic) {
                    Brush.linearGradient(listOf(AppMarkBlue, AppMarkBlue))
                } else {
                    Brush.linearGradient(listOf(AppMarkGradientStart, AppMarkGradientEnd))
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_about_app),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.fillMaxSize(0.65f)
        )
    }
}

@Composable
internal fun AppIconChoiceDialog(
    onChoose: (classic: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var classic by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onChoose(classic) },
        modifier = modifier,
        title = { Text(stringResource(R.string.app_icon_choice_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.app_icon_choice_body),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                listOf(
                    Triple(false, R.string.app_icon_current_title, R.string.app_icon_current_subtitle),
                    Triple(true, R.string.app_icon_classic_title, R.string.app_icon_classic_subtitle)
                ).forEach { (optionClassic, titleRes, subtitleRes) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = classic == optionClassic,
                                role = Role.RadioButton,
                                onClick = { classic = optionClassic }
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIconArt(optionClassic, Modifier.size(52.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(titleRes),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                stringResource(subtitleRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        RadioButton(
                            selected = classic == optionClassic,
                            onClick = null
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onChoose(classic) }) {
                Text(stringResource(R.string.common_continue))
            }
        }
    )
}
