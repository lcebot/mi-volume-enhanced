package io.github.lcebot.mivolumeenhanced

import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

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
    private val _state = MutableStateFlow(FrameworkState())
    val state: StateFlow<FrameworkState> = _state.asStateFlow()

    private val _reloaded = Channel<Unit>(Channel.CONFLATED)

    /** Signals that a scope finished reloading the module, so what it said before is out of date. */
    val reloaded: Flow<Unit> = _reloaded.receiveAsFlow()

    /**
     * The outdated copies already asked to reload, by process and loaded version, and whether the
     * result is still to come. Used on [thread] only.
     */
    private val asked = HashMap<Pair<Int, Long>, Boolean>()

    /** The framework's service while it is there. Used on [thread] only. */
    private var service: XposedService? = null

    /** Every call to the framework is a binder call. They run here, in order, off the main thread. */
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "mve-framework") }

    init {
        // The framework may hand the service over before this runs; XposedServiceHelper keeps it until then.
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(bound: XposedService) = thread.execute {
                service = bound
                // A request to an earlier service is never answered, and this one can be asked again.
                asked.clear()
                update()
            }

            override fun onServiceDied(dead: XposedService) = thread.execute {
                if (service === dead) {
                    service = null
                    update()
                }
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
        val bound = service ?: return@execute answer(false)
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
        val bound = service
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
            // A dying service leaves what is known as it is; its death notice brings an update. A
            // framework without API 102 ends up here too. It gets no notice of its own, because
            // LSPosed's manager already shows the API each module needs.
            return
        }
        val reloading = _state.value.running.filterValues { it == RunningCopy.RELOADING }.keys
        _state.value = answer
        if (reloading.any { answer.running[it] != RunningCopy.RELOADING }) { val _ = _reloaded.trySend(Unit) }
        // The framework announces the end only of the reloads this app asked for.
        if (RunningCopy.RELOADING in answer.running.values) main.postDelayed({ refresh() }, RELOAD_POLL_MS)
    }

    /**
     * The framework reloads the module in place as the app is updated. A process it did not get to is
     * asked to reload here, once per service, so a restart is left for one that refuses or cannot.
     */
    private fun copyIn(bound: XposedService, target: HookedTarget): RunningCopy = when (target.state) {
        HookedTarget.State.UP_TO_DATE -> RunningCopy.CURRENT
        HookedTarget.State.RELOADING -> RunningCopy.RELOADING
        HookedTarget.State.STALE -> if (reload(bound, target)) RunningCopy.RELOADING else RunningCopy.OUTDATED
        HookedTarget.State.FAILED -> RunningCopy.OUTDATED
    }

    /** Asks [target] to reload unless this service has been asked before. Whether the result is still to come. */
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
