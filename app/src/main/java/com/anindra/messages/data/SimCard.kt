package com.anindra.messages.data

import android.content.Context
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager

/** A single active SIM/subscription, decoupled from [android.telephony.SubscriptionInfo]
 *  so the UI can also be driven by a debug fake on the single-SIM emulator. */
data class SimCard(
    val subscriptionId: Int,
    val slotIndex: Int,
    val carrierName: String?,
    val displayName: String?,
    val mccMnc: String?,
    val countryIso: String?,
    val embedded: Boolean,
    /** The SIM's own phone number, when the carrier chooses to expose it. Most
     *  do not, and reading it needs a permission this app does not request, so
     *  null is the normal case rather than an error. */
    val number: String? = null
)

object SimCards {
    @Volatile
    private var debugOverride: List<SimCard>? = null

    /**
     * Debug builds only: make the app see a fake dual-SIM setup, so the dual-SIM
     * UI can be exercised on the single-SIM emulator. Real devices/emulators are
     * unaffected (gated on [debuggable]).
     */
    fun setDebugOverride(
        enabled: Boolean,
        debuggable: Boolean,
        secondMccMnc: String? = null,
        secondCountryIso: String? = null
    ) {
        debugOverride = if (enabled && debuggable) {
            debugFake().mapIndexed { index, sim ->
                if (index == 1 && (secondMccMnc != null || secondCountryIso != null)) {
                    sim.copy(
                        mccMnc = secondMccMnc ?: sim.mccMnc,
                        countryIso = secondCountryIso ?: sim.countryIso
                    )
                } else sim
            }
        } else null
    }

    fun isOverridden(): Boolean = debugOverride != null

    /** The active debug SIMs, for JVM tests that have no Android Context. */
    internal fun debugOverrideOrNull(): List<SimCard>? = debugOverride

    /** Active subscriptions, or the debug fake when enabled. Never throws. */
    fun load(context: Context): List<SimCard> {
        debugOverride?.let { return it }
        return try {
            context.getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList
                ?.map {
                    SimCard(
                        subscriptionId = it.subscriptionId,
                        slotIndex = it.simSlotIndex,
                        carrierName = it.carrierName?.toString()?.ifBlank { null },
                        displayName = it.displayName?.toString()?.ifBlank { null },
                        mccMnc = "${it.mccString ?: ""}${it.mncString ?: ""}".ifBlank { null },
                        countryIso = it.countryIso?.ifBlank { null },
                        embedded = it.isEmbedded,
                        number = ownNumber(it)
                    )
                } ?: emptyList()
        } catch (_: SecurityException) {
            // READ_PHONE_STATE denied; show no SIMs rather than crashing.
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** A SIM's own number needs READ_PHONE_NUMBERS (API 30+), which this app
     *  deliberately does not request, so a denial here is the normal case
     *  rather than an error. */
    private fun ownNumber(info: SubscriptionInfo): String? = try {
        info.number?.takeIf { it.isNotBlank() }
    } catch (_: SecurityException) {
        null
    }

    /**
     * Two fake SIMs. The subscriptionIds (1 and 7) intentionally do NOT match
     * slot+1, so the label logic is exercised (subId 7 on slot 1 must render
     * "Vodafone UK (SIM 2)", never "SIM 7"). The second display name differs
     * from its carrier on purpose, standing in for a user-renamed SIM (#323).
     */
    fun debugFake(): List<SimCard> = listOf(
        SimCard(1, 0, "T-Mobile", "T-Mobile", "310260", "us", false),
        SimCard(7, 1, "Vodafone", "Vodafone UK", "23415", "gb", false)
    )
}
