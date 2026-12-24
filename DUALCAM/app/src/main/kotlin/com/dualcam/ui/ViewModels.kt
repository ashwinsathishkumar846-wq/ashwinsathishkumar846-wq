package com.dualcam.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.protocol.StopRecording
import com.dualcam.core.security.Secrets
import com.dualcam.core.session.AuthMethod
import com.dualcam.core.session.ConnectTarget
import com.dualcam.core.session.Endpoint
import com.dualcam.core.session.HostServer
import com.dualcam.data.PrompterStyle
import com.dualcam.data.ResumeStore
import com.dualcam.data.ScriptDao
import com.dualcam.data.ScriptEntity
import com.dualcam.data.ScriptLibrary
import com.dualcam.data.SessionDao
import com.dualcam.data.Settings
import com.dualcam.data.SettingsRepository
import com.dualcam.di.AppScope
import com.dualcam.net.Discovery
import com.dualcam.net.LocalNetwork
import com.dualcam.primary.PrimaryService
import com.dualcam.primary.PrimarySession
import com.dualcam.secondary.SecondarySession
import com.dualcam.speech.ModelCatalog
import com.dualcam.speech.ModelRepository
import com.dualcam.speech.SpeechModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class WelcomeViewModel @Inject constructor(
    private val settings: SettingsRepository,
    sessions: SessionDao,
    primary: PrimarySession,
    private val secondary: SecondarySession,
    private val resume: ResumeStore,
) : ViewModel() {
    val recent = sessions.recent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val primaryRunning = primary.running
    val link = secondary.link
    val resumable = resume.target
    val lastRole = settings.settings.combine(primary.running) { s, _ -> s.lastRole }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun choose(role: DeviceRole) { viewModelScope.launch { settings.update { it.copy(lastRole = role) } } }
    fun reconnect(t: ConnectTarget) { choose(DeviceRole.SECONDARY); secondary.connect(t) }
    fun leaveSecondary() = secondary.disconnect()
}

/** Look of the teleprompter on this phone. Changes show at once and are stored shortly after. */
abstract class StyledViewModel(private val settings: SettingsRepository) : ViewModel() {
    private val local = MutableStateFlow<PrompterStyle?>(null)
    val style: StateFlow<PrompterStyle> = combine(local, settings.settings) { l, s -> l ?: s.prompter }.stateIn(viewModelScope, SharingStarted.Eagerly, PrompterStyle())
    fun setStyle(s: PrompterStyle) {
        local.value = s
        viewModelScope.launch { settings.update { it.copy(prompter = s) } }
    }
}

@HiltViewModel
class PrimaryViewModel @Inject constructor(@ApplicationContext private val context: Context, val session: PrimarySession, settings: SettingsRepository) : StyledViewModel(settings) {
    fun open() = PrimaryService.start(context)

    /** Saves a running recording completely before the camera is closed. */
    fun leave(then: () -> Unit) {
        viewModelScope.launch {
            if (session.camera.recording.value.isActive) session.execute(StopRecording)
            PrimaryService.stop(context)
            then()
        }
    }
}

@HiltViewModel
class SecondaryViewModel @Inject constructor(val session: SecondarySession, settings: SettingsRepository) : StyledViewModel(settings)

@HiltViewModel
class PairingViewModel @Inject constructor(private val session: SecondarySession, private val network: LocalNetwork, discovery: Discovery) : ViewModel() {
    val link = session.link
    val nearby = discovery.primaries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(2_000), emptyList())
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()
    private val _joining = MutableStateFlow(false)
    /** True while Android asks whether to join the hotspot of the primary phone. */
    val joining: StateFlow<Boolean> = _joining.asStateFlow()

    fun onCode(text: String) {
        when (val r = PairingLink.parse(text)) {
            is PairingLink.ParseResult.Invalid -> _problem.value = r.message
            is PairingLink.ParseResult.Ok -> {
                val l = r.link
                _problem.value = null
                val target = ConnectTarget(l.hosts.map { Endpoint(it, l.port) }, AuthMethod.QR, l.token, l.sessionId, l.deviceName)
                val ssid = l.wifiSsid
                if (ssid != null && !network.canReach(l.hosts)) {
                    _joining.value = true
                    network.join(ssid, l.wifiPassword) { ok ->
                        viewModelScope.launch {
                            _joining.value = false
                            if (ok) session.connect(target) else _problem.value = "The hotspot of the primary phone was not joined. Scan again, or connect to it in the Wi-Fi settings."
                        }
                    }
                } else session.connect(target)
            }
        }
    }

    fun connect(endpoints: List<Endpoint>, sessionId: String?, code: String) {
        val clean = Secrets.normaliseCode(code)
        if (clean.length != Secrets.CODE_LENGTH) { _problem.value = "The code has ${Secrets.CODE_LENGTH} letters and digits."; return }
        _problem.value = null
        session.connect(ConnectTarget(endpoints, AuthMethod.CODE, clean, sessionId))
    }

    fun connectTo(address: String, port: String, code: String) {
        val host = address.trim()
        val p = port.trim().ifEmpty { HostServer.DEFAULT_PORT.toString() }.toIntOrNull()
        when {
            !PairingLink.isLocalIpv4(host) -> _problem.value = "Enter the local address shown on the primary phone, for example 192.168.1.20."
            p == null || p !in 1024..65535 -> _problem.value = "The port is a number between 1024 and 65535."
            else -> connect(listOf(Endpoint(host, p)), null, code)
        }
    }

    fun cancel() = session.disconnect()
    fun clearProblem() { _problem.value = null }
}

@HiltViewModel
class ScriptsViewModel @Inject constructor(
    private val dao: ScriptDao,
    library: ScriptLibrary,
    settings: SettingsRepository,
    private val primary: PrimarySession,
    private val secondary: SecondarySession,
    @AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val scripts = library.scripts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val active = settings.settings.combine(library.scripts) { s, _ -> s.activeScriptId }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rename(id: String, title: String) { viewModelScope.launch { dao.rename(id, title.trim().ifEmpty { "Untitled" }, System.currentTimeMillis()) } }
    fun delete(id: String) { viewModelScope.launch { dao.delete(id) } }

    /** Puts a script on the teleprompter of both phones. */
    fun use(s: ScriptEntity) {
        appScope.launch {
            if (primary.running.value) primary.useScript(s.id, s.title, s.language, s.text) else secondary.useScript(s.id, s.title, s.language, s.text)
        }
    }
}

data class Draft(val title: String = "", val language: String = "en-US", val text: String = "", val loaded: Boolean = false, val changed: Boolean = false)

@HiltViewModel
class EditorViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val dao: ScriptDao,
    private val settings: SettingsRepository,
    private val primary: PrimarySession,
    private val secondary: SecondarySession,
    private val models: ModelRepository,
    @ApplicationContext private val context: Context,
    @AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    private val id: String = saved.get<String>("id")?.takeIf { it != "new" } ?: saved.get<String>("draftId") ?: UUID.randomUUID().toString().also { saved["draftId"] = it }
    private val _draft = MutableStateFlow(Draft())
    val draft: StateFlow<Draft> = _draft.asStateFlow()

    init {
        viewModelScope.launch {
            val e = dao.find(id)
            _draft.value = if (e != null) Draft(e.title, e.language, e.text, loaded = true) else Draft(language = models.languageForNewScript(settings.current().speechLanguage), loaded = true)
        }
    }

    fun edit(change: (Draft) -> Draft) = _draft.update { change(it).copy(changed = true) }

    /** Stores the draft. When it is on the teleprompter right now, both phones get the new text. */
    fun save(use: Boolean = false) {
        val d = _draft.value
        if (!d.loaded || d.text.isBlank() && d.title.isBlank()) return
        val title = d.title.trim().ifEmpty { d.text.trim().lineSequence().first().take(40).ifEmpty { "Untitled" } }
        _draft.update { it.copy(title = title, changed = false) }
        appScope.launch {
            dao.save(ScriptEntity(id, title, d.language, d.text, System.currentTimeMillis()))
            settings.update { it.copy(speechLanguage = d.language) }
            val showing = (if (primary.running.value) primary.prompter else secondary.prompter).state.value.script?.scriptId == id
            if (use || showing) {
                if (primary.running.value) primary.useScript(id, title, d.language, d.text) else secondary.useScript(id, title, d.language, d.text)
            }
        }
    }

    fun open(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { String(it.readNBytesCompat(1_000_000), Charsets.UTF_8) } }.getOrNull()
            } ?: return@launch
            edit { it.copy(text = text.removePrefix("\uFEFF").take(MAX_CHARS)) }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val b = ByteArray(16 * 1024)
        while (out.size() < limit) { val n = read(b, 0, minOf(b.size, limit - out.size())); if (n < 0) break; out.write(b, 0, n) }
        return out.toByteArray()
    }

    companion object { const val MAX_CHARS = 200_000 }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(private val repo: SettingsRepository, private val models: ModelRepository, private val sessions: SessionDao) : ViewModel() {
    val settings = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val modelStates = models.states
    fun update(change: (Settings) -> Settings) { viewModelScope.launch { repo.update(change) } }
    fun download(m: SpeechModel) = models.download(m)
    fun import(m: SpeechModel, uri: Uri) = models.import(m, uri)
    fun cancel(m: SpeechModel) = models.cancel(m)
    fun delete(m: SpeechModel) = models.delete(m)
    fun clearHistory() { viewModelScope.launch { sessions.clear() } }
    val catalog = ModelCatalog.models
}
