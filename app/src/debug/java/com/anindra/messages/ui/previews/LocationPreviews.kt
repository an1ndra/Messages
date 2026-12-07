package com.anindra.messages.ui.previews

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anindra.messages.ui.LocationDialog
import com.anindra.messages.ui.LocationDialogContent
import com.anindra.messages.ui.LocationFix
import com.anindra.messages.ui.LocationFixState
import com.anindra.messages.ui.LocationStatusCard

/**
 * The location dialog in each state it can be in: waiting for a signal, holding
 * a fix, and having failed. The card is previewed on its own as well, because
 * that is where the accuracy wording lives.
 */
@PreviewLightDark
@Preview(widthDp = 393)
@Composable
private fun LocationDialogLocatingPreview() {
    Stage {
        LocationDialogContent(
            state = LocationFixState.Locating(previous = null),
            onReload = {},
            onSend = {},
            onDismiss = {}
        )
    }
}

@PreviewLightDark
@Preview(widthDp = 393)
@Composable
private fun LocationDialogReadyPreview() {
    Stage {
        LocationDialogContent(
            state = LocationFixState.Ready(LocationFix(12.9716, 77.5946, accuracyMeters = 8f)),
            onReload = {},
            onSend = {},
            onDismiss = {}
        )
    }
}

@PreviewLightDark
@Preview(widthDp = 393)
@Composable
private fun LocationDialogFailedPreview() {
    Stage {
        LocationDialogContent(
            state = LocationFixState.Failed,
            onReload = {},
            onSend = {},
            onDismiss = {}
        )
    }
}

@PreviewLightDark
@Composable
private fun LocationStatusCardImprecisePreview() {
    Stage {
        LocationStatusCard(
            state = LocationFixState.Ready(LocationFix(12.9716, 77.5946, accuracyMeters = 1_400f)),
            onReload = {}
        )
    }
}

@PreviewLightDark
@Composable
private fun LocationDialogPreview() {
    Stage {
        LocationDialog(onDismiss = {}, onSend = {})
    }
}
