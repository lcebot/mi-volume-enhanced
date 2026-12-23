@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.lcebot.mivolumeenhanced.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lcebot.mivolumeenhanced.Headline
import io.github.lcebot.mivolumeenhanced.MainViewModel
import io.github.lcebot.mivolumeenhanced.ModuleState
import io.github.lcebot.mivolumeenhanced.Options
import io.github.lcebot.mivolumeenhanced.Placement
import io.github.lcebot.mivolumeenhanced.R
import io.github.lcebot.mivolumeenhanced.ScopePhase
import io.github.lcebot.mivolumeenhanced.Verdict
import io.github.lcebot.mivolumeenhanced.reportText

/**
 * The one page of the app, under a collapsing top app bar whose only action is the module's status.
 * The switch of the noise control comes first, what keeps the module from working right under it as a
 * notice with its fix, then the options of the noise control, which fold away while it is off, and
 * last what concerns the module itself.
 */
@Composable
internal fun MainScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val topBar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val module by vm.module.collectAsStateWithLifecycle()
    val options by vm.options.collectAsStateWithLifecycle()
    val iconHidden by vm.iconHidden.collectAsStateWithLifecycle()
    var sheetOpen by rememberSaveable { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    // The notice changes with the scope, which says the rest.
    LaunchedEffect(vm) {
        vm.scopeAnswers.collect { added -> if (added) haptics.confirm() else haptics.reject() }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(topBar.nestedScrollConnection),
        // The bar takes its own inset and the page below adds the rest, so the containers run to the
        // screen edges and nothing between them is displaced.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = { StatusChip(module, onClick = { sheetOpen = true }) },
                scrollBehavior = topBar,
            )
        },
    ) { inner ->
        // No arranged spacing: each block carries its own gap, so a block that folds away takes its gap
        // with it inside the same animation instead of dropping it at the end.
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(inner)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding()
                .padding(start = PAGE_SIDE, end = PAGE_SIDE, top = PAGE_TOP, bottom = PAGE_BOTTOM)
                .readableWidth(),
        ) {
            MainSwitch(
                title = stringResource(R.string.option_anc_row),
                supporting = stringResource(R.string.option_anc_row_summary),
                on = options.ancRow,
                onChange = { vm.update(options.copy(ancRow = it)) },
            )
            Spacer(Modifier.height(SECTION_TOP))
            Reveal(value = noticeFor(module)) { notice ->
                Column {
                    NoticeRow(
                        title = notice.title,
                        detail = notice.detail,
                        verdict = notice.verdict,
                        action = notice.action,
                        onAction = { vm.requestScope(module.outOfScope) },
                    )
                    Spacer(Modifier.height(SECTION_TOP))
                }
            }
            Reveal(visible = options.ancRow) {
                Column {
                    NoiseControlOptions(options, vm::update)
                    Spacer(Modifier.height(SECTION_TOP))
                }
            }
            Section(title = stringResource(R.string.group_module), first = true) {
                row { shape ->
                    SwitchRow(
                        title = stringResource(R.string.option_hide_icon),
                        supporting = stringResource(R.string.option_hide_icon_summary),
                        checked = iconHidden,
                        shape = shape,
                        onChange = vm::hideIcon,
                    )
                }
            }
        }
    }

    if (sheetOpen) {
        StatusSheet(
            module = module,
            onDismiss = { sheetOpen = false },
            // No message of the app's own: the system confirms every clipboard write.
            onCopy = { scope ->
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), reportText(context, module, scope)))
            },
        )
    }
}

/** How the noise control behaves, under the switch that adds it and so without a header of its own. */
@Composable
private fun NoiseControlOptions(options: Options, onChange: (Options) -> Unit) {
    Section(title = null, first = true) {
        row { shape ->
            SwitchRow(
                title = stringResource(R.string.option_cycle_off),
                supporting = stringResource(if (options.cycleIncludesOff) R.string.option_cycle_off_on else R.string.option_cycle_off_off),
                checked = options.cycleIncludesOff,
                shape = shape,
                onChange = { onChange(options.copy(cycleIncludesOff = it)) },
            )
        }
        row { shape ->
            SwitchRow(
                title = stringResource(R.string.option_island),
                supporting = stringResource(R.string.option_island_summary),
                checked = options.island,
                shape = shape,
                onChange = { onChange(options.copy(island = it)) },
            )
        }
        row { shape ->
            ChoiceRow(
                title = stringResource(R.string.option_placement),
                options = Placement.entries,
                selected = options.overflowPlacement,
                label = { it.label() },
                description = { it.summary() },
                shape = shape,
                onSelect = { onChange(options.copy(overflowPlacement = it)) },
            )
        }
    }
}

@StringRes
private fun Placement.label(): Int = when (this) {
    Placement.SIDE -> R.string.placement_side
    Placement.HIDDEN -> R.string.placement_hidden
}

@StringRes
private fun Placement.summary(): Int = when (this) {
    Placement.SIDE -> R.string.placement_side_summary
    Placement.HIDDEN -> R.string.placement_hidden_summary
}

@Immutable
private data class NoticeText(val title: String, val detail: String, val verdict: Verdict, @StringRes val action: Int?)

/**
 * The notice for what keeps the module from working at all. Problems inside a scope that is loaded
 * have no fix here, so the chip counts them and its sheet tells them.
 */
@Composable
private fun noticeFor(module: ModuleState): NoticeText? {
    val (detail, action) = when (module.headline) {
        Headline.NO_MODULE -> stringResource(R.string.notice_no_module) to null
        Headline.OUT_OF_SCOPE ->
            stringResource(R.string.notice_out_of_scope, scopeNames(LocalContext.current, module.outOfScope)) to R.string.action_add
        Headline.RESTART -> stringResource(
            if (module.phase(ScopePhase.OUTDATED)) R.string.notice_outdated else R.string.notice_not_loaded,
            scopeNames(LocalContext.current, module.toRestart),
        ) to null
        else -> return null
    }
    return NoticeText(headlineText(module), detail, module.verdict, action)
}
