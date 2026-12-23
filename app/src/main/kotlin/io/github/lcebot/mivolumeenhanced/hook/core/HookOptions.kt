package io.github.lcebot.mivolumeenhanced.hook.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import android.util.Log
import io.github.lcebot.mivolumeenhanced.Options
import io.github.lcebot.mivolumeenhanced.Protocol
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The user's options as seen from a hooked process.
 *
 * The settings app's provider is the only source. It cannot be read before the first unlock after a
 * boot, whose broadcast starts a new read, and shortly after it the provider process may not be up
 * yet, so a failed read is retried. The last good answer is kept in this process's device-protected
 * storage to cover the time until the first read succeeds. Listeners always run on the main thread.
 */
object HookOptions {
    private const val CACHE = "mivolumeenhanced_options"
    private val RETRY_SECONDS = longArrayOf(2, 5, 10, 30, 60, 120)

    @Volatile
    var current = Options()
        private set

    private val listeners = CopyOnWriteArrayList<(Options) -> Unit>()
    private val io = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mve-options").apply { isDaemon = true } }

    /** The retry still to come. Any newer read takes its place. Used on [io] only. */
    private var retry: ScheduledFuture<*>? = null

    @Volatile
    private var context: Context? = null

    fun addListener(listener: (Options) -> Unit) {
        listeners += listener
    }

    fun install() {
        ProcessContext.whenReady { app ->
            context = app
            readCache(app)?.let { current = it }
            val reload = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    // Each read starts the settings app's process, so no other app may ask for one.
                    if (intent.action == Protocol.ACTION_CONFIG_CHANGED && sentFromPackage != Protocol.PACKAGE) return
                    load(0)
                }
            }
            Generation.onRetire { io.shutdownNow() }
            app.listen(reload, IntentFilter(Protocol.ACTION_CONFIG_CHANGED), Context.RECEIVER_EXPORTED)
            // The same receiver, so letting go of it above covers this filter as well.
            app.registerReceiver(reload, IntentFilter(Intent.ACTION_USER_UNLOCKED), Context.RECEIVER_NOT_EXPORTED)
            load(0)
        }
    }

    private fun load(attempt: Int) {
        io.execute {
            val app = context ?: return@execute
            retry?.cancel(false)
            val result = runCatching {
                app.contentResolver.call(Protocol.CONFIG_URI, Protocol.CONFIG_METHOD_GET, null, null)
            }
            val bundle = result.getOrNull()
            if (bundle == null) {
                val delay = RETRY_SECONDS.getOrNull(attempt)
                if (app.getSystemService(UserManager::class.java)?.isUserUnlocked == false) {
                    // The phone can lie locked for hours, so nothing is retried until the unlock.
                    Diagnostics.waiting("options", "waiting for the first unlock")
                } else if (delay != null) {
                    // Early in boot the provider is often not up yet; only running out of retries is a problem.
                    Diagnostics.waiting("options", "settings provider unavailable, retry ${attempt + 1}")
                    retry = io.schedule({ load(attempt + 1) }, delay, TimeUnit.SECONDS)
                } else {
                    // Under the options' own id, so a later read that succeeds clears it.
                    val problem = "settings unreadable, using the cached ones"
                    Diagnostics.record("options", Diagnostics.State.WARNING, problem)
                    HookLog.toLsposed(Log.WARN, problem, result.exceptionOrNull())
                }
                return@execute
            }
            update(app, Options.from(bundle))
        }
    }

    private fun update(app: Context, options: Options) {
        writeCache(app, options)
        Diagnostics.ok("options", options.toString())
        if (options == current) return
        current = options
        ProcessContext.main.post { listeners.forEach { guarded("options listener failed") { it(options) } } }
    }

    private fun prefs(app: Context) =
        app.createDeviceProtectedStorageContext().getSharedPreferences(CACHE, Context.MODE_PRIVATE)

    private fun readCache(app: Context): Options? = runCatching {
        Options.from(prefs(app))
    }.getOrNull()

    private fun writeCache(app: Context, options: Options) {
        // The cache only speeds up the first read after a reboot; failing to write it costs nothing
        // that the provider read does not cover.
        try {
            options.save(prefs(app))
        } catch (_: RuntimeException) {
        }
    }
}
