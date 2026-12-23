package io.github.lcebot.mivolumeenhanced.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import io.github.lcebot.mivolumeenhanced.ModuleState

/**
 * The state of the module at a glance, in the top bar: a dot in the colour of the verdict and a word
 * or two. Tapping it opens the details. The dot changes colour and the label crossfades as the chip
 * springs to the new label's width; at the bar's end, it grows and shrinks at its start.
 *
 * The chip's arrangement keeps 8dp after the label for a trailing icon it has none of, so the padding
 * at its end is 4dp less than at its start, which leaves 12dp of outline on either side of what it
 * shows.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StatusChip(module: ModuleState, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val dot by animateColorAsState(module.verdict.color(), MaterialTheme.motionScheme.fastEffectsSpec(), label = "status-dot")
    AssistChip(
        onClick = {
            haptics.tap()
            onClick()
        },
        label = { StatusLabel(headlineText(module)) },
        leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(dot)) },
        colors = AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
        // The bar keeps 4dp at its end, and an action icon sits a further 12dp in, inside its 48dp
        // button: 12dp more puts the chip's outline on the same 16dp line as the icons and the page.
        modifier = Modifier.padding(end = 12.dp),
    )
}

/**
 * The chip's label on one line, in a box as wide as the label it is turning to, springing there from
 * the width it had. The chip sizes itself from its content's intrinsic width, and a box that is
 * resizing reports the width it has reached, so a label sized by its own content would wrap inside
 * a chip that has not caught up. Here the box gives the width outright and lets the label run past
 * it unbounded, cut at its edge while it grows.
 *
 * A spring runs past its end and back. Beyond the new width that is its bounce, but below it, it would
 * cut the new label off. So the width stays at least the new one from where it has got there, which on
 * the way down is from the start.
 *
 * Figures are tabular, so a count that changes keeps the words around it still.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusLabel(text: String) {
    val style = LocalTextStyle.current.withTabularFigures()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val target = remember(text, style, measurer, density) {
        with(density) { measurer.measure(text, style, softWrap = false, maxLines = 1).size.width.toDp() }
    }
    val width by animateDpAsState(target, MaterialTheme.motionScheme.fastSpatialSpec(), label = "status-width")
    val arrival = remember(target) { Arrival() }
    if (width >= target) arrival.reached = true
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = text,
        transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) using null },
        contentAlignment = Alignment.CenterStart,
        label = "status-label",
        modifier = Modifier
            .width(if (arrival.reached) max(width, target) else width)
            .clipToBounds()
            .wrapContentWidth(Alignment.Start, unbounded = true),
    ) { shown ->
        Text(shown, style = style, maxLines = 1, softWrap = false)
    }
}

/** Whether the label's width has got to its new value. No state, since only its own animation asks. */
private class Arrival {
    var reached = false
}
