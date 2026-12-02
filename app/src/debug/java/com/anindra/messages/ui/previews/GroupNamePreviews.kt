package com.anindra.messages.ui.previews

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anindra.messages.ui.GroupNameScreen
import com.anindra.messages.ui.theme.MessagesTheme

@PreviewLightDark
@Preview(name = "Add group name", showBackground = true, widthDp = 380, heightDp = 760)
@Composable
private fun AddGroupNamePreview() {
    MessagesTheme(mode = "system") {
        GroupNameScreen(
            addresses = listOf("+15551230001", "+15551230002", "+15551230003"),
            onDone = {},
            onBack = {}
        )
    }
}
