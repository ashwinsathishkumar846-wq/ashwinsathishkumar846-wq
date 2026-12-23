package com.dualcam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.dualcam.core.camera.CameraCapabilities
import com.dualcam.core.camera.CameraConfigResolver
import com.dualcam.core.camera.CameraStatus
import com.dualcam.core.camera.FocusMode
import com.dualcam.core.camera.FrameGeometry
import com.dualcam.core.camera.LensFacing
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.camera.RecordingStatus
import com.dualcam.core.camera.VideoResolution
import com.dualcam.core.protocol.CommandResult
import com.dualcam.core.protocol.ErrorCode
import com.dualcam.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The only owner of the camera. One CameraX session feeds the preview, the recorder and the frame
 * tap for the live monitor, so the camera is never opened twice.
 *
 * Confined to the main thread. Every command returns after the camera confirmed or refused it, and
 * [status] only ever contains values reported by the camera.
 */
@OptIn(ExperimentalCamera2Interop::class)
@Singleton
class CameraController @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val verifier: RecordingVerifier,
) {
    private val _status = MutableStateFlow(CameraStatus())
    val status: StateFlow<CameraStatus> = _status.asStateFlow()
    private val _recording = MutableStateFlow(RecordingStatus())
    val recording: StateFlow<RecordingStatus> = _recording.asStateFlow()

    /** Receives frames for the monitor on a background thread and must close them. */
    @Volatile var frameTap: ImageAnalysis.Analyzer? = null

    /**
     * Belongs to the session and not to a screen: the preview surface stays the same when the
     * activity goes away, so the running recording is never disturbed by a reconfiguration.
     */
    private var _previewView: PreviewView? = null
    val previewView: PreviewView
        get() = _previewView ?: PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }.also { _previewView = it }

    private class Bound(
        val owner: LifecycleOwner,
        val camera: Camera,
        val preview: Preview,
        val video: VideoCapture<Recorder>,
        val analysis: ImageAnalysis,
    )

    private var provider: ProcessCameraProvider? = null
    private var bound: Bound? = null
    private val lock = Mutex()
    private val analysisExecutor = Executors.newSingleThreadExecutor { Thread(it, "monitor-frames") }
    @Volatile private var frameRotation = 0

    private var active: Recording? = null
    private var stopRequested = false
    private var finished: CompletableDeferred<RecordingStatus>? = null
    private var activeName = ""
    private var focusReset: Job? = null

    // ---------------------------------------------------------------- opening and configuring

    /** Opens the camera with the closest supported configuration. */
    suspend fun open(owner: LifecycleOwner, lens: LensFacing, resolution: VideoResolution, fps: Int): CommandResult = lock.withLock {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return fail(ErrorCode.PERMISSION_DENIED, "Camera access was not granted.")
        }
        val p = provider ?: try {
            ProcessCameraProvider.awaitInstance(context).also { provider = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return fail(ErrorCode.CAMERA_NOT_READY, "The camera of this phone could not be started.")
        }
        val available = LensFacing.entries.filter { runCatching { p.hasCamera(it.selector) }.getOrDefault(false) }
        val facing = lens.takeIf { it in available } ?: available.firstOrNull() ?: return fail(ErrorCode.UNSUPPORTED, "No camera was found on this phone.")
        bind(p, owner, facing, resolution, fps, canSwitch = available.size > 1)
    }

    fun close() {
        focusReset?.cancel()
        orientation.disable()
        provider?.unbindAll()
        bound = null
        (_previewView?.parent as? ViewGroup)?.removeView(_previewView)
        _previewView = null
        _status.value = CameraStatus()
    }

    suspend fun switchCamera() = reconfigure { s -> s.copy(lens = if (s.lens == LensFacing.BACK) LensFacing.FRONT else LensFacing.BACK) }

    suspend fun setResolution(r: VideoResolution): CommandResult {
        if (r !in status.value.capabilities.resolutions) return CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera cannot record ${r.label}.")
        return reconfigure { it.copy(resolution = r) }
    }

    suspend fun setFps(fps: Int): CommandResult {
        val s = status.value
        if (fps !in s.capabilities.frameRates[s.resolution].orEmpty()) return CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera cannot record ${s.resolution.label} at $fps fps.")
        return reconfigure { it.copy(fps = fps) }
    }

    private suspend fun reconfigure(change: (CameraStatus) -> CameraStatus): CommandResult = lock.withLock {
        val b = bound ?: return NOT_READY
        if (recording.value.isActive) return CommandResult.Failed(ErrorCode.INVALID_STATE, "Stop the recording before changing the camera or format.")
        val old = status.value
        val wanted = change(old)
        if (wanted.lens != old.lens && !old.capabilities.canSwitchCamera) return CommandResult.Failed(ErrorCode.UNSUPPORTED, "This phone has only one usable camera.")
        val p = provider ?: return NOT_READY
        val result = bind(p, b.owner, wanted.lens, wanted.resolution, wanted.fps, old.capabilities.canSwitchCamera)
        if (result is CommandResult.Failed) bind(p, b.owner, old.lens, old.resolution, old.fps, old.capabilities.canSwitchCamera)
        result
    }

    private fun fail(code: ErrorCode, message: String): CommandResult {
        _status.update { it.copy(ready = false, problem = message) }
        return CommandResult.Failed(code, message)
    }

    private fun session(resolution: VideoResolution, fps: Range<Int>?): Triple<SessionConfig, VideoCapture<Recorder>, Pair<Preview, ImageAnalysis>> {
        val wide = AspectRatioStrategy(androidx.camera.core.AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(wide).build())
            .build()
        val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(resolution.quality)).build()
        val video = VideoCapture.withOutput(recorder)
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(wide)
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()
        val config = SessionConfig.Builder(preview, video, analysis).apply { fps?.let(::setFrameRateRange) }.build()
        return Triple(config, video, preview to analysis)
    }

    private suspend fun bind(p: ProcessCameraProvider, owner: LifecycleOwner, lens: LensFacing, resolution: VideoResolution, fps: Int, canSwitch: Boolean): CommandResult {
        val info = p.getCameraInfo(lens.selector)
        val caps = capabilities(info, canSwitch)
        val choice = CameraConfigResolver.resolve(resolution, fps, caps)
            ?: return fail(ErrorCode.UNSUPPORTED, "This camera cannot record 720p or better.")

        focusReset?.cancel()
        // Some phones refuse a combination that they reported as supported. Step down until one works.
        val attempts = caps.resolutions.filter { it <= choice.resolution }.sortedDescending().flatMap { r ->
            val rates = caps.frameRates[r].orEmpty()
            (if (r == choice.resolution) listOf(choice.fps) + (rates - choice.fps).filter { it <= choice.fps }.sortedDescending() else rates.filter { it <= choice.fps }.sortedDescending().ifEmpty { rates })
                .map { r to it }
        }
        for ((r, f) in attempts) {
            val range = FrameGeometry.rangeFor(f, ranges(info, r))
            val (config, video, others) = session(r, range?.let { Range(it.first, it.last) })
            val (preview, analysis) = others
            preview.surfaceProvider = previewView.surfaceProvider
            analysis.setAnalyzer(analysisExecutor) { image ->
                frameRotation = image.imageInfo.rotationDegrees
                frameTap?.analyze(image) ?: image.close()
            }
            p.unbindAll()
            val camera = try {
                p.bindToLifecycle(owner, lens.selector, config)
            } catch (_: IllegalArgumentException) {
                continue
            } catch (_: IllegalStateException) {
                continue
            }
            bound = Bound(owner, camera, preview, video, analysis)
            applyRotation(targetRotation)
            orientation.enable()
            _status.value = CameraStatus(ready = false, lens = lens, resolution = r, fps = f, capabilities = caps)
            observe(owner, camera)
            val open = withTimeoutOrNull(8_000) { status.first { it.ready || it.problem != null } }
            if (open?.ready != true) return CommandResult.Failed(ErrorCode.CAMERA_NOT_READY, open?.problem ?: "The camera did not start in time.")
            val note = if (r != resolution || f != fps) "${resolution.label} at $fps fps is not available here. Using ${r.label} at $f fps." else null
            return CommandResult.Done(note)
        }
        bound = null
        return fail(ErrorCode.CAMERA_NOT_READY, "The camera refused every recording format.")
    }

    private fun observe(owner: LifecycleOwner, camera: Camera) {
        fun current() = bound?.camera === camera
        camera.cameraInfo.cameraState.observe(owner) { s ->
            if (!current()) return@observe
            val problem = s.error?.let(::describe)
            _status.update { it.copy(ready = s.type == CameraState.Type.OPEN && problem == null, problem = problem) }
        }
        camera.cameraInfo.zoomState.observe(owner) { z -> if (current() && z != null) _status.update { it.copy(zoom = z.zoomRatio) } }
        camera.cameraInfo.torchState.observe(owner) { t -> if (current()) _status.update { it.copy(flashOn = t == TorchState.ON) } }
    }

    private fun describe(e: CameraState.StateError): String = when (e.code) {
        CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Another app is using the camera. Close it to continue."
        CameraState.ERROR_CAMERA_DISABLED -> "The camera is blocked by this phone's settings."
        CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "Turn off Do Not Disturb to use the camera."
        else -> "The camera reported an error. Reopen the camera."
    }

    // ---------------------------------------------------------------- capabilities

    private fun ranges(info: CameraInfo, r: VideoResolution): List<IntRange> {
        val specific = runCatching { info.getSupportedFrameRateRanges(session(r, null).first) }.getOrDefault(emptySet())
        return specific.map { it.lower..it.upper }
    }

    private fun capabilities(info: CameraInfo, canSwitch: Boolean): CameraCapabilities {
        val qualities = Recorder.getVideoCapabilities(info).getSupportedQualities(DynamicRange.SDR)
        // Asked for the exact combination of preview, recording and monitor that DUALCAM uses.
        val rates = VideoResolution.entries.filter { it.quality in qualities }.associateWith { r ->
            val available = ranges(info, r)
            listOf(24, 30, 60).filter { FrameGeometry.rangeFor(it, available) != null }
        }.filterValues { it.isNotEmpty() }
        val zoom = info.zoomState.value
        val exposure = info.exposureState
        val c2 = Camera2CameraInfo.from(info)
        val nearest = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val afModes = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        val canFocus = CameraMetadata.CONTROL_AF_MODE_AUTO in afModes
        return CameraCapabilities(
            resolutions = rates.keys.toList(),
            frameRates = rates,
            minZoom = zoom?.minZoomRatio ?: 1f,
            maxZoom = zoom?.maxZoomRatio ?: 1f,
            minExposureIndex = if (exposure.isExposureCompensationSupported) exposure.exposureCompensationRange.lower else 0,
            maxExposureIndex = if (exposure.isExposureCompensationSupported) exposure.exposureCompensationRange.upper else 0,
            exposureStep = if (exposure.isExposureCompensationSupported) exposure.exposureCompensationStep.toFloat() else 0f,
            hasFlash = info.hasFlashUnit(),
            canSwitchCamera = canSwitch,
            focusModes = buildList {
                add(FocusMode.AUTO)
                if (canFocus) { add(FocusMode.POINT); add(FocusMode.LOCK) }
                if (nearest > 0f && CameraMetadata.CONTROL_AF_MODE_OFF in afModes) add(FocusMode.MANUAL)
            },
            canLockExposure = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
        )
    }

    // ---------------------------------------------------------------- live controls

    private suspend fun control(block: suspend (Camera) -> CommandResult): CommandResult {
        val b = bound?.takeIf { status.value.ready } ?: return NOT_READY
        return try {
            block(b.camera)
        } catch (_: CameraControl.OperationCanceledException) {
            CommandResult.Done() // replaced by a newer value of the same control
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            CommandResult.Failed(ErrorCode.INTERNAL, "The camera did not accept this setting.")
        }
    }

    suspend fun setZoom(ratio: Float) = control { c ->
        val caps = status.value.capabilities
        c.cameraControl.setZoomRatio(ratio.coerceIn(caps.minZoom, caps.maxZoom)).await()
        CommandResult.Done()
    }

    suspend fun setFlash(on: Boolean) = control { c ->
        if (!status.value.capabilities.hasFlash) CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera has no flash.")
        else { c.cameraControl.enableTorch(on).await(); CommandResult.Done() }
    }

    suspend fun setExposure(index: Int, locked: Boolean) = control { c ->
        val caps = status.value.capabilities
        if (caps.minExposureIndex == caps.maxExposureIndex && index != 0) return@control CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera has no exposure adjustment.")
        if (locked && !caps.canLockExposure) return@control CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera cannot lock the exposure.")
        val wanted = index.coerceIn(caps.minExposureIndex, caps.maxExposureIndex)
        if (locked != status.value.exposureLocked) {
            applyInterop(c, status.value.copy(exposureLocked = locked))
            _status.update { it.copy(exposureLocked = locked) }
        }
        if (wanted != status.value.exposureIndex) {
            val actual = c.cameraControl.setExposureCompensationIndex(wanted).await()
            _status.update { it.copy(exposureIndex = actual ?: wanted) }
        }
        CommandResult.Done()
    }

    /** @param x and [y] are 0..1 in the upright, unmirrored picture that the monitor shows. */
    suspend fun setFocus(mode: FocusMode, x: Float, y: Float, distance: Float): CommandResult {
        if (mode !in status.value.capabilities.focusModes) return CommandResult.Failed(ErrorCode.UNSUPPORTED, "This camera does not support that focus mode.")
        return when (mode) {
            FocusMode.AUTO -> control { c -> releaseFocus(c); CommandResult.Done() }
            FocusMode.MANUAL -> control { c ->
                focusReset?.cancel()
                val next = status.value.copy(focusMode = FocusMode.MANUAL, focusDistance = distance)
                applyInterop(c, next)
                _status.update { it.copy(focusMode = FocusMode.MANUAL, focusDistance = distance) }
                CommandResult.Done()
            }
            FocusMode.POINT, FocusMode.LOCK -> {
                val b = bound ?: return NOT_READY
                val (bx, by) = FrameGeometry.uprightToBuffer(x, y, frameRotation)
                focusOn(SurfaceOrientedMeteringPointFactory(1f, 1f, b.analysis).createPoint(bx, by), mode)
            }
        }
    }

    /** Focuses on a point created by the preview on this phone. */
    suspend fun focusOn(point: MeteringPoint, mode: FocusMode = FocusMode.POINT) = control { c ->
        focusReset?.cancel()
        if (status.value.focusMode == FocusMode.MANUAL) applyInterop(c, status.value.copy(focusMode = FocusMode.AUTO))
        val hold = mode == FocusMode.LOCK
        // Locking holds the focus only; the exposure stays automatic unless it is locked separately.
        val flags = if (hold) FocusMeteringAction.FLAG_AF else FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        val action = FocusMeteringAction.Builder(point, flags).apply { if (hold) disableAutoCancel() else setAutoCancelDuration(HOLD_POINT_S, TimeUnit.SECONDS) }.build()
        val result = c.cameraControl.startFocusAndMetering(action).await()
        _status.update { it.copy(focusMode = mode) }
        if (!hold) focusReset = scope.launch {
            delay(HOLD_POINT_S * 1000)
            _status.update { if (it.focusMode == FocusMode.POINT) it.copy(focusMode = FocusMode.AUTO) else it }
        }
        CommandResult.Done(if (result.isFocusSuccessful) null else "The camera could not focus sharply there.")
    }

    private suspend fun releaseFocus(c: Camera) {
        focusReset?.cancel()
        applyInterop(c, status.value.copy(focusMode = FocusMode.AUTO))
        c.cameraControl.cancelFocusAndMetering().await()
        _status.update { it.copy(focusMode = FocusMode.AUTO) }
    }

    /** Settings CameraX has no call for. Every call replaces all of them. */
    private suspend fun applyInterop(c: Camera, s: CameraStatus) {
        val options = CaptureRequestOptions.Builder().apply {
            if (s.exposureLocked) setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
            if (s.focusMode == FocusMode.MANUAL) {
                val nearest = Camera2CameraInfo.from(c.cameraInfo).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDistance.coerceIn(0f, 1f) * nearest)
            }
        }.build()
        Camera2CameraControl.from(c.cameraControl).setCaptureRequestOptions(options).await()
    }

    // ---------------------------------------------------------------- orientation

    private var targetRotation = Surface.ROTATION_0

    /** Follows how the phone is held, even when the screen rotation is locked or the app is hidden. */
    private val orientation = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees == ORIENTATION_UNKNOWN) return
            val near = ((degrees + 45) / 90 * 90) % 360
            // A dead zone keeps the picture from flipping back and forth near the diagonal.
            val off = minOf((degrees - near + 360) % 360, (near - degrees + 360) % 360)
            if (off > 30) return
            val r = when (near) { 90 -> Surface.ROTATION_270; 180 -> Surface.ROTATION_180; 270 -> Surface.ROTATION_90; else -> Surface.ROTATION_0 }
            if (r != targetRotation) applyRotation(r)
        }
    }

    private fun applyRotation(r: Int) {
        targetRotation = r
        bound?.let {
            it.video.targetRotation = r // a running recording keeps the rotation it started with
            it.analysis.targetRotation = r
        }
    }

    // ---------------------------------------------------------------- recording

    /** Returns when the recorder reports that the first data was written, not before. */
    @SuppressLint("MissingPermission") // audio is only enabled when granted
    suspend fun startRecording(wantAudio: Boolean): CommandResult = lock.withLock {
        val b = bound?.takeIf { status.value.ready } ?: return NOT_READY
        if (recording.value.isActive) return CommandResult.Failed(ErrorCode.INVALID_STATE, "A recording is already running.")
        if (freeBytes() < MIN_FREE_BYTES) return CommandResult.Failed(ErrorCode.STORAGE, "There is not enough free storage to record.")
        val audio = wantAudio && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val name = "DUALCAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/DUALCAM")
        }
        val output = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build()
        val started = CompletableDeferred<CommandResult>()
        val done = CompletableDeferred<RecordingStatus>()
        finished = done
        stopRequested = false
        activeName = name
        _recording.value = RecordingStatus(RecordingPhase.STARTING, withAudio = audio)
        val expected = status.value
        active = try {
            b.video.output.prepareRecording(context, output).apply { if (audio) withAudioEnabled() }
                .start(ContextCompat.getMainExecutor(context)) { onEvent(it, audio, expected, started, done) }
        } catch (_: Exception) {
            _recording.value = RecordingStatus(lastError = "The recorder could not start.")
            return CommandResult.Failed(ErrorCode.INTERNAL, "The recorder could not start.")
        }
        val result = withTimeoutOrNull(START_LIMIT_MS) { started.await() }
        if (result == null) {
            // A start that arrives after this must not look like a running recording.
            stopRequested = true
            _recording.update { it.copy(phase = RecordingPhase.SAVING) }
            active?.stop()
            watchFinish(done, expected, audio)
            return CommandResult.Failed(ErrorCode.TIMEOUT, "The recorder did not start in time.")
        }
        result
    }

    private var lastStatusAt = 0L

    private fun onEvent(e: VideoRecordEvent, audio: Boolean, expected: CameraStatus, started: CompletableDeferred<CommandResult>, done: CompletableDeferred<RecordingStatus>) {
        if (done.isCompleted) return // given up on in recoverFromStuckRecorder
        val elapsed = TimeUnit.NANOSECONDS.toMillis(e.recordingStats.recordedDurationNanos)
        val bytes = e.recordingStats.numBytesRecorded
        when (e) {
            is VideoRecordEvent.Start -> {
                if (!stopRequested) _recording.value = RecordingStatus(RecordingPhase.RECORDING, withAudio = audio)
                started.complete(CommandResult.Done(if (audio) null else "Recording without sound."))
            }
            is VideoRecordEvent.Pause -> _recording.update { it.copy(phase = RecordingPhase.PAUSED, elapsedMs = elapsed, sizeBytes = bytes) }
            is VideoRecordEvent.Resume -> _recording.update { it.copy(phase = RecordingPhase.RECORDING, elapsedMs = elapsed, sizeBytes = bytes) }
            is VideoRecordEvent.Status -> {
                val now = SystemClock.elapsedRealtime()
                if (now - lastStatusAt >= 200 && !stopRequested) {
                    lastStatusAt = now
                    _recording.update { it.copy(elapsedMs = elapsed, sizeBytes = bytes) }
                }
            }
            is VideoRecordEvent.Finalize -> {
                active = null
                started.complete(CommandResult.Failed(ErrorCode.INTERNAL, finalizeMessage(e.error) ?: "The recording ended immediately."))
                scope.launch { finish(e, expected, audio, done) }
            }
        }
    }

    private suspend fun finish(e: VideoRecordEvent.Finalize, expected: CameraStatus, audio: Boolean, done: CompletableDeferred<RecordingStatus>) {
        _recording.update { it.copy(phase = RecordingPhase.SAVING) }
        val uri = e.outputResults.outputUri
        val message = finalizeMessage(e.error)
        val report = if (uri == Uri.EMPTY || e.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) null
        else withContext(Dispatchers.IO) { verifier.verify(uri, expected.resolution, expected.fps, audio) }
        val result = RecordingStatus(
            phase = RecordingPhase.IDLE,
            withAudio = audio,
            lastReport = report,
            lastError = if (report != null) message else message ?: "The video could not be saved.",
        )
        if (done.complete(result)) _recording.value = result
    }

    /**
     * When the video encoder of the phone fails while it is being stopped, CameraX never reports the
     * end of the recording. Without this the app would show "Saving" until it is restarted.
     */
    private fun watchFinish(done: CompletableDeferred<RecordingStatus>, expected: CameraStatus, audio: Boolean) {
        scope.launch {
            if (withTimeoutOrNull(FINISH_LIMIT_MS) { done.await() } == null && active != null) recoverFromStuckRecorder(done, expected, audio)
        }
    }

    private suspend fun recoverFromStuckRecorder(done: CompletableDeferred<RecordingStatus>, expected: CameraStatus, audio: Boolean) {
        // A new recorder and encoder. Taking the camera away can also make the old recorder finish.
        lock.withLock {
            val b = bound
            val p = provider
            if (b != null && p != null) bind(p, b.owner, expected.lens, expected.resolution, expected.fps, expected.capabilities.canSwitchCamera)
        }
        if (withTimeoutOrNull(2_000) { done.await() } != null) return
        val report = withContext(Dispatchers.IO) { findSaved(activeName)?.let { verifier.verify(it, expected.resolution, expected.fps, audio) } }
        val result = RecordingStatus(
            phase = RecordingPhase.IDLE,
            withAudio = audio,
            lastReport = report,
            lastError = if (report != null) "The video encoder stopped responding. Check the end of ${report.fileName}." else "The video encoder of this phone stopped responding. The video could not be saved.",
        )
        active = null
        if (done.complete(result)) _recording.value = result
    }

    /** The file of a recording that was never reported as finished. Makes it visible in the gallery. */
    private fun findSaved(name: String): Uri? = runCatching {
        val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("$name%"))
            if (Build.VERSION.SDK_INT >= 30) putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        context.contentResolver.query(videos, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.DATA), query, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            ContentUris.withAppendedId(videos, c.getLong(0)).also { uri ->
                if (c.getInt(1) != 0) context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                c.getString(2)?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) } // length and size in the gallery
            }
        }
    }.getOrNull()

    private fun finalizeMessage(error: Int): String? = when (error) {
        VideoRecordEvent.Finalize.ERROR_NONE -> null
        VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> "The recording stopped because the storage is full."
        VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> "The recording stopped at the largest file size this phone supports."
        VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> "The recording stopped because the camera was interrupted."
        VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> "The recording was too short to save."
        VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED -> "The video encoder of this phone failed."
        else -> "The recording ended unexpectedly."
    }

    /** Returns after the file was finished and checked. */
    suspend fun stopRecording(): CommandResult {
        val r = active ?: return CommandResult.Failed(ErrorCode.INVALID_STATE, "No recording is running.")
        val done = finished ?: return NOT_READY
        if (!stopRequested) {
            stopRequested = true
            _recording.update { it.copy(phase = RecordingPhase.SAVING) }
            r.stop()
            watchFinish(done, status.value, recording.value.withAudio)
        }
        val s = done.await()
        return if (s.lastReport != null) CommandResult.Done(s.lastError ?: s.lastReport?.warnings?.firstOrNull())
        else CommandResult.Failed(ErrorCode.STORAGE, s.lastError ?: "The video could not be saved.")
    }

    suspend fun pauseRecording() = changePhase(RecordingPhase.RECORDING, RecordingPhase.PAUSED, "There is no running recording to pause.") { it.pause() }
    suspend fun resumeRecording() = changePhase(RecordingPhase.PAUSED, RecordingPhase.RECORDING, "The recording is not paused.") { it.resume() }

    private suspend fun changePhase(from: RecordingPhase, to: RecordingPhase, wrong: String, action: (Recording) -> Unit): CommandResult {
        val r = active
        if (r == null || recording.value.phase != from) return CommandResult.Failed(ErrorCode.INVALID_STATE, wrong)
        action(r)
        val s = withTimeoutOrNull(5_000) { recording.first { it.phase == to || it.phase == RecordingPhase.IDLE } }
        return if (s?.phase == to) CommandResult.Done() else CommandResult.Failed(ErrorCode.TIMEOUT, "The recorder did not confirm.")
    }

    private fun freeBytes(): Long = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    private val LensFacing.selector get() = if (this == LensFacing.BACK) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
    private val VideoResolution.quality: Quality
        get() = when (this) { VideoResolution.HD -> Quality.HD; VideoResolution.FHD -> Quality.FHD; VideoResolution.UHD -> Quality.UHD }

    private companion object {
        const val HOLD_POINT_S = 5L
        const val START_LIMIT_MS = 15_000L
        /** Finishing a file takes a second or two, also after hours of recording. */
        const val FINISH_LIMIT_MS = 25_000L
        const val MIN_FREE_BYTES = 200L * 1024 * 1024
        val NOT_READY = CommandResult.Failed(ErrorCode.CAMERA_NOT_READY, "The camera is not ready.")
    }
}
