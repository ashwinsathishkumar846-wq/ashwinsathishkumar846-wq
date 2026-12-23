package com.dualcam.core.camera

import java.nio.ByteBuffer

object FrameGeometry {
    /**
     * Maps a point in the upright picture to the unrotated camera buffer.
     * @param rotation clockwise degrees that turn the buffer upright
     */
    fun uprightToBuffer(x: Float, y: Float, rotation: Int): Pair<Float, Float> = when (((rotation % 360) + 360) % 360) {
        90 -> y to 1f - x
        180 -> 1f - x to 1f - y
        270 -> 1f - y to x
        else -> x to y
    }

    /** Best matching range for a frame rate: fixed if possible, otherwise the steadiest one. */
    fun rangeFor(fps: Int, ranges: Collection<IntRange>): IntRange? =
        ranges.filter { it.last == fps }.maxByOrNull { it.first }
}

/** Copies one plane of a YUV_420_888 image into a tightly packed plane. */
class PlaneCopier {
    private var row = ByteArray(0)
    private var packed = ByteArray(0)

    fun copy(src: ByteBuffer, rowStride: Int, pixelStride: Int, width: Int, height: Int, dst: ByteBuffer, dstStride: Int) {
        val s = src.duplicate()
        val d = dst.duplicate()
        val base = s.position()
        val start = d.position()
        if (pixelStride == 1) {
            if (rowStride == width && dstStride == width) {
                s.limit(base + width * height)
                d.put(s)
                return
            }
            for (y in 0 until height) {
                s.limit(s.capacity()); s.position(base + y * rowStride); s.limit(base + y * rowStride + width)
                d.position(start + y * dstStride)
                d.put(s)
            }
            return
        }
        // Interleaved chroma. The last row of the last plane may end without its final padding byte.
        val span = (width - 1) * pixelStride + 1
        if (row.size < span) row = ByteArray(span)
        if (packed.size < width) packed = ByteArray(width)
        for (y in 0 until height) {
            s.position(base + y * rowStride)
            s.get(row, 0, span)
            var i = 0
            for (x in 0 until width) { packed[x] = row[i]; i += pixelStride }
            d.position(start + y * dstStride)
            d.put(packed, 0, width)
        }
    }
}
