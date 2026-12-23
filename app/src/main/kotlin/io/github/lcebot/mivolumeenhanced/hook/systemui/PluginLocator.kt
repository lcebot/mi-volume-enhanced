package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.content.Context
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.Generation
import io.github.lcebot.mivolumeenhanced.hook.core.ProcessContext
import io.github.lcebot.mivolumeenhanced.hook.core.after
import io.github.lcebot.mivolumeenhanced.hook.core.around
import io.github.lcebot.mivolumeenhanced.hook.core.find
import io.github.lcebot.mivolumeenhanced.hook.core.overloadId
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

    /** The loader whose classes are hooked. A reloaded plugin has another one and is hooked again. */
    @Volatile private var hooked: WeakReference<ClassLoader>? = null
    private var loadClassHook: XposedInterface.HookHandle? = null
    private val inspecting = ThreadLocal<Boolean>()

    /** The loader of the volume plugin, once found, for the copy of the module that takes over. */
    fun found(): ClassLoader? = hooked?.get()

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
            if (hooked != null || tryLoader(xposed, fromInjector(systemUi))) return@postDelayed
            if (attempt < RETRIES) retry(xposed, systemUi, attempt + 1) else watchClassLoading(xposed)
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
            xposed.after(m, overloadId("plugin-create-loader", m)) { _, result -> tryLoader(xposed, result as? ClassLoader) }
        }
        systemUi.find(PLUGIN_INSTANCE)?.declaredMethods?.filter { it.name == "loadPlugin" }?.forEach { m ->
            xposed.after(m, overloadId("plugin-instance-load", m)) { chain, _ -> inspect(xposed, chain.thisObject) }
        }
    }

    private fun inspect(xposed: XposedInterface, instance: Any?) {
        if (hooked != null || instance == null || inspecting.get() == true) return
        inspecting.set(true)
        try {
            for (name in PLUGIN_FIELDS) {
                val loader = loaderOf(read(instance, name), 0) ?: continue
                if (loader.find(RINGER_LAYOUT) != null && tryLoader(xposed, loader)) return
            }
        } finally {
            inspecting.set(false)
        }
    }

    private fun loaderOf(value: Any?, depth: Int): ClassLoader? = when {
        value == null || depth > 2 -> null
        value is ClassLoader -> value
        value is Context -> value.classLoader
        else -> NESTED_FIELDS.firstNotNullOfOrNull { loaderOf(read(value, it), depth + 1) }
    }

    private fun read(target: Any, name: String): Any? = runCatching {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    }.getOrNull()

    private fun watchClassLoading(xposed: XposedInterface) {
        Diagnostics.waiting("plugin", "not found through the plugin manager, watching class loading")
        val loadClass = ClassLoader::class.java.getDeclaredMethod("loadClass", String::class.java, Boolean::class.javaPrimitiveType)
        loadClassHook = xposed.around(loadClass, "plugin-load-class") { chain ->
            val result = chain.proceed()
            if (chain.getArg(0) == RINGER_LAYOUT && result is Class<*>) {
                ProcessContext.main.post { tryLoader(xposed, result.classLoader) }
            }
            result
        }
    }

    @Synchronized
    private fun tryLoader(xposed: XposedInterface, loader: ClassLoader?): Boolean {
        if (loader == null || Generation.retired) return false
        if (hooked?.get() === loader) return true
        if (loader.find(RINGER_LAYOUT) == null) return false
        return try {
            VolumePanelHooks.install(xposed, loader)
            hooked = WeakReference(loader)
            loadClassHook?.unhook()
            loadClassHook = null
            Diagnostics.ok("plugin", "volume plugin hooked")
            true
        } catch (t: Throwable) {
            Diagnostics.failed("plugin", t)
            false
        }
    }

    private val PLUGIN_FIELDS = listOf("pluginData", "mPlugin", "plugin", "mPluginContext", "pluginContext", "pluginFactory", "mPluginFactory")
    private val NESTED_FIELDS = listOf("plugin", "context", "hostContext", "pluginContext", "mPlugin", "mPluginContext")
}
