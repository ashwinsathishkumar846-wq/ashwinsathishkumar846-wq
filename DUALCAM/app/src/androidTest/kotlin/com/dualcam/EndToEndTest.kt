package com.dualcam

import android.Manifest
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.protocol.SetZoom
import com.dualcam.core.protocol.StartRecording
import com.dualcam.core.protocol.StopRecording
import com.dualcam.core.session.AuthMethod
import com.dualcam.core.session.ConnectTarget
import com.dualcam.core.session.Endpoint
import com.dualcam.core.session.LinkState
import com.dualcam.primary.PrimaryService
import com.dualcam.primary.PrimarySession
import com.dualcam.rtc.MonitorState
import com.dualcam.secondary.SecondarySession
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Both roles in one process on one device: real camera, recorder, encrypted socket and WebRTC.
 * It does not replace the test with two phones (see docs/TEST_REPORT.md), because the radio link,
 * the pairing camera and two different phone models are not involved.
 */
@RunWith(AndroidJUnit4::class)
class EndToEndTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val emulator = Build.HARDWARE in setOf("ranchu", "goldfish")
    private fun step(s: String) { Log.i("E2E", s) }

    private suspend fun <T> Flow<T>.await(what: String, seconds: Int = 60, test: (T) -> Boolean): T {
        var found = false // the awaited value itself may be null
        val v = withTimeoutOrNull(seconds * 1000L) { first(test).also { found = true } }
        assertTrue("timed out: $what", found)
        step("ok: $what")
        @Suppress("UNCHECKED_CAST") return v as T
    }

    /** Opens the camera, pairs both roles through the content of the QR code and runs [test]. */
    private fun paired(test: suspend (PrimarySession, SecondarySession, PairingLink, ActivityScenario<MainActivity>) -> Unit) {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        listOfNotNull(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).forEach { ui.grantRuntimePermission(context.packageName, it) }
        val access = EntryPointAccessors.fromApplication(context, DebugAccess::class.java)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.moveToState(Lifecycle.State.RESUMED)
        scenario.onActivity { PrimaryService.start(it) }

        runBlocking(Dispatchers.Main) {
            val a = access.primary(); val b = access.secondary()
            val log = listOf(launch { b.link.collect { step("link: $it") } }, launch { b.monitor.state.collect { step("monitor: $it") } }, launch { b.messages.collect { step("message: $it") } }, launch { a.messages.collect { step("message on the primary: $it") } })
            access.settings().update { it.copy(monitorQuality = MonitorQuality.LOW, recordAudio = !emulator) } // the emulator encodes in software
            // The emulated camera sometimes needs a second start, which a person does with "Try again".
            var opened = a.camera.status.await("camera answered", 90) { it.ready || it.problem != null }
            repeat(2) {
                if (opened.problem == null) return@repeat
                step("camera problem: ${opened.problem}")
                delay(3_000)
                a.reopenCamera()
                opened = a.camera.status.await("camera answered again", 90) { it.ready || it.problem != null && it != opened }
            }
            assertEquals(null, opened.problem)
            step("format ${opened.resolution.label} at ${opened.fps}, capabilities ${opened.capabilities}")

            val link = a.pairing.filterNotNull().map { it.link }.await("pairing code") { it != null }!!
            val l = (PairingLink.parse(link.encode()) as PairingLink.ParseResult.Ok).link
            b.connect(ConnectTarget(l.hosts.map { Endpoint(it, l.port) }, AuthMethod.QR, l.token, l.sessionId, l.deviceName))
            b.link.await("paired") { it is LinkState.Connected }
            b.camera.await("camera state on the secondary") { it.ready }
            try {
                test(a, b, l, scenario)
            } finally {
                b.disconnect()
                log.forEach { it.cancel() }
            }
        }
        PrimaryService.stop(context)
    }

    /** Stops from the secondary and checks the file that it reports. */
    private suspend fun stopAndCheck(b: SecondarySession) {
        b.perform(StopRecording)
        val r = b.recording.await("saved", 60) { it.status.phase == RecordingPhase.IDLE && (it.status.lastReport != null || it.status.lastError != null) }.status
        step("report ${r.lastReport} error ${r.lastError}")
        val report = r.lastReport!!
        assertTrue("duration ${report.durationMs}", report.durationMs > 2_000)
        context.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media.RELATIVE_PATH), "${MediaStore.Video.Media.DISPLAY_NAME} = ?", arrayOf(report.fileName), null)!!.use {
            assertTrue("in the gallery", it.moveToFirst())
            assertEquals("Movies/DUALCAM/", it.getString(0))
        }
    }

    @Test fun recordOnPrimaryControlledBySecondary() = paired { a, b, _, _ ->
        b.useScript("e2e", "Test", "en-US", "One two three four. Five six seven eight. Nine ten.")
        a.prompter.state.await("script on the primary") { it.script?.scriptId == "e2e" }
        b.moveTo(5)
        a.prompter.state.await("position on the primary") { it.cursor.tokenIndex == 5 && it.cursor.source == CursorSource.MANUAL }
        a.moveTo(2)
        b.prompter.state.await("position on the secondary") { it.cursor.tokenIndex == 2 }

        b.perform(StartRecording)
        b.recording.await("recording confirmed on the secondary", 40) { it.status.phase == RecordingPhase.RECORDING }
        assertEquals(RecordingPhase.RECORDING, a.camera.recording.value.phase)
        if (b.camera.value.capabilities.maxZoom >= 2f) {
            b.perform(SetZoom(2f))
            b.camera.await("zoom reported back") { it.zoom == 2f }
        }
        delay(if (emulator) 30_000 else 4_000) // a slow encoder needs time for its first pictures

        stopAndCheck(b)
    }

    @Test fun recordingSurvivesLosingTheController() = paired { a, b, l, scenario ->
        b.perform(StartRecording)
        b.recording.await("recording confirmed on the secondary", 40) { it.status.phase == RecordingPhase.RECORDING }

        // Leaving the screen and losing the controller must not touch the recording.
        withContext(Dispatchers.IO) { scenario.moveToState(Lifecycle.State.CREATED) } // not allowed on the main thread
        b.disconnect()
        a.peer.await("secondary gone") { it == null }
        delay(3_000)
        assertEquals(RecordingPhase.RECORDING, a.camera.recording.value.phase)
        step("still recording after ${a.camera.recording.value.elapsedMs} ms")
        withContext(Dispatchers.IO) { scenario.moveToState(Lifecycle.State.RESUMED) } // not allowed on the main thread
        val fresh = a.pairing.value!!.link!!
        b.connect(ConnectTarget(listOf(Endpoint(l.hosts.first(), l.port)), AuthMethod.QR, fresh.token, fresh.sessionId))
        b.link.await("paired again while recording", 90) { it is LinkState.Connected }
        b.recording.await("running recording restored") { it.status.phase == RecordingPhase.RECORDING }


        stopAndCheck(b)
    }

    @Test fun pairsAgainAfterDisconnecting() = paired { a, b, l, _ ->
        val here = listOf(Endpoint(l.hosts.first(), l.port))
        b.disconnect()
        a.peer.await("secondary gone") { it == null }
        val fresh = a.pairing.value!!.link!!
        b.connect(ConnectTarget(here, AuthMethod.QR, fresh.token, fresh.sessionId))
        b.link.await("paired again with a new QR code", 90) { it is LinkState.Connected }
        b.disconnect()
        a.peer.await("secondary gone again") { it == null }
        b.connect(ConnectTarget(here, AuthMethod.CODE, a.pairing.value!!.manualCode))
        b.link.await("paired with the typed code", 90) { it is LinkState.Connected }
    }

    @Test fun livePictureReachesTheSecondary() = paired { _, b, _, _ ->
        b.setVisible(true)
        val live = b.monitor.state.await("live picture", 180) { it is MonitorState.Live && it.width > 0 } as MonitorState.Live
        step("monitor ${live.width}x${live.height} at ${live.fps} fps, round trip ${live.roundTripMs} ms")
    }
}
