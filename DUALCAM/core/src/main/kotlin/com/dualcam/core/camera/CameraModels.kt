package com.dualcam.core.camera

import kotlinx.serialization.Serializable

@Serializable
enum class VideoResolution(val label: String, val width: Int, val height: Int) {
    HD("720p", 1280, 720),
    FHD("1080p", 1920, 1080),
    UHD("4K", 3840, 2160),
}

@Serializable
enum class LensFacing { BACK, FRONT }

@Serializable
enum class FocusMode {
    /** Continuous autofocus. */
    AUTO,
    /** Meter and focus on a point, then return to continuous autofocus. */
    POINT,
    /** Keep the lens where it is. */
    LOCK,
    /** Fixed distance set by the user. */
    MANUAL,
}

@Serializable
enum class RecordingPhase { IDLE, STARTING, RECORDING, PAUSED, SAVING }

/** What the open camera can really do. Everything the UI offers is derived from this. */
@Serializable
data class CameraCapabilities(
    val resolutions: List<VideoResolution> = emptyList(),
    /** Supported frame rates for each resolution in [resolutions]. */
    val frameRates: Map<VideoResolution, List<Int>> = emptyMap(),
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val minExposureIndex: Int = 0,
    val maxExposureIndex: Int = 0,
    val exposureStep: Float = 0f,
    val hasFlash: Boolean = false,
    val canSwitchCamera: Boolean = false,
    val focusModes: List<FocusMode> = listOf(FocusMode.AUTO),
    val canLockExposure: Boolean = false,
)

/** Settings actually in effect on the primary, never the requested ones. */
@Serializable
data class CameraStatus(
    val ready: Boolean = false,
    val lens: LensFacing = LensFacing.BACK,
    val resolution: VideoResolution = VideoResolution.FHD,
    val fps: Int = 30,
    val zoom: Float = 1f,
    val exposureIndex: Int = 0,
    val exposureLocked: Boolean = false,
    val focusMode: FocusMode = FocusMode.AUTO,
    val focusDistance: Float = 0f,
    val flashOn: Boolean = false,
    val capabilities: CameraCapabilities = CameraCapabilities(),
    val problem: String? = null,
)

/** Measured from the finished file, so it reports what was recorded and not what was asked for. */
@Serializable
data class RecordingReport(
    val fileName: String,
    val width: Int,
    val height: Int,
    val fps: Float,
    val durationMs: Long,
    val sizeBytes: Long,
    val hasAudio: Boolean,
    val videoMime: String,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class RecordingStatus(
    val phase: RecordingPhase = RecordingPhase.IDLE,
    /** Recorded duration when this status was created, without pauses. */
    val elapsedMs: Long = 0,
    val sizeBytes: Long = 0,
    val withAudio: Boolean = true,
    val lastReport: RecordingReport? = null,
    val lastError: String? = null,
) {
    val isActive: Boolean get() = phase != RecordingPhase.IDLE
}

/** Chooses real settings from what was asked for and what the camera supports. */
object CameraConfigResolver {
    data class Choice(val resolution: VideoResolution, val fps: Int, val note: String?)

    fun resolve(wanted: VideoResolution, wantedFps: Int, caps: CameraCapabilities): Choice? {
        if (caps.resolutions.isEmpty()) return null
        val resolution = wanted.takeIf { it in caps.resolutions }
            ?: caps.resolutions.filter { it < wanted }.maxOrNull()
            ?: caps.resolutions.min()
        val rates = caps.frameRates[resolution].orEmpty().ifEmpty { listOf(30) }
        val fps = wantedFps.takeIf { it in rates }
            ?: rates.filter { it < wantedFps }.maxOrNull()
            ?: rates.min()
        val note = if (resolution != wanted || fps != wantedFps) {
            "${wanted.label} at $wantedFps fps is not available on this camera. Using ${resolution.label} at $fps fps."
        } else null
        return Choice(resolution, fps, note)
    }
}

/** Limits for the live monitor. The recording always keeps priority over it. */
data class MonitorProfile(val width: Int, val height: Int, val fps: Int, val maxBitrateKbps: Int)

@Serializable
enum class MonitorQuality { LOW, BALANCED, HIGH }

object MonitorPolicy {
    /** @param thermalLevel PowerManager thermal status, 0 (none) to 6 (shutdown). */
    fun profile(quality: MonitorQuality, recording: RecordingPhase, resolution: VideoResolution, fps: Int, thermalLevel: Int): MonitorProfile {
        val base = when (quality) {
            MonitorQuality.LOW -> MonitorProfile(640, 360, 20, 700)
            MonitorQuality.BALANCED -> MonitorProfile(960, 540, 30, 1800)
            MonitorQuality.HIGH -> MonitorProfile(1280, 720, 30, 3500)
        }
        val heavy = recording != RecordingPhase.IDLE && (resolution == VideoResolution.UHD || fps > 30)
        return when {
            thermalLevel >= 4 -> MonitorProfile(480, 270, 10, 300)
            thermalLevel == 3 -> MonitorProfile(640, 360, 15, 600)
            thermalLevel == 2 || heavy -> base.copy(fps = minOf(base.fps, 24), maxBitrateKbps = minOf(base.maxBitrateKbps, 2500))
            else -> base
        }
    }
}
