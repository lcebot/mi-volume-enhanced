package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.content.Context
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.FieldRef
import io.github.lcebot.mivolumeenhanced.hook.core.Generation
import io.github.lcebot.mivolumeenhanced.hook.core.ProcessContext
import io.github.lcebot.mivolumeenhanced.hook.core.after
import io.github.lcebot.mivolumeenhanced.hook.core.around
import io.github.lcebot.mivolumeenhanced.hook.core.find
import io.github.lcebot.mivolumeenhanced.hook.core.guarded
import io.github.lcebot.mivolumeenhanced.hook.core.postGuarded
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference

/**
 * Finds the class loader of the HyperOS volume plugin (package miui.systemui.plugin), which SystemUI
 * loads some time after it starts and loads again, into a new class loader, when the plugin package
 * is updated.
 *
 * The factory that creates the class loader is the main source. It returns before the plugin is
 * instantiated, while the volume dialog is inflated inside loadPlugin, so hooks installed after
 * loadPlugin miss the first layout. The loader map and loadPlugin cover a factory that was missed.
 * Watching ClassLoader.loadClass is the last resort, because every class load in SystemUI passes
 * through it, and with several modules doing the same, startup has been seen to time out.
 */
object PluginLocator {
    private const val RINGER_LAYOUT = "com.android.systemui.miui.volume.MiuiRingerModeLayout"
    private const val INJECTOR = "com.miui.systemui.plugin.PluginInstanceInjector"
    private const val PLUGIN_INSTANCE = "com.android.systemui.shared.plugins.PluginInstance"
    private const val PLUGIN_FACTORY = "com.android.systemui.shared.plugins.PluginInstance\$PluginFactory"
    private const val RETRY_MS = 500L
    private const val RETRIES = 24

    /**
     * The volume plugin's loader, also when its classes could not be hooked, since trying again would end
     * the same way. A reloaded plugin has another one and is hooked anew.
     */
    @Volatile private var plugin: WeakReference<ClassLoader>? = null
    private var loadClassHook: XposedInterface.HookHandle? = null
    private val PLUGIN_DATA = FieldRef("pluginData")
    private val PLUGIN_CONTEXT = FieldRef("context")

    /** The loader of the volume plugin, once found, for the copy of the module that takes over. */
    fun found(): ClassLoader? = plugin?.get()

    /** [known] is the plugin's loader where an earlier copy of the module already found it. */
    fun install(xposed: XposedInterface, systemUi: ClassLoader, known: ClassLoader? = null) {
        Diagnostics.waiting("plugin", "waiting for the volume plugin")
        // Installed even if the plugin is loaded already, to follow its later reloads.
        watchLifecycle(xposed, systemUi)
        if (tryLoader(xposed, known) || tryLoader(xposed, fromInjector(systemUi))) return
        retry(xposed, systemUi, 0)
    }

    private fun retry(xposed: XposedInterface, systemUi: ClassLoader, attempt: Int) {
        ProcessContext.main.postDelayed({
            guarded("looking for the volume plugin failed") {
                if (plugin != null || tryLoader(xposed, fromInjector(systemUi))) return@postDelayed
                if (attempt < RETRIES) retry(xposed, systemUi, attempt + 1) else watchClassLoading(xposed)
            }
        }, RETRY_MS)
    }

    /** HyperOS keeps the loader of each plugin package in PluginInstanceInjector.sClassLoaders. */
    private fun fromInjector(systemUi: ClassLoader): ClassLoader? = runCatching {
        val field = systemUi.find(INJECTOR)?.getDeclaredField("sClassLoaders") ?: return null
        field.isAccessible = true
        (field.get(null) as? Map<*, *>)?.get("miui.systemui.plugin") as? ClassLoader
    }.getOrNull()

    private fun watchLifecycle(xposed: XposedInterface, systemUi: ClassLoader) {
        systemUi.find(PLUGIN_FACTORY)?.declaredMethods?.filter { it.name == "createClassLoader" }?.forEach { m ->
            xposed.after(m, "plugin-create-loader") { _, result -> tryLoader(xposed, result as? ClassLoader) }
        }
        systemUi.find(PLUGIN_INSTANCE)?.declaredMethods?.filter { it.name == "loadPlugin" }?.forEach { m ->
            xposed.after(m, "plugin-instance-load") { chain, _ ->
                val context = PLUGIN_CONTEXT.get(PLUGIN_DATA.get(chain.thisObject)) as? Context
                if (plugin == null) tryLoader(xposed, context?.classLoader)
            }
        }
    }

    @Synchronized
    private fun watchClassLoading(xposed: XposedInterface) {
        // The factory's hook can have found it on another thread since the last try.
        if (plugin != null) return
        Diagnostics.record("plugin", Diagnostics.State.WARNING, "not found through the plugin manager, watching class loading")
        val loadClass = ClassLoader::class.java.getDeclaredMethod("loadClass", String::class.java, Boolean::class.javaPrimitiveType)
        loadClassHook = xposed.around(loadClass, "plugin-load-class") { chain ->
            val result = chain.proceed()
            if (chain.getArg(0) == RINGER_LAYOUT && result is Class<*>) {
                ProcessContext.main.postGuarded("volume plugin not hooked") { tryLoader(xposed, result.classLoader) }
            }
            result
        }
    }

    /** Hooks the volume plugin if [loader] is its own, and returns whether it is, which ends the search. */
    @Synchronized
    private fun tryLoader(xposed: XposedInterface, loader: ClassLoader?): Boolean {
        if (loader == null || Generation.retired) return false
        if (plugin?.get() === loader) return true
        if (loader.find(RINGER_LAYOUT) == null) return false
        plugin = WeakReference(loader)
        loadClassHook?.unhook()
        loadClassHook = null
        try {
            VolumePanelHooks.install(xposed, loader)
            Diagnostics.ok("plugin", "volume plugin hooked")
        } catch (t: Throwable) {
            Diagnostics.failed("plugin", t)
        }
        return true
    }
}
