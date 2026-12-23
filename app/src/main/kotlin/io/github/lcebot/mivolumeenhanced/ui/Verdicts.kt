package io.github.lcebot.mivolumeenhanced.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import io.github.lcebot.mivolumeenhanced.Headline
import io.github.lcebot.mivolumeenhanced.ModuleState
import io.github.lcebot.mivolumeenhanced.Protocol
import io.github.lcebot.mivolumeenhanced.R
import io.github.lcebot.mivolumeenhanced.Verdict

/** The one colour of a verdict, wherever it shows: the chip's dot, a notice, a card's icon. */
@Composable
internal fun Verdict.color(): Color = when (this) {
    Verdict.CHECKING -> MaterialTheme.colorScheme.outline
    Verdict.GOOD -> MaterialTheme.colorScheme.primary
    Verdict.ATTENTION -> MaterialTheme.colorScheme.tertiary
    Verdict.PROBLEM -> MaterialTheme.colorScheme.error
}

@DrawableRes
internal fun Verdict.icon(): Int = when (this) {
    Verdict.CHECKING -> R.drawable.ic_info
    Verdict.GOOD -> R.drawable.ic_check_circle
    Verdict.ATTENTION -> R.drawable.ic_warning
    Verdict.PROBLEM -> R.drawable.ic_error
}

/** How large a notice draws the icon, so that the icons that take each other's place look evenly large. */
internal fun Verdict.iconSize(): Dp = if (this == Verdict.ATTENTION) WARNING_ICON else CIRCLE_ICON

/** The same for a card's icon, which is smaller, to sit on the line of the card's name. */
internal fun Verdict.lineIconSize(): Dp = if (this == Verdict.ATTENTION) WARNING_LINE_ICON else CIRCLE_LINE_ICON

/** The state of the module in a word or two, the same on the chip as on the notice it goes with. */
@Composable
internal fun headlineText(module: ModuleState): String = when (module.headline) {
    Headline.CHECKING -> stringResource(R.string.headline_checking)
    Headline.NO_MODULE -> stringResource(R.string.headline_no_module)
    Headline.OUT_OF_SCOPE -> stringResource(R.string.headline_out_of_scope)
    Headline.RESTART -> stringResource(R.string.headline_restart)
    Headline.PROBLEMS -> pluralStringResource(R.plurals.headline_problems, module.problemCount, module.problemCount)
    Headline.ACTIVE -> stringResource(R.string.headline_active)
}

@StringRes
internal fun scopeName(pkg: String): Int = when (pkg) {
    Protocol.SYSTEM_UI -> R.string.scope_systemui
    else -> R.string.scope_bluetooth
}

/** The names of [packages] as they read inside a sentence. */
internal fun scopeNames(context: Context, packages: List<String>): String =
    packages.map { context.getString(scopeName(it)) }.reduceOrNull { all, next -> context.getString(R.string.names_and, all, next) }.orEmpty()
