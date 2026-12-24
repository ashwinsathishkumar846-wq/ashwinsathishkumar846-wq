package com.dualcam

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.dualcam.ui.DualCamTheme
import com.dualcam.ui.screens.EditorScreen
import com.dualcam.ui.screens.MonitorScreen
import com.dualcam.ui.screens.PairingScreen
import com.dualcam.ui.screens.PrimaryScreen
import com.dualcam.ui.screens.ScriptsScreen
import com.dualcam.ui.screens.SettingsScreen
import com.dualcam.ui.screens.VoiceModelsScreen
import com.dualcam.ui.screens.WelcomeScreen
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent { DualCamTheme { Navigation() } }
    }
}

@Composable
private fun Navigation() {
    val nav = rememberNavController()
    val back: () -> Unit = { if (!nav.popBackStack()) (nav.context as? ComponentActivity)?.finish() }
    fun home() { nav.popBackStack("welcome", inclusive = false) }
    NavHost(nav, "welcome", enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
        composable("welcome") {
            WelcomeScreen(
                onPrimary = { nav.navigate("primary") { launchSingleTop = true } },
                onPair = { nav.navigate("pair") { launchSingleTop = true } },
                onMonitor = { nav.navigate("monitor") { launchSingleTop = true } },
                onScripts = { nav.navigate("scripts") }, onSettings = { nav.navigate("settings") },
            )
        }
        composable("primary") { PrimaryScreen(onScripts = { nav.navigate("scripts") }, onModels = { nav.navigate("models") }, onLeave = ::home) }
        composable("pair") { PairingScreen(onBack = back, onConnected = { nav.navigate("monitor") { popUpTo("welcome") } }) }
        composable("monitor") {
            MonitorScreen(onScripts = { nav.navigate("scripts") }, onModels = { nav.navigate("models") }, onPair = { nav.navigate("pair") { popUpTo("welcome") } }, onLeave = ::home)
        }
        composable("scripts") { ScriptsScreen(onBack = back, onEdit = { nav.navigate("editor/$it") }, onUsed = back) }
        composable("editor/{id}") { EditorScreen(onBack = back, onUsed = { nav.popBackStack("scripts", inclusive = true) }) }
        composable("settings") { SettingsScreen(onBack = back, onModels = { nav.navigate("models") }) }
        composable("models") { VoiceModelsScreen(onBack = back) }
    }
}
