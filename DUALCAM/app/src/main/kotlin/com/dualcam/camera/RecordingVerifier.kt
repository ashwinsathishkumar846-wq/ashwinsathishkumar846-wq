package com.dualcam.camera

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.dualcam.core.camera.RecordingReport
import com.dualcam.core.camera.VideoResolution
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Opens a finished recording and reports what is really in the file. */
class RecordingVerifier @Inject constructor(@ApplicationContext private val context: Context) {

    /** Null when the file is not a playable video. */
    fun verify(uri: Uri, wanted: VideoResolution, wantedFps: Int, wantedAudio: Boolean): RecordingReport? = runCatching {
        var video: MediaFormat? = null
        var hasAudio = false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) video = f
                if (mime.startsWith("audio/")) hasAudio = true
            }
        } finally {
            extractor.release()
        }
        val v = video ?: return null

        var frames = 0
        var durationMs = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            frames = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } finally {
            retriever.release()
        }
        val (name, size) = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() to c.getLong(1) else null } ?: ("" to 0L)
        // The gallery entry can be older than the end of the file.
        val fileSize = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: 0L

        val width = v.getInteger(MediaFormat.KEY_WIDTH)
        val height = v.getInteger(MediaFormat.KEY_HEIGHT)
        val fps = if (durationMs > 0) frames * 1000f / durationMs else 0f
        RecordingReport(
            fileName = name, width = width, height = height, fps = fps, durationMs = durationMs, sizeBytes = maxOf(size, fileSize),
            hasAudio = hasAudio, videoMime = v.getString(MediaFormat.KEY_MIME).orEmpty(),
            warnings = warnings(width, height, fps, durationMs, hasAudio, wanted, wantedFps, wantedAudio),
        )
    }.getOrNull()

    companion object {
        internal fun warnings(width: Int, height: Int, fps: Float, durationMs: Long, hasAudio: Boolean, wanted: VideoResolution, wantedFps: Int, wantedAudio: Boolean) = buildList {
            if (max(width, height) != wanted.width || min(width, height) != wanted.height) add("Saved as $width × $height instead of ${wanted.label}.")
            // Very short clips do not allow a meaningful average.
            if (durationMs >= 2_000 && fps > 0 && fps < wantedFps * 0.9f) add("Saved at ${fps.roundToInt()} fps instead of $wantedFps. More light or a cooler phone helps.")
            if (wantedAudio && !hasAudio) add("The video has no sound. Another app may have used the microphone.")
        }
    }
}
