package com.dualcam

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File

/** Draws the current window into build/screenshots, for looking at the result of a test run. */
object Screenshots {
    fun save(activity: Activity, name: String) {
        activity.runOnUiThread {
            val v = activity.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File("build/screenshots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }
}
