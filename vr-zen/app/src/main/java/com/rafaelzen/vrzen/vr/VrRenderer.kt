package com.rafaelzen.vrzen.vr

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.SystemClock
import android.view.Surface
import com.rafaelzen.vrzen.Projection
import com.rafaelzen.vrzen.StereoLayout
import com.rafaelzen.vrzen.VideoFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.tan

/**
 * Draws the video on a screen, dome or sphere, once per eye, followed by the gaze menu.
 * In VR mode the two eye views go through an offscreen buffer so that a barrel distortion
 * can cancel the pincushion effect of the headset lenses.
 *
 * Public properties are written from the UI thread and read on the GL thread.
 */
class VrRenderer(private val tracker: HeadTracker, private val listener: Listener) : GLSurfaceView.Renderer {

    interface Listener {
        /** A new decoder target is ready. Called on the GL thread. */
        fun onVideoSurface(surface: Surface)

        /** The viewer activated a menu item. Called on the GL thread. */
        fun onPanelAction(hit: PanelHit)
    }

    @Volatile var format = VideoFormat(Projection.FLAT, StereoLayout.MONO)
    @Volatile var swapEyes = false
    @Volatile var videoAspect = 16f / 9f
    @Volatile var vrMode = true
    @Volatile var zoom = 1f
    /** Shift of each eye image away from the centre of the phone, as a fraction of the eye width. */
    @Volatile var separation = 0f
    @Volatile var lensK1 = 0f
    @Volatile var lensK2 = 0f
    @Volatile var panelState = PanelState()

    /** A still picture to show instead of the video stream. */
    @Volatile private var image: Bitmap? = null
    @Volatile private var imageDirty = false

    @Volatile private var dragYaw = 0f
    @Volatile private var dragPitch = 0f
    @Volatile private var recenterRequested = true
    private val pendingTaps = ConcurrentLinkedQueue<FloatArray>()
    private val frameAvailable = AtomicBoolean(false)

    // GL-thread state.
    private var width = 1
    private var height = 1
    private var videoProgram = 0
    private var textureProgram = 0
    private var reticleProgram = 0
    private var lensProgram = 0
    private var videoTexture = 0
    private var imageProgram = 0
    private var imageTexture = 0
    private var panelTexture = 0
    private var frameBuffer = 0
    private var frameTexture = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private val stMatrix = Mat4.identity()

    private val sphere = buffer(Meshes.sphere(360f))
    private val dome = buffer(Meshes.sphere(180f))
    private val quad = buffer(Meshes.quad())

    private val panel = ControlPanel()
    private var panelVisible = false
    private var panelRotation = Mat4.identity()
    private var drawnState: PanelState? = null
    private var drawnHover: PanelAction? = null
    private var panelDirty = true
    private var yawOffset = 0f
    private var hover: PanelHit? = null
    private var dwellAction: PanelAction? = null
    private var dwellStart = 0L
    private var dwellProgress = 0f
    private var lastInteraction = 0L

    // ---- UI-thread entry points -------------------------------------------------------------

    /** A touch on the screen (or the Cardboard button, which is a touch). */
    fun tap(x: Float, y: Float) { pendingTaps.add(floatArrayOf(x, y)) }

    /** A controller / keyboard "select": acts on whatever the viewer is looking at. */
    fun click() { pendingTaps.add(GAZE_CLICK) }

    fun drag(dxPx: Float, dyPx: Float) {
        dragYaw -= dxPx * DRAG_DEG_PER_PX
        dragPitch = (dragPitch - dyPx * DRAG_DEG_PER_PX).coerceIn(-90f, 90f)
    }

    /** Shows [bitmap] (a photo or panorama) on the screen / dome / sphere. */
    fun setImage(bitmap: Bitmap) {
        image = bitmap
        imageDirty = true
    }

    fun recenter() {
        dragPitch = 0f
        recenterRequested = true
    }

    // ---- Renderer ---------------------------------------------------------------------------

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        videoProgram = program(VIDEO_VS, VIDEO_FS)
        imageProgram = program(VIDEO_VS, TEXTURE_FS)
        textureProgram = program(PLAIN_VS, TEXTURE_FS)
        reticleProgram = program(PLAIN_VS, RETICLE_FS)
        lensProgram = program(LENS_VS, LENS_FS)

        val ids = IntArray(3)
        GLES20.glGenTextures(3, ids, 0)
        videoTexture = ids[0]
        panelTexture = ids[1]
        imageTexture = ids[2]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, imageTexture)
        setLinearClamp(GLES20.GL_TEXTURE_2D)
        imageDirty = image != null
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        setLinearClamp(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTexture)
        setLinearClamp(GLES20.GL_TEXTURE_2D)
        panelDirty = true
        drawnState = null
        frameBuffer = 0

        surface?.release()
        surfaceTexture?.release()
        val st = SurfaceTexture(videoTexture)
        st.setOnFrameAvailableListener { frameAvailable.set(true) }
        surfaceTexture = st
        surface = Surface(st).also { listener.onVideoSurface(it) }

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        createFrameBuffer()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (frameAvailable.getAndSet(false)) {
            surfaceTexture?.let {
                it.updateTexImage()
                it.getTransformMatrix(stMatrix)
            }
        }

        val picture = image
        if (picture != null && imageDirty) {
            imageDirty = false
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, imageTexture)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0)
        }

        val sensor = tracker.viewMatrix()
        // Wait for the first sensor reading: its heading is arbitrary and must be cancelled out.
        if (recenterRequested && (tracker.hasData || !tracker.available)) {
            recenterRequested = false
            val f = Mat4.inverseRotate(sensor, 0f, 0f, -1f)
            yawOffset = -Math.toDegrees(atan2(f[0], -f[2]).toDouble()).toFloat() - dragYaw
        }
        val view = Mat4.mul(Mat4.rotationX(dragPitch), Mat4.mul(sensor, Mat4.rotationY(yawOffset + dragYaw)))

        val vr = vrMode
        val fmt = format
        val eyeWidth = if (vr) width / 2 else width
        val aspect = eyeWidth.toFloat() / height
        val fov = fieldOfView(fmt, vr)
        val projection = Mat4.perspective(fov, aspect, 0.1f, 200f)

        updateInput(view, fov, aspect, vr)
        updatePanelTexture()

        if (vr) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            for (eye in 0..1) {
                GLES20.glViewport(eye * (width / 2), 0, width / 2, height)
                drawScene(projection, view, fmt, eye, stereo = true)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            for (eye in 0..1) {
                GLES20.glViewport(eye * (width / 2), 0, width / 2, height)
                drawLens(eye, aspect)
            }
        } else {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            drawScene(projection, view, fmt, eye = 0, stereo = false)
        }
    }

    private fun fieldOfView(fmt: VideoFormat, vr: Boolean): Float {
        val base = if (vr) 95f else 80f
        return if (fmt.projection == Projection.FLAT) base else (base / zoom).coerceIn(25f, 120f)
    }

    private fun drawScene(projection: FloatArray, view: FloatArray, fmt: VideoFormat, eye: Int, stereo: Boolean) {
        // The left eye sits at -x, so the world moves by +x for it.
        val eyeShift = if (!stereo) 0f else if (eye == 0) EYE_DISTANCE / 2 else -EYE_DISTANCE / 2
        val eyeView = Mat4.mul(Mat4.translation(eyeShift, 0f, 0f), view)

        val crop = EyeCrop.of(fmt.stereo, rightEye = eye == 1, swap = swapEyes)
        GLES20.glDisable(GLES20.GL_BLEND)
        // A bitmap texture has its first row at the top, a video frame follows the decoder's matrix.
        val still = image != null
        val videoProgram = if (still) imageProgram else videoProgram
        GLES20.glUseProgram(videoProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (still) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, imageTexture)
        } else {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        }
        GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uTexture"), 0)
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(videoProgram, "uSt"), 1, false, if (still) FLIP_V else stMatrix, 0,
        )
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(videoProgram, "uCrop"),
            crop.scaleU, crop.scaleV, crop.offsetU, crop.offsetV,
        )
        when (fmt.projection) {
            Projection.FLAT -> {
                val h = SCREEN_HEIGHT * zoom
                val model = Mat4.mul(Mat4.translation(0f, 0f, -SCREEN_DISTANCE), Mat4.scale(h * videoAspect, h, 1f))
                draw(videoProgram, quad, Mat4.mul(projection, Mat4.mul(eyeView, model)))
            }
            // The picture is "at infinity": both eyes share the centre of the sphere.
            Projection.DOME_180 -> draw(videoProgram, dome, Mat4.mul(projection, view))
            Projection.SPHERE_360 -> draw(videoProgram, sphere, Mat4.mul(projection, view))
        }

        if (!panelVisible) return
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUseProgram(textureProgram)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(textureProgram, "uTexture"), 0)
        val panelModel = Mat4.mul(
            panelRotation,
            Mat4.mul(Mat4.translation(0f, 0f, -PANEL_DISTANCE), Mat4.scale(PANEL_WIDTH, PANEL_HEIGHT, 1f)),
        )
        draw(textureProgram, quad, Mat4.mul(projection, Mat4.mul(eyeView, panelModel)))

        if (stereo) {
            GLES20.glUseProgram(reticleProgram)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(reticleProgram, "uProgress"), dwellProgress)
            val model = Mat4.mul(
                Mat4.translation(eyeShift, 0f, -(PANEL_DISTANCE - 0.05f)),
                Mat4.scale(RETICLE_SIZE, RETICLE_SIZE, 1f),
            )
            draw(reticleProgram, quad, Mat4.mul(projection, model))
        }
    }

    private fun drawLens(eye: Int, aspect: Float) {
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(lensProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(lensProgram, "uTexture"), 0)
        val shift = if (eye == 0) -separation else separation
        GLES20.glUniform2f(GLES20.glGetUniformLocation(lensProgram, "uCenter"), 0.5f + shift, 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(lensProgram, "uAspect"), aspect)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(lensProgram, "uK"), lensK1, lensK2)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(lensProgram, "uEyeOffset"), eye * 0.5f)
        draw(lensProgram, quad, null)
    }

    private fun draw(program: Int, mesh: MeshBuffer, mvp: FloatArray?) {
        if (mvp != null) {
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        }
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val uv = GLES20.glGetAttribLocation(program, "aUv")
        val stride = Mesh.STRIDE * 4
        mesh.data.position(0)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, stride, mesh.data)
        GLES20.glEnableVertexAttribArray(pos)
        mesh.data.position(3)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, stride, mesh.data)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.count)
    }

    // ---- Menu interaction -------------------------------------------------------------------

    private fun updateInput(view: FloatArray, fovY: Float, aspect: Float, vr: Boolean) {
        val now = SystemClock.uptimeMillis()
        val gaze = Mat4.inverseRotate(view, 0f, 0f, -1f)
        hover = if (panelVisible && vr) panelHit(gaze) else null

        var tap: FloatArray? = null
        while (true) tap = pendingTaps.poll() ?: break
        if (tap != null) {
            lastInteraction = now
            if (!panelVisible) {
                showPanel(gaze)
            } else {
                val hit = when {
                    tap === GAZE_CLICK || vr -> panelHit(gaze)
                    else -> {
                        val t = tan(Math.toRadians(fovY / 2.0)).toFloat()
                        val nx = 2f * tap[0] / width - 1f
                        val ny = 1f - 2f * tap[1] / height
                        panelHit(Mat4.inverseRotate(view, nx * t * aspect, ny * t, -1f))
                    }
                }
                if (hit != null) fire(hit, now) else panelVisible = false
            }
        }

        if (vr && panelVisible) {
            val h = hover
            if (h?.action != dwellAction) {
                dwellAction = h?.action
                dwellStart = now
            }
            if (h != null) {
                lastInteraction = now
                dwellProgress = ((now - dwellStart).toFloat() / DWELL_MS).coerceIn(0f, 1f)
                if (dwellProgress >= 1f) fire(h, now)
            } else {
                dwellProgress = 0f
            }
        } else {
            dwellProgress = 0f
        }

        val idle = panelState.playing || image != null
        if (panelVisible && idle && now - lastInteraction > HIDE_AFTER_MS) panelVisible = false
    }

    private fun fire(hit: PanelHit, now: Long) {
        // Starting the next dwell in the future gives a short pause before the action repeats.
        dwellStart = now + DWELL_PAUSE_MS
        dwellProgress = 0f
        listener.onPanelAction(hit)
    }

    private fun showPanel(gaze: FloatArray) {
        val yaw = Math.toDegrees(atan2(-gaze[0], -gaze[2]).toDouble()).toFloat()
        val pitch = Math.toDegrees(asin(gaze[1].coerceIn(-1f, 1f)).toDouble()).toFloat()
        // Slightly below the line of sight, and never so steep that it is uncomfortable to read.
        panelRotation = Mat4.mul(Mat4.rotationY(yaw), Mat4.rotationX((pitch - 8f).coerceIn(-45f, 35f)))
        panelVisible = true
        dwellAction = null
    }

    private fun panelHit(direction: FloatArray): PanelHit? {
        val d = Mat4.inverseRotate(panelRotation, direction[0], direction[1], direction[2])
        if (d[2] > -1e-3f) return null
        val t = -PANEL_DISTANCE / d[2]
        return panel.layout.hitTest(d[0] * t / PANEL_WIDTH + 0.5f, 0.5f - d[1] * t / PANEL_HEIGHT)
    }

    private fun updatePanelTexture() {
        if (!panelVisible) return
        val state = panelState
        val h = hover?.action
        if (!panelDirty && state == drawnState && h == drawnHover) return
        panel.draw(state, h)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTexture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, panel.bitmap, 0)
        drawnState = state
        drawnHover = h
        panelDirty = false
    }

    // ---- GL plumbing ------------------------------------------------------------------------

    private fun createFrameBuffer() {
        val ids = IntArray(1)
        if (frameBuffer != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(frameBuffer), 0)
            GLES20.glDeleteTextures(1, intArrayOf(frameTexture), 0)
        }
        GLES20.glGenTextures(1, ids, 0)
        frameTexture = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexture)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null,
        )
        setLinearClamp(GLES20.GL_TEXTURE_2D)
        GLES20.glGenFramebuffers(1, ids, 0)
        frameBuffer = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, frameTexture, 0,
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun setLinearClamp(target: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun program(vertex: String, fragment: String): Int {
        fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "Shader: " + GLES20.glGetShaderInfoLog(shader) }
            return shader
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "Program: " + GLES20.glGetProgramInfoLog(p) }
        return p
    }

    private class MeshBuffer(val data: FloatBuffer, val count: Int)

    private fun buffer(mesh: Mesh): MeshBuffer {
        val fb = ByteBuffer.allocateDirect(mesh.vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(mesh.vertices)
        return MeshBuffer(fb, mesh.vertexCount)
    }

    companion object {
        private val GAZE_CLICK = floatArrayOf(-1f, -1f)
        /** (s, t) -> (s, 1 - t), column-major. */
        private val FLIP_V = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
        private const val DRAG_DEG_PER_PX = 0.12f
        private const val EYE_DISTANCE = 0.064f
        private const val SCREEN_DISTANCE = 3f
        private const val SCREEN_HEIGHT = 2.4f
        const val PANEL_DISTANCE = 2.5f
        const val PANEL_WIDTH = 2.6f
        const val PANEL_HEIGHT = PANEL_WIDTH * PanelLayout.HEIGHT / PanelLayout.WIDTH
        private const val RETICLE_SIZE = 0.16f
        private const val DWELL_MS = 1200f
        private const val DWELL_PAUSE_MS = 500L
        private const val HIDE_AFTER_MS = 5000L

        private const val VIDEO_VS = """
            uniform mat4 uMvp;
            uniform mat4 uSt;
            uniform vec4 uCrop;
            attribute vec4 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = uMvp * aPos;
                vec2 uv = aUv * uCrop.xy + uCrop.zw;
                vUv = (uSt * vec4(uv.x, 1.0 - uv.y, 0.0, 1.0)).xy;
            }"""
        private const val VIDEO_FS = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            varying vec2 vUv;
            void main() { gl_FragColor = texture2D(uTexture, vUv); }"""
        private const val PLAIN_VS = """
            uniform mat4 uMvp;
            attribute vec4 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = uMvp * aPos;
                vUv = aUv;
            }"""
        private const val TEXTURE_FS = """
            precision mediump float;
            uniform sampler2D uTexture;
            varying vec2 vUv;
            void main() { gl_FragColor = texture2D(uTexture, vUv); }"""
        private const val RETICLE_FS = """
            precision mediump float;
            uniform float uProgress;
            varying vec2 vUv;
            void main() {
                vec2 p = vUv * 2.0 - 1.0;
                float r = length(p);
                float dot = 1.0 - smoothstep(0.10, 0.18, r);
                float ring = smoothstep(0.55, 0.63, r) * (1.0 - smoothstep(0.87, 0.95, r));
                float angle = atan(p.x, -p.y);
                if (angle < 0.0) angle += 6.2831853;
                float filled = step(angle / 6.2831853, uProgress) * step(0.001, uProgress);
                float a = max(dot, ring * filled);
                gl_FragColor = vec4(a);
            }"""
        private const val LENS_VS = """
            attribute vec4 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPos.xy * 2.0, 0.0, 1.0);
                vUv = vec2(aUv.x, 1.0 - aUv.y);
            }"""
        private const val LENS_FS = """
            precision highp float;
            uniform sampler2D uTexture;
            uniform vec2 uCenter;
            uniform float uAspect;
            uniform vec2 uK;
            uniform float uEyeOffset;
            varying vec2 vUv;
            void main() {
                vec2 p = (vUv - uCenter) * 2.0;
                p.x *= uAspect;
                float r2 = dot(p, p);
                // Normalised so the top and bottom edges stay put while the centre is magnified.
                vec2 q = p * (1.0 + uK.x * r2 + uK.y * r2 * r2) / (1.0 + uK.x + uK.y);
                q.x /= uAspect;
                vec2 uv = q * 0.5 + 0.5;
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                } else {
                    gl_FragColor = texture2D(uTexture, vec2(uEyeOffset + uv.x * 0.5, uv.y));
                }
            }"""
    }
}
