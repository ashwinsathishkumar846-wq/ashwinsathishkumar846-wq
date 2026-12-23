package com.dualcam.core

import com.dualcam.core.camera.FrameGeometry
import com.dualcam.core.camera.PlaneCopier
import com.dualcam.core.speech.SpeechHints
import com.dualcam.core.text.ScriptIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class CameraMathTest {
    @Test fun `focus points follow the picture rotation`() {
        // Rotate a marked buffer the slow way and check that the mapping finds the mark again.
        val w = 8; val h = 6
        for (rotation in listOf(0, 90, 180, 270)) for (bx in 0 until w) for (by in 0 until h) {
            val (ux, uy, uw, uh) = when (rotation) {
                90 -> listOf(h - 1 - by, bx, h, w)
                180 -> listOf(w - 1 - bx, h - 1 - by, w, h)
                270 -> listOf(by, w - 1 - bx, h, w)
                else -> listOf(bx, by, w, h)
            }
            val (x, y) = FrameGeometry.uprightToBuffer((ux + 0.5f) / uw, (uy + 0.5f) / uh, rotation)
            assertEquals("r$rotation", (bx + 0.5f) / w, x, 1e-4f)
            assertEquals("r$rotation", (by + 0.5f) / h, y, 1e-4f)
        }
    }

    @Test fun `frame rate ranges prefer a steady rate`() {
        val r = listOf(15..30, 30..30, 7..24, 24..60)
        assertEquals(30..30, FrameGeometry.rangeFor(30, r))
        assertEquals(7..24, FrameGeometry.rangeFor(24, r))
        assertEquals(24..60, FrameGeometry.rangeFor(60, r))
        assertNull(FrameGeometry.rangeFor(120, r))
    }

    @Test fun `planes are copied for every stride layout`() {
        val w = 6; val h = 4
        for (pixelStride in 1..2) for (pad in listOf(0, 5)) for (dstStride in listOf(w, w + 3)) {
            val rowStride = w * pixelStride + pad
            // Smallest legal buffer: the last row stops after its last sample.
            val src = ByteBuffer.allocateDirect(rowStride * (h - 1) + (w - 1) * pixelStride + 1)
            for (y in 0 until h) for (x in 0 until w) src.put(y * rowStride + x * pixelStride, (y * 10 + x).toByte())
            val dst = ByteBuffer.allocateDirect(dstStride * h)
            PlaneCopier().copy(src, rowStride, pixelStride, w, h, dst, dstStride)
            for (y in 0 until h) for (x in 0 until w) assertEquals("ps$pixelStride pad$pad ds$dstStride $x,$y", (y * 10 + x).toByte(), dst.get(y * dstStride + x))
        }
    }

    @Test fun `recogniser hints keep dictionary spelling`() {
        val en = ScriptIndex.build("Don’t stop at 25%! It's a voice-following café.")
        assertEquals(listOf("don't stop at twenty five percent", "it's a voice following café"), SpeechHints.phrases(en, "en-US"))
        assertEquals(listOf("wir haben kameras"), SpeechHints.phrases(ScriptIndex.build("Wir haben 25 Kameras."), "de"))
    }
}
