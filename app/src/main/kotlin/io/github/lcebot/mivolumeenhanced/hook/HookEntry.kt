package io.github.lcebot.mivolumeenhanced.hook

import io.github.lcebot.mivolumeenhanced.Protocol
import io.github.lcebot.mivolumeenhanced.hook.bluetooth.BluetoothHooks
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.Generation
import io.github.lcebot.mivolumeenhanced.hook.core.Heartbeat
import io.github.lcebot.mivolumeenhanced.hook.core.HookLog
import io.github.lcebot.mivolumeenhanced.hook.core.HookOptions
import io.github.lcebot.mivolumeenhanced.hook.core.ProcessContext
import io.github.lcebot.mivolumeenhanced.hook.core.postGuarded
import io.github.lcebot.mivolumeenhanced.hook.systemui.AncRow
import io.github.lcebot.mivolumeenhanced.hook.systemui.PluginLocator
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/** Listed in META-INF/xposed/java_init.list; created by the framework once per scoped process. */
class HookEntry : XposedModule() {
    private var process = ""

    /** The scope this process belongs to, and its class loader, once it is set up. */
    @Volatile
    private var started: Pair<String, ClassLoader>? = null

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        HookLog.attach(this)
        process = param.processName
    }

    /**
     * A scoped package can run further processes, such as System UI's for screenshots. What the module
     * hooks lives in the main one, named after the package. In another it would find nothing to do,
     * and its status report would take the place of the main one's.
     */
    override fun onPackageReady(param: PackageReadyParam) {
        if (process == param.packageName) start(param.packageName, param.classLoader)
    }

    /**
     * Runs in the old code when the module is updated while the process runs. The old code lets go of
     * the process and hands over what the new code cannot find by itself, so the update takes effect
     * without a restart. Everything handed over belongs to the process or the platform, never to the
     * module, whose old copy could not be collected otherwise.
     */
    override fun onHotReloading(param: HotReloadingParam): Boolean {
        val (pkg, loader) = started ?: return true
        var panels = emptyArray<Any?>()
        if (!Generation.retire { panels = AncRow.releaseAll() }) return false
        param.setSavedInstanceState(arrayOf(pkg, loader, PluginLocator.found(), panels))
        return true
    }

    /** Runs in the new code. Package callbacks are not replayed, so it starts from what the old code left. */
    override fun onHotReloaded(param: HotReloadedParam) {
        HookLog.attach(this)
        // The old code may have been replaced before its package was ready, which is then still to come.
        process = param.processName
        super.onHotReloaded(param)
        // The version before this one wrote the array, and may have written less.
        val saved = param.savedInstanceState as? Array<*> ?: return
        start(
            saved.getOrNull(0) as? String ?: return,
            saved.getOrNull(1) as? ClassLoader ?: return,
            saved.getOrNull(2) as? ClassLoader,
            saved.getOrNull(3) as? Array<*>,
        )
    }

    /** [plugin] and [panels] are what an earlier copy of the module found and set up in System UI. */
    private fun start(pkg: String, loader: ClassLoader, plugin: ClassLoader? = null, panels: Array<*>? = null) {
        if (pkg !in Protocol.SCOPES) return
        synchronized(this) {
            if (started != null) return
            started = pkg to loader
        }
        Diagnostics.ok("scope", pkg)
        ProcessContext.install(this)
        try {
            when (pkg) {
                Protocol.SYSTEM_UI -> {
                    HookOptions.install()
                    PluginLocator.install(this, loader, plugin)
                    if (!panels.isNullOrEmpty()) ProcessContext.main.postGuarded("panels not taken over") { panels.forEach(AncRow::adopt) }
                }
                Protocol.BLUETOOTH -> BluetoothHooks.install(this, loader)
            }
        } catch (t: Throwable) {
            Diagnostics.failed("scope", t)
        }
        // Last, because the first status report goes out at once after a hot reload and takes the place
        // of the old copy's. A failure above must not keep the scope from reporting it.
        Heartbeat.install(pkg)
    }
}
