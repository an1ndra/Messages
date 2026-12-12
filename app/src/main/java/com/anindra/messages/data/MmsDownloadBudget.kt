package com.anindra.messages.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One announced MMS and how much of its automatic fetch budget it has spent. */
data class MmsDownloadSpend(
    val attempts: Int = 0,
    val lastAt: Long = 0L,
    /** The last reported failure, kept so the report can say what went wrong. */
    val resultCode: Int = 0,
    val httpStatus: Int = 0,
    /**
     * The row was given up on before the budget ran out — the carrier answered
     * 404, refused the line, or the transfer reported a code nothing can be
     * done about. Only the user asking again clears it.
     */
    val failed: Boolean = false,
)

/**
 * How many automatic fetch attempts each announced MMS has spent.
 *
 * The count has to outlive the process. A carrier answers 504 for days at a
 * time, and while the count lived in a map it restarted on every launch: the
 * same message was requested three more times each time the phone was unlocked,
 * so the "Downloading message" notice blinked in and out forever and a message
 * that could never be fetched was retried for as long as the app was installed
 * (#613). [MmsRetry.MAX_AUTO_ATTEMPTS] is a finite budget, not a cooldown, and
 * a budget that forgets itself is neither.
 *
 * Kept beside the provider row rather than in it: the telephony provider has no
 * column for this, and what the platform reads back from a row is not this
 * app's to redefine.
 *
 * The backing store is a pair of lambdas so the decisions here are testable
 * off-device; [forContext] is the only part that touches SharedPreferences.
 */
class MmsDownloadBudget(
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {

    fun attempts(key: String): Int = load()[key]?.attempts ?: 0

    /** True when [key] may not be requested again until something clears it. */
    fun spent(key: String): Boolean {
        val spend = load()[key] ?: return false
        return spend.failed || spend.attempts >= MmsRetry.MAX_AUTO_ATTEMPTS
    }

    /** One more attempt on [key], returning the total after it. */
    fun recordAttempt(key: String, now: Long = System.currentTimeMillis()): Int {
        val rows = load()
        val spend = rows[key] ?: MmsDownloadSpend()
        val next = spend.copy(attempts = spend.attempts + 1, lastAt = now)
        rows[key] = next
        save(rows)
        return next.attempts
    }

    /** Hands one attempt back: the transfer never ran, so it cannot cost the budget. */
    fun refund(key: String) {
        val rows = load()
        val spend = rows[key] ?: return
        val left = (spend.attempts - 1).coerceAtLeast(0)
        if (left == 0 && !spend.failed) rows.remove(key) else rows[key] = spend.copy(attempts = left)
        save(rows)
    }

    /** What is known about [key], for the sentence the report prints about it. */
    fun state(key: String): MmsDownloadSpend? = load()[key]

    /** The trial failed: remembered so the report can say with what. */
    fun recordFailure(
        key: String,
        resultCode: Int,
        httpStatus: Int,
        now: Long = System.currentTimeMillis(),
    ) {
        val rows = load()
        val spend = rows[key] ?: MmsDownloadSpend()
        rows[key] = spend.copy(lastAt = now, resultCode = resultCode, httpStatus = httpStatus)
        save(rows)
    }

    /**
     * Closes the row; returns true only on the first call, so a repeated
     * completion cannot report the same failure again (#613).
     */
    fun fail(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val rows = load()
        val spend = rows[key] ?: MmsDownloadSpend()
        val first = !spend.failed
        rows[key] = spend.copy(failed = true, lastAt = now)
        save(rows)
        return first
    }

    /** The row was fetched, or the user asked for it again: the budget starts over. */
    fun clear(key: String) {
        val rows = load()
        if (rows.remove(key) != null) save(rows)
    }

    /**
     * Forgets rows that are no longer announced, so deleting a message leaves
     * nothing behind, and caps the store so a device that keeps failing on new
     * messages cannot grow it without bound. The entries kept at the cap are the
     * newest, which are the ones a sweep can still act on.
     */
    fun prune(keep: Collection<String>) {
        val rows = load()
        val announced = keep.toSet()
        val stale = rows.keys.filterNot { it in announced }
        stale.forEach { rows.remove(it) }
        var changed = stale.isNotEmpty()
        if (rows.size > MAX_ENTRIES) {
            rows.entries.sortedBy { it.value.lastAt }
                .take(rows.size - MAX_ENTRIES)
                .forEach { rows.remove(it.key) }
            changed = true
        }
        if (changed) save(rows)
    }

    private fun load(): MutableMap<String, MmsDownloadSpend> = decode(read())

    private fun save(rows: Map<String, MmsDownloadSpend>) = write(encode(rows))

    companion object {
        const val MAX_ENTRIES = 32

        private const val PREFS = "mms_download_budget"
        private const val PREF_KEY = "spends"
        private const val VERSION = 1
        private const val FIELD_VERSION = "v"
        private const val FIELD_ROWS = "rows"
        private const val FIELD_KEY = "k"
        private const val FIELD_ATTEMPTS = "n"
        private const val FIELD_LAST = "t"
        private const val FIELD_FAILED = "f"
        private const val FIELD_RESULT = "r"
        private const val FIELD_HTTP = "h"

        @Volatile
        private var instance: MmsDownloadBudget? = null

        /** One per process, so a sweep and a completion see the same counts. */
        fun forContext(context: Context): MmsDownloadBudget {
            instance?.let { return it }
            val prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return synchronized(this) {
                instance ?: MmsDownloadBudget(
                    read = { prefs.getString(PREF_KEY, null) },
                    // commit(), not apply(): a give-up is the state that keeps a
                    // dead message from being re-requested, and a process killed
                    // right after the write would lose a deferred one (#613).
                    write = { prefs.edit().putString(PREF_KEY, it).commit() },
                ).also { instance = it }
            }
        }

        /**
         * Unreadable text decodes to an empty budget rather than throwing: the
         * cost of losing the counts is a retry that should not have happened,
         * while a crash here would take the download path down with it.
         */
        fun decode(raw: String?): MutableMap<String, MmsDownloadSpend> {
            val rows = mutableMapOf<String, MmsDownloadSpend>()
            if (raw.isNullOrBlank()) return rows
            runCatching {
                val array = JSONObject(raw).optJSONArray(FIELD_ROWS) ?: JSONArray()
                for (i in 0 until array.length()) {
                    val row = array.optJSONObject(i) ?: continue
                    val key = row.optString(FIELD_KEY).takeIf { it.isNotBlank() } ?: continue
                    rows[key] = MmsDownloadSpend(
                        attempts = row.optInt(FIELD_ATTEMPTS).coerceAtLeast(0),
                        lastAt = row.optLong(FIELD_LAST),
                        resultCode = row.optInt(FIELD_RESULT),
                        httpStatus = row.optInt(FIELD_HTTP),
                        failed = row.optBoolean(FIELD_FAILED),
                    )
                }
            }
            return rows
        }

        fun encode(rows: Map<String, MmsDownloadSpend>): String {
            val array = JSONArray()
            rows.forEach { (key, spend) ->
                array.put(
                    JSONObject().apply {
                        put(FIELD_KEY, key)
                        put(FIELD_ATTEMPTS, spend.attempts)
                        put(FIELD_LAST, spend.lastAt)
                        put(FIELD_RESULT, spend.resultCode)
                        put(FIELD_HTTP, spend.httpStatus)
                        put(FIELD_FAILED, spend.failed)
                    }
                )
            }
            return JSONObject()
                .put(FIELD_VERSION, VERSION)
                .put(FIELD_ROWS, array)
                .toString()
        }
    }
}
