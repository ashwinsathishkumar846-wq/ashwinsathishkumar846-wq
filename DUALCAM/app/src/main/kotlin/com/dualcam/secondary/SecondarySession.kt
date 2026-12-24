package com.dualcam.secondary

import android.os.SystemClock
import com.dualcam.core.camera.CameraStatus
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.camera.RecordingStatus
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.*
import com.dualcam.core.security.Secrets
import com.dualcam.core.session.ConnectTarget
import com.dualcam.core.session.ControllerClient
import com.dualcam.core.session.LinkState
import com.dualcam.core.speech.SpeechRecognitionEngine
import com.dualcam.data.ResumeStore
import com.dualcam.data.ScriptLibrary
import com.dualcam.data.SessionDao
import com.dualcam.data.SessionEntity
import com.dualcam.data.SettingsRepository
import com.dualcam.di.AppScope
import com.dualcam.net.Discovery
import com.dualcam.net.LocalNetwork
import com.dualcam.rtc.MonitorState
import com.dualcam.rtc.MonitorViewer
import com.dualcam.speech.ModelRepository
import com.dualcam.speech.VoiceFollower
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

/** Whether the primary has confirmed the script and position shown here. */
enum class SyncState { OFFLINE, SYNCING, SYNCED }

/** Recording state of the primary, with the local time it arrived so that the timer runs smoothly. */
data class RemoteRecording(val status: RecordingStatus = RecordingStatus(), val receivedAt: Long = 0)

/**
 * The secondary phone: shows the monitor, sends commands and follows the speaker's voice. Every
 * camera value shown here was reported by the primary.
 */
@Singleton
class SecondarySession @Inject constructor(
    @AppScope private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val library: ScriptLibrary,
    private val sessions: SessionDao,
    private val resume: ResumeStore,
    private val discovery: Discovery,
    private val network: LocalNetwork,
    models: ModelRepository,
    val monitor: MonitorViewer,
    speech: SpeechRecognitionEngine,
) {
    val prompter = SharedPrompter(DeviceRole.SECONDARY)

    private val _link = MutableStateFlow<LinkState>(LinkState.Idle)
    val link: StateFlow<LinkState> = _link.asStateFlow()
    private val _camera = MutableStateFlow(CameraStatus())
    val camera: StateFlow<CameraStatus> = _camera.asStateFlow()
    private val _recording = MutableStateFlow(RemoteRecording())
    val recording: StateFlow<RemoteRecording> = _recording.asStateFlow()
    private val _control = MutableStateFlow(PromptControl())
    val control: StateFlow<PromptControl> = _control.asStateFlow()
    private val _roundTrip = MutableStateFlow<Int?>(null)
    val roundTripMs: StateFlow<Int?> = _roundTrip.asStateFlow()
    /** Commands that were sent and are not confirmed yet. */
    private val _pending = MutableStateFlow<List<KClass<out Command>>>(emptyList())
    val pending: StateFlow<List<KClass<out Command>>> = _pending.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** True while the controller screen is in front. The microphone and the monitor only run then. */
    private val visible = MutableStateFlow(false)
    /** Listens on this phone. The primary takes over when this phone cannot hear or follow the speaker. */
    val follower = VoiceFollower(speech, models, settings, prompter, DeviceRole.SECONDARY, control, visible) { push(UpdateCursor(it)) }
    private val _primaryVoice = MutableStateFlow(VoiceListening())
    val primaryVoice: StateFlow<VoiceListening> = _primaryVoice.asStateFlow()
    private val client = MutableStateFlow<ControllerClient?>(null)
    private var starting = false
    private val locks by lazy { network.Locks("secondary") }

    private suspend fun client(): ControllerClient {
        client.value?.let { return it }
        if (starting) return client.filterNotNull().first()
        starting = true
        val s = settings.current()
        library.restoreInto(prompter, DeviceRole.SECONDARY)
        val c = ControllerClient(scope + Dispatchers.Default, settings.clientId(), s.deviceName, network::routeTo, discovery::locate)
        client.value = c
        scope.launch { c.state.collect(::onLink) }
        scope.launch { c.incoming.collect(::onMessage) }
        scope.launch { c.resumable.filterNotNull().collect { resume.save(it) } }
        scope.launch { c.roundTripMs.collect { _roundTrip.value = it } }
        scope.launch { network.changes.debounce(500).collect { c.retryNow() } }
        scope.launch { rememberScripts() }
        scope.launch { keepMonitorRunning(c) }
        scope.launch { follower.run() }
        scope.launch { reportListening(c) }
        return c
    }

    // ---------------------------------------------------------------- link

    /** Loads the script and settings even before a phone is connected, for rehearsing. */
    fun prepare() {
        scope.launch {
            client()
            library.restoreInto(prompter, DeviceRole.SECONDARY) // may have changed while this phone was a primary
        }
    }

    fun connect(target: ConnectTarget) {
        _link.value = LinkState.Connecting(1)
        scope.launch { client().connect(target) }
    }

    fun disconnect() {
        scope.launch {
            client.value?.disconnect()
            monitor.stop()
            network.stopRouting()
        }
    }

    fun retry() { client.value?.retryNow() }

    fun setVisible(v: Boolean) {
        visible.value = v
        if (v) client.value?.retryNow()
    }

    private suspend fun onLink(s: LinkState) {
        val before = _link.value
        _link.value = s
        if (s !is LinkState.Connected) _primaryVoice.value = VoiceListening()
        locks.wifi(s is LinkState.Connected)
        when (s) {
            is LinkState.Connected -> {
                val p = prompter.state.value
                client.value?.send(Snapshot(p.script?.scriptId, p.script?.version ?: 0, p.script?.let { p.cursor }))
                val now = System.currentTimeMillis()
                val old = sessions.find(s.sessionId)
                sessions.save(old?.copy(peerName = s.primaryName, lastActiveAt = now) ?: SessionEntity(s.sessionId, DeviceRole.SECONDARY, s.primaryName, now, now))
            }
            is LinkState.Ended -> {
                // Kept only when the primary was out of reach and may still accept this phone.
                if (client.value?.resumable?.value == null) resume.save(null)
                if (before is LinkState.Connected || before is LinkState.Reconnecting) network.stopRouting()
                _camera.value = CameraStatus()
                _recording.value = RemoteRecording()
                _sync.value = SyncState.OFFLINE
            }
            is LinkState.Reconnecting -> _sync.value = SyncState.OFFLINE
            else -> Unit
        }
    }

    private suspend fun onMessage(m: Message) {
        when (m) {
            is Snapshot -> {
                m.camera?.let { _camera.value = it }
                m.recording?.let(::onRecording)
                m.control?.let { _control.value = it }
                val mine = prompter.state.value.script
                if (m.scriptId != null && m.scriptVersion > (mine?.version ?: 0)) client.value?.send(RequestScript) else m.cursor?.let(prompter::receive)
                if (mine != null && mine.sameAs(m.scriptId, m.scriptVersion)) push(UpdateCursor(prompter.state.value.cursor))
            }
            is CameraStatusEvent -> _camera.value = m.status
            is RecordingStatusEvent -> onRecording(m.status)
            is PromptControlEvent -> _control.value = m.control
            is ScriptEvent -> if (prompter.receive(m.script)) {
                _sync.value = SyncState.SYNCED
                _messages.tryEmit("Script updated from the primary phone")
            }
            is CursorEvent -> prompter.receive(m.cursor)
            is VoiceListening -> _primaryVoice.value = m
            RequestScript -> prompter.state.value.let { p ->
                p.script?.let { push(UpdateScript(it)); push(UpdateCursor(p.cursor)) }
            }
            is RtcOffer -> monitor.onOffer(m) { client.value?.send(it) }
            is RtcIce -> monitor.onIce(m)
            else -> Unit
        }
    }

    private fun onRecording(r: RecordingStatus) {
        val before = _recording.value.status
        _recording.value = RemoteRecording(r, SystemClock.elapsedRealtime())
        if (before.phase != RecordingPhase.IDLE && r.phase == RecordingPhase.IDLE) {
            (r.lastError ?: r.lastReport?.let { rep -> rep.warnings.firstOrNull() ?: "Saved on the primary phone: ${rep.fileName}" })?.let(_messages::tryEmit)
        }
    }

    // ---------------------------------------------------------------- commands

    /** Sends a command and waits for what really happened. Problems are shown to the user. */
    fun perform(c: Command) {
        scope.launch {
            _pending.update { it + c::class }
            try {
                val ack = send(c)
                (ack.error?.message ?: ack.note)?.let(_messages::tryEmit)
            } finally {
                _pending.update { it - c::class }
            }
        }
    }

    private suspend fun send(c: Command): Ack =
        client.value?.command(c) ?: Ack("", CommandError(ErrorCode.NOT_CONNECTED, "Not connected to the primary phone."))

    /**
     * For sliders: while one value is on its way only the latest next one is kept, so the camera
     * follows the finger as fast as the link allows and never works through a backlog.
     */
    private val sliders = HashMap<KClass<out Command>, MutableStateFlow<Command?>>()

    fun slide(c: Command) {
        sliders.getOrPut(c::class) {
            MutableStateFlow<Command?>(null).also { flow ->
                scope.launch {
                    flow.filterNotNull().collect { latest ->
                        send(latest).error?.takeIf { it.code != ErrorCode.NOT_CONNECTED }?.let { _messages.tryEmit(it.message) }
                        flow.compareAndSet(latest, null) // choosing the same value again later must work
                    }
                }
            }
        }.value = c
    }

    // ---------------------------------------------------------------- monitor

    private suspend fun keepMonitorRunning(c: ControllerClient) {
        combine(c.state.map { it is LinkState.Connected }, visible, _camera.map { it.ready }, settings.settings.map { it.monitorQuality }) { linked, seen, ready, q -> if (linked && seen && ready) q else null }
            .distinctUntilChanged()
            .collectLatest { quality ->
                if (quality == null) { monitor.stop(); return@collectLatest }
                var failures = 0
                var id = ""
                try {
                    while (true) {
                        id = Secrets.token(6)
                        monitor.expect(id)
                        val ack = send(RequestStream(id, quality))
                        if (ack.error == null) {
                            val startedAt = SystemClock.elapsedRealtime()
                            monitor.state.first { it is MonitorState.Lost }
                            failures = if (SystemClock.elapsedRealtime() - startedAt > 20_000) 0 else failures + 1
                        } else failures++
                        delay(minOf(5_000L, 300L shl minOf(failures, 5)))
                    }
                } finally {
                    c.send(RtcClose(id))
                }
            }
    }

    // ---------------------------------------------------------------- teleprompter

    private val _sync = MutableStateFlow(SyncState.OFFLINE)
    val sync: StateFlow<SyncState> = _sync.asStateFlow()
    private var unconfirmed = 0

    /** Sends a script or position. Runs up to the send before returning, so the order is kept. */
    private fun push(c: Command) {
        if (_link.value !is LinkState.Connected) { _sync.value = SyncState.OFFLINE; return }
        unconfirmed++
        _sync.value = SyncState.SYNCING
        scope.launch {
            val ack = send(c)
            unconfirmed--
            when (ack.error?.code) {
                null -> if (unconfirmed == 0) _sync.value = SyncState.SYNCED
                ErrorCode.NOT_CONNECTED -> _sync.value = SyncState.OFFLINE
                else -> if (c is UpdateScript) ack.error?.let { _messages.tryEmit(it.message) } // stays "syncing"
            }
        }
    }

    fun moveTo(word: Int) { prompter.move(word, CursorSource.MANUAL)?.let { push(UpdateCursor(it)) } }

    fun useScript(id: String, title: String, language: String, text: String) {
        scope.launch {
            client()
            push(UpdateScript(prompter.activate(id, title, language, text)))
        }
    }

    private suspend fun rememberScripts() {
        prompter.state.map { it.script }.distinctUntilChanged().collect { s -> s?.let { library.remember(it) } }
    }

    /** Tells the primary whether it has to listen itself. */
    private suspend fun reportListening(c: ControllerClient) {
        combine(c.state.map { it is LinkState.Connected }.distinctUntilChanged(), follower.report, ::Pair).distinctUntilChanged()
            .collect { (linked, report) -> if (linked) c.send(report) }
    }
}
