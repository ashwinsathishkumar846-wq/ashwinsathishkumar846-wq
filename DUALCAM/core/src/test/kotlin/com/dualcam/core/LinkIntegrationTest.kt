package com.dualcam.core

import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.pairing.QrCodes
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.*
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.session.AuthMethod
import com.dualcam.core.session.ConnectTarget
import com.dualcam.core.session.ControllerClient
import com.dualcam.core.session.Endpoint
import com.dualcam.core.session.EndReason
import com.dualcam.core.session.HostEvent
import com.dualcam.core.session.HostServer
import com.dualcam.core.session.LinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs the real server and client over real TCP sockets on this computer. */
class LinkIntegrationTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hosts = ArrayList<Host>()
    private val closeables = ArrayList<AutoCloseable>()

    /** Primary phone without Android: executes recording commands against a simple state. */
    private inner class Host(port: Int = 0, lifetime: Long = 60_000) {
        val server = HostServer(scope, "Primary", preferredPort = port, offerLifetimeMs = lifetime)
        val prompter = SharedPrompter(DeviceRole.PRIMARY)
        val events = CopyOnWriteArrayList<HostEvent>()
        @Volatile var recording = false
        @Volatile var starts = 0
        val executor = CommandExecutor { c ->
            when (c) {
                StartRecording -> if (recording) CommandResult.Failed(ErrorCode.INVALID_STATE, "Already recording") else { recording = true; starts++; CommandResult.Done() }
                StopRecording -> if (recording) { recording = false; CommandResult.Done() } else CommandResult.Failed(ErrorCode.INVALID_STATE, "Not recording")
                is SetFlash -> CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera has no flash.")
                is UpdateScript -> { prompter.receive(c.script); CommandResult.Done() }
                is UpdateCursor -> { prompter.receive(c.cursor); CommandResult.Done() }
                else -> CommandResult.Done()
            }
        }
        val port: Int = runBlocking { server.start()!! }

        init {
            hosts += this
            scope.launch {
                server.events.collect { e ->
                    events += e
                    when (e) {
                        is HostEvent.PeerConnected -> prompter.state.value.let { s -> server.send(Snapshot(s.script?.scriptId, s.script?.version ?: 0, s.script?.let { s.cursor })) }
                        is HostEvent.Received -> when (val b = e.envelope.body) {
                            is Command -> launch { server.send(executor.execute(e.envelope.id, b)) }
                            RequestScript -> prompter.state.value.script?.let { server.send(ScriptEvent(it)) }
                            is RtcAnswer -> server.send(RtcIce(b.streamId, "0", 0, "primary candidate"))
                            else -> Unit
                        }
                        else -> Unit
                    }
                }
            }
        }

        fun qrTarget(port: Int = this.port): ConnectTarget {
            // Through the real QR text, as the phones do it.
            val text = PairingLink(server.sessionId, listOf("127.0.0.1"), port, server.offer.value.token).encode()
            val m = QrCodes.encode(text); val side = m.size * 6 + 80
            val luma = ByteArray(side * side) { i -> val x = Math.floorDiv(i % side - 40, 6); val y = Math.floorDiv(i / side - 40, 6); (if (x in 0 until m.size && y in 0 until m.size && m[x, y]) 0 else 255).toByte() }
            val link = (PairingLink.parse(QrCodes.decode(luma, side, side, side)!!) as PairingLink.ParseResult.Ok).link
            return ConnectTarget(link.hosts.map { Endpoint(it, link.port) }, AuthMethod.QR, link.token, link.sessionId)
        }
    }

    private inner class Controller(id: String = "phone-b", rediscover: suspend (String) -> List<Endpoint> = { emptyList() }) {
        val client = ControllerClient(scope, id, "Secondary", rediscover = rediscover)
        val messages = CopyOnWriteArrayList<Message>()
        init { scope.launch { client.incoming.collect { messages += it } } }
        fun connect(t: ConnectTarget) = client.connect(t)
        inline fun <reified S : LinkState> await(ms: Long = 15_000): S = runBlocking { withTimeout(ms) { client.state.first { it is S } as S } }
        fun command(c: Command) = runBlocking { client.command(c) }
    }

    private fun eventually(what: String, ms: Long = 8_000, test: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!test()) { if (System.currentTimeMillis() > end) throw AssertionError("Timed out: $what"); Thread.sleep(15) }
    }

    /** TCP relay that can be cut, standing in for a Wi-Fi link that fails without closing sockets. */
    private inner class Relay(private val target: () -> Int) : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        private val sockets = CopyOnWriteArrayList<Socket>()
        @Volatile var frozen = false
        @Volatile var refuse = false
        init {
            closeables += this
            thread(isDaemon = true) {
                while (!server.isClosed) runCatching {
                    val a = server.accept()
                    if (refuse) { a.close(); return@runCatching }
                    val b = Socket("127.0.0.1", target())
                    sockets += a; sockets += b
                    pump(a, b); pump(b, a)
                }
            }
        }
        private fun pump(from: Socket, to: Socket) = thread(isDaemon = true) {
            val buf = ByteArray(8192)
            runCatching { while (true) { val n = from.getInputStream().read(buf); if (n < 0) break; if (!frozen) to.getOutputStream().write(buf, 0, n) } }
            runCatching { from.close(); to.close() }
        }
        fun cut() { sockets.forEach { runCatching { it.close() } }; sockets.clear() }
        override fun close() { cut(); server.close() }
    }

    @After fun tearDown() { hosts.forEach { it.server.stop() }; closeables.forEach { it.close() }; scope.cancel() }

    @Test fun `pairs through a QR code and controls recording`() {
        val h = Host(); val c = Controller()
        c.connect(h.qrTarget())
        assertEquals("Primary", c.await<LinkState.Connected>().primaryName)
        assertNull(c.command(StartRecording).error)
        assertTrue(h.recording)
        assertEquals(ErrorCode.INVALID_STATE, c.command(StartRecording).error?.code)
        assertEquals("This camera has no flash.", c.command(SetFlash(true)).error?.message)
        assertNull(c.command(StopRecording).error)
        assertFalse(h.recording)
        eventually("round trip time") { c.client.roundTripMs.value != null }
    }

    @Test fun `pairs with the typed code`() {
        val h = Host(); val c = Controller()
        c.connect(ConnectTarget(listOf(Endpoint("127.0.0.1", h.port)), AuthMethod.CODE, h.server.offer.value.manualCode))
        assertEquals(h.server.sessionId, c.await<LinkState.Connected>().sessionId)
    }

    @Test fun `a wrong code is refused and repeated guessing locks pairing`() {
        val h = Host()
        val original = h.server.offer.value.manualCode
        repeat(5) {
            val c = Controller("guess$it")
            c.connect(ConnectTarget(listOf(Endpoint("127.0.0.1", h.port)), AuthMethod.CODE, "AAAAAAAA"))
            assertEquals(EndReason.NOT_AUTHORISED, c.await<LinkState.Ended>().reason)
        }
        assertNotEquals("the code changes after five wrong guesses", original, h.server.offer.value.manualCode)
        val c = Controller()
        c.connect(h.qrTarget())
        assertEquals(EndReason.LOCKED, c.await<LinkState.Ended>().reason)
        assertTrue(h.events.isEmpty())
    }

    @Test fun `a code works only once and expires`() {
        val h = Host(); val used = h.qrTarget()
        Controller().run { connect(used); await<LinkState.Connected>() }
        Controller("other").run { connect(used); assertEquals(EndReason.NOT_AUTHORISED, await<LinkState.Ended>().reason) }
        val short = Host(lifetime = 300); val old = short.qrTarget()
        Thread.sleep(400)
        Controller().run { connect(old); assertEquals(EndReason.NOT_AUTHORISED, await<LinkState.Ended>().reason) }
    }

    @Test fun `two phones using one code at the same moment cannot both pair`() {
        repeat(5) {
            val h = Host(); val t = h.qrTarget()
            val cs = List(4) { Controller("racer$it") }
            cs.forEach { it.connect(t) }
            eventually("all settled") { cs.all { c -> c.client.state.value.let { it is LinkState.Connected || it is LinkState.Ended } } }
            assertEquals(1, cs.count { it.client.state.value is LinkState.Connected })
        }
    }

    @Test fun `clients that skip authentication or come from a web page get nothing`() {
        val h = Host()
        fun raw(headers: Map<String, String> = emptyMap(), onOpen: WebSocketClient.() -> Unit): List<String> {
            val got = CopyOnWriteArrayList<String>(); val done = CountDownLatch(1)
            val ws = object : WebSocketClient(URI("ws://127.0.0.1:${h.port}"), headers) {
                override fun onOpen(s: ServerHandshake?) { got += "open"; onOpen() }
                override fun onMessage(m: String) { got += m }
                override fun onClose(c: Int, r: String?, remote: Boolean) { done.countDown() }
                override fun onError(e: Exception?) = Unit
            }
            ws.connect(); assertTrue(done.await(12, TimeUnit.SECONDS))
            return got
        }
        val start = ProtocolCodec.encode(ProtocolCodec.envelope(h.server.sessionId, StartRecording))
        assertEquals(listOf("open"), raw { send(start) })
        assertEquals(listOf("open"), raw { send(start.toByteArray()) })
        assertEquals(emptyList<String>(), raw(mapOf("Origin" to "http://evil.example")) { send(start) })
        assertFalse(h.recording)
        assertTrue(h.events.isEmpty())
    }

    @Test fun `script is sent once and both phones follow the same position`() {
        val h = Host(); val c = Controller(); val mine = SharedPrompter(DeviceRole.SECONDARY)
        c.connect(h.qrTarget()); c.await<LinkState.Connected>()
        assertNull(c.command(UpdateScript(mine.activate("s1", "Demo", "en", "One two three. Four five six. Seven eight nine."))).error)
        for (w in 1..8) { val cur = mine.move(w, CursorSource.VOICE)!!; assertNull(c.command(UpdateCursor(cur)).error) }
        assertEquals(mine.state.value.cursor, h.prompter.state.value.cursor)
        assertEquals(2, h.prompter.state.value.cursor.sentenceIndex)
        // A correction made on the primary reaches the secondary.
        h.server.send(CursorEvent(h.prompter.move(3, CursorSource.MANUAL)!!))
        eventually("cursor event") { c.messages.any { it is CursorEvent } }
        assertTrue(mine.receive(c.messages.filterIsInstance<CursorEvent>().last().cursor))
        assertEquals(mine.state.value.cursor, h.prompter.state.value.cursor)
        assertEquals(1, h.events.count { it is HostEvent.Received && it.envelope.body is UpdateScript })
    }

    @Test fun `webrtc signalling passes in both directions and in order`() {
        val h = Host(); val c = Controller()
        c.connect(h.qrTarget()); c.await<LinkState.Connected>()
        assertNull(c.command(RequestStream("st1", MonitorQuality.HIGH)).error)
        h.server.send(RtcOffer("st1", "v=0 offer"))
        repeat(20) { h.server.send(RtcIce("st1", "0", 0, "candidate $it")) }
        eventually("offer and candidates") { c.messages.count { it is RtcIce } == 20 }
        val m = c.messages.filter { it is RtcOffer || it is RtcIce }
        assertTrue(m.first() is RtcOffer)
        assertEquals((0 until 20).map { "candidate $it" }, m.drop(1).map { (it as RtcIce).candidate })
        c.client.send(RtcAnswer("st1", "v=0 answer"))
        eventually("answer handled") { c.messages.count { it is RtcIce } == 21 }
    }

    @Test fun `recording continues through a connection loss and the state is restored`() {
        val h = Host(); val relay = Relay { h.port }; val c = Controller()
        c.connect(h.qrTarget(relay.port)); c.await<LinkState.Connected>()
        val mine = SharedPrompter(DeviceRole.SECONDARY)
        c.command(UpdateScript(mine.activate("s1", "Demo", "en", "One two three. Four five six.")))
        assertNull(c.command(StartRecording).error)
        eventually("ticket") { c.client.resumable.value != null }

        relay.refuse = true; relay.cut()
        c.await<LinkState.Reconnecting>()
        eventually("primary notices") { h.server.peer.value == null }
        assertTrue("recording must not stop", h.recording)
        assertEquals(ErrorCode.NOT_CONNECTED, c.command(StopRecording).error?.code)
        assertTrue(h.recording)
        h.prompter.move(4, CursorSource.MANUAL)

        c.messages.clear(); relay.refuse = false; c.client.retryNow()
        c.await<LinkState.Connected>()
        eventually("snapshot") { c.messages.any { it is Snapshot } }
        val snap = c.messages.filterIsInstance<Snapshot>().first()
        assertEquals("s1", snap.scriptId)
        assertEquals(4, snap.cursor!!.tokenIndex)
        assertEquals(1, h.starts)
        assertNull(c.command(StopRecording).error)
        assertEquals(listOf(false, true), h.events.filterIsInstance<HostEvent.PeerConnected>().map { it.resumed })
    }

    @Test fun `a silent network failure is detected by the heartbeat on both sides`() {
        val h = Host(); val relay = Relay { h.port }; val c = Controller()
        c.connect(h.qrTarget(relay.port)); c.await<LinkState.Connected>()
        eventually("ticket") { c.client.resumable.value != null }
        relay.frozen = true
        val t = System.currentTimeMillis()
        c.await<LinkState.Reconnecting>(12_000)
        eventually("primary notices", 4_000) { h.server.peer.value == null }
        println("silent failure detected after ${System.currentTimeMillis() - t} ms")
        relay.cut(); relay.frozen = false
        c.await<LinkState.Connected>(15_000)
    }

    @Test fun `a changed address is found through discovery`() {
        val h = Host(); val first = Relay { h.port }; val second = Relay { h.port }
        val c = Controller(rediscover = { sid -> if (sid == h.server.sessionId) listOf(Endpoint("127.0.0.1", second.port)) else emptyList() })
        c.connect(h.qrTarget(first.port)); c.await<LinkState.Connected>()
        eventually("ticket") { c.client.resumable.value != null }
        first.close()
        c.await<LinkState.Reconnecting>()
        c.await<LinkState.Connected>()
        eventually("new address stored") { c.client.resumable.value!!.endpoints.first().port == second.port }
    }

    @Test fun `a restarted secondary resumes from the stored ticket`() {
        val h = Host(); val c = Controller()
        c.connect(h.qrTarget()); c.await<LinkState.Connected>()
        eventually("ticket") { c.client.resumable.value != null }
        val stored = c.client.resumable.value!!
        val restarted = Controller()
        restarted.connect(stored)
        assertEquals("Primary", restarted.await<LinkState.Connected>().primaryName)
        assertNull(restarted.command(StartRecording).error)
    }

    @Test fun `a deliberate end is final and revokes the ticket`() {
        val h = Host(); val c = Controller()
        c.connect(h.qrTarget()); c.await<LinkState.Connected>()
        eventually("ticket") { c.client.resumable.value != null }
        val stored = c.client.resumable.value!!
        c.client.disconnect()
        eventually("primary informed") { h.events.any { it is HostEvent.PeerLost && it.deliberate } }
        Controller().run { connect(stored); assertEquals(EndReason.NOT_AUTHORISED, await<LinkState.Ended>().reason) }

        val d = Controller("d"); d.connect(h.qrTarget()); d.await<LinkState.Connected>()
        h.server.disconnectPeer()
        assertEquals(EndReason.ENDED_BY_PRIMARY, d.await<LinkState.Ended>().reason)
    }

    @Test fun `a newly paired phone replaces the previous controller`() {
        val h = Host(); val a = Controller("a"); val b = Controller("b")
        a.connect(h.qrTarget()); a.await<LinkState.Connected>()
        b.connect(h.qrTarget()); b.await<LinkState.Connected>()
        assertEquals(EndReason.REPLACED, a.await<LinkState.Ended>().reason)
        assertEquals("b", h.server.peer.value?.clientId)
        assertNull(b.command(StartRecording).error)
    }

    @Test fun `an unreachable phone is reported instead of retried forever`() {
        val c = Controller()
        c.connect(ConnectTarget(listOf(Endpoint("127.0.0.1", 1)), AuthMethod.CODE, "ABCD2345"))
        assertEquals(EndReason.UNREACHABLE, c.await<LinkState.Ended>(20_000).reason)
    }

    @Test fun `a second host on the same phone finds another port`() {
        val a = Host(port = HostServer.DEFAULT_PORT); val b = Host(port = HostServer.DEFAULT_PORT)
        assertNotEquals(a.port, b.port)
    }
}
