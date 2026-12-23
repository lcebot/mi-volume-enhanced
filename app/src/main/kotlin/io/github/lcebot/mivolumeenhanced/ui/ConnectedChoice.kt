// No opt-in: ToggleButton and the connected button shapes are stable APIs.
package io.github.lcebot.mivolumeenhanced.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow

/**
 * A connected button group choosing one of [options], each named by the string [label] gives it.
 * A [locked] group keeps [selected] drawn as chosen and the other options unavailable, so a choice
 * that cannot be changed reads the same way as one that can.
 */
@Composable
internal fun <T> ConnectedChoice(
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit,
    locked: Boolean = false,
    haptic: Haptics.(T) -> Unit = { step() },
) {
    val haptics = rememberHaptics()
    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, option ->
            val checked = option == selected
            ToggleButton(
                checked = checked,
                onCheckedChange = {
                    if (it) {
                        haptics.haptic(option)
                        onSelect(option)
                    }
                },
                colors = settingToggleColors(),
                enabled = !locked || checked,
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        role = Role.RadioButton
                        // The chosen option stays drawn as chosen, but cannot be changed.
                        if (locked) disabled()
                    },
            ) {
                Text(stringResource(label(option)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Unchecked toggle buttons one container role above the row they sit in. Their own default is the
 * surface container, made for a surface background; on a row already that colour they would vanish.
 */
@Composable
internal fun settingToggleColors() = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)
