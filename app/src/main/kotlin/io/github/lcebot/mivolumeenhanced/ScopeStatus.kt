package io.github.lcebot.mivolumeenhanced

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * What each scope says for itself. A probe pings every scope, and only a process that answers counts
 * as alive, so turning the module off shows within a moment. Until a scope has answered or let its
 * time run out, its last answer stays, so asking again as the app comes back changes nothing on
 * screen that has not really changed. Everything here runs on the main thread.
 */
object ScopeStatus {
    private const val TIMEOUT_MS = 1_500L
    private const val CACHE = "scope_reports"
    private val main = Handler(Looper.getMainLooper())
    private val _answers = MutableStateFlow(Protocol.SCOPES.associateWith { ScopeAnswer() })
    val answers: StateFlow<Map<String, ScopeAnswer>> = _answers.asStateFlow()

    private val _started = Channel<Unit>(Channel.CONFLATED)

    /** Signals that a scope started with the module, so what the framework said of it is out of date. */
    val started: Flow<Unit> = _started.receiveAsFlow()

    private var nonce = 0L

    /** The scopes that have not answered the last probe yet. */
    private var waiting = emptySet<String>()

    fun probe(context: Context) {
        val app = context.applicationContext
        val round = System.nanoTime()
        nonce = round
        waiting = Protocol.SCOPES.toSet()
        // The last report of an earlier run shows until the scope sends a new one.
        _answers.update { all -> all.mapValues { (pkg, a) -> if (a.report == null) a.copy(report = cached(app, pkg)) else a } }
        for (scope in Protocol.SCOPES) {
            // A ping that cannot be sent leaves that scope unanswered, and the timeout reports it.
            try {
                app.sendIdentified(
                    Intent(Protocol.ACTION_PING).setPackage(scope)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        .putExtra(Protocol.EXTRA_NONCE, round),
                )
            } catch (_: RuntimeException) {
            }
        }
        main.postDelayed({
            if (round != nonce) return@postDelayed
            _answers.update { all -> all.mapValues { (pkg, a) -> if (pkg in waiting) a.copy(alive = false) else a } }
        }, TIMEOUT_MS)
    }

    fun accept(context: Context, intent: Intent) {
        val process = intent.getStringExtra(Protocol.EXTRA_PROCESS) ?: return
        if (process !in Protocol.SCOPES) return
        val json = intent.getStringExtra(Protocol.EXTRA_REPORT)
        val report = json?.let(::parse)
        if (json != null && report != null) {
            context.getSharedPreferences(CACHE, Context.MODE_PRIVATE).edit().putString(process, json).apply()
        }
        // A startup report carries no nonce, and proves the scope is alive as much as an answer does.
        val round = intent.getLongExtra(Protocol.EXTRA_NONCE, 0L)
        val fresh = round == 0L || round == nonce
        if (fresh) waiting = waiting - process
        _answers.update { all ->
            val before = all[process] ?: ScopeAnswer()
            all + (process to ScopeAnswer(if (fresh) true else before.alive, report ?: before.report))
        }
        if (round == 0L) { val _ = _started.trySend(Unit) }
    }

    private fun cached(context: Context, scope: String): ScopeReport? =
        context.getSharedPreferences(CACHE, Context.MODE_PRIVATE).getString(scope, null)?.let(::parse)

    private fun parse(json: String): ScopeReport? = runCatching {
        val root = JSONObject(json)
        val items = root.optJSONArray("items")
        ScopeReport(
            version = root.optString("version"),
            pid = root.optInt("pid"),
            items = (0 until (items?.length() ?: 0)).map { i ->
                val o = items!!.getJSONObject(i)
                ReportItem(o.optString("id"), o.optString("state"), o.optString("detail"), o.optInt("count"))
            },
        )
    }.getOrNull()
}

/**
 * Plain text for a bug report about one scope. The header names the app version, the device and the
 * framework, because a report pasted into an issue is read without any of them.
 */
fun reportText(context: Context, module: ModuleState, scope: ScopeState): String = buildString {
    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    appendLine("${context.getString(R.string.app_name)} $version, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
    module.framework?.let { appendLine(it) }
    append("${scope.pkg}: ${scope.phase.name.lowercase().replace('_', ' ')}")
    scope.currentReport?.let { r ->
        append(", module ${r.version}, pid ${r.pid}")
        r.items.forEach { appendLine().append("  ${it.id} [${it.state}] ${it.detail}" + if (it.count > 0) " (${it.count}x)" else "") }
    }
}

/** Startup reports and probe answers arrive here, also while no screen is open. */
class HookStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The receiver is open to every app, and only a scope itself can speak for it. The sender comes
        // first: a stranger's extras may be malformed, and then reading them throws.
        val sender = sentFromPackage
        if (sender !in Protocol.SCOPES || sender != intent.getStringExtra(Protocol.EXTRA_PROCESS)) return
        when (intent.action) {
            Protocol.ACTION_HOOK_ALIVE, Protocol.ACTION_PONG -> ScopeStatus.accept(context, intent)
        }
    }
}
