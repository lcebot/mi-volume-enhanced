package io.github.lcebot.mivolumeenhanced

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModuleStateTest {
    private val reached = FrameworkState(reached = true, name = "LSPosed", scope = setOf(A, B))
    private val silent = ScopeAnswer(alive = false)
    private val loaded = ScopeAnswer(alive = true, report = report())

    private fun report(vararg states: String) =
        ScopeReport("1.0.0", 1, states.mapIndexed { i, state -> ReportItem("item$i", state, "", 0) })

    private fun state(a: ScopeAnswer, b: ScopeAnswer, framework: FrameworkState = reached) =
        ModuleState.of(mapOf(A to a, B to b), framework)

    private fun assertState(headline: Headline, verdict: Verdict, outOfScope: List<String>, state: ModuleState) {
        assertEquals(headline, state.headline)
        assertEquals(verdict, state.verdict)
        assertEquals(outOfScope, state.outOfScope)
    }

    @Test
    fun everyScopeLoadedIsActive() =
        assertState(Headline.ACTIVE, Verdict.GOOD, emptyList(), state(loaded, loaded))

    @Test
    fun aLoadedModuleNeedsNoFramework() =
        assertState(Headline.ACTIVE, Verdict.GOOD, emptyList(), state(loaded, loaded, FrameworkState(reached = false)))

    @Test
    fun aScopeStillAskedKeepsChecking() =
        assertState(Headline.CHECKING, Verdict.CHECKING, emptyList(), state(ScopeAnswer(), silent, FrameworkState(reached = false)))

    @Test
    fun silenceWaitsForTheFramework() =
        assertState(Headline.CHECKING, Verdict.CHECKING, emptyList(), state(silent, silent, FrameworkState()))

    @Test
    fun silenceWithoutAFrameworkIsNoModule() =
        assertState(Headline.NO_MODULE, Verdict.PROBLEM, emptyList(), state(silent, silent, FrameworkState(reached = false)))

    @Test
    fun oneScopeAnsweringProvesTheModuleIsEnabled() =
        assertState(Headline.RESTART, Verdict.ATTENTION, emptyList(), state(loaded, silent, FrameworkState(reached = false)))

    @Test
    fun aPackageOutOfScopeIsNamed() =
        assertState(Headline.OUT_OF_SCOPE, Verdict.PROBLEM, listOf(B), state(loaded, silent, reached.copy(scope = setOf(A))))

    @Test
    fun outOfScopeComesBeforeRestart() =
        assertState(Headline.OUT_OF_SCOPE, Verdict.PROBLEM, listOf(A), state(silent, silent, reached.copy(scope = setOf(B))))

    @Test
    fun anOutdatedCopyNeedsARestartThoughItAnswers() {
        val state = state(loaded, loaded, reached.copy(running = mapOf(A to RunningCopy.OUTDATED, B to RunningCopy.CURRENT)))
        assertState(Headline.RESTART, Verdict.ATTENTION, emptyList(), state)
        assertEquals(ScopePhase.OUTDATED, state.scopes.first().phase)
    }

    @Test
    fun anUpdateBeingAppliedNeedsNoRestart() {
        val running = mapOf(A to RunningCopy.RELOADING, B to RunningCopy.CURRENT)
        assertState(Headline.CHECKING, Verdict.CHECKING, emptyList(), state(loaded, loaded, reached.copy(running = running)))
    }

    @Test
    fun theFrameworkVouchesForASilentProcess() =
        assertState(Headline.ACTIVE, Verdict.GOOD, emptyList(), state(loaded, silent, reached.copy(running = mapOf(B to RunningCopy.CURRENT))))

    @Test
    fun problemsAreCountedAcrossScopes() {
        val warned = ScopeAnswer(alive = true, report = report("OK", "WAITING", "WARNING"))
        val failed = ScopeAnswer(alive = true, report = report("WARNING", "FAILED"))
        val state = state(warned, failed)
        assertState(Headline.PROBLEMS, Verdict.PROBLEM, emptyList(), state)
        assertEquals(3, state.problemCount)
        assertState(Headline.PROBLEMS, Verdict.ATTENTION, emptyList(), state(warned, loaded))
    }

    @Test
    fun anOldReportSaysNothingAboutAScopeNotLoaded() {
        val state = state(loaded, ScopeAnswer(alive = false, report = report("FAILED")))
        assertEquals(0, state.problemCount)
        assertNull(state.scopes.last().currentReport)
    }

    private companion object {
        const val A = "scope.a"
        const val B = "scope.b"
    }
}
