package com.anindra.messages.ui.previews

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.anindra.messages.ui.FastScrollRail
import com.anindra.messages.ui.theme.MessagesTheme

@PreviewLightDark
@Composable
private fun FastScrollRailPreview() {
    MessagesTheme(mode = "system") {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = 6)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(40) { index ->
                    Text(
                        text = "Row $index",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 18.dp)
                    )
                }
            }
            FastScrollRail(
                listState = listState,
                labelForIndex = { index -> "Row $index" },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}
