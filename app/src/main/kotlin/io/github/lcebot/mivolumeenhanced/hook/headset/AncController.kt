package io.github.lcebot.mivolumeenhanced.hook.headset

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.widget.Toast
import io.github.lcebot.mivolumeenhanced.Protocol
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.Generation
import io.github.lcebot.mivolumeenhanced.hook.core.HookLog
import io.github.lcebot.mivolumeenhanced.hook.core.HookOptions
import io.github.lcebot.mivolumeenhanced.hook.core.MethodRef
import io.github.lcebot.mivolumeenhanced.hook.core.guarded
import io.github.lcebot.mivolumeenhanced.hook.core.listen
import io.github.lcebot.mivolumeenhanced.hook.core.localized
import io.github.lcebot.mivolumeenhanced.hook.core.postGuarded
import io.github.lcebot.mivolumeenhanced.hook.systemui.ModeIsland
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the ANC row shows. [available] is false when no supported headset is connected, and [next] is
 * the mode a tap leads to.
 */
data class AncState(val available: Boolean, val mode: AncMode, val next: AncMode)

/**
 * Finds the connected headset that supports noise control, reads and changes its mode, and
 * publishes the result to every ANC row in SystemUI. All Bluetooth and binder work runs on its own
 * thread; listeners are called on the main thread.
 */
class AncController private constructor(private val context: Context) {
    private val main = Handler(context.mainLooper)
    private val worker = Handler(HandlerThread("mve-anc").apply { start() }.looper)
    private val listeners = CopyOnWriteArrayList<(AncState) -> Unit>()

    private val miui = MiuiHeadset { service }
    private val airPods = AirPods(context)
    private val sony = Sony(context)
    private val oppo = Oppo(context)

    @Volatile private var service: IBinder? = null
    @Volatile private var binding = false

    /** Whether an accepted binding is held and has to be let go of. Main thread only. */
    private var bound = false
    @Volatile private var device: BluetoothDevice? = null
    @Volatile private var backend: Backend = miui
    @Volatile private var mode = AncMode.OFF

    /**
     * Address of the headset whose support was already confirmed. Every panel show refreshes, and
     * repeating checkSupport each time is wasted IPC. Only backends whose support depends on the
     * headset alone are cached; any Bluetooth broadcast clears it.
     */
    @Volatile private var confirmed: String? = null
    private var epoch = 0

    /** A mode asked for with a tap, which the headset has until [until] to change to. */
    private class Pending(val address: String, val mode: AncMode, val until: Long)

    /** Worker only. */
    private var pending: Pending? = null

    /** OppoPods state reports by address ("" when a report has none), newest last. Worker only. */
    private val oppoReports = LinkedHashMap<String, Pair<AncMode, Long>>()
    private var oppoRescanAt = 0L
    private var oppoProbeAt = 0L

    /** Until when a headset shown through OppoPods waits for a new report, null while it has one. Worker only. */
    private var oppoAnswerBy: Long? = null

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Protocol.ACTION_OPPO_STATE)
        }
        context.listen(object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != Protocol.ACTION_OPPO_STATE) {
                    invalidate()
                    refresh()
                } else if (sentFromPackage == Protocol.BLUETOOTH) {
                    // The receiver has to be exported for it, but only the extension forwards the state.
                    onOppoState(intent)
                }
            }
        }, filter, Context.RECEIVER_EXPORTED)
        HookOptions.addListener { worker.postGuarded("options not applied to the row") { publish(device, mode) } }
        Generation.onRetire(::release)
    }

    /** Runs on the main thread, as the binding does, so no binding can follow it. */
    private fun release() {
        main.removeCallbacksAndMessages(null)
        worker.looper.quit()
        if (bound) context.unbindService(connection)
    }

    fun addListener(listener: (AncState) -> Unit) {
        listeners += listener
        show(listener, state())
        refresh()
    }

    /** Each on its own, so that one panel that fails does not keep the others from showing it. */
    private fun show(listener: (AncState) -> Unit, state: AncState) = guarded("row not updated") { listener(state) }

    /** The state as last published, for a reader that needs it before its listener is added. */
    fun current(): AncState = state()

    fun removeListener(listener: (AncState) -> Unit) {
        listeners -= listener
    }

    fun refresh() {
        ensureBound()
        worker.removeCallbacks(refreshTask)
        worker.post(refreshTask)
    }

    fun toggle() {
        ensureBound()
        worker.postGuarded("switching the listening mode failed") {
            val target = resolve()
            if (target == null) {
                toast(context.localized("No compatible headset connected", "未找到已连接的兼容耳机"))
                publish(null, AncMode.OFF)
                return@postGuarded
            }
            val current = settled(target, backend.read(target))
            val next = next(current)
            Diagnostics.hit("anc_switch", "${backend.javaClass.simpleName}: $current to $next")
            if (!backend.change(target, next)) {
                toast(context.localized("Could not switch the listening mode", "降噪模式切换失败"))
                refresh()
                return@postGuarded
            }
            pending = Pending(target.address, next, SystemClock.uptimeMillis() + SETTLE_MS)
            publish(target, next)
            if (HookOptions.current.island) ModeIsland.show(context, next)
            worker.removeCallbacks(refreshTask)
            worker.postDelayed(refreshTask, SETTLE_MS)
        }
    }

    fun disconnect() {
        worker.postGuarded("disconnect failed") {
            val target = device?.takeIf { isConnected(it) } ?: resolve()
            if (target == null) {
                toast(context.localized("No headset connected", "未找到已连接的耳机"))
                publish(null, AncMode.OFF)
                return@postGuarded
            }
            try {
                val result = DISCONNECT.call(target)
                if (result == false || (result is Int && result != 0)) error("disconnect returned $result")
                worker.postDelayed(refreshTask, 700)
                worker.postDelayed(refreshTask, 1600)
            } catch (t: Throwable) {
                HookLog.e("disconnect failed", t)
                toast(context.localized("Could not disconnect the headset", "断开连接失败"))
            }
        }
    }

    private fun next(current: AncMode): AncMode = when (current) {
        AncMode.NOISE_CANCELLING -> if (backend.supportsTransparency) AncMode.TRANSPARENCY else AncMode.OFF
        AncMode.TRANSPARENCY -> if (HookOptions.current.cycleIncludesOff) AncMode.OFF else AncMode.NOISE_CANCELLING
        AncMode.OFF -> AncMode.NOISE_CANCELLING
    }

    private val refreshTask: Runnable = Runnable { guarded("headset refresh failed") { refreshNow() } }

    private fun refreshNow() {
        val target = resolve()
        publish(target, if (target == null) AncMode.OFF else settled(target, backend.read(target)))
        // Whatever is still waited for is looked at again when its time is up.
        val next = listOfNotNull(pending?.until, oppoAnswerBy).minOrNull() ?: return
        worker.postDelayed(refreshTask, (next - SystemClock.uptimeMillis()).coerceAtLeast(0))
    }

    /**
     * The mode to show for [target], given the one it [reported], if any. A headset takes a moment to
     * change its mode and reports the old one until then, so the mode just asked for stands until its
     * time is up. A report of that very mode does not end the wait: after quick taps that lead back to
     * the first mode, it can be from before them.
     */
    private fun settled(target: BluetoothDevice, reported: AncMode?): AncMode {
        pending?.let { if (it.address == target.address && SystemClock.uptimeMillis() < it.until) return it.mode }
        pending = null
        return reported ?: mode
    }

    private fun state() = AncState(
        available = device != null && HookOptions.current.ancRow,
        mode = mode,
        next = next(mode),
    )

    private fun publish(target: BluetoothDevice?, newMode: AncMode) {
        device = target
        if (target == null) {
            pending = null
            oppoAnswerBy = null
        }
        mode = if (target == null) AncMode.OFF else newMode
        val state = state()
        Diagnostics.record(
            "anc", if (state.available) Diagnostics.State.OK else Diagnostics.State.WAITING,
            when {
                !HookOptions.current.ancRow -> "turned off in settings"
                target == null -> "no compatible headset connected"
                else -> "${backend.javaClass.simpleName} mode=${state.mode}"
            },
        )
        main.post { listeners.forEach { show(it, state) } }
    }

    // ---------------------------------------------------------------- device discovery

    private fun resolve(): BluetoothDevice? {
        if (service == null) return null
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            HookLog.e("SystemUI lacks BLUETOOTH_CONNECT")
            return null
        }
        val startedAt = synchronized(this) { epoch }
        device?.takeIf { isConnected(it) }?.let { cached ->
            if (cached.address == confirmed) return cached
            if (classify(cached)) return cached.also { remember(it, startedAt) }
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!hasAudioConnection(adapter)) return null
        val bonded = runCatching { adapter.bondedDevices }.getOrNull() ?: return null
        return bonded.firstOrNull { isConnected(it) && classify(it) }?.also { remember(it, startedAt) }
    }

    private fun remember(target: BluetoothDevice, startedAt: Int) = synchronized(this) {
        if (epoch == startedAt) confirmed = if (backend.stable) target.address else null
    }

    private fun invalidate() = synchronized(this) {
        epoch++
        confirmed = null
    }

    /** Decides whether [target] has controllable noise control, and sets [backend] when it does. */
    private fun classify(target: BluetoothDevice): Boolean {
        val support = miui.checkSupport(target) ?: return false
        val name = normalizedName(context, target)
        if (!miui.declaresAnc(support)) {
            // Reported by OppoPods itself, so there is nothing to ask it for.
            if (isOppoControlled(target)) return accept(oppo, target, askState = false)
            if (support.isBlank() && airPods.supportsNoiseControl(target)) return accept(airPods, target)
            requestOppoStatus()
            return awaitsOppoReport(target)
        }
        // Sony headsets get a support string whose first field is their own address.
        if (support.startsWith(target.address + ",", ignoreCase = true)) {
            return if (sony.supportsNoiseControl(target)) accept(sony, target) else false
        }
        name?.let(Huawei::routeFor)?.let { return accept(Huawei(context, it), target) }
        if (name != null && name.contains("oppo")) return accept(oppo, target)
        if (name != null && Huawei.lacksAnc(name)) return false
        return accept(miui, target)
    }

    private fun accept(chosen: Backend, target: BluetoothDevice, askState: Boolean = true): Boolean {
        backend = chosen
        oppoAnswerBy = null
        if (chosen is AirPods) chosen.observe(worker, ::onAirPodsMode)
        if (chosen is Oppo) {
            oppoReportFor(target)?.let { mode = it.first }
            if (askState) requestOppoStatus()
        }
        return true
    }

    private fun isConnected(target: BluetoothDevice) = IS_CONNECTED.call(target) == true

    /**
     * No connected audio profile means no headset in use, so the isConnected call per bonded device
     * can be skipped. A profile in any other state, or one that cannot be read, still allows it.
     */
    private fun hasAudioConnection(adapter: BluetoothAdapter?): Boolean {
        adapter ?: return false
        return runCatching {
            adapter.isEnabled && AUDIO_PROFILES.any {
                adapter.getProfileConnectionState(it) != BluetoothProfile.STATE_DISCONNECTED
            }
        }.getOrDefault(true)
    }

    // ---------------------------------------------------------------- AirPods

    /** Runs on the worker. Before a headset is published, the refresh under way reads its mode. */
    private fun onAirPodsMode(address: String, reported: AncMode) {
        val current = device ?: return
        if (backend === airPods && address.equals(current.address, ignoreCase = true)) publish(current, settled(current, reported))
    }

    // ---------------------------------------------------------------- OppoPods

    private fun onOppoState(intent: Intent) {
        val reported = Oppo.statusToMode(intent.getIntExtra(Protocol.EXTRA_OPPO_STATUS, 0)) ?: return
        val address = intent.getStringExtra(Protocol.EXTRA_OPPO_ADDRESS)
        worker.postGuarded("OppoPods state not applied") {
            val key = address?.uppercase().orEmpty()
            oppoReports.remove(key)
            oppoReports[key] = reported to SystemClock.elapsedRealtime()
            val now = SystemClock.elapsedRealtime()
            oppoReports.entries.removeAll { now - it.value.second > OPPO_FRESH_MS }
            while (oppoReports.size > 4) oppoReports.remove(oppoReports.keys.first())

            val current = device
            if (current == null) {
                // The state may arrive before the headset was classified, for example right after a
                // SystemUI restart: scan again instead of dropping it.
                if (now - oppoRescanAt > OPPO_THROTTLE_MS) {
                    oppoRescanAt = now
                    refresh()
                }
                return@postGuarded
            }
            // A report without an address does not say whose it is, so it only counts for a headset
            // that OppoPods controls.
            val about = if (address.isNullOrBlank()) backend === oppo else address.equals(current.address, ignoreCase = true)
            if (about) publish(current, settled(current, reported))
        }
    }

    /**
     * The address in a fresh report decides; a report without address only counts for a headset
     * named OPPO, since it cannot be attributed otherwise. Stale reports expire, so a removed module
     * cannot keep the row open.
     */
    private fun isOppoControlled(target: BluetoothDevice): Boolean {
        if (oppoReports[target.address.uppercase()]?.let(::fresh) == true) return true
        return oppoReports[""]?.let(::fresh) == true && normalizedName(context, target)?.contains("oppo") == true
    }

    /**
     * OppoPods asks the headset regularly, but not while the phone sleeps, so the last report can be
     * stale when the panel opens. A headset already shown through it keeps its row while a new report
     * is on its way, and loses it if none comes.
     */
    private fun awaitsOppoReport(target: BluetoothDevice): Boolean {
        if (backend !== oppo || device?.address != target.address) return false
        val now = SystemClock.uptimeMillis()
        val by = oppoAnswerBy ?: (now + OPPO_ANSWER_MS).also { oppoAnswerBy = it }
        return now < by
    }

    private fun oppoReportFor(target: BluetoothDevice) =
        (oppoReports[target.address.uppercase()] ?: oppoReports[""])?.takeIf(::fresh)

    private fun fresh(report: Pair<AncMode, Long>) = SystemClock.elapsedRealtime() - report.second <= OPPO_FRESH_MS

    private fun requestOppoStatus() {
        val now = SystemClock.elapsedRealtime()
        if (now - oppoProbeAt < OPPO_THROTTLE_MS) return
        oppoProbeAt = now
        oppo.requestStatus()
    }

    // ---------------------------------------------------------------- service binding

    private fun ensureBound() {
        if (service != null || binding) return
        binding = true
        main.postGuarded("headset service not bound") {
            if (Generation.retired) return@postGuarded
            val accepted = runCatching {
                context.bindService(
                    Intent(MiuiHeadset.SERVICE_ACTION).setPackage(MiuiHeadset.SERVICE_PACKAGE),
                    connection, Context.BIND_AUTO_CREATE,
                )
            }.onFailure { HookLog.e("bind headset service", it) }.getOrDefault(false)
            if (accepted) {
                bound = true
            } else {
                unbind()
                binding = false
                serviceLost()
            }
        }
    }

    /** The platform also keeps track of a refused or dead connection until it is unbound. Main thread only. */
    private fun unbind() {
        bound = false
        val _ = runCatching { context.unbindService(connection) }
    }

    /** On the worker, after a refresh that may still be under way and would publish the headset again. */
    private fun serviceLost() = worker.postGuarded("headset service loss not published") {
        if (service == null) publish(null, AncMode.OFF)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            binding = false
            service = binder
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            binding = false
            invalidate()
            serviceLost()
        }

        override fun onBindingDied(name: ComponentName) {
            onServiceDisconnected(name)
            unbind()
            ensureBound()
        }
    }

    private fun toast(message: String) = main.postGuarded("message not shown") {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val OPPO_FRESH_MS = 120_000L
        private const val OPPO_THROTTLE_MS = 1_500L
        private const val OPPO_ANSWER_MS = 1_500L

        /** How long a headset may take to change to the mode it was asked for, and to report it. */
        private const val SETTLE_MS = 2_500L
        private val AUDIO_PROFILES = intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.LE_AUDIO)
        private val IS_CONNECTED = MethodRef("isConnected")
        private val DISCONNECT = MethodRef("disconnect")

        @Volatile private var instance: AncController? = null

        fun get(context: Context): AncController = instance ?: synchronized(this) {
            instance ?: AncController(context.applicationContext ?: context).also { instance = it }
        }
    }
}
