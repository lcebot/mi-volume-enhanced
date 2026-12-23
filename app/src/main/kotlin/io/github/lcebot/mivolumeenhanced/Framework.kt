package io.github.lcebot.mivolumeenhanced

import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The LSPosed framework's own view of the module, through the libxposed service it hands the app as
 * the app starts: which packages the module is enabled for, and which running processes hold it.
 */
object Framework {
    /** How long after the app starts listening the framework may still be handing its service over. */
    private const val BIND_GRACE_MS = 2_000L

    /** How often a reload under way is looked at again. */
    private const val RELOAD_POLL_MS = 500L

    private val main = Handler(Looper.getMainLooper())
    private val listeningSince = Clock.sinceBoot()
    private val service = MutableStateFlow<XposedService?>(null)
    private val _state = MutableStateFlow(FrameworkState())
    val state: StateFlow<FrameworkState> = _state.asStateFlow()

    /**
     * The outdated copies already asked to reload, by process and loaded version, and whether the
     * result is still to come. Used on [thread] only.
     */
    private val asked = HashMap<Pair<Int, Long>, Boolean>()

    /** Every call to the framework is a binder call. They run here, in order, off the main thread. */
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "mve-framework") }

    init {
        // The framework may hand the service over before this runs; XposedServiceHelper keeps it until then.
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(bound: XposedService) {
                service.value = bound
                refresh()
            }

            override fun onServiceDied(dead: XposedService) {
                if (service.compareAndSet(dead, null)) refresh()
            }
        })
    }

    /** Asks the framework again, as after returning from LSPosed. */
    fun refresh() = thread.execute { update() }

    /**
     * Asks the framework to add [packages] to the module's scope, which it confirms with the user.
     * [onResult] runs on the main thread with whether they were added.
     */
    fun requestScope(packages: List<String>, onResult: (Boolean) -> Unit) = thread.execute {
        fun answer(added: Boolean) {
            main.post { onResult(added) }
        }
        val bound = service.value ?: return@execute answer(false)
        try {
            bound.requestScope(packages, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    refresh()
                    answer(true)
                }

                override fun onScopeRequestFailed(message: String) = answer(false)
            })
        } catch (_: RuntimeException) {
            answer(false)
        }
    }

    private fun update() {
        val bound = service.value
        if (bound == null) {
            val waiting = BIND_GRACE_MS - (Clock.sinceBoot() - listeningSince)
            // Still within the time the framework takes to hand its service over, so ask again after it.
            if (waiting > 0) main.postDelayed({ refresh() }, waiting)
            _state.value = FrameworkState(reached = if (waiting > 0) null else false)
            return
        }
        val answer = try {
            FrameworkState(
                reached = true,
                name = "${bound.frameworkName} ${bound.frameworkVersion}",
                scope = bound.scope.toSet(),
                // A package can run further processes, in which the module stays idle. The one it
                // works in is named after the package. Another user of the phone has processes of the
                // same names, which do not answer to this app.
                running = bound.runningTargets
                    .filter { it.processName in Protocol.SCOPES && UserHandle.getUserHandleForUid(it.uid) == Process.myUserHandle() }
                    .associate { it.processName to copyIn(bound, it) },
            )
        } catch (_: RuntimeException) {
            // A dying service leaves what is known as it is; its death notice brings an update.
            return
        }
        // The service went away or was replaced while it was asked; the newer update decides.
        if (service.value !== bound) return
        _state.value = answer
        // The framework announces the end only of the reloads this app asked for.
        if (RunningCopy.RELOADING in answer.running.values) main.postDelayed({ refresh() }, RELOAD_POLL_MS)
    }

    /**
     * The framework reloads the module in place as the app is updated. A process it did not get to is
     * asked to reload here, once, so a restart is left for one that refuses or cannot.
     */
    private fun copyIn(bound: XposedService, target: HookedTarget): RunningCopy = when (target.state) {
        HookedTarget.State.UP_TO_DATE -> RunningCopy.CURRENT
        HookedTarget.State.RELOADING -> RunningCopy.RELOADING
        HookedTarget.State.STALE -> if (reload(bound, target)) RunningCopy.RELOADING else RunningCopy.OUTDATED
        HookedTarget.State.FAILED -> RunningCopy.OUTDATED
    }

    /** Asks [target] to reload unless it has been asked before. Whether the result is still to come. */
    private fun reload(bound: XposedService, target: HookedTarget): Boolean {
        val copy = target.pid to target.loadedVersionCode
        asked[copy]?.let { return it }
        asked[copy] = try {
            bound.hotReloadModule(target, null) { _, _ ->
                thread.execute {
                    asked[copy] = false
                    update()
                }
            }
            true
        } catch (_: RuntimeException) {
            false
        }
        return asked[copy] == true
    }
}
