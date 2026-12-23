package io.github.lcebot.mivolumeenhanced

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle

/**
 * Names shared by the settings app and the hooked processes. Both sides are built from this file,
 * so an action or key can never be spelled differently on one end.
 */
object Protocol {
    const val PACKAGE = "io.github.lcebot.mivolumeenhanced"

    const val SYSTEM_UI = "com.android.systemui"
    const val BLUETOOTH = "com.xiaomi.bluetooth"
    val SCOPES = listOf(SYSTEM_UI, BLUETOOTH)

    const val CONFIG_AUTHORITY = "$PACKAGE.config"
    val CONFIG_URI: Uri = Uri.parse("content://$CONFIG_AUTHORITY")
    const val CONFIG_METHOD_GET = "get"

    /** Carries no values: receivers re-read the provider. */
    const val ACTION_CONFIG_CHANGED = "$PACKAGE.action.CONFIG_CHANGED"

    const val ACTION_HOOK_ALIVE = "$PACKAGE.action.HOOK_ALIVE"
    const val ACTION_PING = "$PACKAGE.action.PING"
    const val ACTION_PONG = "$PACKAGE.action.PONG"
    const val EXTRA_PROCESS = "process"
    const val EXTRA_NONCE = "nonce"
    const val EXTRA_REPORT = "report"

    /** The Bluetooth extension forwards OppoPods state to SystemUI. */
    const val ACTION_OPPO_STATE = "$PACKAGE.action.OPPO_STATE"
    const val EXTRA_OPPO_STATUS = "status"
    const val EXTRA_OPPO_ADDRESS = "address"
}

/**
 * Sends [intent] with the sender's identity, which the system vouches for, so that the receiver can
 * tell this process from any other app. A permission would not do, because no signature permission is
 * certain to be granted to the Bluetooth extension.
 */
fun Context.sendIdentified(intent: Intent) =
    sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())

/**
 * Where the ANC control goes in a panel state that is too tall with the row stacked under the native
 * buttons. That happens in landscape on phones. A state that fits always keeps the row.
 */
enum class Placement {
    /** A round button to the left of the panel, or hidden when there is no room for it there. */
    SIDE,

    /** Not shown. */
    HIDDEN,
}

/** Every user option, with the defaults a fresh install starts from. */
data class Options(
    val ancRow: Boolean = true,
    val cycleIncludesOff: Boolean = true,
    val island: Boolean = false,
    val overflowPlacement: Placement = Placement.SIDE,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putBoolean(KEY_ANC_ROW, ancRow)
        putBoolean(KEY_CYCLE_INCLUDES_OFF, cycleIncludesOff)
        putBoolean(KEY_ISLAND, island)
        putString(KEY_OVERFLOW_PLACEMENT, overflowPlacement.name)
    }

    /** Stores the options, in the app and in the hooked processes' cache alike. */
    fun save(prefs: SharedPreferences) = prefs.edit()
        .putBoolean(KEY_ANC_ROW, ancRow)
        .putBoolean(KEY_CYCLE_INCLUDES_OFF, cycleIncludesOff)
        .putBoolean(KEY_ISLAND, island)
        .putString(KEY_OVERFLOW_PLACEMENT, overflowPlacement.name)
        .apply()

    companion object {
        private const val KEY_ANC_ROW = "anc_row"
        private const val KEY_CYCLE_INCLUDES_OFF = "cycle_includes_off"
        private const val KEY_ISLAND = "island"
        private const val KEY_OVERFLOW_PLACEMENT = "overflow_placement"

        fun from(bundle: Bundle): Options = read(bundle::getBoolean) { bundle.getString(it) }

        fun from(prefs: SharedPreferences): Options = read(prefs::getBoolean) { prefs.getString(it, null) }

        private fun read(flag: (String, Boolean) -> Boolean, text: (String) -> String?): Options {
            val defaults = Options()
            return Options(
                ancRow = flag(KEY_ANC_ROW, defaults.ancRow),
                cycleIncludesOff = flag(KEY_CYCLE_INCLUDES_OFF, defaults.cycleIncludesOff),
                island = flag(KEY_ISLAND, defaults.island),
                overflowPlacement = Placement.entries.firstOrNull { it.name == text(KEY_OVERFLOW_PLACEMENT) }
                    ?: defaults.overflowPlacement,
            )
        }
    }
}
