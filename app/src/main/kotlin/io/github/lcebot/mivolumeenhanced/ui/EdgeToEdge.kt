package io.github.lcebot.mivolumeenhanced.ui

import android.app.Activity
import androidx.core.view.WindowCompat

/**
 * Draws the window behind the system bars. The icons on the bars are toned by AppTheme from
 * what lies under them, so they are left alone here.
 */
fun Activity.drawEdgeToEdge() {
    WindowCompat.enableEdgeToEdge(window)
}
