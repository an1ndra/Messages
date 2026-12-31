package com.anindra.messages.sms

import android.content.Context
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import com.anindra.messages.MessagesApplication
import com.anindra.messages.data.Conversation
import com.anindra.messages.data.InboxCategory
import com.anindra.messages.widget.WidgetIntents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Google Messages-style app-icon shortcuts: a static New conversation action
 * plus the pinned/recent chats shown on a long press. Conversation shortcuts
 * share their ids and picture fingerprints with bubble shortcuts, but launch
 * the chat in MainActivity; a bubble's PendingIntent is built separately.
 */
object AppShortcuts {

    private const val DEBOUNCE_MS = 400L
    private const val MAX_DYNAMIC = 4
    private const val STATIC_SHORTCUTS = 1

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var pending: Job? = null

    fun request(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            pending?.cancel()
            pending = scope.launch {
                delay(DEBOUNCE_MS)
                refresh(app)
            }
        }
    }

    internal fun maxDynamicShortcuts(platformMax: Int): Int =
        (platformMax - STATIC_SHORTCUTS).coerceIn(1, MAX_DYNAMIC)

    /** Hidden threads must never surface on the home screen. */
    internal fun eligible(conversations: List<Conversation>, limit: Int): List<Conversation> =
        conversations.asSequence()
            .filter { !it.archived && !it.blocked && it.category != InboxCategory.SPAM.key }
            .take(limit)
            .toList()

    internal fun refresh(context: Context) {
        val app = context.applicationContext
        val repo = (app as? MessagesApplication)?.repository ?: return
        val limit = maxDynamicShortcuts(ShortcutManagerCompat.getMaxShortcutCountPerActivity(app))
        val desired = eligible(repo.cachedConversations(), limit).map { shortcut(app, it) }
        val current = ShortcutManagerCompat.getShortcuts(
            app, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC
        )
        // Bubble shortcuts for chats outside the recent window keep their slot,
        // so an active bubble never loses its platform shortcut.
        val desiredIds = desired.map { it.id }.toSet()
        val preserved = current.filter {
            it.id !in desiredIds && it.categories?.contains(NotificationBubble.CATEGORY) == true
        }
        val merged = (desired + preserved).take(limit)
        if (samePublished(current, merged)) return
        if (ShortcutManagerCompat.isRateLimitingActive(app)) return
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(app, merged) }
            .onFailure { android.util.Log.w("AppShortcuts", "publish failed: ${it.message}") }
    }

    private fun samePublished(
        current: List<ShortcutInfoCompat>,
        desired: List<ShortcutInfoCompat>
    ): Boolean {
        if (current.size != desired.size) return false
        return current.zip(desired).all { (a, b) ->
            a.id == b.id &&
                a.shortLabel == b.shortLabel &&
                a.extras?.getString(NotificationBubble.EXTRA_SIGNATURE) ==
                    b.extras?.getString(NotificationBubble.EXTRA_SIGNATURE) &&
                a.intent?.component == b.intent?.component &&
                a.intent?.getLongExtra(WidgetIntents.EXTRA_OPEN_CONVERSATION_ID, 0L) ==
                    b.intent?.getLongExtra(WidgetIntents.EXTRA_OPEN_CONVERSATION_ID, 0L)
        }
    }

    private fun shortcut(context: Context, conversation: Conversation): ShortcutInfoCompat {
        val icon = ConversationAvatar.forAddress(context, conversation.address)
        val signature = NotificationBubble.shortcutSignature(
            conversation.name, icon.source.name, icon.pixels
        )
        val label = conversation.name.ifBlank { conversation.address }
        return ShortcutInfoCompat.Builder(context, NotificationBubble.shortcutId(conversation.id))
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(icon.icon)
            .setPerson(
                Person.Builder()
                    .setName(label)
                    .setKey(conversation.address)
                    .setImportant(true)
                    .build()
            )
            .setLongLived(true)
            .setCategories(setOf(NotificationBubble.CATEGORY))
            .setExtras(
                android.os.PersistableBundle().apply {
                    putString(NotificationBubble.EXTRA_SIGNATURE, signature)
                }
            )
            .setIntent(
                WidgetIntents.conversation(context, conversation.id)
                    .apply { action = android.content.Intent.ACTION_MAIN }
                    .putExtra("open_conversation_address", conversation.address)
            )
            .build()
    }
}
