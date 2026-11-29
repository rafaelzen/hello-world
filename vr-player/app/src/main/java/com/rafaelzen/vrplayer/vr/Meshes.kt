package com.rafaelzen.vrplayer.vr

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interleaved triangle list: x, y, z, u, v per vertex. (u, v) is in image space with the
 * origin at the top-left corner of the picture.
 */
class Mesh(val vertices: FloatArray) {
    val vertexCount: Int get() = vertices.size / STRIDE

    companion object {
        const val STRIDE = 5
    }
}

object Meshes {
    /**
     * Inside-out sphere section. The centre of the picture faces -Z (straight ahead).
     * @param horizontalDeg 360 for a full sphere, 180 for a front dome.
     */
    fun sphere(horizontalDeg: Float, radius: Float = 50f, cols: Int = 72, rows: Int = 36): Mesh {
        val halfLon = Math.toRadians(horizontalDeg / 2.0)
        val out = FloatArray(cols * rows * 6 * Mesh.STRIDE)
        var i = 0
        fun put(c: Int, r: Int) {
            val u = c.toFloat() / cols
            val v = r.toFloat() / rows
            val lon = -halfLon + u * 2 * halfLon
            val lat = PI / 2 - v * PI
            out[i++] = (radius * sin(lon) * cos(lat)).toFloat()
            out[i++] = (radius * sin(lat)).toFloat()
            out[i++] = (-radius * cos(lon) * cos(lat)).toFloat()
            out[i++] = u
            out[i++] = v
        }
        for (r in 0 until rows) for (c in 0 until cols) {
            put(c, r); put(c, r + 1); put(c + 1, r)
            put(c + 1, r); put(c, r + 1); put(c + 1, r + 1)
        }
        return Mesh(out)
    }

    /** Unit quad centred on the origin in the XY plane, facing +Z. */
    fun quad(): Mesh = Mesh(
        floatArrayOf(
            -0.5f, 0.5f, 0f, 0f, 0f,
            -0.5f, -0.5f, 0f, 0f, 1f,
            0.5f, 0.5f, 0f, 1f, 0f,
            0.5f, 0.5f, 0f, 1f, 0f,
            -0.5f, -0.5f, 0f, 0f, 1f,
            0.5f, -0.5f, 0f, 1f, 1f,
        )
    )
}

/** Which part of the video frame one eye samples: uv' = uv * scale + offset (image space). */
data class EyeCrop(val scaleU: Float, val scaleV: Float, val offsetU: Float, val offsetV: Float) {
    companion object {
        fun of(stereo: com.rafaelzen.vrplayer.StereoLayout, rightEye: Boolean, swap: Boolean = false): EyeCrop {
            val second = rightEye != swap
            return when (stereo) {
                com.rafaelzen.vrplayer.StereoLayout.MONO -> EyeCrop(1f, 1f, 0f, 0f)
                com.rafaelzen.vrplayer.StereoLayout.SIDE_BY_SIDE -> EyeCrop(0.5f, 1f, if (second) 0.5f else 0f, 0f)
                com.rafaelzen.vrplayer.StereoLayout.OVER_UNDER -> EyeCrop(1f, 0.5f, 0f, if (second) 0.5f else 0f)
            }
        }
    }
}
