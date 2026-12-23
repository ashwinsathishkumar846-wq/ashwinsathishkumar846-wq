package com.dualcam.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons on a 24 unit grid, drawn for DUALCAM. */
object Icons {
    private fun icon(name: String, path: String, filled: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(path),
            fill = if (filled) SolidColor(Color.White) else null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()

    val Back = icon("back", "M15 5l-7 7 7 7")
    val Forward = icon("forward", "M9 5l7 7-7 7")
    val Close = icon("close", "M6 6l12 12M18 6L6 18")
    val Settings = icon("settings", "M4 7h9M19 7h1M4 17h1M11 17h9M16 4.8a2.2 2.2 0 1 0 0 4.4a2.2 2.2 0 1 0 0-4.4zM8 14.8a2.2 2.2 0 1 0 0 4.4a2.2 2.2 0 1 0 0-4.4z")
    val SwitchCamera = icon("switch", "M4 11a8 8 0 0 1 14-5l2 2M20 4v4h-4M20 13a8 8 0 0 1-14 5l-2-2M4 20v-4h4")
    val Flash = icon("flash", "M13 3L5 14h6l-1 7 8-11h-6z")
    val FlashOn = icon("flashOn", "M13 3L5 14h6l-1 7 8-11h-6z", filled = true)
    val Zoom = icon("zoom", "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13zM20 20l-4.8-4.8M10.5 8v5M8 10.5h5")
    val Exposure = icon("exposure", "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4")
    val Focus = icon("focus", "M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val Format = icon("format", "M4 5h16v14H4zM8 5v14M16 5v14M4 9.7h4M4 14.3h4M16 9.7h4M16 14.3h4")
    val Script = icon("script", "M4 6h16M4 11h16M4 16h9")
    val Play = icon("play", "M8 5.5l10.5 6.5L8 18.5z", filled = true)
    val Pause = icon("pause", "M8.5 5.5v13M15.5 5.5v13")
    val Phones = icon("phones", "M5 3h6a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM15.5 8.5a5.5 5.5 0 0 1 0 7M18.5 5.5a10 10 0 0 1 0 13")
    val Mic = icon("mic", "M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM6 11a6 6 0 0 0 12 0M12 17v4")
    val Wifi = icon("wifi", "M3 9a14 14 0 0 1 18 0M6.2 12.5a9 9 0 0 1 11.6 0M9.4 16a4 4 0 0 1 5.2 0M12 19.5h.01")
    val Qr = icon("qr", "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2M20 14v2M14 18v2h2M18 20h2v-2")
    val Add = icon("add", "M12 5v14M5 12h14")
    val Delete = icon("delete", "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5")
    val Edit = icon("edit", "M4 20l1-4L16.5 4.5a2.1 2.1 0 0 1 3 3L8 19z")
    val Paste = icon("paste", "M9 3.5h6v3H9zM9 5H6a1 1 0 0 0-1 1v14a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1V6a1 1 0 0 0-1-1h-3M9 12h6M9 16h4")
    val Open = icon("open", "M4 19V6a1 1 0 0 1 1-1h5l2 2.5h7a1 1 0 0 1 1 1V19z")
    val Check = icon("check", "M5 12.5l4.5 4.5L19 7")
    val Lock = icon("lock", "M6.5 11h11a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-11a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1zM8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Top = icon("top", "M12 20V8M6.5 13L12 7.5l5.5 5.5M5 4h14")
    val Eye = icon("eye", "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12zM12 9.2a2.8 2.8 0 1 0 0 5.6a2.8 2.8 0 1 0 0-5.6z")
    val EyeOff = icon("eyeOff", "M4 4l16 16M9.5 5.9A9.6 9.6 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-3 3.7M6.3 7.6A16.5 16.5 0 0 0 2.5 12S6 18.5 12 18.5a9 9 0 0 0 4.2-1")
    val Download = icon("download", "M12 4v11M7 11l5 5 5-5M5 20h14")
    val Camera = icon("camera", "M4.5 8H7l2-3h6l2 3h2.5a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1h-15a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1zM12 10a3.3 3.3 0 1 0 0 6.6a3.3 3.3 0 1 0 0-6.6z")
    val Monitor = icon("monitor", "M4 5h16a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1zM8.5 20h7M12 16v4")
    val Refresh = icon("refresh", "M20 12a8 8 0 1 1-2.5-5.8L20 8.5M20 4v4.5h-4.5")
}
