package com.dualcam.core

import com.dualcam.core.camera.CameraCapabilities
import com.dualcam.core.camera.CameraConfigResolver
import com.dualcam.core.camera.FocusMode
import com.dualcam.core.camera.MonitorPolicy
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.camera.VideoResolution
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.pairing.QrCodes
import com.dualcam.core.prompter.PromptCursor
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.ScriptPayload
import com.dualcam.core.protocol.*
import com.dualcam.core.security.ChannelException
import com.dualcam.core.security.HandshakeKeys
import com.dualcam.core.security.Secrets
import com.dualcam.core.speech.SilenceGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private val sid = "session-1"
    private val script = ScriptPayload("s", 3, "Title", "en", "Private text")

    private val all: List<Message> = listOf(
        StartRecording, StopRecording, PauseRecording, ResumeRecording, SwitchCamera, SetZoom(2.5f), SetExposure(-3, true),
        SetFocus(FocusMode.POINT, 0.2f, 0.8f), SetFlash(true), SetResolution(VideoResolution.UHD), SetFps(24), UpdateScript(script),
        UpdateCursor(PromptCursor("s", 3, tokenIndex = 7)), UpdateScrollSpeed(120), SetPromptMode(PromptMode.AUTO), PauseTeleprompter,
        ResumeTeleprompter, RequestCameraStatus, RequestStream("x", MonitorQuality.HIGH), Ack("id", CommandError(ErrorCode.UNSUPPORTED, "no")),
        Snapshot("s", 3), ScriptEvent(script), RtcOffer("x", "sdp"), RtcAnswer("x", "sdp"), RtcIce("x", "0", 0, "candidate"), RtcClose("x"), RequestScript,
        PromptControlEvent(PromptControl()), Ping(1), Pong(1), Bye(ByeReason.USER), ResumeTicket("secret", 5),
    )

    @Test fun `every message survives a round trip`() = all.forEach { m ->
        val e = ProtocolCodec.envelope(sid, m)
        assertEquals(e, ProtocolCodec.decode(ProtocolCodec.encode(e), sid))
    }

    @Test fun `wire names are the documented ones`() {
        val names = listOf("START_RECORDING", "STOP_RECORDING", "PAUSE_RECORDING", "RESUME_RECORDING", "SWITCH_CAMERA", "SET_ZOOM", "SET_EXPOSURE", "SET_FOCUS", "SET_FLASH", "SET_RESOLUTION", "SET_FPS", "UPDATE_SCRIPT", "UPDATE_CURSOR", "UPDATE_SCROLL_SPEED", "SET_PROMPT_MODE", "PAUSE_TELEPROMPTER", "RESUME_TELEPROMPTER", "REQUEST_CAMERA_STATUS")
        names.zip(all).forEach { (n, m) -> assertTrue(n, "\"type\":\"$n\"" in ProtocolCodec.encode(ProtocolCodec.envelope(sid, m))) }
    }

    @Test fun `foreign malformed and oversized messages are rejected without quoting them`() {
        val good = ProtocolCodec.encode(ProtocolCodec.envelope(sid, UpdateScript(script)))
        val bad = listOf(
            good.replace(sid, "other-one"), good.replace("UPDATE_SCRIPT", "FORMAT_PHONE"), good.dropLast(5), "", "[]", "null", "42",
            good.replace("\"v\":1", "\"v\":99"), good.replace("Private text", "Private text".repeat(200_000)),
        )
        for (b in bad) {
            val e = assertThrows(ProtocolException::class.java) { ProtocolCodec.decode(b, sid) }
            assertFalse("leaks the script", "Private" in e.message.orEmpty())
        }
    }

    @Test fun `secrets and scripts never appear in toString`() {
        val link = PairingLink("session-id", listOf("192.168.1.2"), 47820, "TOKENTOKENTOKENTOKEN", wifiPassword = "hunter22")
        for (s in listOf(script.toString(), UpdateScript(script).toString(), ResumeTicket("SECRET", 1).toString(), link.toString(), Secrets.offer(0, 1).let { o -> o.toString().also { assertFalse(o.token in it || o.manualCode in it) } })) {
            assertFalse(s, "Private" in s || "SECRET" in s || "TOKEN" in s || "hunter" in s)
        }
    }

    @Test fun `command arguments are validated`() {
        fun bad(c: Command) = assertEquals("$c", ErrorCode.INVALID_ARGUMENT, ProtocolCodec.validate(c)?.code)
        bad(SetZoom(Float.NaN)); bad(SetZoom(-1f)); bad(SetExposure(1000)); bad(SetFocus(FocusMode.POINT, 1.5f, 0f)); bad(SetFps(0))
        bad(UpdateScrollSpeed(5)); bad(UpdateCursor(PromptCursor("s", 1, tokenIndex = -1))); bad(RequestStream("", MonitorQuality.LOW))
        bad(UpdateScript(script.copy(text = "x".repeat(200_001))))
        assertNull(ProtocolCodec.validate(SetZoom(2f))); assertNull(ProtocolCodec.validate(StartRecording))
    }

    @Test fun `a duplicated command runs once and gets the same answer`() = runTest {
        var starts = 0
        val gate = CompletableDeferred<Unit>()
        val ex = CommandExecutor { starts++; gate.await(); CommandResult.Done() }
        val a = async { ex.execute("same", StartRecording) }
        val b = async { ex.execute("same", StartRecording) }
        delay(10); gate.complete(Unit)
        assertEquals(a.await(), b.await())
        assertEquals(ex.execute("same", StartRecording), a.await())
        assertEquals(1, starts)
    }

    @Test fun `failures timeouts and exceptions become error acknowledgements`() = runTest {
        assertEquals(ErrorCode.UNSUPPORTED, CommandExecutor { CommandResult.Failed(ErrorCode.UNSUPPORTED, "No flash") }.execute("1", SetFlash(true)).error?.code)
        assertEquals(ErrorCode.TIMEOUT, CommandExecutor(timeoutMs = 50) { delay(1000); CommandResult.Done() }.execute("2", StartRecording).error?.code)
        assertEquals(ErrorCode.INTERNAL, CommandExecutor { error("boom") }.execute("3", StartRecording).error?.code)
        var ran = false
        assertEquals(ErrorCode.INVALID_ARGUMENT, CommandExecutor { ran = true; CommandResult.Done() }.execute("4", SetFps(-1)).error?.code)
        assertFalse(ran)
    }

    @Test fun `waiting commands fail when the link drops or stays silent`() = runTest {
        val p = PendingCommands(timeoutMs = 100)
        val a = async { p.await("a") { true } }
        delay(1); p.failAll()
        assertEquals(ErrorCode.NOT_CONNECTED, a.await().error?.code)
        assertEquals(ErrorCode.TIMEOUT, p.await("b") { true }.error?.code)
        assertEquals(ErrorCode.NOT_CONNECTED, p.await("c") { false }.error?.code)
    }

    // ------------------------------------------------------------------ security

    private fun handshake(clientSecret: String, serverSecret: String, typed: Boolean = false): Pair<HandshakeKeys, HandshakeKeys> {
        val c = HandshakeKeys.ephemeral(); val s = HandshakeKeys.ephemeral(); val t = "transcript".toByteArray()
        return HandshakeKeys.derive(c, s.public.encoded, clientSecret, typed, t) to HandshakeKeys.derive(s, c.public.encoded, serverSecret, typed, t)
    }

    @Test fun `only the right secret authenticates`() {
        for (typed in listOf(true, false)) {
            val (c, s) = handshake("ABCD2345", "ABCD2345", typed)
            assertTrue(s.verifyClient(c.clientProof())); assertTrue(c.verifyServer(s.serverProof()))
            assertFalse("a proof cannot be reflected", s.verifyClient(s.serverProof()))
            val (c2, s2) = handshake("ABCD2346", "ABCD2345", typed)
            assertFalse(s2.verifyClient(c2.clientProof()))
        }
    }

    @Test fun `tampered replayed and reflected frames are rejected`() {
        val (c, s) = handshake("k", "k").let { it.first.clientChannel() to it.second.serverChannel() }
        val one = c.seal("one"); val two = c.seal("two")
        assertThrows(ChannelException::class.java) { s.open(two) }                                             // reordered
        assertThrows(ChannelException::class.java) { s.open(one.clone().also { it[0] = (it[0] + 1).toByte() }) } // altered
        assertEquals("one", s.open(one))
        assertThrows(ChannelException::class.java) { s.open(one) }                                             // replayed
        assertEquals("two", s.open(two))
        assertThrows(ChannelException::class.java) { c.open(c.seal("x")) }                                     // reflected
    }

    @Test fun `invalid public keys are refused`() {
        assertThrows(ChannelException::class.java) { HandshakeKeys.derive(HandshakeKeys.ephemeral(), ByteArray(91), "k", false, ByteArray(0)) }
    }

    @Test fun `typed codes tolerate formatting`() {
        val code = Secrets.manualCode()
        assertEquals(code, Secrets.normaliseCode(" ${code.take(4).lowercase()}-${code.drop(4)} "))
    }

    // ------------------------------------------------------------------ pairing

    private val link = PairingLink("aBcDeFgHiJkL", listOf("192.168.43.1", "10.0.0.7"), 47820, Secrets.token(), "Pixel & Co", "AndroidShare_12", "p=ss &w%rd")

    @Test fun `pairing link survives a round trip`() = assertEquals(PairingLink.ParseResult.Ok(link), PairingLink.parse(link.encode()))

    @Test fun `bad pairing links are explained`() {
        for (s in listOf("https://example.com", "", "dualcam://pair", link.copy(hosts = listOf("8.8.8.8")).encode(), link.copy(port = 80).encode(), link.copy(protocolVersion = 9).encode())) {
            assertTrue(s, PairingLink.parse(s) is PairingLink.ParseResult.Invalid)
        }
    }

    @Test fun `a QR code can be read back from a camera frame`() {
        val m = QrCodes.encode(link.encode())
        val scale = 5; val pad = 60; val w = 1280; val h = 720; val stride = 1312
        val frame = ByteArray(stride * h) { (120 + it % 7).toByte() }
        val side = m.size * scale
        for (y in 0 until side + 2 * pad) for (x in 0 until side + 2 * pad) {
            val mx = Math.floorDiv(x - pad, scale); val my = Math.floorDiv(y - pad, scale)
            val dark = mx in 0 until m.size && my in 0 until m.size && m[mx, my]
            frame[(y + 20) * stride + x + 300] = (if (dark) 40 else 215).toByte()
        }
        assertEquals(link.encode(), QrCodes.decode(frame, stride, w, h))
        assertNull(QrCodes.decode(ByteArray(stride * h), stride, w, h))
    }

    // ------------------------------------------------------------------ camera decisions

    @Test fun `unsupported camera settings fall back to the closest supported ones`() {
        val caps = CameraCapabilities(listOf(VideoResolution.HD, VideoResolution.FHD), mapOf(VideoResolution.HD to listOf(24, 30, 60), VideoResolution.FHD to listOf(30)))
        val r = CameraConfigResolver.resolve(VideoResolution.UHD, 60, caps)!!
        assertEquals(VideoResolution.FHD to 30, r.resolution to r.fps)
        assertTrue(r.note!!.contains("4K"))
        assertNull(CameraConfigResolver.resolve(VideoResolution.HD, 60, caps)!!.note)
        assertNull(CameraConfigResolver.resolve(VideoResolution.HD, 30, CameraCapabilities()))
    }

    @Test fun `the monitor gives way to the recording and to heat`() {
        val idle = MonitorPolicy.profile(MonitorQuality.HIGH, RecordingPhase.IDLE, VideoResolution.UHD, 30, 0)
        val recording = MonitorPolicy.profile(MonitorQuality.HIGH, RecordingPhase.RECORDING, VideoResolution.UHD, 30, 0)
        val hot = MonitorPolicy.profile(MonitorQuality.HIGH, RecordingPhase.RECORDING, VideoResolution.UHD, 30, 4)
        assertTrue(recording.maxBitrateKbps < idle.maxBitrateKbps && hot.maxBitrateKbps < recording.maxBitrateKbps)
        assertEquals(720, recording.height)
    }

    @Test fun `silence is not decoded and the first word after it is kept`() {
        val gate = SilenceGate(hangoverBlocks = 3, preRollBlocks = 2)
        val quiet = ShortArray(1600) { (it % 3).toShort() }
        val loud = ShortArray(1600) { (if (it / 20 % 2 == 0) 6000 else -6000).toShort() }
        assertEquals(1, gate.offer(loud).size)
        repeat(3) { assertEquals(1, gate.offer(quiet).size) }
        repeat(20) { assertEquals(0, gate.offer(quiet).size) }
        val woken = gate.offer(loud)
        assertEquals(3, woken.size)
        assertArrayEquals(loud, woken.last())
    }

    @Test fun `quiet speech from across the room is still decoded`() {
        val gate = SilenceGate(hangoverBlocks = 3, preRollBlocks = 2)
        val random = java.util.Random(1)
        fun noise(level: Int, tone: Int) = ShortArray(1600) { (random.nextGaussian() * level + if (it / 20 % 2 == 0) tone else -tone).toInt().toShort() }
        repeat(30) { gate.offer(noise(5, 0)) }
        assertEquals("the room itself is silence", 0, gate.offer(noise(5, 0)).size)
        assertTrue("speech at a level of 0.0015", gate.offer(noise(5, 50)).isNotEmpty())
    }
}
