package com.anindra.messages.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.anindra.messages.MessagesApplication
import com.anindra.messages.R
import com.anindra.messages.ui.theme.WidgetColors
import com.anindra.messages.ui.theme.widgetColors

/**
 * Unread messages only, as bubbles, with a compose pill kept visible in every
 * state but the locked one.
 */
class UnreadWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as MessagesApplication
        val colors = widgetColors(context, app.repository.settings)
        val snapshot = loadWidgetSnapshot(context)
        provideContent {
            GlanceTheme(colors.providers) {
                UnreadCard(
                    snapshot = snapshot,
                    colors = colors,
                    rowLimit = WidgetData.unreadRowCount(LocalSize.current.height.value.toInt())
                )
            }
        }
    }
}

class UnreadWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UnreadWidget()
}

@Composable
internal fun UnreadCard(snapshot: WidgetSnapshot, colors: WidgetColors, rowLimit: Int) {
    val fontScale = widgetFontScale()
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            .padding(vertical = WidgetData.VERTICAL_PADDING_DP.dp)
    ) {
        if (snapshot.locked) {
            WidgetLockedCard()
        } else {
            WidgetUnreadHeader(snapshot.unreadTotal)
            if (snapshot.unread.isEmpty()) {
                Box(
                    modifier = GlanceModifier.defaultWeight().fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = LocalContext.current.getString(R.string.widget_all_caught_up),
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = scaledSp(12f, fontScale)
                        ),
                        maxLines = 1
                    )
                }
            } else {
                Column(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    snapshot.unread.take(rowLimit).forEach { WidgetBubble(it, colors) }
                }
            }
            WidgetNewMessagePill()
        }
    }
}

@Composable
internal fun WidgetUnreadHeader(total: Int) {
    val fontScale = widgetFontScale()
    Row(
        modifier = GlanceModifier.fillMaxWidth()
            .height(WidgetData.HEADER_HEIGHT_DP.dp)
            .padding(horizontal = WidgetData.HORIZONTAL_PADDING_DP.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = LocalContext.current.getString(R.string.widget_unread_label),
            modifier = GlanceModifier.defaultWeight(),
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = scaledSp(15f, fontScale),
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
        val label = LocalContext.current.resources
            .getQuantityString(R.plurals.widget_unread_content_description, total, total)
        Box(
            modifier = GlanceModifier
                .background(GlanceTheme.colors.primary)
                .cornerRadius(11.dp)
                .padding(horizontal = 7.dp, vertical = 1.dp)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = total.toString(),
                style = TextStyle(
                    color = GlanceTheme.colors.onPrimary,
                    fontSize = scaledSp(12f, fontScale),
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun WidgetBubble(item: WidgetConversation, colors: WidgetColors) {
    val fontScale = widgetFontScale()
    Column(
        modifier = GlanceModifier.fillMaxWidth()
            .height(WidgetData.UNREAD_BUBBLE_HEIGHT_DP.dp)
            .padding(horizontal = WidgetData.HORIZONTAL_PADDING_DP.dp)
            .clickable(
                actionStartActivity(WidgetIntents.conversation(LocalContext.current, item.id))
            )
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().height(WidgetData.UNREAD_LABEL_ROW_DP.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WidgetAvatar(item, colors)
            Text(
                text = item.title,
                modifier = GlanceModifier.defaultWeight().padding(horizontal = 10.dp),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = scaledSp(14f, fontScale),
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
            Text(
                text = item.time,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = scaledSp(11f, fontScale)),
                maxLines = 1
            )
        }
        Box(
            modifier = GlanceModifier.fillMaxWidth()
                .height(WidgetData.UNREAD_SNIPPET_DP.dp)
                .background(GlanceTheme.colors.surfaceVariant)
                .cornerRadius(16.dp)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = item.preview,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = scaledSp(13f, fontScale)
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun WidgetNewMessagePill() {
    val fontScale = widgetFontScale()
    // Glance paints a background over the whole node, so the margins have to
    // come from a wrapper: padding on the pill itself would only inset its text.
    Box(
        modifier = GlanceModifier.fillMaxWidth().padding(
            horizontal = WidgetData.HORIZONTAL_PADDING_DP.dp,
            vertical = WidgetData.NEW_MESSAGE_PILL_MARGIN_DP.dp
        )
    ) {
        Box(
            modifier = GlanceModifier.fillMaxWidth()
                .height(WidgetData.NEW_MESSAGE_PILL_HEIGHT_DP.dp)
                .background(GlanceTheme.colors.primary)
                .cornerRadius((WidgetData.NEW_MESSAGE_PILL_HEIGHT_DP / 2).dp)
                .clickable(actionStartActivity(WidgetIntents.newMessage(LocalContext.current))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = LocalContext.current.getString(R.string.widget_new_message),
                style = TextStyle(
                    color = GlanceTheme.colors.onPrimary,
                    fontSize = scaledSp(14f, fontScale),
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
        }
    }
}
