package com.anindra.messages.sms

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager
import com.anindra.messages.data.MmsDownloadBudget
import com.anindra.messages.data.MmsDownloadStatus
import com.anindra.messages.data.MmsProviderReader
import com.anindra.messages.data.MmsRecheckScheduler
import com.anindra.messages.data.MmsRetry
import com.anindra.messages.data.MmsSupport
import com.anindra.messages.mms.WspMmsCodec
import com.anindra.messages.mms.spi.MmsReportText
import com.anindra.messages.mms.pdu.HeaderField
import com.anindra.messages.mms.pdu.MessageType
import com.anindra.messages.mms.pdu.PduParser
import com.anindra.messages.mms.store.MmsBox
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetches incoming MMS from the carrier. Since KitKat the platform no longer
 * downloads MMS on the app's behalf: the default SMS app gets a
 * `WAP_PUSH_DELIVER` broadcast for an announced-but-empty message row and has to
 * call [android.telephony.SmsManager.downloadMultimediaMessage] itself. Until
 * that fetch happens the provider row stays `m_type=130` with no parts, which
 * is why an incoming MMS used to be dropped entirely.
 *
 * The platform owns the HTTP transaction, including the M-NotifyResp.ind
 * acknowledgement and the RetrieveConf write, so this app deliberately does not
 * send a second notification response. What the app does own is retry policy: a
 * missing data network and a message the carrier has discarded need very
 * different treatment, which a single fixed cooldown cannot express, and the
 * budget has to end somewhere or the same message is requested — and announced
 * in the shade — for the life of the installation (#613).
 */
internal object MmsDownloader {
    private const val TAG = "MmsDownload"
    private const val EXTRA_MMS_URI = "mms_uri"

    /**
     * What only this process knows: when the last request went out, and where.
     *
     * The attempt count is not here — it belongs to [MmsDownloadBudget] and has
     * to survive a relaunch, which is precisely what an in-memory count did not.
     */
    private class Attempt(
        var lastAt: Long = 0L,
        var location: String? = null,
        var subscriptionId: Int = -1,
    )

    private val attempts = ConcurrentHashMap<String, Attempt>()

    /** The pending in-process retry per row, so a dismissal can cancel it. */
    private val retries = ConcurrentHashMap<String, Runnable>()

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun budget(context: Context) = MmsDownloadBudget.forContext(context)

    /**
     * Largest announced PDU an *unattended* fetch will pull down. A carrier's
     * own cap is a few hundred KB; an announcement claiming megabytes is
     * either a provider glitch or a message nobody should pay roaming rates
     * to discover — it stays announced for a manual retry either way.
     */
    const val MAX_AUTO_DOWNLOAD_BYTES = 1_048_576L

    /**
     * Whether an automatic (non-user) request may go out now: not roaming,
     * and no announced size over [MAX_AUTO_DOWNLOAD_BYTES]. An unknown size
     * (-1, the provider carries no `m_size`) is not a reason to defer — the
     * roaming check alone gates those. A user-initiated retry is never
     * gated: they asked, on whatever network they are on.
     */
    fun autoRequestAllowed(roaming: Boolean, announcedSizeBytes: Long, userInitiated: Boolean): Boolean =
        userInitiated || (!roaming && announcedSizeBytes <= MAX_AUTO_DOWNLOAD_BYTES)

    /** Roaming on the line the announcement arrived on; false when unknown. */
    fun isRoaming(context: Context, subscriptionId: Int): Boolean = runCatching {
        val manager = context.getSystemService(TelephonyManager::class.java) ?: return@runCatching false
        val forSubscription =
            if (subscriptionId > 0) manager.createForSubscriptionId(subscriptionId) else manager
        forSubscription.isNetworkRoaming
    }.getOrDefault(false)

    /**
     * A notification arrived: store it, then fetch everything announced.
     *
     * With the app as default SMS handler nothing else files the announcement,
     * so a push that is not stored here is lost, and the sweep below would find
     * only what an earlier run left behind.
     */
    fun onWapPush(context: Context, data: ByteArray? = null, subscriptionId: Int = -1) {
        if (data != null) announce(context, data, subscriptionId)
        else MmsTrace.w(TAG, "WAP push without a PDU")
        requestPending(context)
    }

    /** Stores an announced message as an inbox row the sweep can pick up. */
    private fun announce(context: Context, data: ByteArray, subscriptionId: Int) {
        val notification = WspMmsCodec().parse(data)
        if (notification == null || !notification.isNotificationInd) {
            MmsTrace.w(TAG, "WAP push is not a readable MMS notification (${data.size} bytes)")
            return
        }
        val location = notification.contentLocation?.trim()
        // The carrier repeats a notification until it is answered, so one that
        // is already waiting must not be filed twice.
        val waiting = runCatching {
            MmsProviderReader(context.contentResolver).pendingDownloads()
                .any { it.contentLocation?.trim() == location }
        }.getOrDefault(false)
        if (waiting) {
            MmsTrace.i(TAG, "MMS notification already waiting, not stored again")
            return
        }
        val stored = MmsFacade.store(context).persist(notification, MmsBox.INBOX, subscriptionId)
        if (stored == null) MmsTrace.w(TAG, "MMS notification could not be stored")
        else MmsTrace.i(TAG, "MMS notification stored as $stored")
    }

    private fun stagingFile(context: Context, rowId: Long) =
        MmsStaging.file(context, MmsStaging.nameFor(rowId))

    /** A refusal PDU is a handful of header bytes; a real message is far larger. */
    private const val REFUSAL_PDU_MAX_BYTES = 512

    /**
     * Turns the PDU the platform wrote for [rowId] into a stored message: the
     * downloaded `m-retrieve-conf` replaces the announcement row. Returns false
     * when there is nothing usable, so the caller can treat it as a failure.
     *
     * [subscriptionId] is the line the announcement was stored under, and the
     * message has to keep it: a retrieved message filed under no line is a
     * different message from the one the carrier delivered to that SIM.
     */
    private fun storeRetrieved(context: Context, rowId: Long, subscriptionId: Int): Boolean {
        val file = stagingFile(context, rowId)
        try {
            val bytes = file.takeIf { it.exists() }?.readBytes()
            if (bytes == null || bytes.isEmpty()) {
                MmsTrace.w(TAG, "MMS $rowId: platform reported success but wrote no PDU")
                return false
            }
            // Named and logged rather than swallowed: the reason a PDU was
            // rejected is the only thing that distinguishes one carrier's
            // encoding from another's, and "unreadable" never says which.
            val parser = PduParser(bytes)
            val retrieved = parser.parse()
            if (retrieved == null) {
                val reason = parser.failureReason ?: "no reason recorded"
                MmsTrace.w(TAG, "MMS $rowId: downloaded PDU is unreadable (${bytes.size} bytes): $reason")
                // A few dozen bytes is the carrier's refusal notice, never a
                // message; keeping the announcement would re-request it on every
                // start forever.
                if (bytes.size < REFUSAL_PDU_MAX_BYTES) {
                    MmsFacade.store(context).delete(Uri.parse(MmsSupport.messageContentUri(rowId)))
                    MmsTrace.i(TAG, "MMS $rowId: carrier no longer has the message, announcement removed")
                    return true
                }
                return false
            }
            val announcement = Uri.parse(MmsSupport.messageContentUri(rowId))
            val store = MmsFacade.store(context)
            val status = retrieved.retrieveStatus
            if (retrieved.messageType == MessageType.RETRIEVE_CONF &&
                status != null && status != HeaderField.RETRIEVE_STATUS_OK
            ) {
                store.delete(announcement)
                MmsTrace.i(
                    TAG,
                    "MMS $rowId: carrier refused the download (retrieve-status 0x%02X), announcement removed"
                        .format(status),
                )
                return true
            }
            val stored = store.persist(retrieved, MmsBox.INBOX, subscriptionId)
            if (stored == null) {
                MmsTrace.w(TAG, "MMS $rowId: downloaded message could not be stored")
                return false
            }
            // The announcement is superseded by the message itself, and only
            // once the message has a row of its own.
            if (!store.delete(announcement)) {
                MmsTrace.w(TAG, "MMS $rowId: announcement left behind, message may show twice")
            }
            MmsTrace.i(TAG, "MMS $rowId stored as $stored (${bytes.size} bytes)")
            return true
        } finally {
            file.delete()
        }
    }

    private fun stagingUri(context: Context, rowId: Long): Uri? =
        MmsStaging.uriFor(context, MmsStaging.nameFor(rowId), write = true)

    /** Re-requests any announced MMS still waiting to be fetched, covering a
     *  WAP broadcast that was missed while the app was not the default handler. */
    fun requestPending(context: Context) {
        // Orphans from dead processes, swept before the pending rows are read
        // so a live announcement's fresh staging file is never a candidate.
        MmsStaging.pruneStale(context)
        val rows = try {
            MmsProviderReader(context.contentResolver).pendingDownloads()
        } catch (t: Throwable) {
            // Prune would forget every give-up and retry the message again (#613).
            MmsTrace.w(TAG, "pending MMS query failed: ${t.message}")
            return
        }
        // The count is the first thing to check when nothing arrives: a WAP push
        // that produced no pending row never reached the download path at all.
        MmsTrace.i(TAG, "pending MMS notifications: ${rows.size}")
        MmsFacade.diagnostics.pendingSwept(rows.size)
        val budget = budget(context)
        budget.prune(rows.map { MmsSupport.messageContentUri(it.id) })
        if (rows.isEmpty()) {
            // Nothing left to fetch, so a scheduled background re-check would
            // only wake up to find the same empty provider.
            MmsRecheckScheduler.cancel(context)
            return
        }
        // A row whose budget is spent has already been given up on. Handing it a
        // fresh one here is what made a message the carrier cannot serve come
        // back on every launch, and with it the download notice (#613). Only the
        // user's tap on the failure notice re-arms it.
        val eligible = ArrayList<MmsSupport.PendingDownload>(rows.size)
        val now = System.currentTimeMillis()
        val deadline = MmsDownloadProbe.noticeTimeoutOr(MmsDownloadNotice.TIMEOUT_MS)
        for (row in rows) {
            val key = MmsSupport.messageContentUri(row.id)
            if (!budget.spent(key)) {
                eligible += row
                continue
            }
            // A spent budget normally means a reported failure. It can also mean
            // the last attempt never answered — the platform owes this app a
            // completion and does not always deliver one — and then nothing has
            // told the user the app stopped (#641). The deadline matters: a
            // transfer requested a moment ago may still be running.
            if (MmsDownloadStatus.shouldReportExhausted(budget.state(key), now, deadline)) {
                giveUp(
                    context, key, row.id, budget,
                    "the platform never reported a result, so ${budget.attempts(key)} " +
                        "request(s) went unanswered"
                )
            }
        }
        if (eligible.size < rows.size) {
            MmsTrace.i(TAG, "pending MMS given up on: ${rows.size - eligible.size} of ${rows.size}")
        }
        if (eligible.isEmpty()) {
            MmsRecheckScheduler.cancel(context)
            return
        }
        for (row in eligible) request(context, row)
    }

    /**
     * One sentence per announced MMS, for the report.
     *
     * The trace says what each transfer reported; this says what it means for the
     * person whose phone it is — whether the app is still trying, what the
     * carrier said, and what to do when it has stopped. Reads the same rows and
     * the same budget the downloader decides with, so it cannot describe a
     * message the app is no longer requesting as if it were in progress.
     */
    fun describePending(context: Context): List<String> {
        val rows = runCatching {
            MmsProviderReader(context.contentResolver).pendingDownloads()
        }.getOrElse {
            return listOf("The announced messages could not be read: ${it.message}")
        }
        if (rows.isEmpty()) return emptyList()
        val budget = budget(context)
        val now = System.currentTimeMillis()
        return rows.map { row ->
            MmsDownloadStatus.describe(
                rowId = row.id,
                spend = budget.state(MmsSupport.messageContentUri(row.id)),
                hasLocation = MmsSupport.downloadLocation(row.contentLocation) != null,
                now = now,
            )
        }
    }

    /**
     * Asks the platform to fetch the announced MMS [row] from its
     * Content-Location. Refused while a previous attempt for the same message
     * is still inside its backoff window, once its budget is spent, impossible
     * at all without a location, and — for unattended requests — while
     * roaming or when the announced size is over [MAX_AUTO_DOWNLOAD_BYTES].
     * [userInitiated] retries skip that last gate.
     */
    fun request(
        context: Context,
        row: MmsSupport.PendingDownload,
        userInitiated: Boolean = false,
    ): Boolean {
        val started = startTransfer(context, row, userInitiated)
        // A refusal means nothing is in flight, so a spinner still standing for
        // this row is stale: it was posted by the last transfer, and that one has
        // either failed or been given up on (#641).
        if (!started) MmsDownloadNotice.finish(context, row.id)
        return started
    }

    private fun startTransfer(
        context: Context,
        row: MmsSupport.PendingDownload,
        userInitiated: Boolean = false,
    ): Boolean {
        val location = MmsSupport.downloadLocation(row.contentLocation)
        if (location == null) {
            MmsTrace.w(TAG, "announced MMS ${row.id} has no Content-Location to fetch")
            return false
        }
        // Roaming + announced-size gate, before any budget is spent: deferring
        // here costs nothing (the row stays announced and eligible), while
        // recording the attempt would burn the automatic budget on a fetch
        // nobody chose to pay for. This sweep is the unattended path — the
        // :mms receive path already refuses to auto-download while roaming,
        // and this downloader was the one route around it.
        val roaming = isRoaming(context, row.subscriptionId)
        if (!autoRequestAllowed(roaming, row.sizeBytes, userInitiated)) {
            MmsTrace.i(
                TAG,
                "MMS download for ${row.id} deferred (roaming=$roaming, " +
                    "announced=${row.sizeBytes}B); will retry when eligible"
            )
            return false
        }
        val key = MmsSupport.messageContentUri(row.id)
        val budget = budget(context)
        if (budget.spent(key)) {
            MmsTrace.i(TAG, "MMS download for $key was given up on, not requesting it again")
            MmsStaging.release(context, MmsStaging.nameFor(row.id))
            return false
        }
        val now = System.currentTimeMillis()
        val attempt = attempts.computeIfAbsent(key) { Attempt() }
        if (!MmsDownloadProbe.overridesBackoff && !MmsRetry.shouldRetryNow(
                MmsRetry.AUTO_RETRY, budget.attempts(key), attempt.lastAt, now
            )
        ) {
            MmsTrace.i(TAG, "MMS download for $key still backing off (${budget.attempts(key)} attempts)")
            // No transfer for this row is in flight, so the staging file left by
            // the last one is dead weight. A row that keeps failing every launch
            // would otherwise leave one behind for as long as the app is installed.
            MmsStaging.release(context, MmsStaging.nameFor(row.id))
            return false
        }
        val made = budget.recordAttempt(key, now)
        attempt.lastAt = now
        attempt.location = location
        attempt.subscriptionId = row.subscriptionId
        MmsFacade.diagnostics.downloadRequested(row.id, location, made)
        val name = MmsStaging.nameFor(row.id)
        val destination = stagingUri(context, row.id)
        if (destination == null) {
            budget.refund(key)
            return false
        }
        return try {
            // Debug builds only: the platform cannot answer for a row on an
            // emulator, so the probe stands in for the carrier's failure and the
            // normal completion path decides what it means.
            val injected = MmsDownloadProbe.consume(row.id)
            if (!injected) {
                val completion = PendingIntent.getBroadcast(
                    context, key.hashCode(),
                    Intent(MmsDownloadReceiver.ACTION_DOWNLOAD_COMPLETE)
                        .setPackage(context.packageName)
                        .putExtra(EXTRA_MMS_URI, key)
                        .putExtra(MmsDownloadReceiver.EXTRA_MMS_SUBSCRIPTION, row.subscriptionId)
                        .setComponent(ComponentName(context, MmsDownloadReceiver::class.java)),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                SmsSender.manager(context, row.subscriptionId).downloadMultimediaMessage(
                    context, location, destination, null, completion
                )
            }
            // The transfer is the carrier's, so all this can say is that one is
            // running; it is cancelled by the receiver when the result lands, and
            // expires on its own when the result never does.
            MmsDownloadNotice.show(
                context,
                row.id,
                MmsDownloadProbe.noticeTimeoutOr(MmsDownloadNotice.TIMEOUT_MS),
            )
            // The destination is named on this line because a provider row here is the
            // difference between a download that works and one that fails with
            // MMS_ERROR_IO_ERROR on every attempt, with nothing else to tell.
            MmsTrace.i(
                TAG,
                "MMS download requested for $key" +
                    " from ${MmsReportText.maskedContentLocation(location)} (attempt $made)" +
                    " into $destination"
            )
            if (injected) {
                MmsDownloadNotice.finish(context, row.id)
                onComplete(
                    context, key, MmsDownloadProbe.resultCode,
                    MmsDownloadProbe.httpStatus, row.subscriptionId,
                )
            }
            true
        } catch (t: Throwable) {
            MmsTrace.w(TAG, "MMS download request failed for $key: ${t.message}")
            budget.refund(key)
            MmsStaging.release(context, name)
            false
        }
    }

    /**
     * Applies the result the platform reported for a finished download. A
     * transient failure is retried while the attempt budget lasts; anything else
     * — and a budget that is spent — ends the automatic loop, reports the
     * failure once, and leaves the row for the user to ask for again.
     */
    fun onComplete(
        context: Context,
        uri: String?,
        resultCode: Int,
        httpStatus: Int = 0,
        subscriptionId: Int = -1,
    ) {
        val key = uri ?: return
        val rowId = key.substringAfterLast('/').toLongOrNull() ?: -1L
        // The result code alone cannot separate "the network was down" from "the
        // carrier has thrown this message away": a discarded message reports 404,
        // and retrying it forever re-requests a URL that will never exist.
        val outcome = MmsRetry.classify(resultCode, httpStatus)
        if (resultCode != android.app.Activity.RESULT_OK) {
            MmsTrace.w(
                TAG,
                "MMS $key: the transfer ended with result code $resultCode and HTTP $httpStatus" +
                    " — ${MmsRetry.describeOutcome(outcome)}"
            )
        }
        MmsFacade.diagnostics.downloadCompleted(rowId, resultCode, httpStatus)
        val budget = budget(context)
        if (outcome != MmsRetry.SUCCEEDED) {
            budget.recordFailure(key, resultCode, httpStatus)
        }
        // One phrasing for every branch that closes the row, so the trace cannot
        // describe the same failure two ways.
        val failure = "${MmsRetry.describeFailure(resultCode, httpStatus)}, result code $resultCode"
        when (outcome) {
            MmsRetry.SUCCEEDED -> {
                attempts.remove(key)
                cancelRetry(key)
                budget.clear(key)
                if (rowId > 0 && !storeRetrieved(context, rowId, subscriptionId)) {
                    // Success with nothing readable behind it: leave the announcement
                    // in place so it is requested again rather than lost.
                    MmsTrace.w(TAG, "MMS $key downloaded but not stored; will be requested again")
                } else if (rowId > 0) {
                    MmsStaging.release(context, MmsStaging.nameFor(rowId))
                }
            }
            MmsRetry.WAIT_FOR_DATA -> {
                // Mobile data is off. The message stays announced and eligible, the
                // attempt is given back so repeated data outages cannot burn the
                // automatic budget, and the deferred re-check is armed so it is still
                // fetched if the app is never opened again.
                budget.refund(key)
                attempts[key]?.lastAt = System.currentTimeMillis()
                MmsTrace.i(
                    TAG,
                    "MMS $key has no data network (code $resultCode): " +
                        "${MmsRetry.describeFailure(resultCode, httpStatus)}. " +
                        "Nothing was attempted, so it is still queued; a re-check is armed."
                )
                if (rowId > 0) MmsStaging.release(context, MmsStaging.nameFor(rowId))
                MmsRecheckScheduler.start(context)
            }
            MmsRetry.AUTO_RETRY -> {
                if (budget.spent(key)) {
                    MmsTrace.w(
                        TAG,
                        "MMS $key failed (code $resultCode) with its attempt budget spent: " +
                            MmsRetry.describeFailure(resultCode, httpStatus)
                    )
                    giveUp(context, key, rowId, budget, failure)
                    return
                }
                val attempt = attempts[key] ?: Attempt().also { attempts[key] = it }
                // A completion can land in a process that never made the request
                // (the platform delivers it to the PendingIntent's owner), so the
                // location is re-read from the announcement rather than assumed.
                val next = attempt.location?.let {
                    MmsSupport.PendingDownload(rowId, it, attempt.subscriptionId)
                } ?: pendingRow(context, rowId)
                if (next == null) {
                    attempts.remove(key)
                    MmsTrace.i(TAG, "MMS $key is no longer announced; nothing to retry")
                    return
                }
                val delay = MmsDownloadProbe.delayOr(MmsRetry.delayFor(budget.attempts(key)))
                MmsTrace.i(
                    TAG,
                    "MMS $key failed (code $resultCode)," +
                        " retrying in ${MmsRetry.describeDelay(delay)}: " +
                        "${MmsRetry.describeFailure(resultCode, httpStatus)}. " +
                        "Attempt ${budget.attempts(key)} of ${MmsRetry.MAX_AUTO_ATTEMPTS}."
                )
                scheduleRetry(context, next, delay)
                // The in-process handler dies with the process, so a transient
                // failure also arms the deferred re-check for the closed-app case.
                MmsRecheckScheduler.start(context)
            }
            MmsRetry.NO_RETRY -> {
                MmsTrace.w(
                    TAG,
                    "MMS $key permanently failed (code $resultCode), not retrying: " +
                        MmsRetry.describeFailure(resultCode, httpStatus)
                )
                giveUp(context, key, rowId, budget, failure)
            }
            else -> {
                // Manual retry: the user has to decide, so the automatic loop stops
                // and the failure is reported. Reading "the user decides" as "the
                // next launch tries again" made an unknown result code retry once
                // per launch forever, with a notice each time.
                MmsTrace.w(
                    TAG,
                    "MMS $key needs manual retry (code $resultCode): " +
                        MmsRetry.describeFailure(resultCode, httpStatus)
                )
                giveUp(context, key, rowId, budget, failure)
            }
        }
    }

    /**
     * Ends the automatic loop for [key]: the budget is closed, the transient
     * staging file released, and the download notice replaced by one that says
     * the message could not be fetched and offers the one thing that re-arms it.
     */
    private fun giveUp(
        context: Context,
        key: String,
        rowId: Long,
        budget: MmsDownloadBudget,
        reason: String,
    ) {
        val made = budget.attempts(key)
        attempts.remove(key)
        cancelRetry(key)
        if (rowId > 0) MmsStaging.release(context, MmsStaging.nameFor(rowId))
        // A late or repeated completion must not re-post what the user dismissed.
        if (!budget.fail(key)) {
            MmsTrace.i(TAG, "MMS $key was already reported as failed; not notifying again")
            return
        }
        MmsTrace.w(
            TAG,
            "MMS $key will not be fetched again after $made attempt(s): $reason. " +
                "Tap the \"Couldn't download message\" notification to try again."
        )
        MmsDownloadNotice.fail(context, rowId)
    }

    /**
     * The user swiped the failure notice away: stop the automatic loop, cancel
     * any scheduled retry, and leave the row closed (#613).
     */
    fun dismissed(context: Context, rowId: Long) {
        if (rowId <= 0) return
        val key = MmsSupport.messageContentUri(rowId)
        cancelRetry(key)
        attempts.remove(key)
        budget(context).fail(key)
        MmsStaging.release(context, MmsStaging.nameFor(rowId))
        MmsTrace.i(
            TAG,
            "MMS $key: the failure notice was dismissed, so it will not be fetched again"
        )
    }

    private fun pendingRow(context: Context, rowId: Long): MmsSupport.PendingDownload? =
        runCatching {
            MmsProviderReader(context.contentResolver).pendingDownloads()
                .firstOrNull { it.id == rowId }
        }.getOrNull()

    /**
     * The user asked for the message again by tapping the failure notice.
     *
     * This is the only thing that re-arms a spent budget: the carrier's error
     * may have cleared, and deciding for the user when to stop asking is what
     * the notice exists to avoid.
     */
    fun retryFailed(context: Context, rowId: Long) {
        if (rowId <= 0) return
        val key = MmsSupport.messageContentUri(rowId)
        cancelRetry(key)
        budget(context).clear(key)
        attempts.remove(key)
        MmsDownloadNotice.finish(context, rowId)
        val row = pendingRow(context, rowId)
        if (row == null) {
            MmsTrace.i(TAG, "MMS $key is no longer announced; nothing to retry")
            return
        }
        MmsTrace.i(TAG, "MMS $key retry requested by the user")
        // The user tapped the failure notice: their network, their choice —
        // the roaming/size gate covers only unattended fetches.
        request(context, row, userInitiated = true)
    }

    private fun scheduleRetry(
        context: Context,
        row: MmsSupport.PendingDownload,
        delayMs: Long
    ) {
        val app = context.applicationContext
        val key = MmsSupport.messageContentUri(row.id)
        val retry = Runnable {
            retries.remove(key)
            runCatching { request(app, row) }
                .onFailure { MmsTrace.w(TAG, "scheduled retry failed: ${it.message}") }
        }
        retries.put(key, retry)?.let { handler.removeCallbacks(it) }
        handler.postDelayed(retry, delayMs)
    }

    /** Drops the pending in-process retry for [key], if there is one. */
    private fun cancelRetry(key: String) {
        retries.remove(key)?.let { handler.removeCallbacks(it) }
    }
}
