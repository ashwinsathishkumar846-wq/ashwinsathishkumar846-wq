package com.dualcam.net

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

sealed interface HotspotState {
    data object Off : HotspotState
    data object Starting : HotspotState
    data class On(val ssid: String, val password: String) : HotspotState {
        override fun toString() = "On" // never log the password
    }
    data class Failed(val message: String) : HotspotState
}

/**
 * Local-only hotspot of the primary phone, for places without Wi-Fi. Android lets apps create this
 * kind of hotspot (no internet sharing) but not the regular one, which needs the system settings.
 */
@Singleton
class Hotspot @Inject constructor(@ApplicationContext private val context: Context) {
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val _state = MutableStateFlow<HotspotState>(HotspotState.Off)
    val state: StateFlow<HotspotState> = _state.asStateFlow()
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    fun start() {
        if (_state.value is HotspotState.On || _state.value is HotspotState.Starting) return
        _state.value = HotspotState.Starting
        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                reservation = r
                val (ssid, password) = credentials(r)
                _state.value = if (ssid.isNullOrEmpty()) HotspotState.Failed("Android did not share the hotspot name. Use the system hotspot instead.")
                else HotspotState.On(ssid, password.orEmpty())
            }
            override fun onStopped() { reservation = null; _state.value = HotspotState.Off }
            override fun onFailed(reason: Int) {
                reservation = null
                _state.value = HotspotState.Failed(
                    when (reason) {
                        ERROR_INCOMPATIBLE_MODE -> "Turn off the system hotspot first, or use it instead."
                        ERROR_TETHERING_DISALLOWED -> "This phone does not allow apps to create a hotspot. Use the system hotspot."
                        else -> "The hotspot could not be started. Use the system hotspot instead."
                    },
                )
            }
        }
        try {
            wifi.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
        } catch (_: SecurityException) {
            _state.value = HotspotState.Failed(
                if (Build.VERSION.SDK_INT >= 33) "Allow nearby devices to create a hotspot." else "Allow location and turn it on to create a hotspot.",
            )
        } catch (_: IllegalStateException) {
            _state.value = HotspotState.Failed("A hotspot is already being used by this app.")
        }
    }

    fun stop() {
        reservation?.close()
        reservation = null
        _state.value = HotspotState.Off
    }

    @Suppress("DEPRECATION") // getSoftApConfiguration only exists since API 30
    private fun credentials(r: WifiManager.LocalOnlyHotspotReservation): Pair<String?, String?> =
        if (Build.VERSION.SDK_INT >= 30) r.softApConfiguration.let { it.ssid?.trim('"') to it.passphrase }
        else r.wifiConfiguration.let { it?.SSID?.trim('"') to it?.preSharedKey?.trim('"') }

    companion object {
        /** Opens the system's hotspot page, or the closest page the phone offers. */
        fun openSystemSettings(context: Context) {
            val candidates = listOf(
                Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings"),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
                Intent(Settings.ACTION_SETTINGS),
            )
            for (i in candidates) {
                try {
                    context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                } catch (_: ActivityNotFoundException) {
                } catch (_: SecurityException) {
                }
            }
        }
    }
}
