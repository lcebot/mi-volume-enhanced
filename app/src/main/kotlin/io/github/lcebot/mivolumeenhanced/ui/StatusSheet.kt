@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.lcebot.mivolumeenhanced.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.lcebot.mivolumeenhanced.ModuleState
import io.github.lcebot.mivolumeenhanced.R
import io.github.lcebot.mivolumeenhanced.ReportItem
import io.github.lcebot.mivolumeenhanced.ScopePhase
import io.github.lcebot.mivolumeenhanced.ScopeState
import io.github.lcebot.mivolumeenhanced.Verdict

/**
 * What stands behind the status chip, shown when it is tapped: for each scope, whether the module is
 * loaded there, and what each hook last concluded. A sheet rather than a page, because it is
 * supplementary content to glance at and dismiss. It renders the same [ModuleState] the chip does, so
 * the two never disagree.
 */
@Composable
internal fun StatusSheet(module: ModuleState, onDismiss: () -> Unit, onCopy: (ScopeState) -> Unit) {
    val closer = rememberSheetCloser(onDismiss)
    ModalSheet(closer) {
        SheetColumn(PaddingValues(start = PAGE_SIDE, end = PAGE_SIDE, bottom = PAGE_BOTTOM)) {
            // The hint sits under the title, not at the foot: a sheet arrives from the bottom edge, so
            // its last line is the one a partly drawn sheet cuts off.
            Column(Modifier.padding(start = LIST_TEXT_INSET, end = LIST_TEXT_INSET, bottom = SECTION_GAP)) {
                Text(
                    stringResource(R.string.sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SectionNote(stringResource(R.string.sheet_tap_to_copy), Modifier.padding(top = 4.dp))
            }
            Section(title = null, first = true) {
                module.scopes.forEach { scope ->
                    row { shape -> ScopeCard(scope, shape, onCopy = { onCopy(scope) }) }
                }
            }
        }
    }
}

/**
 * One scope. The whole card copies its report. The verdict sits on the name's line, so the cards can
 * be told apart without reading them, and the fields below it change where they are while their labels
 * stay the same, and crossfade as others take their place.
 */
@Composable
private fun ScopeCard(scope: ScopeState, shape: Shape, onCopy: () -> Unit) {
    val haptics = rememberHaptics()
    val copyLabel = stringResource(R.string.card_copy)
    val copyIt = {
        // Copying is an outcome, so it gets the confirming feel rather than a press tick.
        haptics.confirm()
        onCopy()
    }
    SegmentedListItem(
        onClick = copyIt,
        shapes = ListItemDefaults.shapes(shape = shape),
        colors = segmentColors(),
        contentPadding = ROW_PADDING,
        modifier = Modifier
            .fillMaxWidth()
            // Nothing in the card's own text says what pressing it does, so the click is named.
            .semantics {
                onClick(label = copyLabel) {
                    copyIt()
                    true
                }
            },
        supportingContent = {
            CrossfadeLabel(
                targetState = fieldsOf(scope),
                contentKey = { fields -> fields.map { it.label } },
                alignment = Alignment.TopStart,
                label = "scope-fields",
                modifier = Modifier.padding(top = 4.dp),
            ) { fields ->
                // A field is closer to its neighbours than the fields are to the name, which is what
                // makes them read as one block under it.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    fields.forEach { FieldRow(it) }
                }
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(scopeName(scope.pkg)), modifier = Modifier.weight(1f))
            CrossfadeLabel(scope.verdict, label = "scope-verdict") { verdict -> VerdictIcon(verdict) }
        }
    }
}

/**
 * The icon of a verdict, in a box no taller than the name's line, so that no icon changes the card's
 * height or its own place in it.
 */
@Composable
private fun VerdictIcon(verdict: Verdict) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(24.dp)) {
        Icon(
            painterResource(verdict.icon()),
            contentDescription = null,
            tint = verdict.color(),
            modifier = Modifier.size(verdict.lineIconSize()),
        )
    }
}

/**
 * A labelled value. Codes rather than words, such as a feature's id, are monospace, since they are
 * identifiers to search the source for.
 */
@Immutable
private data class Field(
    val label: String,
    val value: String,
    val verdict: Verdict = Verdict.GOOD,
    val monoLabel: Boolean = false,
    val monoValue: Boolean = false,
)

/** The fields of a card: where the scope stands, then what it reported, problems first. */
@Composable
private fun fieldsOf(scope: ScopeState): List<Field> {
    val report = scope.currentReport
    val status = Field(
        stringResource(R.string.field_status),
        stringResource(scope.phase.text()),
        // What is wrong inside a loaded scope is told by the fields below.
        verdict = if (scope.phase == ScopePhase.LOADED) Verdict.GOOD else scope.verdict,
    )
    if (report == null) return listOf(status)
    return listOf(
        status,
        Field(stringResource(R.string.field_version), report.version),
        Field(stringResource(R.string.field_pid), report.pid.toString(), monoValue = true),
    ) + report.items
        .sortedBy { if (it.failed) 0 else if (it.isProblem) 1 else 2 }
        .map { reportField(it) }
}

/**
 * A report item as a field. A feature's id is the label and its verdict the value. A problem is keyed
 * by its message, which is too long for the label column, so there the verdict is the label and the
 * message leads the value. Ids and details stay as the hooks wrote them, since the point of a card is
 * to be copied into a bug report.
 */
@Composable
private fun reportField(item: ReportItem): Field {
    val (state, verdict) = when (item.state) {
        "OK" -> R.string.state_ok to Verdict.GOOD
        "WAITING" -> R.string.state_waiting to Verdict.CHECKING
        "WARNING" -> R.string.state_warning to Verdict.ATTENTION
        else -> R.string.state_failed to Verdict.PROBLEM
    }
    val count = if (item.count > 0) " (${item.count})" else ""
    val detail = if (item.detail.isNotEmpty()) "\n" + item.detail else ""
    return if (item.isProblemMessage) Field(stringResource(state), item.id + count + detail, verdict)
    else Field(item.id, stringResource(state) + count + detail, verdict, monoLabel = true)
}

@StringRes
private fun ScopePhase.text(): Int = when (this) {
    ScopePhase.UNKNOWN -> R.string.status_checking
    ScopePhase.NOT_DETECTED -> R.string.status_not_detected
    ScopePhase.OUT_OF_SCOPE -> R.string.status_out_of_scope
    ScopePhase.NOT_LOADED -> R.string.status_restart
    ScopePhase.OUTDATED -> R.string.status_outdated
    ScopePhase.LOADED -> R.string.status_loaded
}

/**
 * The label column has a minimum width, not a fixed one: at a large font scale a fixed column clips
 * the label, and a label pushing its value right is a smaller problem than one that cannot be read.
 */
@Composable
private fun FieldRow(field: Field) {
    Row {
        Text(
            text = field.label,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = if (field.monoLabel) FontFamily.Monospace else null,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .widthIn(min = 84.dp)
                .padding(end = 8.dp)
                .alignByBaseline(),
        )
        Text(
            text = field.value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (field.monoValue) FontFamily.Monospace else null,
            color = field.verdict.textColor(),
            modifier = Modifier.weight(1f).alignByBaseline(),
        )
    }
}

/** A value that is fine reads as ordinary text, and one still open recedes; only the rest is coloured. */
@Composable
private fun Verdict.textColor(): Color = when (this) {
    Verdict.GOOD -> MaterialTheme.colorScheme.onSurface
    Verdict.CHECKING -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> color()
}
