package com.dualcam.primary

import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.LifecycleOwner
import com.dualcam.camera.CameraController
import com.dualcam.core.camera.CameraStatus
import com.dualcam.core.camera.MonitorPolicy
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.camera.RecordingStatus
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.prompter.AutoScroller
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.PromptCursor
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.*
import com.dualcam.core.session.HostEvent
import com.dualcam.core.session.HostServer
import com.dualcam.core.session.PeerInfo
import com.dualcam.core.speech.SpeechRecognitionEngine
import com.dualcam.data.ScriptLibrary
import com.dualcam.data.SessionDao
import com.dualcam.data.SessionEntity
import com.dualcam.data.SettingsRepository
import com.dualcam.di.AppScope
import com.dualcam.net.Discovery
import com.dualcam.net.Hotspot
import com.dualcam.net.HotspotState
import com.dualcam.net.LocalNetwork
import com.dualcam.rtc.MonitorPublisher
import com.dualcam.speech.ModelRepository
import com.dualcam.speech.VoiceFollower
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import javax.inject.Inject
import javax.inject.Singleton

/** What the pairing screen shows. [link] is null while the phone has no local network. */
data class PairingInfo(val link: PairingLink?, val manualCode: String, val expiresAt: Long) {
    override fun toString() = "PairingInfo(ready=${link != null})" // no secrets
}

/**
 * The primary phone: owns the camera, the recording and the shared teleprompter controls, and
 * carries out what the secondary asks for. It runs inside [PrimaryService] and does not depend on
 * any screen or on the secondary being connected.
 */
@Singleton
class PrimarySession @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val appScope: CoroutineScope,
    val camera: CameraController,
    private val publisher: MonitorPublisher,
    private val discovery: Discovery,
    val hotspot: Hotspot,
    private val network: LocalNetwork,
    private val settings: SettingsRepository,
    private val library: ScriptLibrary,
    private val sessions: SessionDao,
    speech: SpeechRecognitionEngine,
    models: ModelRepository,
) {
    val prompter = SharedPrompter(DeviceRole.PRIMARY)

    private val _control = MutableStateFlow(PromptControl())
    val control: StateFlow<PromptControl> = _control.asStateFlow()
    private val _peerVoice = MutableStateFlow(VoiceListening())
    val peerVoice: StateFlow<VoiceListening> = _peerVoice.asStateFlow()
    /** Listens on this phone while the secondary is away, has no voice model or cannot hear the speaker. */
    val follower = VoiceFollower(speech, models, settings, prompter, DeviceRole.PRIMARY, control, _peerVoice.map { !it.following }) { server?.send(CursorEvent(it)) }
    private val _peer = MutableStateFlow<PeerInfo?>(null)
    val peer: StateFlow<PeerInfo?> = _peer.asStateFlow()
    private val _pairing = MutableStateFlow<PairingInfo?>(null)
    val pairing: StateFlow<PairingInfo?> = _pairing.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Short notes for the person at this phone. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var scope: CoroutineScope? = null
    private var owner: LifecycleOwner? = null
    private var server: HostServer? = null
    private var locks: LocalNetwork.Locks? = null
    private val monitorQuality = MutableStateFlow(MonitorQuality.HIGH)
    private val thermal = MutableStateFlow(0)
    private val power = context.getSystemService(PowerManager::class.java)
    private val thermalListener = PowerManager.OnThermalStatusChangedListener { thermal.value = it }

    /** @param owner keeps the camera open for as long as the service runs. */
    fun start(owner: LifecycleOwner) {
        if (_running.value) return
        _running.value = true
        this.owner = owner
        val s = appScope + SupervisorJob()
        scope = s
        locks = network.Locks("primary")
        s.launch {
            val saved = settings.current()
            _control.value = PromptControl(saved.promptMode, running = saved.promptMode != PromptMode.AUTO, wordsPerMinute = saved.wordsPerMinute)
            library.restoreInto(prompter, DeviceRole.PRIMARY)
            launch { rememberScripts() }

            camera.frameTap = publisher
            launch { report(camera.open(owner, saved.lens, saved.resolution, saved.fps)); publisher.prepare() }
            launch { broadcastCamera() }
            launch { broadcastRecording() }
            launch { autoScroll() }
            launch { follower.run() }
            launch { follower.report.collect { server?.send(it) } }
            launch { adaptMonitor() }
            launch { rememberFormat() }
            runCatching { power.addThermalStatusListener(context.mainExecutor, thermalListener) }

            val host = HostServer(s + Dispatchers.Default, saved.deviceName)
            val port = host.start()
            if (port == null) {
                _messages.tryEmit("Pairing is not available: the network of this phone could not be used.")
                return@launch
            }
            server = host
            discovery.advertise(saved.deviceName, host.sessionId, port)
            launch { host.events.collect { onEvent(host, it) } }
            launch { pairingInfo(host, port, saved.deviceName) }
        }
    }

    fun stop() {
        if (!_running.value) return
        _running.value = false
        server?.let { s -> appScope.launch(Dispatchers.IO) { s.stop() } } // says goodbye, which may take a moment
        server = null
        discovery.stopAdvertising()
        hotspot.stop()
        publisher.stop()
        camera.frameTap = null
        camera.close()
        runCatching { power.removeThermalStatusListener(thermalListener) }
        locks?.release()
        locks = null
        scope?.cancel()
        scope = null
        owner = null
        _peer.value = null
        _peerVoice.value = VoiceListening()
        _pairing.value = null
    }

    fun renewCode() { server?.renewOffer() }
    fun disconnectPeer() { server?.disconnectPeer() }

    // ---------------------------------------------------------------- commands

    /** Runs a command from either phone. Both use the same path and get the same answer. */
    suspend fun execute(command: Command): CommandResult = when (command) {
        StartRecording -> camera.startRecording(settings.current().recordAudio).also { if (it is CommandResult.Done) startReading() }
        StopRecording -> camera.stopRecording()
        PauseRecording -> camera.pauseRecording()
        ResumeRecording -> camera.resumeRecording()
        SwitchCamera -> camera.switchCamera()
        is SetZoom -> camera.setZoom(command.ratio)
        is SetExposure -> camera.setExposure(command.index, command.locked)
        is SetFocus -> camera.setFocus(command.mode, command.x, command.y, command.distance)
        is SetFlash -> camera.setFlash(command.on)
        is SetResolution -> camera.setResolution(command.resolution)
        is SetFps -> camera.setFps(command.fps)
        is UpdateScript -> receiveScript(command)
        is UpdateCursor -> { receiveCursor(command.cursor); CommandResult.Done() }
        is UpdateScrollSpeed -> control { it.copy(wordsPerMinute = command.wordsPerMinute.coerceIn(AutoScroller.MIN_WPM, AutoScroller.MAX_WPM)) }
        is SetPromptMode -> control { it.copy(mode = command.mode, running = command.mode != PromptMode.AUTO) }
        PauseTeleprompter -> control { it.copy(running = false) }
        ResumeTeleprompter -> control { it.copy(running = true) }
        RequestCameraStatus -> {
            server?.send(CameraStatusEvent(camera.status.value))
            server?.send(RecordingStatusEvent(camera.recording.value))
            CommandResult.Done()
        }
        is RequestStream -> requestStream(command)
    }

    /** Recording has begun: a paused text runs again, and one that was read to the end starts over. */
    private suspend fun startReading() {
        val p = prompter.state.value
        if (!p.index.isEmpty && p.cursor.tokenIndex >= p.index.words.size) moveTo(0)
        if (!_control.value.running) control { it.copy(running = true) }
    }

    private fun requestStream(c: RequestStream): CommandResult {
        val host = server ?: return CommandResult.Failed(ErrorCode.NOT_CONNECTED, "The session has ended.")
        if (!camera.status.value.ready) return CommandResult.Failed(ErrorCode.CAMERA_NOT_READY, camera.status.value.problem ?: "The camera is still starting.")
        monitorQuality.value = c.quality
        publisher.start(c.streamId) { host.send(it) }
        return CommandResult.Done()
    }

    private suspend fun control(change: (PromptControl) -> PromptControl): CommandResult {
        _control.update(change)
        server?.send(PromptControlEvent(_control.value))
        settings.update { it.copy(promptMode = _control.value.mode, wordsPerMinute = _control.value.wordsPerMinute) }
        return CommandResult.Done()
    }

    private fun receiveScript(c: UpdateScript): CommandResult {
        val mine = prompter.state.value.script
        if (prompter.receive(c.script) || mine == c.script) return CommandResult.Done()
        mine?.let { server?.send(ScriptEvent(it)) }
        return CommandResult.Failed(ErrorCode.INVALID_STATE, "The primary phone already has a newer script.")
    }

    private fun receiveCursor(c: PromptCursor) {
        if (prompter.receive(c)) return
        val mine = prompter.state.value.cursor
        // A losing position means that the secondary has missed the newer one.
        if (mine.scriptId == c.scriptId && mine > c) server?.send(CursorEvent(mine))
    }

    /** Moves the text by hand on this phone. */
    fun moveTo(word: Int) { prompter.move(word, CursorSource.MANUAL)?.let { server?.send(CursorEvent(it)) } }

    fun useScript(id: String, title: String, language: String, text: String) {
        val p = prompter.activate(id, title, language, text)
        server?.send(ScriptEvent(p))
    }

    // ---------------------------------------------------------------- link

    private val executor = CommandExecutor { c -> execute(c).also { if (it is CommandResult.Done) rememberChoice(c) } }

    private fun onEvent(host: HostServer, e: HostEvent) {
        val s = scope ?: return
        when (e) {
            is HostEvent.PeerConnected -> {
                _peer.value = e.peer
                locks?.wifi(true)
                host.send(snapshot())
                s.launch { host.send(follower.report.first()) }
                s.launch { rememberSession(host.sessionId, e.peer.name) }
                _messages.tryEmit(if (e.resumed) "${e.peer.name} is back" else "${e.peer.name} connected")
            }
            is HostEvent.PeerLost -> {
                _peer.value = null
                _peerVoice.value = VoiceListening()
                publisher.stop()
                locks?.wifi(false)
                _messages.tryEmit(
                    if (camera.recording.value.isActive) "${e.peer.name} disconnected. The recording continues."
                    else "${e.peer.name} disconnected",
                )
            }
            is HostEvent.Received -> when (val m = e.envelope.body) {
                // Each command runs on its own: stopping must not wait for a slow camera switch.
                is Command -> s.launch { host.send(executor.execute(e.envelope.id, m)) }
                is Snapshot -> merge(host, m)
                is VoiceListening -> _peerVoice.value = m
                RequestScript -> prompter.state.value.let { p -> p.script?.let { host.send(ScriptEvent(it)); host.send(CursorEvent(p.cursor)) } }
                is RtcAnswer -> publisher.onAnswer(m)
                is RtcIce -> publisher.onIce(m)
                is RtcClose -> publisher.stop(m.streamId)
                else -> Unit
            }
        }
    }

    private fun snapshot() = prompter.state.value.let { p ->
        Snapshot(p.script?.scriptId, p.script?.version ?: 0, p.script?.let { p.cursor }, camera.status.value, camera.recording.value, _control.value)
    }

    private fun merge(host: HostServer, m: Snapshot) {
        val mine = prompter.state.value.script
        if (m.scriptId != null && m.scriptVersion > (mine?.version ?: 0)) host.send(RequestScript) else m.cursor?.let(::receiveCursor)
    }

    // ---------------------------------------------------------------- background work

    private suspend fun broadcastCamera() {
        camera.status.drop(1).collectLatest {
            delay(40) // merges the many steps of a zoom movement
            server?.send(CameraStatusEvent(it))
        }
    }

    private suspend fun broadcastRecording() {
        var last: RecordingStatus? = null
        camera.recording.collect { r ->
            val p = last
            // Every change of phase at once; the running time once per second is enough.
            if (p == null || p.phase != r.phase || p.lastReport != r.lastReport || p.lastError != r.lastError || r.elapsedMs / 1000 != p.elapsedMs / 1000) {
                last = r
                server?.send(RecordingStatusEvent(r))
            }
            if (p?.isActive != r.isActive) locks?.cpu(r.isActive)
            if (p?.phase == RecordingPhase.SAVING && r.phase == RecordingPhase.IDLE) {
                r.lastError?.let(_messages::tryEmit)
                r.lastReport?.let { rep ->
                    rep.warnings.firstOrNull()?.let(_messages::tryEmit)
                    server?.sessionId?.let { sessions.touch(it, System.currentTimeMillis(), 1) }
                }
            }
        }
    }

    private suspend fun autoScroll() {
        val scroller = AutoScroller()
        _control.map { it.mode == PromptMode.AUTO && it.running }.distinctUntilChanged().collectLatest { on ->
            scroller.reset()
            while (on) {
                delay(100)
                val words = scroller.advance(android.os.SystemClock.elapsedRealtime(), _control.value.wordsPerMinute)
                val p = prompter.state.value
                if (words == 0 || p.index.isEmpty) continue
                if (p.cursor.tokenIndex >= p.index.words.size) { control { it.copy(running = false) }; continue }
                prompter.move(p.cursor.tokenIndex + words, CursorSource.AUTO)?.let { server?.send(CursorEvent(it)) }
            }
        }
    }

    private suspend fun adaptMonitor() {
        combine(monitorQuality, camera.recording.map { it.phase }.distinctUntilChanged(), camera.status.map { it.resolution to it.fps }.distinctUntilChanged(), thermal) { q, phase, (r, f), heat ->
            MonitorPolicy.profile(q, phase, r, f, heat)
        }.distinctUntilChanged().collect(publisher::setProfile)
    }

    private suspend fun pairingInfo(host: HostServer, port: Int, name: String) {
        val addresses = MutableStateFlow(network.addresses())
        // Android does not announce the address of its own hotspot, so it is looked up regularly.
        val poll: Job = scope!!.launch { while (isActive) { delay(2_000); if (_peer.value == null) addresses.value = withContext(Dispatchers.IO) { network.addresses() } } }
        try {
            combine(host.offer, addresses, hotspot.state) { offer, hosts, spot ->
                val on = spot as? HotspotState.On
                PairingInfo(
                    link = if (hosts.isEmpty()) null else PairingLink(host.sessionId, hosts.take(4), port, offer.token, name, on?.ssid, on?.password),
                    manualCode = offer.manualCode,
                    expiresAt = offer.expiresAt,
                )
            }.collect { _pairing.value = it }
        } finally {
            poll.cancel()
        }
    }

    private suspend fun rememberScripts() {
        prompter.state.map { it.script }.distinctUntilChanged().collect { s -> s?.let { library.remember(it) } }
    }

    private suspend fun rememberFormat() {
        camera.status.map { if (it.ready) Triple(it.lens, it.resolution, it.fps) else null }.distinctUntilChanged().collect { f ->
            // Kept as the wish of the user, so a front camera without 4K does not lower the setting.
            f?.let { (lens, _, _) -> settings.update { it.copy(lens = lens) } }
        }
    }

    /** Called when the user picks a format, on either phone. */
    private suspend fun rememberChoice(c: Command) {
        when (c) {
            is SetResolution -> settings.update { it.copy(resolution = c.resolution) }
            is SetFps -> settings.update { it.copy(fps = c.fps) }
            else -> Unit
        }
    }

    private suspend fun rememberSession(id: String, name: String) {
        val now = System.currentTimeMillis()
        val old = sessions.find(id)
        sessions.save(old?.copy(peerName = name, lastActiveAt = now) ?: SessionEntity(id, DeviceRole.PRIMARY, name, now, now))
    }

    private fun report(r: CommandResult) {
        when (r) {
            is CommandResult.Failed -> _messages.tryEmit(r.message)
            is CommandResult.Done -> r.note?.let(_messages::tryEmit)
        }
    }

    /** For buttons on this phone: runs the command and shows what happened if it did not work. */
    fun perform(c: Command) {
        appScope.launch {
            val r = ProtocolCodec.validate(c)?.let { CommandResult.Failed(it.code, it.message) } ?: execute(c)
            if (r is CommandResult.Done) rememberChoice(c)
            report(r)
        }
    }

    fun focusAt(point: androidx.camera.core.MeteringPoint) { appScope.launch { report(camera.focusOn(point)) } }

    /** Tries again after the camera was taken by another app or a permission was granted. */
    fun reopenCamera() {
        val owner = owner ?: return
        appScope.launch { settings.current().let { report(camera.open(owner, it.lens, it.resolution, it.fps)) } }
    }
}
