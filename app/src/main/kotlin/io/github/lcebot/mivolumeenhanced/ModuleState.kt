package io.github.lcebot.mivolumeenhanced

/** One finding reported by a hooked process. */
data class ReportItem(val id: String, val state: String, val detail: String, val count: Int) {
    val failed: Boolean get() = state == "FAILED"
    val isProblem: Boolean get() = state == "WARNING" || failed

    /** Problems from the hook log are keyed by a message; feature ids never contain a space. */
    val isProblemMessage: Boolean get() = isProblem && ' ' in id
}

data class ScopeReport(val version: String, val pid: Int, val items: List<ReportItem>)

/** What a scope said for itself. [alive] is null until it has answered or let its time run out. */
data class ScopeAnswer(val alive: Boolean? = null, val report: ScopeReport? = null)

/** What runs of the module in a process, compared with the installed version. */
enum class RunningCopy {
    CURRENT,

    /** From before an update, and being replaced in place. */
    RELOADING,

    /** From before an update, and not to be replaced without a restart of the process. */
    OUTDATED,
}

/** What the LSPosed framework says about the module. */
data class FrameworkState(
    /** Whether the framework handed its service over, null while it still may. */
    val reached: Boolean? = null,
    /** The framework's name and version. */
    val name: String? = null,
    val scope: Set<String> = emptySet(),
    /** The packages the module is loaded in, and which copy of it runs there. */
    val running: Map<String, RunningCopy> = emptyMap(),
)

/** Where the module stands in one scope. */
enum class ScopePhase {
    UNKNOWN,

    /** Nothing shows that the module is enabled: LSPosed is not running, or the module is off in it. */
    NOT_DETECTED,

    /** The module is enabled, but not for this package. */
    OUT_OF_SCOPE,

    /** Enabled for this package, but not loaded in it, which happens only as its process starts. */
    NOT_LOADED,

    /** The process still runs the module from before an update, which could not be replaced in place. */
    OUTDATED,
    LOADED,
}

/** How a check came out, from still being found out to standing in the way. */
enum class Verdict { CHECKING, GOOD, ATTENTION, PROBLEM }

data class ScopeState(val pkg: String, val phase: ScopePhase, val report: ScopeReport?) {
    /** The report, unless the module is known not to be loaded: a report from before says nothing about now. */
    val currentReport: ScopeReport?
        get() = when (phase) {
            ScopePhase.UNKNOWN, ScopePhase.OUTDATED, ScopePhase.LOADED -> report
            ScopePhase.NOT_DETECTED, ScopePhase.OUT_OF_SCOPE, ScopePhase.NOT_LOADED -> null
        }

    /** The problems of a scope that is loaded now. */
    val problems: List<ReportItem>
        get() = if (phase == ScopePhase.LOADED) report?.items?.filter { it.isProblem }.orEmpty() else emptyList()

    val verdict: Verdict
        get() = when (phase) {
            ScopePhase.UNKNOWN -> Verdict.CHECKING
            ScopePhase.NOT_DETECTED, ScopePhase.OUT_OF_SCOPE -> Verdict.PROBLEM
            ScopePhase.NOT_LOADED, ScopePhase.OUTDATED -> Verdict.ATTENTION
            ScopePhase.LOADED -> when {
                problems.any { it.failed } -> Verdict.PROBLEM
                problems.isNotEmpty() -> Verdict.ATTENTION
                else -> Verdict.GOOD
            }
        }
}

/** The one finding the status chip names: the first, in the order of the entries, that applies. */
enum class Headline { CHECKING, NO_MODULE, OUT_OF_SCOPE, RESTART, PROBLEMS, ACTIVE }

/**
 * The module as a whole, judged in one place, so the chip, the notice and the status sheet always
 * agree. A scope's own answer proves that the module runs there. Why one does not answer only the
 * framework knows.
 */
data class ModuleState(val scopes: List<ScopeState>, val framework: String?) {
    val problemCount: Int get() = scopes.sumOf { it.problems.size }

    val headline: Headline
        get() = when {
            phase(ScopePhase.UNKNOWN) -> Headline.CHECKING
            phase(ScopePhase.NOT_DETECTED) -> Headline.NO_MODULE
            phase(ScopePhase.OUT_OF_SCOPE) -> Headline.OUT_OF_SCOPE
            toRestart.isNotEmpty() -> Headline.RESTART
            problemCount > 0 -> Headline.PROBLEMS
            else -> Headline.ACTIVE
        }

    /** The worst verdict of any scope, or [Verdict.CHECKING] while one is still being found out. */
    val verdict: Verdict
        get() = if (headline == Headline.CHECKING) Verdict.CHECKING else scopes.maxOf { it.verdict }

    /** The packages the module still has to be enabled for. */
    val outOfScope: List<String> get() = scopes.filter { it.phase == ScopePhase.OUT_OF_SCOPE }.map { it.pkg }

    /** The packages whose process has to start again to get the module, or its installed version. */
    val toRestart: List<String>
        get() = scopes.filter { it.phase == ScopePhase.NOT_LOADED || it.phase == ScopePhase.OUTDATED }.map { it.pkg }

    fun phase(phase: ScopePhase): Boolean = scopes.any { it.phase == phase }

    companion object {
        fun of(answers: Map<String, ScopeAnswer>, framework: FrameworkState): ModuleState {
            // A scope that answers proves the module is enabled, also when the framework never called.
            val detected = framework.reached == true || answers.values.any { it.alive == true }
            return ModuleState(
                scopes = answers.map { (pkg, answer) -> ScopeState(pkg, phaseOf(pkg, answer, framework, detected), answer.report) },
                framework = framework.name,
            )
        }

        private fun phaseOf(pkg: String, answer: ScopeAnswer, framework: FrameworkState, detected: Boolean): ScopePhase {
            val copy = framework.running[pkg]
            return when {
                // An update being applied settles within a moment, one way or the other.
                answer.alive == null || copy == RunningCopy.RELOADING -> ScopePhase.UNKNOWN
                copy == RunningCopy.OUTDATED -> ScopePhase.OUTDATED
                answer.alive || copy == RunningCopy.CURRENT -> ScopePhase.LOADED
                framework.reached == null -> ScopePhase.UNKNOWN
                !detected -> ScopePhase.NOT_DETECTED
                framework.reached && pkg !in framework.scope -> ScopePhase.OUT_OF_SCOPE
                else -> ScopePhase.NOT_LOADED
            }
        }
    }
}
