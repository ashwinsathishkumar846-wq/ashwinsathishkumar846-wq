package com.dualcam.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** A permission with the reason that is shown before Android asks for it. */
data class Ask(val permission: String, val title: String, val why: String, val icon: ImageVector, val required: Boolean, val sinceSdk: Int = 1)

object Asks {
    val camera = Ask(Manifest.permission.CAMERA, "Camera", "Records the video and shows it on your second phone.", Icons.Camera, true)
    val scan = Ask(Manifest.permission.CAMERA, "Camera", "Scans the pairing code. Nothing is recorded on this phone.", Icons.Qr, false)
    val sound = Ask(Manifest.permission.RECORD_AUDIO, "Microphone", "Records the sound of your video. Without it, videos are silent.", Icons.Mic, false)
    val voice = Ask(Manifest.permission.RECORD_AUDIO, "Microphone", "Lets the teleprompter follow your voice. Speech is processed on this phone only and is never stored.", Icons.Mic, false)
    val network = Ask(ACCESS_LOCAL_NETWORK, "Local network", "Connects your two phones directly. Nothing goes through the internet.", Icons.Wifi, true, sinceSdk = 37)
    val notifications = Ask(Manifest.permission.POST_NOTIFICATIONS, "Notifications", "Shows that the camera is still running when you leave DUALCAM.", Icons.Phones, false, sinceSdk = 33)
}

fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/**
 * Shows [content] once the required permissions are granted. Optional ones are asked for once
 * together with them; the features behind them explain themselves if they are missing.
 */
@Composable
fun PermissionGate(title: String, asks: List<Ask>, onBack: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val relevant = remember(asks) { asks.filter { Build.VERSION.SDK_INT >= it.sinceSdk } }
    var refresh by remember { mutableIntStateOf(0) }
    var asked by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val missing = remember(refresh) { relevant.filterNot { context.has(it.permission) } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked = true; refresh++ }

    if (missing.isEmpty() || asked && missing.none { it.required }) return content()

    Column(
        Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        TopBar(title, onBack)
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            missing.forEach { a ->
                Panel {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Icon(a.icon, null, Modifier.size(26.dp), tint = Palette.amber)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (a.required) a.title else "${a.title} (optional)", style = MaterialTheme.typography.titleMedium)
                            Text(a.why, style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                        }
                    }
                }
            }
            if (asked) {
                Text("If Android no longer asks, allow access in the system settings.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                QuietButton("Open system settings", {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, Modifier.fillMaxWidth())
            }
            PrimaryButton("Continue", { launcher.launch(missing.map { it.permission }.toTypedArray()) }, Modifier.fillMaxWidth())
        }
    }
}
