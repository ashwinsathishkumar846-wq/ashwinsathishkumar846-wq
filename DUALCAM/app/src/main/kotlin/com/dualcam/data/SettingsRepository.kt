package com.dualcam.data

import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.dualcam.core.camera.LensFacing
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.camera.VideoResolution
import com.dualcam.core.prompter.AutoScroller
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.PromptMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class PromptPosition { TOP, CENTER, BOTTOM }

data class PrompterStyle(
    val visible: Boolean = true,
    val fontSize: Float = 26f,
    /** Opacity of the dark plate behind the text. */
    val plateOpacity: Float = 0.45f,
    val textOpacity: Float = 1f,
    val position: PromptPosition = PromptPosition.TOP,
    /** Flips the text for use with a beam-splitter glass. */
    val mirrored: Boolean = false,
)

data class Settings(
    val lastRole: DeviceRole? = null,
    val lens: LensFacing = LensFacing.BACK,
    val resolution: VideoResolution = VideoResolution.FHD,
    val fps: Int = 30,
    val monitorQuality: MonitorQuality = MonitorQuality.HIGH,
    val recordAudio: Boolean = true,
    val prompter: PrompterStyle = PrompterStyle(),
    val promptMode: PromptMode = PromptMode.VOICE,
    val wordsPerMinute: Int = AutoScroller.DEFAULT_WPM,
    val scriptHints: Boolean = true,
    val speechLanguage: String = "en-US",
    val deviceName: String = Build.MODEL.orEmpty().ifBlank { "Phone" },
    val activeScriptId: String? = null,
    val activeScriptVersion: Long = 0,
)

@Singleton
class SettingsRepository @Inject constructor(private val store: DataStore<Preferences>) {
    private object K {
        val role = stringPreferencesKey("role")
        val lens = stringPreferencesKey("lens")
        val resolution = stringPreferencesKey("resolution")
        val fps = intPreferencesKey("fps")
        val monitor = stringPreferencesKey("monitor_quality")
        val audio = booleanPreferencesKey("record_audio")
        val visible = booleanPreferencesKey("prompter_visible")
        val font = floatPreferencesKey("prompter_font")
        val plate = floatPreferencesKey("prompter_plate")
        val text = floatPreferencesKey("prompter_text")
        val position = stringPreferencesKey("prompter_position")
        val mirrored = booleanPreferencesKey("prompter_mirrored")
        val mode = stringPreferencesKey("prompt_mode")
        val wpm = intPreferencesKey("wpm")
        val hints = booleanPreferencesKey("script_hints")
        val language = stringPreferencesKey("speech_language")
        val name = stringPreferencesKey("device_name")
        val client = stringPreferencesKey("client_id")
        val script = stringPreferencesKey("active_script")
        val scriptVersion = longPreferencesKey("active_script_version")
    }

    val settings: Flow<Settings> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::read)
        .distinctUntilChanged()

    suspend fun current(): Settings = settings.first()

    suspend fun update(change: (Settings) -> Settings) {
        store.edit { p ->
            val s = change(read(p))
            s.lastRole?.let { p[K.role] = it.name } ?: p.remove(K.role)
            p[K.lens] = s.lens.name
            p[K.resolution] = s.resolution.name
            p[K.fps] = s.fps
            p[K.monitor] = s.monitorQuality.name
            p[K.audio] = s.recordAudio
            p[K.visible] = s.prompter.visible
            p[K.font] = s.prompter.fontSize
            p[K.plate] = s.prompter.plateOpacity
            p[K.text] = s.prompter.textOpacity
            p[K.position] = s.prompter.position.name
            p[K.mirrored] = s.prompter.mirrored
            p[K.mode] = s.promptMode.name
            p[K.wpm] = s.wordsPerMinute
            p[K.hints] = s.scriptHints
            p[K.language] = s.speechLanguage
            p[K.name] = s.deviceName
            s.activeScriptId?.let { p[K.script] = it } ?: p.remove(K.script)
            p[K.scriptVersion] = s.activeScriptVersion
        }
    }

    /** Random identifier of this installation, so the primary recognises a returning controller. */
    suspend fun clientId(): String =
        store.edit { p -> if (p[K.client] == null) p[K.client] = UUID.randomUUID().toString() }[K.client]!!

    private fun read(p: Preferences): Settings {
        val d = Settings()
        return Settings(
            lastRole = p[K.role].toEnum<DeviceRole>(),
            lens = p[K.lens].toEnum<LensFacing>() ?: d.lens,
            resolution = p[K.resolution].toEnum<VideoResolution>() ?: d.resolution,
            fps = p[K.fps] ?: d.fps,
            monitorQuality = p[K.monitor].toEnum<MonitorQuality>() ?: d.monitorQuality,
            recordAudio = p[K.audio] ?: d.recordAudio,
            prompter = PrompterStyle(
                visible = p[K.visible] ?: true,
                fontSize = p[K.font] ?: d.prompter.fontSize,
                plateOpacity = p[K.plate] ?: d.prompter.plateOpacity,
                textOpacity = p[K.text] ?: d.prompter.textOpacity,
                position = p[K.position].toEnum<PromptPosition>() ?: d.prompter.position,
                mirrored = p[K.mirrored] ?: false,
            ),
            promptMode = p[K.mode].toEnum<PromptMode>() ?: d.promptMode,
            wordsPerMinute = p[K.wpm] ?: d.wordsPerMinute,
            scriptHints = p[K.hints] ?: d.scriptHints,
            speechLanguage = p[K.language] ?: d.speechLanguage,
            deviceName = p[K.name]?.ifBlank { null } ?: d.deviceName,
            activeScriptId = p[K.script],
            activeScriptVersion = p[K.scriptVersion] ?: 0,
        )
    }

    private inline fun <reified E : Enum<E>> String?.toEnum(): E? = this?.let { n -> enumValues<E>().firstOrNull { it.name == n } }
}
