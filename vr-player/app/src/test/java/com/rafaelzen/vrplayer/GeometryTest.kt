package com.rafaelzen.vrplayer

import com.rafaelzen.vrplayer.vr.EyeCrop
import com.rafaelzen.vrplayer.vr.Mat4
import com.rafaelzen.vrplayer.vr.Mesh
import com.rafaelzen.vrplayer.vr.Meshes
import com.rafaelzen.vrplayer.vr.PanelAction
import com.rafaelzen.vrplayer.vr.PanelLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class GeometryTest {
    private fun vertexAt(mesh: Mesh, u: Float, v: Float): FloatArray {
        val a = mesh.vertices
        for (i in 0 until mesh.vertexCount) {
            val o = i * Mesh.STRIDE
            if (abs(a[o + 3] - u) < 1e-4f && abs(a[o + 4] - v) < 1e-4f) return floatArrayOf(a[o], a[o + 1], a[o + 2])
        }
        error("no vertex at $u,$v")
    }

    @Test fun centreOfThePictureIsStraightAhead() {
        for (deg in listOf(180f, 360f)) {
            val p = vertexAt(Meshes.sphere(deg, radius = 1f), 0.5f, 0.5f)
            assertEquals(0f, p[0], 1e-4f); assertEquals(0f, p[1], 1e-4f); assertEquals(-1f, p[2], 1e-4f)
        }
    }

    @Test fun pictureIsNotMirroredOrUpsideDown() {
        val dome = Meshes.sphere(180f, radius = 1f)
        assertEquals(-1f, vertexAt(dome, 0f, 0.5f)[0], 1e-4f)  // left edge of the image is on the left
        assertEquals(1f, vertexAt(dome, 1f, 0.5f)[0], 1e-4f)
        assertEquals(1f, vertexAt(dome, 0.5f, 0f)[1], 1e-4f)   // top row of the image is overhead
        val sphere = Meshes.sphere(360f, radius = 1f)
        assertEquals(1f, vertexAt(sphere, 0.75f, 0.5f)[0], 1e-4f)
        assertEquals(1f, vertexAt(sphere, 0f, 0.5f)[2], 1e-4f) // the seam is behind the viewer
    }

    @Test fun everyVertexIsOnTheSphere() {
        val a = Meshes.sphere(360f, radius = 2f).vertices
        for (o in a.indices step Mesh.STRIDE) {
            assertEquals(2f, sqrt(a[o] * a[o] + a[o + 1] * a[o + 1] + a[o + 2] * a[o + 2]), 1e-3f)
        }
    }

    @Test fun eyeCropsSplitTheFrame() {
        assertEquals(EyeCrop(1f, 1f, 0f, 0f), EyeCrop.of(StereoLayout.MONO, rightEye = true))
        assertEquals(EyeCrop(0.5f, 1f, 0f, 0f), EyeCrop.of(StereoLayout.SIDE_BY_SIDE, rightEye = false))
        assertEquals(EyeCrop(0.5f, 1f, 0.5f, 0f), EyeCrop.of(StereoLayout.SIDE_BY_SIDE, rightEye = true))
        assertEquals(EyeCrop(1f, 0.5f, 0f, 0f), EyeCrop.of(StereoLayout.OVER_UNDER, rightEye = false))
        assertEquals(EyeCrop(1f, 0.5f, 0f, 0.5f), EyeCrop.of(StereoLayout.OVER_UNDER, rightEye = true))
        assertEquals(EyeCrop(0.5f, 1f, 0.5f, 0f), EyeCrop.of(StereoLayout.SIDE_BY_SIDE, rightEye = false, swap = true))
    }

    @Test fun rotationsFollowTheRightHandRule() {
        val up = Mat4.rotate(Mat4.rotationX(90f), 0f, 0f, -1f)      // forward tips up
        assertEquals(1f, up[1], 1e-5f)
        val left = Mat4.rotate(Mat4.rotationY(90f), 0f, 0f, -1f)    // forward swings to the left
        assertEquals(-1f, left[0], 1e-5f)
        val back = Mat4.inverseRotate(Mat4.rotationY(90f), left[0], left[1], left[2])
        assertEquals(-1f, back[2], 1e-5f)
        val m = Mat4.mul(Mat4.rotationY(30f), Mat4.rotationY(60f))
        val r = Mat4.rotationY(90f)
        for (i in 0..15) assertEquals(r[i], m[i], 1e-5f)
    }

    @Test fun perspectiveMapsNearAndFarPlanes() {
        val p = Mat4.perspective(90f, 1f, 1f, 100f)
        fun ndcZ(z: Float) = (p[10] * z + p[14]) / (p[11] * z)
        assertEquals(-1f, ndcZ(-1f), 1e-4f)
        assertEquals(1f, ndcZ(-100f), 1e-4f)
        assertEquals(1f, p[0], 1e-5f)
    }

    @Test fun panelButtonsDoNotOverlapAndAllCanBeHit() {
        val layout = PanelLayout()
        val seen = HashSet<PanelAction>()
        for (b in layout.buttons) {
            assertTrue(seen.add(b.action))
            val hit = layout.hitTest(b.rect.centerX / PanelLayout.WIDTH, b.rect.centerY / PanelLayout.HEIGHT)
            assertEquals(b.action, hit?.action)
            assertTrue(b.rect.bottom <= PanelLayout.HEIGHT && b.rect.right <= PanelLayout.WIDTH)
        }
        assertEquals(PanelAction.entries.toSet() - PanelAction.SEEK, seen)
    }

    @Test fun seekBarReportsWhereItWasHit() {
        val layout = PanelLayout()
        val y = layout.seekBar.centerY / PanelLayout.HEIGHT
        val hit = layout.hitTest(0.5f, y)
        assertNotNull(hit)
        assertEquals(PanelAction.SEEK, hit!!.action)
        assertEquals(0.5f, hit.fraction, 1e-3f)
        assertEquals(0f, layout.hitTest(layout.seekBar.left / PanelLayout.WIDTH, y)!!.fraction, 1e-3f)
        assertNull(layout.hitTest(1.2f, y))
        assertNull(layout.hitTest(0.5f, 0.05f))
    }
}
