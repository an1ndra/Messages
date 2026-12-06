package com.anindra.messages.sms

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import com.anindra.messages.MainActivity
import com.anindra.messages.R
import com.anindra.messages.data.ConversationChannelTarget
import com.anindra.messages.data.SettingsStore
import com.anindra.messages.hideUrls
import kotlinx.coroutines.launch

object NotificationHelper {
    /**
     * The channel a message posts to: a conversation's own channel whenever it
     * has one, otherwise its category's. Single source of truth for the poster
     * and Diagnostics, so they cannot disagree.
     */
    internal fun channelIdFor(
        category: NotificationCategory,
        soundOn: Boolean,
        conversationId: Long?,
        customChannelOn: Boolean
    ): String =
        NotificationChannels.forMessage(category, soundOn, conversationId, customChannelOn)

    /** Whether this chat has opted-in channel of its own. */
    fun conversationChannelExists(context: Context, conversationId: Long): Boolean =
        context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(NotificationChannels.forConversation(conversationId)) != null

    /**
     * The channel a message from [from] posts to: the conversation's own channel
     * once the user has enabled one, otherwise its category's. One place for the
     * decision, because "turn the chat's channel off in Android" is how a chat
     * is muted, and anything that needs to know whether a chat is muted has to
     * ask the same question the poster asked.
     */
    internal fun messageChannelFor(
        app: com.anindra.messages.MessagesApplication,
        context: Context,
        convoId: Long?,
        from: String
    ): String {
        val target = convoId?.let { app.repository.conversationChannelTargetBlocking(it) }
        val category = target?.let { categoryFor(it) }
            ?: NotificationCategory.resolve(
                isGroup = false,
                knownContact = app.repository.contactNameFor(from) != null,
                replyable = com.anindra.messages.data.AddressIdentity.isReplyable(from)
            )
        return channelIdFor(
            category,
            app.repository.settings.receiveSoundEnabled,
            convoId,
            convoId != null && conversationChannelExists(context, convoId)
        )
    }

    private fun defaultSoundUri(context: Context): Uri? =
        android.media.RingtoneManager
            .getActualDefaultRingtoneUri(context, android.media.RingtoneManager.TYPE_NOTIFICATION)
            ?: resourceUri(context, R.raw.notification_sound)

    /**
     * The tone a channel is seeded with. When receive sound is off a bundled
     * silent clip is used rather than null: Android demotes sound-less channels
     * below IMPORTANCE_HIGH and never heads-up them, while a silent tone keeps
     * the popup working. Which tone plays afterwards is the user's choice in
     * system settings — the app seeds it once and never edits the channel again.
     *
     * The seed must be the actual sound URI. getDefaultUri() returns a symbolic
     * content://settings/system/... pointer shared by every channel seeded with
     * it; on HyperOS changing one conversation then rewrites the global SMS tone
     * for all of them (#535).
     */
    private fun channelSoundUri(context: Context, soundOn: Boolean): Uri? =
        if (!soundOn) resourceUri(context, R.raw.silent) else defaultSoundUri(context)

    private fun resourceUri(context: Context, resId: Int): Uri =
        Uri.parse("android.resource://${context.packageName}/$resId")

    private fun isSymbolicSound(sound: Uri?): Boolean =
        sound?.toString()?.startsWith("content://settings/system/") == true

    /** An alias cannot be changed in place: Android only lets us delete and
     *  recreate the channel. Everything the user may have tuned is copied over;
     *  only the shared system pointer is replaced. */
    private fun replaceAliasedSound(
        nm: NotificationManager,
        existing: NotificationChannel,
        sound: Uri?
    ) {
        val id = existing.id
        nm.deleteNotificationChannel(id)
        nm.createNotificationChannel(
            NotificationChannel(id, existing.name, existing.importance).apply {
                description = existing.description
                setSound(
                    sound,
                    existing.audioAttributes
                        ?: android.app.Notification.AUDIO_ATTRIBUTES_DEFAULT
                )
                enableVibration(existing.shouldVibrate())
                vibrationPattern = existing.vibrationPattern
                enableLights(existing.shouldShowLights())
                lightColor = existing.lightColor
                lockscreenVisibility = existing.lockscreenVisibility
                setBypassDnd(existing.canBypassDnd())
                setAllowBubbles(existing.canBubble())
            }
        )
    }

    /**
     * (Re)creates the notification channel using the system default notification
     * sound unless the user picked a bundled tone. When the "Receive sound"
     * setting is off the channel plays a bundled silent clip instead of null:
     * Android demotes sound-less channels to low importance and never heads-up
     * them, while a silent tone keeps IMPORTANCE_HIGH so the popup still appears.
     * createNotificationChannel() upserts in place, so this is safe to call on
     * every post and reflects live setting changes (the sound must be set
     * EXPLICITLY, or an update leaves a legacy custom tone in place).
     */
    /** Grouped per conversation, so expanding shows the recent messages from
     *  this sender rather than one long body. notify() replaces the record, so
     *  the history is re-read every time rather than appended to. */
    private fun groupedStyle(
        context: Context,
        app: com.anindra.messages.MessagesApplication,
        convoId: Long?,
        senderName: String,
        fallbackText: String,
        imageUri: String? = null,
        privacyMode: Boolean = false,
        senderIcon: IconCompat? = null,
        audio: Boolean = false,
        contact: Boolean = false
    ): NotificationCompat.Style {
        val hideLinks = app.repository.settings.hideLinks
        val person = Person.Builder().setName(senderName)
            .setIcon(senderIcon ?: IconCompat.createWithResource(context, R.drawable.ic_stat_message))
            .build()
        val me = Person.Builder().setName(context.getString(R.string.notif_you))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_stat_message))
            .build()
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(senderName)

        val history = convoId
            ?.let { app.repository.notificationHistory(it, NotificationHistory.MAX_LINES) }
            .orEmpty()
        // A picture-only MMS has a blank body: it gets a label instead of an
        // empty row, and the picture itself rides along as message data.
        val photoLabel = context.getString(R.string.notif_photo)
        val voiceLabel = context.getString(R.string.notif_voice)
        val contactLabel = context.getString(R.string.notif_contact)
        val lines = NotificationHistory.window(
            if (history.isEmpty()) {
                listOf(
                    NotificationLine(
                        fallbackText, System.currentTimeMillis(), false,
                        isImage = imageUri != null, imageUri = imageUri, isAudio = audio,
                        isContact = contact
                    )
                )
            } else history.map {
                NotificationLine(
                    if (hideLinks) hideUrls(it.text) else it.text,
                    it.timestamp,
                    fromMe = false,
                    isImage = it.isImage,
                    imageUri = it.imageUri,
                    isAudio = it.isAudio,
                    isContact = it.isContact
                )
            }
        )
        // Only the newest picture is prepared: copying every one would be work
        // on a receiver thread for lines that sit below the visible one.
        val newestImage = lines.lastOrNull { it.isImage }
        lines.forEach {
            val text = when {
                it.text.isNotBlank() -> it.text
                it.isImage -> photoLabel
                it.isAudio -> voiceLabel
                it.isContact -> contactLabel
                else -> it.text
            }
            val message = NotificationCompat.MessagingStyle.Message(
                text, it.timestamp, if (it.fromMe) me else person
            )
            if (!privacyMode && it === newestImage && it.imageUri != null) {
                NotificationImage.prepare(context, it.imageUri)?.let { uri ->
                    message.setData(NotificationImage.MIME, uri)
                }
            }
            style.addMessage(message)
        }
        return style
    }

    /**
     * (Re)creates the per-category channels. Distinct channels are what put
     * sound/vibration/importance knobs in system settings per category; the app
     * can only set their defaults, and the user owns them afterwards.
     *
     * Safe to call on every post and reflects live setting changes (the sound
     * must be set EXPLICITLY, or an update leaves a legacy custom tone in
     * place). The single pre-category channels are deleted so the list does not
     * double up.
     */
    fun ensureChannels(context: Context, recoverDemoted: Boolean = true) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val settings = app.repository.settings
        val soundOn = settings.receiveSoundEnabled
        NotificationCategory.entries.forEach { category ->
            val id = NotificationChannels.forCategory(category, soundOn)
            // Only a post rebuilds a channel the user quieted: at launch the
            // absent channel is created and an existing one is left as it is.
            if (recoverDemoted) recoverDemotedChannel(nm, id)
            nm.getNotificationChannel(id)?.let { existing ->
                if (isSymbolicSound(existing.sound)) {
                    replaceAliasedSound(nm, existing, channelSoundUri(context, soundOn))
                }
            }
            nm.createNotificationChannel(
                NotificationChannel(
                    id,
                    context.getString(NotificationChannels.titleRes(category)),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.notification_channel_desc)
                    setSound(
                        channelSoundUri(context, soundOn),
                        android.app.Notification.AUDIO_ATTRIBUTES_DEFAULT
                    )
                }
            )
            // The per-tone ids the old picker minted are deleted here. The id no
            // longer moves with a tone, so nothing else ever deletes a channel.
            NotificationChannels.categoryVariants(category)
                .filter { it != id }
                .forEach { nm.deleteNotificationChannel(it) }
        }
        NotificationChannels.LEGACY_VARIANTS.forEach { nm.deleteNotificationChannel(it) }
        ensureDownloadChannels(context)
    }

    /**
     * Creates the two download channels (#613) with the message categories, so
     * Android's notification settings offers the switch before the first notice
     * is ever posted — a download that has not happened yet is exactly when the
     * user cannot silence it.
     *
     * They stay separate channels because silencing "still fetching" is not the
     * same request as silencing "this one failed": the spinner is what #613
     * reported, while the failure notice is the part they asked for.
     */
    internal fun ensureDownloadChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        listOf(
            NotificationChannels.MMS_DOWNLOAD to NotificationManager.IMPORTANCE_LOW,
            NotificationChannels.MMS_DOWNLOAD_FAILED to NotificationManager.IMPORTANCE_DEFAULT,
        ).forEach { (id, importance) ->
            val failed = id == NotificationChannels.MMS_DOWNLOAD_FAILED
            nm.createNotificationChannel(
                NotificationChannel(
                    id,
                    context.getString(NotificationChannels.downloadTitleRes(failed)),
                    importance
                ).apply {
                    description = context.getString(NotificationChannels.downloadDescRes(failed))
                    setShowBadge(false)
                }
            )
        }
    }

    /**
     * Creates or refreshes a conversation's channel (#339) and returns its id.
     * Every conversation can own one, titled after the chat, because a per-chat
     * row in system settings is the only way Android offers per-chat sound,
     * vibration and importance.
     *
     * Created only when the user opts in for that chat; the id is stable, and an
     * existing channel is never re-created with a new tone — the system owns the
     * sound from the moment it exists, and moving to a fresh id would discard
     * everything the user has tuned on the old one.
     */
    internal fun ensureConversationChannel(
        context: Context,
        target: ConversationChannelTarget,
        soundOn: Boolean
    ): String {
        val id = NotificationChannels.forConversation(target.conversationId)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return id
        val label = channelLabel(target)
        val description = context.getString(R.string.notification_channel_convo_desc)
        val existing = nm.getNotificationChannel(id)
        if (existing != null && isSymbolicSound(existing.sound)) {
            replaceAliasedSound(nm, existing, channelSoundUri(context, soundOn))
        }
        // Already right: one binder read, no write, so the rename refresh stays
        // cheap however many chats have a channel.
        if (existing != null && existing.name == label && existing.description == description) return id
        if (existing == null) {
            // The per-tone ids this chat may still carry are the scheme that let
            // the app and Android disagree; they are never reused.
            NotificationChannels.legacyConversationVariants(target.conversationId)
                .forEach { nm.deleteNotificationChannel(it) }
        }
        nm.createNotificationChannel(
            NotificationChannel(id, label, NotificationManager.IMPORTANCE_HIGH).apply {
                this.description = description
                // Seeded once. It is the user's afterwards, and the upsert must
                // not overwrite it.
                if (existing == null) {
                    setSound(
                        channelSoundUri(context, soundOn),
                        android.app.Notification.AUDIO_ATTRIBUTES_DEFAULT
                    )
                }
            }
        )
        return id
    }

    /** The row Android shows in system settings for a conversation. */
    internal fun channelLabel(target: ConversationChannelTarget): String =
        com.anindra.messages.ui.ContactDetails.listLabel(
            target.groupTitle, target.name, target.address, target.display
        )

    /**
     * The category a conversation belongs to. One decision shared by the poster
     * and both channel syncs, so a chat cannot inherit two different tones.
     */
    internal fun categoryFor(target: ConversationChannelTarget): NotificationCategory =
        NotificationCategory.resolve(
            isGroup = target.recipients > 1,
            knownContact = com.anindra.messages.ui.ContactDetails.isKnown(
                target.name, target.address
            ),
            replyable = com.anindra.messages.data.AddressIdentity.isReplyable(target.address)
        )

    /** Deletes a conversation's channel, current and legacy ids alike. */
    fun deleteConversationChannels(context: Context, conversationId: Long) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        NotificationChannels.conversationVariants(conversationId)
            .forEach { nm.deleteNotificationChannel(it) }
    }

    /** Drops the channels of conversations that no longer exist. */
    fun pruneConversationChannels(context: Context) {
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val live = app.repository.liveConversationIdsBlocking()
        context.getSystemService(NotificationManager::class.java)
            ?.notificationChannels
            ?.mapNotNull { NotificationChannels.conversationIdOf(it.id) }
            ?.distinct()
            ?.filter { it !in live }
            ?.forEach { deleteConversationChannels(context, it) }
    }

    /**
     * Refreshes the chats that already own a channel and drops the channels of
     * conversations that are gone. No channel is created here: a chat gets one
     * only when the user asks for it, so a long history cannot dump hundreds of
     * rows into system settings (#339 follow-up).
     *
     * The ids the previous scheme minted per tone are deleted outright. They
     * were never opt-in — that build created one for every recent chat — and
     * their tone lived in the id, so there is nothing worth carrying over.
     */
    fun syncNotificationChannels(context: Context) {
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val repo = app.repository
        val soundOn = repo.settings.receiveSoundEnabled
        context.getSystemService(NotificationManager::class.java)
            ?.notificationChannels
            ?.map { it.id }
            ?.filter { NotificationChannels.conversationIdOf(it) != null }
            ?.forEach { channelId ->
                val conversationId = NotificationChannels.conversationIdOf(channelId)!!
                if (NotificationChannels.isLegacyConversationChannel(channelId)) {
                    deleteConversationChannels(context, conversationId)
                    return@forEach
                }
                val target = repo.conversationChannelTargetBlocking(conversationId)
                if (target == null) deleteConversationChannels(context, conversationId)
                // The channel exists, so the tone is already the user's; only a
                // rename is repaired here.
                else ensureConversationChannel(context, target, soundOn)
            }
    }

    /** Runs [syncNotificationChannels] off the main thread, for launch and settings rows. */
    fun reconcileAsync(context: Context) {
        val app = context.applicationContext
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
        ).launch { syncNotificationChannels(app) }
    }

    /**
     * createNotificationChannel() upserts, and an upsert cannot raise importance
     * once the user has touched the channel — so a demotion is permanent. The
     * only recovery is delete-then-recreate. IMPORTANCE_DEFAULT is left alone:
     * a user who deliberately quieted the app keeps their choice, and only a
     * channel that has fallen below it (the broken state) is rebuilt.
     */
    private fun recoverDemotedChannel(nm: NotificationManager, id: String) {
        val existing = nm.getNotificationChannel(id) ?: return
        if (existing.importance >= NotificationManager.IMPORTANCE_DEFAULT) return
        nm.deleteNotificationChannel(id)
    }

    /** Whether the user has allowed bubbles for the app, read from the platform. */
    internal fun bubblesAllowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areBubblesAllowed() == true

    /** Channel ids whose live settings allow bubbles, for Diagnostics. */
    internal fun bubbleChannels(context: Context): List<String> =
        context.getSystemService(NotificationManager::class.java)
            ?.notificationChannels
            ?.filter { it.canBubble() }
            ?.map { it.id }
            ?.sorted()
            .orEmpty()

    /** Live importance of a specific channel, or IMPORTANCE_NONE when absent. */
    internal fun channelImportanceFor(context: Context, channelId: String): Int =
        context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(channelId)
            ?.importance
            ?: NotificationManager.IMPORTANCE_NONE

    /** The direct channel's importance, the representative for wake eligibility. */
    internal fun channelImportance(context: Context): Int {
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val settings = app.repository.settings
        val id = NotificationChannels.forCategory(
            NotificationCategory.DIRECT, settings.receiveSoundEnabled
        )
        return channelImportanceFor(context, id)
    }

    /** Every channel this app has created, id to importance, for Diagnostics. */
    internal fun createdChannels(context: Context): List<Pair<String, Int>> =
        context.getSystemService(NotificationManager::class.java)
            ?.notificationChannels
            ?.map { it.id to it.importance }
            ?.sortedBy { it.first }
            .orEmpty()

    internal fun canPost(context: Context): Boolean {
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        if (!app.repository.settings.notificationsEnabled) return false
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return false
        return true
    }

    fun show(
        context: Context,
        from: String,
        body: String,
        imageUri: String? = null,
        silentRepost: Boolean = false,
        audio: Boolean = false,
        contact: Boolean = false,
        /**
         * The chat the import filed this message under (#448). A group has no
         * single address, so looking it up by [from] would post the group on the
         * sender's private channel and title it with the sender's name.
         */
        conversationId: Long = 0
    ) {
        // Skip notification if user is already reading this conversation
        if (NotificationPolicy.skipForOpenThread(
                ForegroundTracker.isAppInForeground,
                ForegroundTracker.isConversationOpen(from)
            )
        ) return

        // create the channels before any early-return: notify() with an unknown
        // channel id is a silent no-op, so the first-ever post must have it ready
        ensureChannels(context)
        if (!canPost(context)) return

        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val convoId = conversationId.takeIf { it > 0 }
            ?: app.repository.conversationIdForAddress(from)

        val replyable = com.anindra.messages.data.AddressIdentity.isReplyable(from)
        val contactName = app.repository.contactNameFor(from)
        val settings = app.repository.settings
        val channelId = messageChannelFor(app, context, convoId, from)
        // Turning a chat's channel off in Android is that chat's mute. The
        // platform drops the post itself, but the wake is ours to decide, so a
        // muted chat must not light the screen up either.
        val channelMuted =
            channelImportanceFor(context, channelId) == NotificationManager.IMPORTANCE_NONE

        // stable per-conversation id: hashCode collisions between different
        // senders would otherwise overwrite each other's PendingIntents and
        // dismiss the wrong notification on quick-reply
        val notifId = (convoId ?: from.hashCode().toLong()).toInt()
        val reqCode = notifId and 0x7FFFFFFF

        val privacyMode = app.repository.settings.privacyModeEnabled

        val tapIntent = Intent(context, MainActivity::class.java)
        tapIntent.putExtra("open_conversation_address", from)
        tapIntent.setPackage(context.packageName)
        tapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(
            context, reqCode,
            tapIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        // The reply action must be backed by a MUTABLE PendingIntent (RemoteInput
        // is silently dropped otherwise on Android 15+), so the wrapped Intent
        // carries an explicit component + package. It is built with plain
        // statements in this method (no helper, no apply-block) and the notify()
        // sink is inlined below, so CodeQL's intra-procedural explicit-intent
        // sanitizer can see the whole flow.
        val replyData = Intent(context, QuickReplyReceiver::class.java)
        replyData.action = QuickReplyReceiver.ACTION_REPLY
        replyData.setPackage(context.packageName)
        replyData.putExtra(QuickReplyReceiver.EXTRA_ADDRESS, from)
        replyData.putExtra(QuickReplyReceiver.EXTRA_FROM, from)
        replyData.putExtra(QuickReplyReceiver.EXTRA_NOTIF_ID, notifId)
        val replyIntent = PendingIntent.getBroadcast(
            context, reqCode,
            replyData,
            PendingIntent.FLAG_MUTABLE
        )

        // The action labels are resolved from the app's own resources so they
        // follow the language picked in the app, not the system one (#452).
        val replyLabel = context.getString(R.string.notif_action_reply)
        // One-tap choices on the inline reply (#483): the same heuristic the
        // composer uses, reading the message this card is about.
        val replyChoices =
            if (!app.repository.settings.suggestedRepliesEnabled) emptyArray()
            else com.anindra.messages.data.SuggestedReplies.forMessage(body)
                .map { context.getString(it.label) }
                .toTypedArray()
        val remoteInput = RemoteInput.Builder("quick_reply")
            .setLabel(replyLabel)
            .setChoices(replyChoices)
            .build()

        // Alphanumeric sender IDs cannot receive replies, so no reply action.
        val replyAction = if (replyable) {
            NotificationCompat.Action.Builder(
                R.drawable.ic_reply, replyLabel, replyIntent
            ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .addRemoteInput(remoteInput).build()
        } else {
            null
        }

        val markReadData = Intent(context, MarkReadReceiver::class.java)
        markReadData.action = MarkReadReceiver.ACTION_MARK_READ
        markReadData.setPackage(context.packageName)
        markReadData.putExtra(MarkReadReceiver.EXTRA_ADDRESS, from)
        markReadData.putExtra(MarkReadReceiver.EXTRA_NOTIF_ID, notifId)
        val markReadIntent = PendingIntent.getBroadcast(
            context, reqCode + 1000,
            markReadData,
            PendingIntent.FLAG_IMMUTABLE
        )
        val markReadAction = NotificationCompat.Action.Builder(
            0, context.getString(R.string.notif_action_mark_read), markReadIntent
        ).build()

        val deleteData = Intent(context, DeleteMessageReceiver::class.java)
        deleteData.action = DeleteMessageReceiver.ACTION_DELETE
        deleteData.setPackage(context.packageName)
        deleteData.putExtra(DeleteMessageReceiver.EXTRA_ADDRESS, from)
        deleteData.putExtra(DeleteMessageReceiver.EXTRA_NOTIF_ID, notifId)
        val deleteIntent = PendingIntent.getBroadcast(
            context, reqCode + 2000,
            deleteData,
            PendingIntent.FLAG_IMMUTABLE
        )
        val deleteAction = NotificationCompat.Action.Builder(
            0, context.getString(R.string.notif_action_delete), deleteIntent
        ).build()

        val senderName = app.repository.contactNameFor(from) ?: from
        // The person's own picture in the panel and in the bubble (#354
        // follow-up); privacy mode keeps the identity out of the shade's
        // large-icon slot as well.
        val avatar = if (privacyMode) null else ConversationAvatar.forAddress(context, from)
        val title = if (privacyMode) context.getString(R.string.notif_title_private) else senderName
        val text = when {
            privacyMode -> context.getString(R.string.notif_body_private)
            // A picture- or voice-only MMS has no text; an empty text is what
            // made the whole notification blank.
            body.isBlank() && imageUri != null -> context.getString(R.string.notif_photo)
            body.isBlank() && audio -> context.getString(R.string.notif_voice)
            app.repository.settings.hideLinks -> hideUrls(body)
            else -> body
        }

        // A conversation bubble needs a published long-lived shortcut; when one
        // cannot be published (shortcut updates are rate limited) the same
        // notification still posts, just without a bubble.
        val bubbleConversationId = convoId?.takeIf {
            // The platform's own bubbles page is the app-wide switch; this is
            // the per-conversation one, set from the chat's details screen.
            app.repository.settings.bubblesFor(it) &&
                NotificationBubble.shouldAttach(it, replyable)
        }
        val bubbleReady = bubbleConversationId != null &&
            NotificationBubble.ensureShortcut(context, bubbleConversationId, from, senderName)

        // The channel carries the selected tone; the platform plays the channel
        // sound. The per-notification sound is kept in sync so status dumps and
        // any channel-less fallback agree. Note: never setSilent(true) here —
        // it groups the notification under "silent", which suppresses the
        // heads-up popup; the receive-sound-off case is handled by the channel
        // playing the bundled silent clip instead. The boot re-post is the one
        // exception: hours can have passed since the message arrived, so it
        // must re-appear without alerting (the badge still reads the number).
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(title)
            .setContentText(text)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setSilent(silentRepost)
            // Launchers that render a count read this field, and aggregate it
            // across the app's live notifications.
            .setNumber(BadgePolicy.badgeCount(app.repository.unreadCountFor(convoId)))
            .setContentIntent(tap)
            .setStyle(
                groupedStyle(
                    context, app, convoId, senderName, text, imageUri, privacyMode,
                    senderIcon = avatar?.icon, audio = audio, contact = contact
                )
            )
        avatar?.let { builder.setLargeIcon(it.bitmap) }
        if (bubbleConversationId != null && bubbleReady) {
            try {
                builder.setShortcutId(NotificationBubble.shortcutId(bubbleConversationId))
                builder.addPerson(
                    Person.Builder().setName(senderName).setKey(from).setImportant(true)
                        .setIcon(avatar?.icon)
                        .build()
                )
                builder.setBubbleMetadata(
                    NotificationBubble.metadata(context, from, bubbleConversationId, reqCode + 4000)
                )
            } catch (e: Exception) {
                android.util.Log.w("NotificationBubble", "attach conversation $bubbleConversationId: $e")
            }
        }
        if (convoId != null) {
            // Swiping the notification away is the user saying they are done
            // with it; the boot/update re-post must not bring it back.
            val dismiss = Intent(context, NotificationDismissReceiver::class.java)
                .setPackage(context.packageName)
                .putExtra(NotificationDismissReceiver.EXTRA_CONVERSATION_ID, convoId)
            builder.setDeleteIntent(
                PendingIntent.getBroadcast(
                    context,
                    reqCode + 3000,
                    dismiss,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }

        // A heads-up popup is a peek: on a locked screen the panel stays asleep.
        // Only a full-screen intent is treated as a user-initiated wake, so this
        // is what turns the screen on. Privacy mode suppresses it because the
        // trampoline would otherwise surface content over the keyguard. A boot
        // re-post wakes nobody — the message is old news by then.
        if (!silentRepost && !channelMuted && shouldWake(app.repository.settings, keyguardLocked(context))) {
            builder.setFullScreenIntent(fullScreenIntent(context, reqCode), true)
        }

        // A one-time code in the text is marked the way Android 16's SMS OTP
        // protection expects: sensitive, so notification listeners cannot read
        // it, with a public version whose digits are redacted rather than the
        // whole notification hidden. The app still shows the code.
        if (OtpNotificationPolicy.carriesCode(text)) {
            // NotificationCompat has no setSensitive(); VISIBILITY_PRIVATE plus a
            // redacted public version is the equivalent: the lock screen and any
            // listener get the public one, the app and its bubbles get the code.
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            builder.setPublicVersion(
                NotificationCompat.Builder(context, channelId)
                    .setSmallIcon(R.drawable.ic_stat_message)
                    .setContentTitle(title)
                    .setContentText(OtpNotificationPolicy.redact(text))
                    .setAutoCancel(true)
                    .build()
            )
            android.util.Log.d("OtpNotification", "sensitive=true conversation=$convoId")
        }

        val actionSettings = app.repository.settings
        if (actionSettings.notifActionReply && replyAction != null) builder.addAction(replyAction)
        if (actionSettings.notifActionMarkRead) builder.addAction(markReadAction)
        if (actionSettings.notifActionDelete) builder.addAction(deleteAction)
        try {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        } catch (_: SecurityException) {
        }
    }

    /** Re-materialise the notifications unread conversations should have.
     *
     *  The launcher badge is the sum of the numbers on the app's live
     *  notifications, so a conversation with unread messages and no card does
     *  not count: a boot or an update wipes the shade (#345), and a restore
     *  brings back threads that never had a card here at all. [onlyMissing] is
     *  the app-start pass, which posts only what the shade lost. [show]'s own
     *  guards still decide: blocked senders and POST_NOTIFICATIONS opt out, and
     *  a chat whose channel the user turned off in Android is dropped by the
     *  platform at notify(). */
    fun repostUnread(context: Context, onlyMissing: Boolean = false) {
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val settings = app.repository.settings
        if (!canPost(context)) return
        // Cards that are already live need no repost on the app-start pass; the
        // boot/update call has none, so it posts every one of them.
        val live = NotificationManagerCompat.from(context).activeNotifications
            .mapTo(HashSet()) { it.id }
        for (row in app.repository.unreadForRepostBlocking()) {
            if (!BadgePolicy.shouldRepost(
                    unread = row.unread,
                    liveNotification = row.conversationId.toInt() in live,
                    clearedUpTo = settings.notifClearedUpTo(row.conversationId),
                    newest = row.newest,
                    onlyMissing = onlyMissing
                )
            ) continue
            show(
                context, row.address, row.snippet, silentRepost = true,
                conversationId = row.conversationId
            )
        }
    }

    /**
     * A contact edit — a new picture or a new name — has to reach the things
     * the app already drew: the avatar cache holds a built icon for ten
     * minutes, a published bubble shortcut keeps the icon it was first
     * published with, and the shade's notification keeps the large icon it was
     * posted with. Redrawing all three is what makes a bubble follow the
     * contact instead of showing the previous image (#441).
     */
    fun refreshContactAvatars(context: Context) {
        ConversationAvatar.invalidate()
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val ids = NotificationBubble.publishedShortcutIds(context)
            .mapNotNull { it.removePrefix("conversation_").toLongOrNull() }
        Thread({
            for (id in ids) {
                val address = app.repository.addressForConversationBlocking(id) ?: continue
                val name = app.repository.contactNameFor(address) ?: address
                NotificationBubble.ensureShortcut(context, id, address, name)
            }
            // Silent: the pictures change, the messages they announce do not.
            repostUnread(context)
        }, "contact-avatar-refresh").start()
    }

    /**
     * Whether an incoming message should carry a full-screen intent and wake
     * the device. Pure so it can be unit-tested without a device.
     */
    internal fun shouldWake(
        keyguardLocked: Boolean,
        notificationsEnabled: Boolean,
        receiveSoundEnabled: Boolean
    ): Boolean =
        keyguardLocked && notificationsEnabled && receiveSoundEnabled

    /** Same policy, reading the three inputs off the settings store. */
    internal fun shouldWake(settings: SettingsStore, keyguardLocked: Boolean): Boolean =
        shouldWake(
            keyguardLocked = keyguardLocked,
            notificationsEnabled = settings.notificationsEnabled,
            receiveSoundEnabled = settings.receiveSoundEnabled
        )

    private fun keyguardLocked(context: Context): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java)
            ?.isKeyguardLocked == true

    /**
     * Target for the full-screen intent. A dedicated trampoline rather than
     * MainActivity: the platform FSI policy requires the activity not be the
     * app's primary launch target, and a real lock screen takeover is not the
     * same as cold-launching the app.
     */
    private fun fullScreenIntent(context: Context, reqCode: Int): PendingIntent {
        val data = Intent(context, FullScreenSmsActivity::class.java)
        data.action = FullScreenSmsActivity.ACTION_SHOW
        data.setPackage(context.packageName)
        return PendingIntent.getActivity(context, reqCode + 3000, data, PendingIntent.FLAG_IMMUTABLE)
    }

    /** Posted when an outgoing SMS/MMS fails to hand off to the radio. */
    fun showSendFailed(context: Context, to: String) {
        ensureChannels(context)
        if (!canPost(context)) return

        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        val convoId = app.repository.conversationIdForAddress(to)
        val settings = app.repository.settings
        // A failure follows the same rule as the chat's messages: its own
        // channel when the user enabled one, else the category channel.
        val target = convoId?.let { app.repository.conversationChannelTargetBlocking(it) }
        val category = target?.let { categoryFor(it) }
            ?: NotificationCategory.resolve(
                isGroup = false,
                knownContact = app.repository.contactNameFor(to) != null,
                replyable = com.anindra.messages.data.AddressIdentity.isReplyable(to)
            )
        val channelId = channelIdFor(
            category,
            settings.receiveSoundEnabled,
            convoId,
            convoId != null && conversationChannelExists(context, convoId)
        )
        val failId = (convoId ?: to.hashCode().toLong()).toInt()

        // "failed" tag decouples failure notifications from incoming-message ids
        val tapIntent = Intent(context, MainActivity::class.java)
        tapIntent.putExtra("open_conversation_address", to)
        tapIntent.setPackage(context.packageName)
        tapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        tapIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(
            context, failId and 0x7FFFFFFF,
            tapIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val privacyMode = app.repository.settings.privacyModeEnabled
        val failText = if (privacyMode) context.getString(R.string.notif_send_fail_private)
            else String.format(context.getString(R.string.notif_send_fail), to)

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(context.getString(R.string.notif_not_delivered))
            .setContentText(failText)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()

        try {
            NotificationManagerCompat.from(context).notify("failed", failId, notif)
        } catch (_: SecurityException) {
        }
    }

    /**
     * Drops every notification the app is showing. "Mark all as read" needs
     * this: the messages it just read still had live notifications, so the
     * shade kept claiming unread messages that no longer existed.
     */
    fun cancelAll(context: Context) {
        val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        // Cancelling a notification collapses its bubble. A live bubble is a
        // conversation the user has open in front of them, so "mark all as read"
        // must read everything else and leave that one alone — the same rule
        // clearConversationNotification applies to a single thread.
        nm.activeNotifications.forEach { posted ->
            if (BubbleHost.holds(posted.id.toLong())) return@forEach
            nm.cancel(posted.tag, posted.id)
        }
    }

    fun clearConversationNotification(
        context: Context,
        conversationId: Long?,
        address: String? = null
    ) {
        // Cancelling a notification cancels its bubble, and reading the thread
        // is exactly what opens a bubble. A live bubble host owns the
        // notification and dismisses it when the bubble closes.
        if (BubbleHost.holds(conversationId)) return
        val ids = BadgePolicy.idsToDismiss(conversationId, address?.hashCode()) ?: return
        val nm = NotificationManagerCompat.from(context)
        nm.cancel(ids.first)
        nm.cancel("failed", ids.second)
    }

    /**
     * Opening a thread full-screen must retire its floating bubble (#354):
     * the live bubble still floats over the chat screen it now duplicates.
     * Cancelling the notification is what collapses the bubble. Without a
     * live bubble this is a no-op — [clearConversationNotification] covers
     * the ordinary dismissal.
     */
    fun retireBubbleForFullChat(context: Context, conversationId: Long?) {
        if (conversationId == null) return
        if (!BubbleHost.holds(conversationId)) return
        BubbleHost.leave(conversationId)
        val ids = BadgePolicy.idsToDismiss(conversationId, null) ?: return
        val nm = NotificationManagerCompat.from(context)
        nm.cancel(ids.first)
        nm.cancel("failed", ids.second)
    }

    /** A sender moving to Spam & blocked must drop out of the launcher badge:
     *  the badge sums the numbers of the app's live notifications, and this
     *  sender's notification keeps its unread number until it is cancelled —
     *  the messages it covered stay unread in the blocked folder, and the
     *  ones that follow a block are never posted to replace it (#345). A
     *  notification a live bubble host owns is left alone, like above. */
    fun clearBlockedConversationNotifications(
        context: Context,
        conversationIds: List<Long>,
        address: String
    ) {
        // One of the entries can be the address-hash id show() posts when the
        // sender had no conversation row; a held bubble is always identified
        // by its conversation id.
        val held = conversationIds.filter { BubbleHost.holds(it) }.map { it.toInt() }.toSet()
        val nm = NotificationManagerCompat.from(context)
        for (id in BadgePolicy.idsToDismissOnBlock(conversationIds, address)) {
            if (id in held) continue
            nm.cancel(id)
            nm.cancel("failed", id)
        }
    }

    fun playSentSound(context: Context, source: String = "sms") = playSound(context, source)

    private fun playSound(context: Context, source: String) {
        val app = context.applicationContext as com.anindra.messages.MessagesApplication
        if (!app.repository.settings.sendSoundEnabled) return
        Log.i("SentSound", "played source=$source")
        try {
            val uri = Uri.parse("android.resource://${context.packageName}/${R.raw.notification_sound}")
            val mp = android.media.MediaPlayer()
            mp.setDataSource(context, uri)
            mp.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setOnCompletionListener { it.release() }
            mp.prepareAsync()
            mp.setOnPreparedListener { it.start() }
        } catch (_: Exception) {
        }
    }
}

object SmsSender {

    internal fun manager(context: Context, subscriptionId: Int): android.telephony.SmsManager {
        val sm = context.getSystemService(android.telephony.SmsManager::class.java)
        if (subscriptionId == -1) return sm
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            sm.createForSubscriptionId(subscriptionId)
        } else {
            legacyManagerForSubscription(subscriptionId)
        }
    }

    // getSmsManagerForSubscriptionId is the only per-SIM API on 29-30 and is
    // deprecated on S+; reflect to avoid compiling against the deprecated call.
    private fun legacyManagerForSubscription(subscriptionId: Int): android.telephony.SmsManager =
        android.telephony.SmsManager::class.java
            .getMethod("getSmsManagerForSubscriptionId", Int::class.javaPrimitiveType)
            .invoke(null, subscriptionId) as android.telephony.SmsManager

    /**
     * Sends via the framework with sent/delivery callbacks; SmsStatusReceiver
     * receives them and flips the stored row to sent/failed/delivered.
     */
    fun send(
        context: Context,
        messageId: Long,
        address: String,
        body: String,
        subscriptionId: Int = -1,
        wantDeliveryReport: Boolean = false
    ): Boolean = try {
        val sm = manager(context, subscriptionId)
        val sent = PendingIntent.getBroadcast(
            context, (messageId % Int.MAX_VALUE).toInt(),
            Intent(SmsStatusReceiver.ACTION_SMS_SENT)
                .setPackage(context.packageName)
                .setComponent(android.content.ComponentName(context, SmsStatusReceiver::class.java))
                .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId),
            PendingIntent.FLAG_IMMUTABLE
        )
        val delivered = if (wantDeliveryReport) PendingIntent.getBroadcast(
            context, (messageId % Int.MAX_VALUE).toInt(),
            Intent(SmsStatusReceiver.ACTION_SMS_DELIVERED)
                .setPackage(context.packageName)
                .setComponent(android.content.ComponentName(context, SmsStatusReceiver::class.java))
                .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId),
            PendingIntent.FLAG_IMMUTABLE
        ) else null

        val parts = sm.divideMessage(body)
        val dest = normalizeAddress(address)
        if (parts.size <= 1) {
            sm.sendTextMessage(dest, null, body, sent, delivered)
        } else {
            sm.sendMultipartTextMessage(
                dest, null, parts,
                ArrayList(listOf(sent)),
                delivered?.let { ArrayList(listOf(it)) }
            )
        }
        true
    } catch (_: Exception) {
        false
    }

    /**
     * A one-off SMS with no stored row and no status callback, for the reaction
     * fallback (issue #188): the recipient should see a plain text, but the
     * sending side must not show it as a message in its own chat.
     */
    fun sendRaw(
        context: Context,
        address: String,
        body: String,
        subscriptionId: Int = -1
    ): Boolean = try {
        val sm = manager(context, subscriptionId)
        val dest = normalizeAddress(address)
        val parts = sm.divideMessage(body)
        if (parts.size <= 1) {
            sm.sendTextMessage(dest, null, body, null, null)
        } else {
            sm.sendMultipartTextMessage(dest, null, parts, null, null)
        }
        true
    } catch (_: Exception) {
        false
    }

    /** Strips formatting from a stored phone address; keeps digits and a
     *  leading '+'. Non-numeric (alphanumeric sender ID) addresses are returned
     *  trimmed rather than reduced to their digits (issue #207). */
    private fun normalizeAddress(address: String): String {
        val digits = address.filter { it.isDigit() }
        if (digits.isEmpty() || address.any { it.isLetter() }) return address.trim()
        return if (address.trimStart().startsWith("+")) "+$digits" else digits
    }

    /**
     * Whether the carrier profile allows one MMS addressed to several people.
     *
     * A group text has to leave as a single MMS or the recipients never see a
     * group (#448). A profile that forbids it — or a platform that cannot say —
     * means falling back to one SMS per person, which is what the app did for
     * every group before this existed.
     */
    fun groupMmsEnabled(context: Context, subscriptionId: Int): Boolean = runCatching {
        MmsFacade.profiles(context).of(subscriptionId).groupMmsEnabled()
    }.getOrDefault(false)

    /**
     * Sends attachments as one MMS through the `:mms` stack (see [MmsSender]).
     *
     * The stack fits every attachment to the carrier, builds one PDU, writes the
     * outbox row and hands it over; SmsStatusReceiver settles the app rows when
     * the platform reports the result. [messageIds] and [media] are in the same
     * order — the ith row is the ith attachment.
     */
    fun sendMms(
        context: Context,
        messageIds: List<Long>,
        addresses: List<String>,
        media: List<Uri>,
        subscriptionId: Int = -1,
        caption: String = "",
        mimeTypes: List<String?> = emptyList()
    ): Boolean {
        val mimes = media.mapIndexed { index, uri ->
            com.anindra.messages.data.MmsSupport.canonicalMime(
                mimeTypes.getOrNull(index)
                    ?: com.anindra.messages.data.MmsSupport.defaultAttachmentMime(
                        context.contentResolver.getType(uri), uri.toString()
                    )
            )
        }
        return MmsSender.send(
            context, messageIds, addresses, media, mimes, caption, subscriptionId
        )
    }

}
