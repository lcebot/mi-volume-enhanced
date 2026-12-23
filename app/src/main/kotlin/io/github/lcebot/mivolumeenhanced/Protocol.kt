package io.github.lcebot.mivolumeenhanced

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

    /** Carries no values: receivers re-read the provider, so a spoofed broadcast changes nothing. */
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

    companion object {
        const val KEY_ANC_ROW = "anc_row"
        const val KEY_CYCLE_INCLUDES_OFF = "cycle_includes_off"
        const val KEY_ISLAND = "island"
        const val KEY_OVERFLOW_PLACEMENT = "overflow_placement"

        fun placementOf(name: String?): Placement =
            Placement.entries.firstOrNull { it.name == name } ?: Placement.SIDE

        fun fromBundle(bundle: Bundle): Options {
            val defaults = Options()
            return Options(
                ancRow = bundle.getBoolean(KEY_ANC_ROW, defaults.ancRow),
                cycleIncludesOff = bundle.getBoolean(KEY_CYCLE_INCLUDES_OFF, defaults.cycleIncludesOff),
                island = bundle.getBoolean(KEY_ISLAND, defaults.island),
                overflowPlacement = placementOf(bundle.getString(KEY_OVERFLOW_PLACEMENT)),
            )
        }
    }
}
