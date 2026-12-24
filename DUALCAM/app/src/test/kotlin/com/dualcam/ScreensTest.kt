package com.dualcam

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dualcam.core.camera.CameraCapabilities
import com.dualcam.core.camera.CameraStatus
import com.dualcam.core.camera.FocusMode
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.camera.VideoResolution
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.*
import com.dualcam.core.session.EndReason
import com.dualcam.core.session.LinkState
import com.dualcam.data.PrompterStyle
import com.dualcam.data.ScriptEntity
import com.dualcam.data.SessionEntity
import com.dualcam.data.Settings
import com.dualcam.net.HotspotState
import com.dualcam.primary.PairingInfo
import com.dualcam.speech.ModelCatalog
import com.dualcam.speech.ModelState
import com.dualcam.speech.VoiceStatus
import com.dualcam.core.prompter.TrackingStatus
import com.dualcam.core.speech.SpeechEngineState
import com.dualcam.ui.CaptureConsole
import com.dualcam.ui.Chip
import com.dualcam.ui.ConsoleActions
import com.dualcam.ui.ConsoleState
import com.dualcam.ui.Draft
import com.dualcam.ui.DualCamTheme
import com.dualcam.ui.Palette
import com.dualcam.ui.screens.EditorContent
import com.dualcam.ui.screens.PairingContent
import com.dualcam.ui.screens.PairingSheet
import com.dualcam.ui.screens.ScriptsContent
import com.dualcam.ui.screens.SettingsContent
import com.dualcam.ui.screens.VoiceModelsContent
import com.dualcam.ui.screens.VoicePanel
import com.dualcam.ui.screens.WelcomeContent
import com.dualcam.ui.screens.pictureAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Renders the real screens with given state and checks what buttons do. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-420dpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val caps = CameraCapabilities(
        listOf(VideoResolution.HD, VideoResolution.FHD, VideoResolution.UHD), mapOf(VideoResolution.HD to listOf(24, 30, 60), VideoResolution.FHD to listOf(24, 30, 60), VideoResolution.UHD to listOf(30)),
        0.5f, 10f, -12, 12, 1 / 6f, hasFlash = true, canSwitchCamera = true, focusModes = FocusMode.entries, canLockExposure = true,
    )
    private val camera = CameraStatus(true, zoom = 2f, capabilities = caps)
    private val script = "Welcome to our studio. Today I want to show you how one person can record a professional video without any help. First, place the main phone on a tripod and point it at the scene. Then hold the second phone in your hand. The second phone shows exactly what the camera sees. When you are finished, press the red button again."
    private val prompter = SharedPrompter(DeviceRole.SECONDARY).apply { activate("s", "Demo", "en", script); move(12, CursorSource.VOICE) }
    private val sent = ArrayList<Command>()
    private val moved = ArrayList<Int>()

    private fun show(content: @Composable () -> Unit) = rule.setContent { DualCamTheme { content() } }
    private fun shot(name: String) {
        if (rule.mainClock.autoAdvance) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }
        Screenshots.save(rule.activity, name)
    }

    @Composable private fun Console(s: ConsoleState) = CaptureConsole(
        s, ConsoleActions({ sent += it }, { sent += it }, { moved += it }, {}, {}, {}), status = { Chip("Good  30 fps", dot = Palette.good) },
    ) { Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF3A4653), Color(0xFF6B5B4B))))) }

    private fun state(phase: RecordingPhase = RecordingPhase.IDLE, control: PromptControl = PromptControl(), online: Boolean = true) =
        ConsoleState(camera, phase, if (phase == RecordingPhase.IDLE) 0 else 83_000, true, prompter.state.value, control, PrompterStyle(), online = online)

    @Test fun welcome() {
        var picked = ""
        show {
            WelcomeContent(listOf(SessionEntity("1", DeviceRole.SECONDARY, "Pixel 9", 0, 1_760_000_000_000, 3)), false, null, "Pixel 9", DeviceRole.SECONDARY, { picked = "primary" }, { picked = "secondary" }, { picked = "resume" }, {}, {}, {})
        }
        shot("welcome")
        rule.onNodeWithText("Primary camera").performClick(); assertEquals("primary", picked)
        rule.onNodeWithText("Secondary controller").performClick(); assertEquals("secondary", picked)
        rule.onNodeWithText("Reconnect to Pixel 9").performClick(); assertEquals("resume", picked)
    }

    @Test fun `record button only changes after the primary confirmed`() {
        var s by mutableStateOf(state())
        show { Console(s) }
        shot("console_idle")
        rule.onNodeWithContentDescription("Start recording").performClick()
        assertEquals(listOf<Command>(StartRecording), sent)
        rule.onNodeWithContentDescription("Start recording").assertIsDisplayed()
        s = s.copy(busy = listOf(StartRecording::class))
        rule.onNodeWithContentDescription("Start recording").assertIsNotEnabled()
        rule.mainClock.autoAdvance = false
        s = state(RecordingPhase.RECORDING)
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(800)
        rule.onNodeWithContentDescription("Recording, 00:01:23").assertIsDisplayed()
        shot("console_recording")
        rule.onNodeWithContentDescription("Pause recording").performClick()
        rule.onNodeWithContentDescription("Stop recording").performClick()
        assertEquals(listOf(StartRecording, PauseRecording, StopRecording), sent)
    }

    @Test fun `controls are off while the primary is out of reach`() {
        rule.mainClock.autoAdvance = false
        show { Console(state(RecordingPhase.RECORDING, online = false)) }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithContentDescription("Stop recording").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Pause recording").assertIsNotEnabled()
    }

    @Test fun `tools send the matching commands`() {
        show { Console(state()) }
        rule.onNodeWithContentDescription("Zoom").performClick()
        rule.onNodeWithText("5×").performClick()
        rule.onNodeWithContentDescription("Format").performClick()
        shot("console_format")
        rule.onNodeWithText("4K").performClick()
        rule.onNodeWithText("60 fps").performClick()
        rule.onNodeWithContentDescription("Focus").performClick()
        rule.onNodeWithText("Lock").performClick()
        rule.onNodeWithContentDescription("Exposure").performClick()
        rule.onNodeWithText("Lock exposure").performClick()
        rule.onNodeWithContentDescription("Turn light on").performClick()
        rule.onNodeWithContentDescription("Switch camera").performClick()
        assertEquals(listOf(SetZoom(5f), SetResolution(VideoResolution.UHD), SetFps(60), SetFocus(FocusMode.LOCK), SetExposure(0, true), SetFlash(true), SwitchCamera), sent)
    }

    @Test fun `prompter tools change the mode and dragging the text moves the position`() {
        show { Console(state(control = PromptControl(PromptMode.AUTO, running = true))) }
        rule.onNodeWithContentDescription("Prompter").performClick()
        shot("console_prompter")
        rule.onNodeWithText("Manual").performClick()
        rule.onNodeWithContentDescription("Pause teleprompter").performClick()
        assertEquals(listOf(SetPromptMode(PromptMode.MANUAL), PauseTeleprompter), sent)
        rule.onNodeWithContentDescription("Back to the start").performClick()
        assertEquals(0, moved.last())
        moved.clear()
        rule.onNodeWithContentDescription("Teleprompter").performTouchInput { swipeUp(centerY, centerY - 140f, 300) }
        rule.waitForIdle()
        assertTrue("moved to $moved", moved.isNotEmpty() && moved.last() > 12)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-420dpi") fun `landscape console`() {
        rule.mainClock.autoAdvance = false
        show { Console(state(RecordingPhase.RECORDING)) }
        rule.mainClock.advanceTimeBy(700)
        shot("console_landscape")
        listOf("Stop recording", "Pause recording", "Zoom", "Prompter", "Leave", "Teleprompter").forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
    }

    @Test fun `pairing page of the primary`() {
        val link = PairingLink("abcdefghijkl", listOf("192.168.1.20"), 47820, "0123456789abcdef0123", "Tripod")
        var renewed = false
        show { PairingSheet(PairingInfo(link, "K7PM4TXQ", 0), HotspotState.Off, null, {}, {}, { renewed = true }, {}, {}) }
        shot("pairing_primary")
        rule.onNodeWithContentDescription("Pairing code").assertIsDisplayed()
        rule.onNodeWithText("K7PM 4TXQ").assertIsDisplayed()
        rule.onNodeWithText("New code").performClick()
        assertTrue(renewed)
    }

    @Test fun `manual pairing on the secondary`() {
        var got: Triple<String, String, String>? = null
        show { PairingContent(LinkState.Ended(EndReason.NOT_AUTHORISED), null, false, emptyList(), {}, { _, _ -> }, { a, p, c -> got = Triple(a, p, c) }, {}, {}, {}) }
        rule.onNodeWithText("Address").performClick()
        rule.onNodeWithText("The code is wrong", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Code from the primary phone").performTextInput("k7pm 4txq")
        shot("pairing_address")
        rule.onNodeWithText("Connect").performClick()
        assertEquals(Triple("", "", "K7PM 4TXQ"), got)
    }

    @Test fun scripts() {
        val e = ScriptEntity("a", "Studio tour", "en-US", script, 0)
        var used: ScriptEntity? = null; var deleted: String? = null
        show { ScriptsContent(listOf(e, e.copy(id = "b", title = "Product launch", language = "hi")), "a", {}, {}, { used = it }, { _, _ -> }, { deleted = it }) }
        shot("scripts")
        rule.onNodeWithContentDescription("Delete Studio tour").performClick()
        assertNull("deleting needs a confirmation", deleted)
        rule.onNodeWithText("Delete").performClick(); assertEquals("a", deleted)
        rule.onAllNodesWithText("Use")[1].performClick(); assertEquals("b", used?.id)
    }

    @Test fun editor() {
        var d by mutableStateOf(Draft(title = "Studio tour", loaded = true))
        var used = false
        show { EditorContent(d, { d = it(d) }, {}, {}, {}, {}, { used = true }, {}) }
        rule.onNodeWithText("Save and use").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Script text").performTextInput(script)
        shot("editor")
        rule.onNodeWithText("Save and use").assertIsEnabled().performClick()
        assertTrue(used)
        assertEquals(script, d.text)
    }

    @Test fun `settings and voice models`() {
        var s by mutableStateOf(Settings(deviceName = "Tripod"))
        show { SettingsContent(s, { s = it(s) }, {}, {}, {}) }
        shot("settings")
        rule.onNodeWithText("4K").performClick()
        rule.onNodeWithText("Front").performClick()
        assertEquals(VideoResolution.UHD, s.resolution)
    }

    @Test fun `voice models`() {
        val m = ModelCatalog.models
        var asked: String? = null
        show { VoiceModelsContent(m, mapOf(m[0].name to ModelState.Installed, m[1].name to ModelState.Downloading(0.42f), m[2].name to ModelState.Failed("No internet connection. The model has to be downloaded once.")), { asked = it.name }, {}, {}, {}, {}) }
        shot("models")
        rule.onNodeWithText("Downloading 42 %").assertIsDisplayed()
        rule.onNodeWithText("Ready to use offline").assertIsDisplayed()
        rule.onNodeWithText("Install from file").assertIsDisplayed()
        assertNull(asked)
    }

    @Test fun `the voice panel says why the text does not move and offers the way out`() {
        var engine by mutableStateOf<SpeechEngineState>(SpeechEngineState.Failed(SpeechEngineState.Reason.MODEL_MISSING, "Download the English (India) voice model first."))
        var control by mutableStateOf(PromptControl())
        var other by mutableStateOf(false)
        var voice by mutableStateOf(VoiceStatus())
        val clicks = ArrayList<String>()
        show { VoicePanel(engine, voice, control, other, "Primary phone", { clicks += "on" }, { clicks += "manual" }, { clicks += "models" }, { clicks += "allow" }, { clicks += "retry" }) }
        rule.onNodeWithText("Download the English (India) voice model first.").assertIsDisplayed()
        rule.onNodeWithText("Voice models").performClick()
        other = true
        rule.onNodeWithText("Primary phone is listening").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("Voice models").fetchSemanticsNodes().isEmpty())
        other = false; engine = SpeechEngineState.Listening
        rule.onNodeWithText("Listening. Read aloud").assertIsDisplayed()
        voice = VoiceStatus(TrackingStatus.FOLLOWING, 0.9f, "welcome to our studio")
        rule.onNodeWithText("Following you").assertIsDisplayed()
        rule.onNodeWithText("welcome to our studio").assertIsDisplayed()
        control = PromptControl(PromptMode.MANUAL)
        rule.onNodeWithText("Voice is off. Tap to turn on").performClick()
        assertEquals(listOf("models", "on"), clicks)
    }

    @Test fun `the console shows the voice state above the picture`() {
        var engine by mutableStateOf<SpeechEngineState>(SpeechEngineState.Listening)
        show {
            CaptureConsole(
                ConsoleState(camera, RecordingPhase.RECORDING, 12_000, true, prompter.state.value, PromptControl(), PrompterStyle()),
                ConsoleActions({}, {}, {}, {}, {}, {}), status = { Chip("Pixel", dot = Palette.good) },
                notice = { VoicePanel(engine, VoiceStatus(TrackingStatus.FOLLOWING, 0.9f, "you how one person can record a"), PromptControl(), false, "Second phone", {}, {}, {}, {}, {}) },
            ) { Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF3A4653), Color(0xFF6B5B4B))))) }
        }
        rule.onNodeWithText("Following you").assertIsDisplayed()
        shot("voice-following")
        engine = SpeechEngineState.Failed(SpeechEngineState.Reason.MODEL_MISSING, "Download the English (India) voice model first.")
        rule.onNodeWithText("Voice models").assertIsDisplayed()
        shot("voice-missing")
    }

    @Test fun `taps map to the visible picture`() {
        // A portrait picture in a wide view has black borders on the left and right.
        val view = IntSize(2000, 1000); val picture = IntSize(720, 1280)
        assertEquals(0.5f to 0.5f, pictureAt(Offset(1000f, 500f), view, picture))
        assertNull(pictureAt(Offset(100f, 500f), view, picture))
        assertNull(pictureAt(Offset(1000f, 500f), view, IntSize.Zero))
    }
}
