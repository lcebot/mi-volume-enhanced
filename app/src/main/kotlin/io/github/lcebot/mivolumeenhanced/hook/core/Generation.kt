package io.github.lcebot.mivolumeenhanced.hook.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * This copy of the module's code in the process. An update of the module loads the next copy next to
 * it, without a restart of the process, and the framework removes only this one's hooks. Whatever
 * else this copy left in the process, such as receivers, threads and observers, is let go of here
 * first; otherwise both copies would act side by side, and the old one could never be collected.
 */
object Generation {
    private const val MAIN_THREAD_WAIT_MS = 5_000L

    private val held = ArrayList<() -> Unit>()

    /** Set once the next copy takes over. A call still under way in this one then stands down. */
    @Volatile
    var retired = false
        private set

    /** Has [release] run as this copy retires, or at once if it already has. */
    fun onRetire(release: () -> Unit) {
        val late = synchronized(held) {
            if (!retired) held += release
            retired
        }
        if (late) quietly(release)
    }

    /**
     * Runs [first], then everything held, on the main thread, where the receivers and the views live,
     * so none of them is in the middle of a call. Returns false, with nothing let go of, if the main
     * thread does not get to it in time.
     */
    fun retire(first: () -> Unit): Boolean = onMainThread {
        quietly(first)
        val releases = synchronized(held) {
            retired = true
            held.toList().also { held.clear() }
        }
        releases.asReversed().forEach(::quietly)
        ProcessContext.main.removeCallbacksAndMessages(null)
    }

    private fun quietly(release: () -> Unit) {
        try {
            release()
        } catch (t: Throwable) {
            HookLog.w("not released before a hot reload", t)
        }
    }

    private fun onMainThread(block: () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return true
        }
        // Whoever claims it first decides: the main thread to run it, or this one to give it up.
        val claimed = AtomicBoolean()
        val done = CountDownLatch(1)
        ProcessContext.main.post {
            if (!claimed.compareAndSet(false, true)) return@post
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        if (done.await(MAIN_THREAD_WAIT_MS, TimeUnit.MILLISECONDS)) return true
        if (claimed.compareAndSet(false, true)) return false
        done.await()
        return true
    }
}

/** Registers [receiver] for as long as this copy of the module is the current one. */
fun Context.listen(receiver: BroadcastReceiver, filter: IntentFilter, flags: Int) {
    registerReceiver(receiver, filter, flags)
    Generation.onRetire { unregisterReceiver(receiver) }
}
