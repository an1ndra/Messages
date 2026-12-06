package com.anindra.messages.sms

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.anindra.messages.MainActivity
import com.anindra.messages.R

/**
 * The "fetching this message" notice, and the one that replaces it when the
 * fetch cannot be completed.
 *
 * The platform owns the transfer — `downloadMultimediaMessage` hands the job to
 * the carrier and reports back through [MmsDownloadReceiver] — so there are no
 * byte counts to show. The notice is therefore indeterminate on purpose: it says
 * a download is running and disappears when it finishes, which is the difference
 * between a slow picture and a lost one.
 *
 * A message that failed every attempt gets [fail] instead of another spinner.
 * Without it the only signal was a notice that blinked in and out on a loop,
 * which said "still trying" about a message the app had already given up on
 * (#613).
 */
internal object MmsDownloadNotice {

    private const val CHANNEL_ID = "mms_download"
    private const val CHANNEL_NAME = "MMS downloads"
    private const val FAILED_CHANNEL_ID = "mms_download_failed"
    private const val FAILED_CHANNEL_NAME = "MMS download failures"
    private const val BASE_ID = 7_100

    /**
     * One notice per announced message, so two arriving at once both show. The
     * failure notice uses the same id: notifying an id again replaces its record
     * whatever channel it was on, so finishing the download swaps one for the
     * other instead of leaving both.
     */
    fun idFor(rowId: Long): Int = BASE_ID + (rowId % 1_000).toInt()

    private fun channel(
        context: Context,
        id: String,
        name: String,
        description: String,
        importance: Int,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(id) != null) return
        manager.createNotificationChannel(
            NotificationChannel(id, name, importance).apply {
                this.description = description
                setShowBadge(false)
            }
        )
    }

    fun show(context: Context, rowId: Long) {
        channel(
            context,
            CHANNEL_ID,
            CHANNEL_NAME,
            "Shown while a picture or video message is downloading",
            NotificationManager.IMPORTANCE_LOW,
        )
        val open = PendingIntent.getActivity(
            context,
            idFor(rowId),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(context.getString(R.string.mms_download_title))
            .setContentText(context.getString(R.string.mms_download_text))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(idFor(rowId), notification)
        } catch (_: SecurityException) {
        }
    }

    /**
     * Says the message was not fetched, once, and offers the only thing that
     * starts the attempts again.
     *
     * Quiet by design: it is information about a message the user may not even
     * know about, so it belongs in the shade rather than in front of whatever
     * they were doing.
     */
    fun fail(context: Context, rowId: Long) {
        if (rowId <= 0) return
        channel(
            context,
            FAILED_CHANNEL_ID,
            FAILED_CHANNEL_NAME,
            "Shown when a message could not be downloaded from the carrier",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        val retry = PendingIntent.getBroadcast(
            context,
            idFor(rowId),
            Intent(MmsDownloadReceiver.ACTION_RETRY)
                .setPackage(context.packageName)
                .setComponent(ComponentName(context, MmsDownloadReceiver::class.java))
                .putExtra(MmsDownloadReceiver.EXTRA_MMS_ROW, rowId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, FAILED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(context.getString(R.string.mms_download_failed_title))
            .setContentText(context.getString(R.string.mms_download_failed_text))
            .setContentIntent(retry)
            .setAutoCancel(true)
            .setSilent(true)
            .setShowWhen(false)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(idFor(rowId), notification)
        } catch (_: SecurityException) {
        }
    }

    fun finish(context: Context, rowId: Long) {
        NotificationManagerCompat.from(context).cancel(idFor(rowId))
    }

    /** The row id at the end of `content://mms/<id>`, or -1. */
    fun rowIdFrom(contentUri: String?): Long =
        contentUri?.substringAfterLast('/', "")?.toLongOrNull() ?: -1L
}
