package com.dualcam.primary

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.dualcam.MainActivity
import com.dualcam.R
import com.dualcam.core.camera.RecordingPhase
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Keeps the camera, the recording and the link alive while another app is in front. */
@AndroidEntryPoint
class PrimaryService : LifecycleService() {
    @Inject lateinit var session: PrimarySession

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, "Camera session", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while DUALCAM uses the camera"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (session.running.value) return START_NOT_STICKY
        session.start(this)
        lifecycleScope.launch {
            combine(session.camera.recording.map { it.phase }.distinctUntilChanged(), session.peer) { phase, peer -> notification(phase, peer?.name) }
                .collect { getSystemService(NotificationManager::class.java).notify(ID, it) }
        }
        return START_NOT_STICKY // Android does not allow opening the camera from the background again
    }

    private fun enterForeground(): Boolean {
        fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        if (!granted(Manifest.permission.CAMERA)) return false
        val type = if (Build.VERSION.SDK_INT < 30) 0 else
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or (if (granted(Manifest.permission.RECORD_AUDIO)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        return runCatching { ServiceCompat.startForeground(this, ID, notification(RecordingPhase.IDLE, null), type) }.isSuccess
    }

    private fun notification(phase: RecordingPhase, peer: String?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val title = when (phase) {
            RecordingPhase.RECORDING, RecordingPhase.STARTING -> "Recording"
            RecordingPhase.PAUSED -> "Recording paused"
            RecordingPhase.SAVING -> "Saving the video"
            RecordingPhase.IDLE -> "Camera ready"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_camera)
            .setContentTitle(title)
            .setContentText(if (peer != null) "Controlled by $peer" else "No second phone connected")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Swiping the app away ends an idle session but never a recording. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!session.camera.recording.value.isActive) stopSelf()
    }

    override fun onDestroy() {
        session.stop()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "session"
        private const val ID = 1

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, PrimaryService::class.java))
        fun stop(context: Context) { context.stopService(Intent(context, PrimaryService::class.java)) }
    }
}
