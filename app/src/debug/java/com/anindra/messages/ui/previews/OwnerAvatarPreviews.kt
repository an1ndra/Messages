package com.anindra.messages.ui.previews

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.anindra.messages.R
import com.anindra.messages.ui.OwnerProfileSheet
import com.anindra.messages.ui.OwnerProfileSheetContent

/**
 * The owner-avatar sheet in both states: the silhouette with only "Add photo"
 * (what a fresh install sees) and a picture already picked, which is the state
 * that shows "Remove photo" as well.
 */
@PreviewLightDark
@Preview(widthDp = 393, heightDp = 420)
@Composable
private fun OwnerProfileSheetNoPhotoPreview() {
    Stage {
        OwnerProfileSheetContent(preview = null, hasCustom = false, onAdd = {}, onRemove = {})
    }
}

@PreviewLightDark
@Preview(widthDp = 393, heightDp = 460)
@Composable
private fun OwnerProfileSheetWithPhotoPreview() {
    Stage {
        OwnerProfileSheetContent(
            preview = R.drawable.ic_person_placeholder,
            hasCustom = true,
            onAdd = {},
            onRemove = {}
        )
    }
}

/** The surface itself, so a change to its shape or colour is visible here. */
@PreviewLightDark
@Composable
private fun OwnerProfileSheetPreview() {
    Stage {
        OwnerProfileSheet(onDismiss = {}) {
            OwnerProfileSheetContent(preview = null, hasCustom = false, onAdd = {}, onRemove = {})
        }
    }
}
