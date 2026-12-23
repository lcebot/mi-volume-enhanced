package io.github.lcebot.mivolumeenhanced.ui

import androidx.compose.ui.unit.dp

/*
 * Sizes for the verdicts' icons, which take each other's place, so that they look evenly large. Glyphs
 * fill their square very differently. The square root of the convex hull of a glyph's ink, as a
 * fraction of its side, says how large it looks: 0.601 for the warning triangle and 0.740 for the
 * three circles. Each icon is drawn at the size that brings that to its place's target.
 */

// In a notice, at a look of 16dp.
internal val WARNING_ICON = 26.6.dp
internal val CIRCLE_ICON = 21.6.dp

// On the line of a card's name, at 13.5dp, about as tall as the capitals beside it with their overshoot.
internal val WARNING_LINE_ICON = 22.5.dp
internal val CIRCLE_LINE_ICON = 18.2.dp
