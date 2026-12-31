package com.anindra.messages.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Launcher icon switching (#792 follow-up).
 *
 * The manifest declares two launcher aliases targeting MainActivity: the default
 * glossy icon and the flat blue 1.0.38 icon. Only one is enabled at a time, so
 * the launcher shows a single entry and the target activity stays enabled for
 * deep links and SMS/Phone intents.
 */
object AppIcon {

    const val ALIAS_DEFAULT = "com.anindra.messages.MainActivityDefault"
    const val ALIAS_CLASSIC = "com.anindra.messages.MainActivityClassic"

    fun aliasFor(classic: Boolean): String = if (classic) ALIAS_CLASSIC else ALIAS_DEFAULT

    fun otherAlias(classic: Boolean): String = if (classic) ALIAS_DEFAULT else ALIAS_CLASSIC

    fun apply(context: Context, classic: Boolean) {
        val chosen = ComponentName(context.packageName, aliasFor(classic))
        val other = ComponentName(context.packageName, otherAlias(classic))
        val pm = context.packageManager
        try {
            // Enable the destination first so there is never a frame with no
            // launcher entry, then disable the old one.
            pm.setComponentEnabledSetting(
                chosen, PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            pm.setComponentEnabledSetting(
                other, PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
            Log.d("AppIcon", "classic=$classic chosen=${chosen.className} other=${other.className}")
        } catch (t: Throwable) {
            Log.w("AppIcon", "switch failed classic=$classic", t)
        }
    }
}
