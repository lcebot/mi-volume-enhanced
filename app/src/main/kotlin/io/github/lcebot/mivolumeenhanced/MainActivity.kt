package io.github.lcebot.mivolumeenhanced

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import io.github.lcebot.mivolumeenhanced.ui.AppTheme
import io.github.lcebot.mivolumeenhanced.ui.MainScreen
import io.github.lcebot.mivolumeenhanced.ui.drawEdgeToEdge

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawEdgeToEdge()
        setContent {
            AppTheme { MainScreen(vm) }
        }
    }
}
