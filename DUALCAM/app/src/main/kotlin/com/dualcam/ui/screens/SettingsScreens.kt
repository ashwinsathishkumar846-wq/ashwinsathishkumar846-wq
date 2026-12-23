package com.dualcam.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.BuildConfig
import com.dualcam.core.camera.LensFacing
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.camera.VideoResolution
import com.dualcam.data.Settings
import com.dualcam.net.Hotspot
import com.dualcam.speech.ModelCatalog
import com.dualcam.speech.ModelState
import com.dualcam.speech.SpeechModel
import com.dualcam.ui.Icons
import com.dualcam.ui.Palette
import com.dualcam.ui.Panel
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.PrompterLook
import com.dualcam.ui.QuietButton
import com.dualcam.ui.Segmented
import com.dualcam.ui.SettingsViewModel
import com.dualcam.ui.ToggleRow
import com.dualcam.ui.TopBar
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(onBack: () -> Unit, onModels: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    SettingsContent(s, vm::update, vm::clearHistory, onModels, onBack)
}

@Composable
fun SettingsContent(s: Settings, onChange: ((Settings) -> Settings) -> Unit, onClearHistory: () -> Unit, onModels: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)), horizontalAlignment = Alignment.CenterHorizontally) {
        TopBar("Settings", onBack)
        Column(Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Panel(title = "Camera") {
                Segmented(listOf(LensFacing.BACK to "Back", LensFacing.FRONT to "Front"), s.lens, { v -> onChange { it.copy(lens = v) } })
                Segmented(VideoResolution.entries.map { it to it.label }, s.resolution, { v -> onChange { it.copy(resolution = v) } })
                Segmented(listOf(24, 30, 60).map { it to "$it fps" }, s.fps, { v -> onChange { it.copy(fps = v) } })
                Note("Used the next time the camera opens. If the camera cannot do it, DUALCAM picks the closest format and tells you.")
            }
            Panel(title = "Recording") {
                ToggleRow("Record sound", s.recordAudio, { v -> onChange { it.copy(recordAudio = v) } }, detail = "Uses the microphone of the primary phone")
                Note("Videos are saved on the primary phone in Movies/DUALCAM. The teleprompter is never part of the video.")
            }
            Panel(title = "Teleprompter on this phone") { PrompterLook(s.prompter) { v -> onChange { it.copy(prompter = v) } } }
            Panel(title = "Voice") {
                ToggleRow("Use the script as a hint", s.scriptHints, { v -> onChange { it.copy(scriptHints = v) } }, detail = "Recognises your script much better. Turn it off if you often speak freely.")
                QuietButton("Voice models", onModels, Modifier.fillMaxWidth(), icon = Icons.Mic)
            }
            Panel(title = "Network") {
                var name by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(name) { name?.let { n -> delay(500); onChange { it.copy(deviceName = n.trim()) } } }
                OutlinedTextField(name ?: s.deviceName, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name of this phone") }, singleLine = true)
                Text("Live monitor quality", style = MaterialTheme.typography.labelMedium, color = Palette.dim)
                Segmented(listOf(MonitorQuality.LOW to "Low", MonitorQuality.BALANCED to "Balanced", MonitorQuality.HIGH to "High"), s.monitorQuality, { v -> onChange { it.copy(monitorQuality = v) } })
                Note("Set this on the secondary phone. It never changes the quality of the recording.")
                QuietButton("System hotspot settings", { Hotspot.openSystemSettings(context) }, Modifier.fillMaxWidth(), icon = Icons.Wifi)
            }
            Panel(title = "Privacy") {
                Note("The phones talk to each other directly and encrypted. Videos, scripts and speech never leave them. The internet is only used to download voice models.")
                QuietButton("Clear recent sessions", onClearHistory, Modifier.fillMaxWidth())
            }
            Text("DUALCAM ${BuildConfig.VERSION_NAME}", Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodySmall, color = Palette.dim)
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.dim)

@Composable
fun VoiceModelsScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val states by vm.modelStates.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var importing by remember { mutableStateOf<SpeechModel?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> val m = importing; if (uri != null && m != null) vm.import(m, uri) }
    // Installed models and the language in use come first.
    val sorted = remember(states, settings.speechLanguage) {
        vm.catalog.sortedBy { m -> if (states[m.name] !is ModelState.NotInstalled) 0 else if (m == ModelCatalog.forLanguage(settings.speechLanguage)) 1 else 2 }
    }
    VoiceModelsContent(sorted, states, vm::download, { importing = it; pick.launch(arrayOf("application/zip", "application/octet-stream")) }, vm::cancel, vm::delete, onBack)
}

@Composable
fun VoiceModelsContent(models: List<SpeechModel>, states: Map<String, ModelState>, onDownload: (SpeechModel) -> Unit, onImport: (SpeechModel) -> Unit, onCancel: (SpeechModel) -> Unit, onDelete: (SpeechModel) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        TopBar("Voice models", onBack)
        LazyColumn(Modifier.widthIn(max = 640.dp), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("Download the language of your script once, on the secondary phone. After that, voice following works without internet.", style = MaterialTheme.typography.bodyLarge) }
            items(models, key = { it.name }) { m ->
                val state = states[m.name] ?: ModelState.NotInstalled
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(m.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                when (state) {
                                    ModelState.Installed -> "Ready to use offline"
                                    is ModelState.Downloading -> "Downloading ${(state.progress * 100).toInt()} %"
                                    ModelState.Installing -> "Checking and installing"
                                    else -> "${m.megabytes} MB"
                                },
                                style = MaterialTheme.typography.bodySmall, color = if (state is ModelState.Installed) Palette.good else Palette.dim,
                            )
                        }
                        when (state) {
                            ModelState.Installed -> QuietButton("Delete", { onDelete(m) })
                            is ModelState.Downloading -> QuietButton("Cancel", { onCancel(m) })
                            ModelState.Installing -> Unit
                            else -> PrimaryButton("Download", { onDownload(m) })
                        }
                    }
                    if (state is ModelState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
                    if (state is ModelState.Failed) {
                        Text(state.message, style = MaterialTheme.typography.bodyMedium, color = androidx.compose.ui.graphics.Color(0xFFFFB4AE))
                        Text("You can also copy ${m.name}.zip to this phone and install it from there.", style = MaterialTheme.typography.bodySmall, color = Palette.dim)
                        QuietButton("Install from file", { onImport(m) }, icon = Icons.Open)
                    }
                }
            }
        }
    }
}
