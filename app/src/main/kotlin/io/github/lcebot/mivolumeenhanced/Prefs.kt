package io.github.lcebot.mivolumeenhanced

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * The options as stored by the settings app. The hooked processes read them through
 * [ConfigProvider] and are told to re-read after every change.
 */
class Prefs(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("options", Context.MODE_PRIVATE)

    val options: Options get() = Options.from(prefs)

    fun save(options: Options) {
        options.save(prefs)
        for (scope in Protocol.SCOPES) {
            // One scope refusing the broadcast must not keep the others from re-reading.
            try {
                app.sendIdentified(
                    Intent(Protocol.ACTION_CONFIG_CHANGED).setPackage(scope).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                )
            } catch (_: RuntimeException) {
            }
        }
    }

    /**
     * The launcher icon is a separate activity alias, so hiding it leaves the activity reachable
     * from LSPosed's module settings entry. Its state lives in the package manager.
     */
    var launcherIconHidden: Boolean
        get() = app.packageManager.getComponentEnabledSetting(launcher) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        set(hidden) {
            app.packageManager.setComponentEnabledSetting(
                launcher,
                if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP,
            )
        }

    private val launcher = ComponentName(app, "${Protocol.PACKAGE}.Launcher")
}
