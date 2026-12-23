@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.lcebot.mivolumeenhanced.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import io.github.lcebot.mivolumeenhanced.Verdict

/**
 * The switch of the module's one feature, above everything it governs, the way the system's settings
 * put a main switch at the top of a page. It fills with the primary container while it is on, so the
 * state reads from across the room.
 */
@Composable
internal fun MainSwitch(title: String, supporting: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = rememberHaptics()
    val colors = MaterialTheme.colorScheme
    val supportingColor by animateColorAsState(
        if (on) colors.onPrimaryContainer else colors.onSurfaceVariant,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "main-switch-supporting",
    )
    SegmentedListItem(
        onClick = {
            haptics.toggle(!on)
            onChange(!on)
        },
        shapes = ListItemDefaults.shapes(shape = segmentShape(0, 1)),
        // Only where the colours are going: an item that takes clicks moves its own, container and text
        // on one spring, and would trail a colour that is already moving.
        colors = ListItemDefaults.segmentedColors(
            containerColor = if (on) colors.primaryContainer else colors.surfaceContainerHighest,
            contentColor = if (on) colors.onPrimaryContainer else colors.onSurface,
        ),
        contentPadding = ROW_PADDING,
        verticalAlignment = Alignment.CenterVertically,
        trailingContent = { Switch(checked = on, onCheckedChange = null) },
        supportingContent = { Text(supporting, color = supportingColor) },
        modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(on)
        },
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * A setting with a few options, side by side under its title, over the [description] of the chosen
 * one, which crossfades as the choice moves. It takes no clicks itself; its buttons do.
 */
@Composable
internal fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    description: (T) -> Int,
    shape: Shape,
    onSelect: (T) -> Unit,
) {
    SegmentedListItem(
        shapes = ListItemDefaults.shapes(shape = shape),
        colors = segmentColors(),
        contentPadding = ROW_PADDING,
        supportingContent = {
            Column(
                verticalArrangement = Arrangement.spacedBy(CONTROL_GAP),
                modifier = Modifier.padding(top = CONTROL_GAP),
            ) {
                ConnectedChoice(options, selected, label, onSelect)
                CrossfadeLabel(
                    stringResource(description(selected)),
                    alignment = Alignment.TopStart,
                    label = "choice-description",
                ) { Text(it) }
            }
        },
    ) {
        Text(title)
    }
}

/**
 * What keeps the module from working, with the way to fix it where the app can help. The icon and the
 * fix share one colour, so the fix reads as part of what it fixes; the icon and the texts crossfade
 * as the state changes, the fix folds away toward the end when the new state has none, and the row
 * resizes with them.
 */
@Composable
internal fun NoticeRow(title: String, detail: String, verdict: Verdict, @StringRes action: Int?, onAction: () -> Unit) {
    val haptics = rememberHaptics()
    val motion = MaterialTheme.motionScheme
    val tint by animateColorAsState(verdict.color(), motion.fastEffectsSpec(), label = "notice-tint")
    // Leaving, the button keeps its label.
    val shownAction = lastNonNull(action)
    SegmentedListItem(
        shapes = ListItemDefaults.shapes(shape = segmentShape(0, 1)),
        colors = segmentColors(),
        contentPadding = ROW_PADDING,
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = {
            CrossfadeLabel(verdict, label = "notice-icon") { shown ->
                Icon(
                    painterResource(shown.icon()),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(shown.iconSize()),
                )
            }
        },
        trailingContent = {
            // On the pace the detail beside it crossfades at, which takes the room the button gives up.
            AnimatedVisibility(
                visible = action != null,
                enter = fadeIn(motion.fastEffectsSpec()) + expandHorizontally(motion.fastSpatialSpec()),
                exit = fadeOut(motion.fastEffectsSpec()) + shrinkHorizontally(motion.fastSpatialSpec()),
            ) {
                if (shownAction != null) {
                    TextButton(
                        onClick = { haptics.tap(); onAction() },
                        colors = ButtonDefaults.textButtonColors(contentColor = tint),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(shownAction)) }
                }
            }
        },
        supportingContent = {
            CrossfadeLabel(detail, alignment = Alignment.TopStart, label = "notice-detail") { Text(it) }
        },
    ) {
        CrossfadeLabel(title, alignment = Alignment.TopStart, label = "notice-title") { Text(it) }
    }
}
