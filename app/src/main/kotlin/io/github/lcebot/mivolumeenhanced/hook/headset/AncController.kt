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
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.Generation
import io.github.lcebot.mivolumeenhanced.hook.core.HookLog
import io.github.lcebot.mivolumeenhanced.hook.core.HookOptions
import io.github.lcebot.mivolumeenhanced.hook.core.MethodRef
import io.github.lcebot.mivolumeenhanced.hook.core.guarded
import io.github.lcebot.mivolumeenhanced.hook.core.listen
import io.github.lcebot.mivolumeenhanced.hook.core.localized
import io.github.lcebot.mivolumeenhanced.hook.core.postGuarded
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
    private val oppo = Oppo(context, worker, ::onReported)

    /** In the order they are asked whose a headset is. */
    private val backends = listOf(Sony(context), Huawei(context), oppo, AirPods(context, worker, ::onReported), miui)

    @Volatile private var service: IBinder? = null
    @Volatile private var binding = false

    /** Whether an accepted binding is held and has to be let go of. Main thread only. */
    private var bound = false
    @Volatile private var device: BluetoothDevice? = null
    @Volatile private var backend: Backend = miui
    @Volatile private var mode = AncMode.OFF

    /**
     * Address of the headset whose support was already confirmed. Every panel show refreshes, and
     * repeating checkSupport each time is wasted IPC. Only a claim that depends on the headset alone
     * is cached; any Bluetooth broadcast clears it.
     */
    @Volatile private var confirmed: String? = null
    private var epoch = 0

    /** A mode asked for with a tap, which the headset has until [until] to change to. */
    private class Pending(val address: String, val mode: AncMode, val until: Long)

    /** Worker only. */
    private var pending: Pending? = null

    /**
     * Until when the headset shown keeps its row although no backend is sure of it, null while one is.
     * Worker only.
     */
    private var openUntil: Long? = null
    private var rescannedAt = 0L

    /** Whether there is a row to look for a headset for. */
    private val wanted get() = HookOptions.current.ancRow

    /**
     * Also looks for a headset at once: one that was connected before this process started causes no
     * broadcast, and the first panel is created well before it is shown.
     */
    private fun start() {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        context.listen(object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                invalidate()
                refresh()
            }
        }, filter, Context.RECEIVER_EXPORTED)
        oppo.listen()
        HookOptions.addListener {
            if (!wanted) letGo()
            refresh()
        }
        Generation.onRetire(::release)
        refresh()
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

    private fun refresh() {
        ensureBound()
        worker.removeCallbacks(refreshTask)
        worker.post(refreshTask)
    }

    /** Changes to the next mode. [onSwitched] gets it on the worker thread, once the headset was asked for it. */
    fun toggle(onSwitched: (AncMode) -> Unit) {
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
            worker.removeCallbacks(refreshTask)
            worker.postDelayed(refreshTask, SETTLE_MS)
            onSwitched(next)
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
        val target = if (wanted) resolve() else null
        publish(target, if (target == null) AncMode.OFF else settled(target, backend.read(target)))
        // Whatever is still waited for is looked at again when its time is up.
        val next = listOfNotNull(pending?.until, openUntil).minOrNull() ?: return
        worker.postDelayed(refreshTask, (next - SystemClock.uptimeMillis()).coerceAtLeast(0))
    }

    /**
     * The mode to show for [target], given the one it [reported], if any. A headset takes a moment to
     * change its mode and reports the old one until then, so the mode just asked for stands until its
     * time is up. A report of that very mode does not end the wait: after quick taps that lead back to
     * the first mode, it can be from before them. A mode that cannot be read is the last one known, but
     * only of this headset.
     */
    private fun settled(target: BluetoothDevice, reported: AncMode?): AncMode {
        pending?.let { if (it.address == target.address && SystemClock.uptimeMillis() < it.until) return it.mode }
        pending = null
        return reported ?: if (device?.address == target.address) mode else AncMode.OFF
    }

    /**
     * Runs on the worker. A report without an address does not say whose it is, so it only counts for a
     * headset of the backends that send such ones.
     */
    private fun onReported(address: String?, reported: AncMode) {
        val current = device
        if (current == null) {
            // It may arrive before the headset was recognised, for example right after a System UI
            // restart: scan again instead of dropping it.
            val now = SystemClock.uptimeMillis()
            if (now - rescannedAt > RESCAN_MS) {
                rescannedAt = now
                refresh()
            }
            return
        }
        val about = if (address == null) backend === oppo else address.equals(current.address, ignoreCase = true)
        if (about) publish(current, settled(current, reported))
    }

    private fun state() = AncState(
        available = device != null && wanted,
        mode = mode,
        next = next(mode),
    )

    private fun publish(target: BluetoothDevice?, newMode: AncMode) {
        device = target
        if (target == null) {
            pending = null
            openUntil = null
        }
        mode = if (target == null) AncMode.OFF else newMode
        val state = state()
        Diagnostics.record(
            "anc", if (state.available) Diagnostics.State.OK else Diagnostics.State.WAITING,
            when {
                !wanted -> "turned off in settings"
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
        val candidate = Candidate(context, target, miui.checkSupport(target) ?: return false)
        var open: Backend? = null
        for (asked in backends) {
            when (asked.claim(candidate)) {
                Claim.YES -> {
                    backend = asked
                    openUntil = null
                    return true
                }
                Claim.UNUSABLE -> return false
                Claim.OPEN -> open = asked
                Claim.NO -> {}
            }
        }
        open?.ask()
        // A headset already shown keeps its row while a new report is on its way, and loses it if none
        // comes.
        if (open !== backend || device?.address != target.address) return false
        val now = SystemClock.uptimeMillis()
        return now < (openUntil ?: (now + ANSWER_MS).also { openUntil = it })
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

    // ---------------------------------------------------------------- service binding

    private fun ensureBound() {
        if (!wanted || service != null || binding) return
        binding = true
        main.postGuarded("headset service not bound") {
            if (Generation.retired) return@postGuarded
            if (!wanted) {
                binding = false
                return@postGuarded
            }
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

    /** Main thread only. */
    private fun letGo() {
        if (!bound) return
        unbind()
        service = null
        binding = false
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
        private const val RESCAN_MS = 1_500L

        /** How long a backend that was asked for a report may take to bring one. */
        private const val ANSWER_MS = 1_500L

        /** How long a headset may take to change to the mode it was asked for, and to report it. */
        private const val SETTLE_MS = 2_500L
        private val AUDIO_PROFILES = intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.LE_AUDIO)
        private val IS_CONNECTED = MethodRef("isConnected")
        private val DISCONNECT = MethodRef("disconnect")

        @Volatile private var instance: AncController? = null

        fun get(context: Context): AncController = instance ?: synchronized(this) {
            instance ?: AncController(context.applicationContext ?: context).also {
                // Kept only once it has started, so that the next panel tries again otherwise.
                it.start()
                instance = it
            }
        }
    }
}
