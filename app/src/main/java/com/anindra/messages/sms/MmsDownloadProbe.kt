package com.anindra.messages.sms

import java.util.concurrent.atomic.AtomicInteger

/**
 * Fault injection for the download path, armed only by a debug build.
 *
 * The transfer is the platform's, so a carrier that answers 504 cannot be
 * reproduced on an emulator: there is no MMSC and no line to answer for it.
 * Without this the give-up path — three failures, then a report instead of a
 * fourth request — has no way to be driven end to end, which is exactly the
 * path the #613 report is about.
 *
 * Scoped to one provider row so a sweep over a device that already has other
 * announced messages cannot spend the injections on them.
 */
internal object MmsDownloadProbe {

    private val remaining = AtomicInteger(0)

    @Volatile
    private var rowId: Long = -1L

    @Volatile
    var resultCode: Int = 0
        private set

    @Volatile
    var httpStatus: Int = 0
        private set

    /** Retry delay override for the in-process retry; negative keeps the real backoff. */
    @Volatile
    var retryDelayMs: Long = -1L
        private set

    /**
     * Notice timeout override, so the expiry of a spinner for a transfer that
     * never reports fits in one script instead of ten minutes; negative keeps
     * the real one.
     */
    @Volatile
    var noticeTimeoutMs: Long = -1L
        private set

    fun arm(
        failures: Int,
        rowId: Long,
        resultCode: Int,
        httpStatus: Int,
        retryDelayMs: Long,
        noticeTimeoutMs: Long = -1L,
    ) {
        remaining.set(failures.coerceAtLeast(0))
        this.rowId = rowId
        this.resultCode = resultCode
        this.httpStatus = httpStatus
        this.retryDelayMs = retryDelayMs
        this.noticeTimeoutMs = noticeTimeoutMs
    }

    /** True when this request must be reported as a failure instead of reaching the carrier. */
    fun consume(rowId: Long): Boolean {
        if (rowId != this.rowId) return false
        while (true) {
            val current = remaining.get()
            if (current <= 0) return false
            if (remaining.compareAndSet(current, current - 1)) return true
        }
    }

    fun delayOr(real: Long): Long = if (retryDelayMs >= 0L) retryDelayMs else real

    fun noticeTimeoutOr(real: Long): Long =
        if (noticeTimeoutMs >= 0L) noticeTimeoutMs else real

    /**
     * True when the arming also shortens the in-process retry delay, which is
     * the only case where the real backoff gate would swallow the next attempt:
     * a script cannot wait 30 s between three attempts, and a gate that ignores
     * the shortened delay would leave the give-up path unreachable.
     */
    val overridesBackoff: Boolean get() = retryDelayMs >= 0L
}
