package com.anindra.messages.data

import android.content.Context

/** Resolves the effective sending SIM against the currently available ones. */
object SimSelection {
    /** The stored sentinel for "the system-default SIM". Subscription ids are
     *  positive, so every non-positive value (-1, 0, a legacy 0) means default;
     *  handing 0 to `createForSubscriptionId` would not. */
    const val DEFAULT_ID = -1

    /** Normalizes any non-positive stored id to [DEFAULT_ID]; positive ids pass. */
    fun normalize(persistedId: Int): Int = if (persistedId > 0) persistedId else DEFAULT_ID

    /** Whether [persistedId] names a concrete SIM that is still available. */
    fun isAvailable(persistedId: Int, sims: List<SimCard>): Boolean =
        persistedId > 0 && sims.any { it.subscriptionId == persistedId }

    /** The persisted subscription id if it still exists in [sims], otherwise -1
     *  (system default). A saved id that no longer matches any SIM — removed SIM,
     *  or the debug fake list being turned off — must not surface as "Unknown
     *  SIM". */
    fun effective(persistedId: Int, sims: List<SimCard>): Int =
        if (isAvailable(persistedId, sims)) persistedId else DEFAULT_ID

    /** [effective] against the SIMs the platform currently reports. A denied
     *  READ_PHONE_STATE loads no SIMs, which resolves to the default rather
     *  than a stale saved id. Receivers that send outside the UI (quick
     *  reply) validate through here instead of trusting the stored id. */
    fun effectiveForContext(persistedId: Int, context: Context): Int =
        effective(persistedId, SimCards.load(context))
}
