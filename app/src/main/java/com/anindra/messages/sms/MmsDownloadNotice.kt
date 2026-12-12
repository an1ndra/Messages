package com.anindra.messages.sms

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
 * a download is running and disappears when it finishes or when [TIMEOUT_MS]
 * says the answer is not coming, which is the difference between a slow picture
 * and a lost one.
 *
 * A message that failed every attempt gets [fail] instead of another spinner.
 * Without it the only signal was a notice that blinked in and out on a loop,
 * which said "still trying" about a message the app had already given up on
 * (#613).
 */
internal object MmsDownloadNotice {

    private const val BASE_ID = 7_100

    /**
     * How long a spinner may stand for a transfer that has not reported.
     *
     * `downloadMultimediaMessage` is supposed to answer through the completion
     * intent, but nothing makes that answer arrive: a message whose
     * Content-Location is dead never reports at all, so the notice had no cancel
     * and outlived the process that posted it — 18 of them on one phone, with no
     * way to remove any (#641). This is the backstop; the transfer itself keeps
     * running and the message is still imported if it lands.
     */
    const val TIMEOUT_MS = 10 * 60_000L

    /**
     * One notice per announced message, so two arriving at once both show. The
     * failure notice uses the same id: notifying an id again replaces its record
     * whatever channel it was on, so finishing the download swaps one for the
     * other instead of leaving both.
     */
    fun idFor(rowId: Long): Int = BASE_ID + (rowId % 1_000).toInt()

    fun show(context: Context, rowId: Long, timeoutMs: Long = TIMEOUT_MS) {
        // Created with the other categories rather than here, so the switch in
        // Android's notification settings exists before the first download does.
        NotificationHelper.ensureDownloadChannels(context)
        val open = PendingIntent.getActivity(
            context,
            idFor(rowId),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, NotificationChannels.MMS_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(context.getString(R.string.mms_download_title))
            .setContentText(context.getString(R.string.mms_download_text))
            .setProgress(0, 0, true)
            // Swipeable and self-expiring: an ongoing notice whose cancel never
            // comes is the trap #641 reported, not progress.
            .setOngoing(false)
            .setTimeoutAfter(timeoutMs)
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
        NotificationHelper.ensureDownloadChannels(context)
        val retry = PendingIntent.getBroadcast(
            context,
            idFor(rowId),
            Intent(MmsDownloadReceiver.ACTION_RETRY)
                .setPackage(context.packageName)
                .setComponent(ComponentName(context, MmsDownloadReceiver::class.java))
                .putExtra(MmsDownloadReceiver.EXTRA_MMS_ROW, rowId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // A swipe is the user answering the notice; without this the app never
        // learns about it and a pending retry puts the notice back (#613).
        val dismiss = PendingIntent.getBroadcast(
            context,
            idFor(rowId),
            Intent(MmsDownloadReceiver.ACTION_DISMISS)
                .setPackage(context.packageName)
                .setComponent(ComponentName(context, MmsDownloadReceiver::class.java))
                .putExtra(MmsDownloadReceiver.EXTRA_MMS_ROW, rowId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, NotificationChannels.MMS_DOWNLOAD_FAILED)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(context.getString(R.string.mms_download_failed_title))
            .setContentText(context.getString(R.string.mms_download_failed_text))
            .setContentIntent(retry)
            .setDeleteIntent(dismiss)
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
