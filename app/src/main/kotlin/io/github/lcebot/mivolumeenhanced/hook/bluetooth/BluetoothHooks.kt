package io.github.lcebot.mivolumeenhanced.hook.bluetooth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.github.lcebot.mivolumeenhanced.Protocol
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.HookLog
import io.github.lcebot.mivolumeenhanced.hook.core.ProcessContext
import io.github.lcebot.mivolumeenhanced.hook.core.around
import io.github.lcebot.mivolumeenhanced.hook.core.extrasOrNull
import io.github.lcebot.mivolumeenhanced.hook.core.find
import io.github.lcebot.mivolumeenhanced.hook.core.listen
import io.github.lcebot.mivolumeenhanced.hook.headset.Oppo
import io.github.lcebot.mivolumeenhanced.sendIdentified
import io.github.libxposed.api.XposedInterface

/** Hooks in the Xiaomi Bluetooth extension (com.xiaomi.bluetooth). */
object BluetoothHooks {
    private const val PERMISSION_CHECKER = "com.android.bluetooth.ble.app.permission.PermissionChecker"

    fun install(xposed: XposedInterface, loader: ClassLoader) {
        allowSystemUiToReadAirPods(xposed, loader)
        ProcessContext.whenReady(::forwardOppoState)
    }

    /**
     * The extension's provider accepts calls from SystemUI, but its AirPods repository has a second,
     * shorter allow list without SystemUI. The ANC row reads and changes the listening mode through
     * the repository, so SystemUI is let through that check.
     */
    private fun allowSystemUiToReadAirPods(xposed: XposedInterface, loader: ClassLoader) {
        try {
            val checker = loader.find(PERMISSION_CHECKER) ?: error("permission checker missing")
            val checkSignature = checker.getDeclaredMethod(
                "b", Context::class.java, String::class.java, Array<String>::class.java, Array<String>::class.java,
            )
            xposed.around(checkSignature, "bt:airpods-signature") { chain ->
                if (chain.getArg(1) == Protocol.SYSTEM_UI) true else chain.proceed()
            }
            Diagnostics.ok("bt_airpods", "SystemUI may read the AirPods repository")
        } catch (t: Throwable) {
            Diagnostics.failed("bt_airpods", t)
        }
    }

    /**
     * OppoPods runs in the system's Bluetooth app and sends the headset's state to this extension, not
     * to SystemUI, which needs it to accept an OPPO headset by address and to show the current mode.
     * SystemUI trusts what is forwarded, so no other app may send it here. The Bluetooth app can,
     * because both share the user id android.uid.bluetooth, and a receiver that is not exported still
     * gets the broadcasts of its own user id.
     */
    private fun forwardOppoState(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val status = intent.extrasOrNull { getIntExtra("status", 0) } ?: return
                if (Oppo.statusToMode(status) == null) return
                runCatching {
                    c.sendIdentified(
                        Intent(Protocol.ACTION_OPPO_STATE)
                            .setPackage(Protocol.SYSTEM_UI)
                            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                            .putExtra(Protocol.EXTRA_OPPO_STATUS, status)
                            .putExtra(Protocol.EXTRA_OPPO_ADDRESS, intent.getStringExtra("address")),
                    )
                }.onFailure { HookLog.w("OppoPods forward", it) }
            }
        }
        context.listen(receiver, IntentFilter(Oppo.ACTION_STATE), Context.RECEIVER_NOT_EXPORTED)
        Diagnostics.ok("bt_oppo", "forwarding OppoPods state")
    }
}
