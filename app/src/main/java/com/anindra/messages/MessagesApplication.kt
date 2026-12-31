package com.anindra.messages

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.content.Intent
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.anindra.messages.data.BackupHealth
import com.anindra.messages.data.LockSession
import com.anindra.messages.data.PhoneNumberUtils
import com.anindra.messages.data.PeriodicBackupScheduler
import com.anindra.messages.data.Repository
import com.anindra.messages.data.RetentionPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath

class MessagesApplication : Application(), SingletonImageLoader.Factory {
    lateinit var repository: Repository
        private set

    /**
     * One image loader for the whole app, with a disk cache and the
     * provider-backed fetchers in [com.anindra.messages.data.MessageImageFetcher].
     * Coil's default loader caches only network responses on disk, so contact
     * photos and `content://mms/part/<id>` were re-read from their providers on
     * every cold start and every memory-cache eviction.
     */
    override fun newImageLoader(context: android.content.Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(com.anindra.messages.data.MessageImageFetcher)
                // Animate GIFs (and animated WebP/HEIF) natively on API 28+;
                // minSdk is 29, so AnimatedImageDecoder is always available.
                add(coil3.gif.AnimatedImageDecoder.Factory())
            }
            .eventListener(object : coil3.EventListener() {
                override fun onSuccess(
                    request: coil3.request.ImageRequest,
                    result: coil3.request.SuccessResult
                ) {
                    var drawable = (result.image as? coil3.DrawableImage)?.drawable
                    while (drawable != null) {
                        if (drawable is android.graphics.drawable.AnimatedImageDrawable) {
                            android.util.Log.d("GifSupport", "animated=true")
                            break
                        }
                        drawable = when (drawable) {
                            is coil3.size.ScaleDrawable -> drawable.child
                            is android.graphics.drawable.DrawableWrapper -> drawable.drawable
                            else -> null
                        }
                    }
                }
            })
            .memoryCache {
                MemoryCache.Builder().maxSizePercent(context, 0.25).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(java.io.File(context.cacheDir, "image_cache").toOkioPath())
                    .maxSizePercent(0.02)
                    .build()
            }
            .build()

    /** Whether this build can open the database on the phone. */
    var database: com.anindra.messages.data.DatabaseCompatibility.State =
        com.anindra.messages.data.DatabaseCompatibility.State(0, 0)
        private set

    override fun onCreate() {
        super.onCreate()
        com.anindra.messages.crash.CrashReporter.install(this)
        PhoneNumberUtils.init(this)
        // Nothing may touch the database before this: a database written by a
        // newer build throws "Can't downgrade" from this very worker, which took
        // the whole process down before any screen could explain it. The
        // activity shows the explanation instead (IncompatibleDatabaseScreen).
        database = com.anindra.messages.data.DatabaseCompatibility.check(this)
        if (database.tooNew) {
            // A database written by a newer build cannot be downgraded: opening
            // it throws and takes the process down before any screen exists.
            // Park it beside the live file and start this build on a fresh one,
            // so the app opens and can say what happened.
            com.anindra.messages.data.DatabaseCompatibility.setAside(this, database)
            database = com.anindra.messages.data.DatabaseCompatibility.State(
                0,
                com.anindra.messages.data.DB_VERSION
            )
        }
        repository = Repository(this)
        // Widgets render outside the app, so nothing there subscribes to the
        // repository's flows: a change has to be pushed at them.
        repository.onChanged = {
            com.anindra.messages.widget.WidgetRefresh.request(this)
            com.anindra.messages.sms.AppShortcuts.request(this)
        }
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            repository.settings.revision.collect {
                com.anindra.messages.widget.WidgetRefresh.request(this@MessagesApplication)
            }
        }
        // An unlocked app-lock session ends with the screen (#354 follow-up):
        // the phone is out of the owner's hands again, which is the same moment
        // the device lock re-arms.
        registerReceiver(
            object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                    if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                        LockSession.clear()
                        com.anindra.messages.data.ArchiveLockSession.clear()
                        android.util.Log.d("LockSession", "unlocked=false reason=screen_off")
                    }
                }
            },
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)
        )
        // Repair a restore that died mid-swap before anything opens the database.
        // Synchronous and before the first Activity, so the recovery cannot race
        // a reader that is about to open (and recreate) the live file.
        repository.recoverInterruptedImport()
        repository.warmConversationCache()
        // Start the avatar pass while the launch splash is still up, so the
        // inbox opens with its contact photos instead of filling them in later.
        repository.prefetchContactPhotos()
        com.anindra.messages.sms.AppShortcuts.request(this)
        val startupSettings = repository.settings
        PeriodicBackupScheduler.apply(
            this,
            startupSettings.periodicBackupEnabled,
            startupSettings.periodicBackupInterval
        )
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            repository.migrateParticipants()
            val s = repository.settings
            if (BackupHealth.isRetryDue(s.periodicBackupEnabled, s.lastBackupAt, s.lastBackupOk)) {
                PeriodicBackupScheduler.enqueueRetry(this@MessagesApplication)
            }
            repository.purgeRetainedSuspend(
                buckets = RetentionPolicy.activeBuckets(
                    enabled = s.retentionEnabled,
                    trash = s.retentionTrash,
                    keywordMessages = s.retentionKeywordMessages,
                    blockedSenders = s.retentionBlockedSenders
                ),
                trashDays = s.retentionTrashDays,
                spamDays = s.retentionSpamDays
            )
            // skip until SMS access is granted; MainActivity re-imports then
            val syncing =
                checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
            if (syncing) {
                repository.syncFromSystem()
                // Watch for changes made by other apps -- a wipe in SMS Import /
                // Export has to be noticed without waiting for a restart.
                repository.observeProviderChanges()
                // Contacts too, or a rename made in the phone book keeps the old
                // name until a resume clears the refresh gate (#317).
                repository.observeContactChanges()
            }
            // The three category channels exist from the first launch, so the
            // app's notification settings are never empty on a fresh install.
            // No per-chat channel is created here — those are opt-in.
            com.anindra.messages.sms.NotificationHelper
                .ensureChannels(this@MessagesApplication, recoverDemoted = false)
            // Chats no longer get a channel just for existing (#339 follow-up).
            // This only re-titles the ones that have one — after a restore or an
            // import the names may have changed — and drops those of chats that
            // are gone.
            // Both passes run before the repost below: migrating a channel
            // deletes and recreates it, and the platform cancels every live
            // notification on a deleted channel, so a card posted first would
            // be wiped by its own channel's migration (#604).
            com.anindra.messages.sms.NotificationHelper.syncNotificationChannels(this@MessagesApplication)
            // The badge is the sum of the app's live notifications, so unread
            // threads with no card (a restore, or a shade the OS emptied) count
            // for nothing. Post the missing ones on every cold start — a card
            // the user dismissed stays gone (BadgePolicy.shouldRepost).
            if (syncing && !repository.initialSyncDone.value) {
                // A first run's provider import is asynchronous and finishes in
                // its own finally, so wait for the threads it just found.
                repository.initialSyncDone.first { it }
            }
            com.anindra.messages.sms.NotificationHelper
                .repostUnread(this@MessagesApplication, onlyMissing = true)
            // Reply nudges were removed. An install that had them keeps the
            // queued work, its card and its channel otherwise, and the worker
            // class no longer exists to run it.
            androidx.work.WorkManager.getInstance(this@MessagesApplication).apply {
                cancelUniqueWork("messages-reply-nudge")
                cancelUniqueWork("messages-reply-nudge-check")
            }
            getSystemService(android.app.NotificationManager::class.java)?.let { nm ->
                nm.activeNotifications.filter { it.tag == "nudge" }
                    .forEach { nm.cancel(it.tag, it.id) }
                nm.deleteNotificationChannel("messages_nudge")
            }
            // Safety net, not the primary path: BootReceiver re-arms after a
            // reboot, but a missed/late boot broadcast or a re-granted
            // exact-alarm permission would otherwise leave queued rows with
            // no alarm until the next reboot. Re-arming on every start is
            // idempotent (same PendingIntent per id replaces the old alarm),
            // and past-due rows dispatch now, as at boot.
            com.anindra.messages.sms.ScheduledMessageSender.rescheduleAll(this@MessagesApplication)
            // A queued message's countdown card outlives neither a restart of
            // the app nor a killed shade entry, so the pending rows are
            // reconciled on every start (#475).
            com.anindra.messages.sms.ScheduledNotifications.sync(this@MessagesApplication)
        }
    }
}
