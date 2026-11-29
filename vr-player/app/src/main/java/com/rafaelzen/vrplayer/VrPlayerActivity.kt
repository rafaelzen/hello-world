package com.rafaelzen.vrplayer

import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.rafaelzen.vrplayer.net.SmbDataSource
import com.rafaelzen.vrplayer.net.SmbServers
import com.rafaelzen.vrplayer.vr.HeadTracker
import com.rafaelzen.vrplayer.vr.PanelAction
import com.rafaelzen.vrplayer.vr.PanelHit
import com.rafaelzen.vrplayer.vr.PanelState
import com.rafaelzen.vrplayer.vr.VrRenderer
import kotlin.math.abs

/** Full-screen stereo player. The whole UI lives inside the GL scene. */
class VrPlayerActivity : AppCompatActivity(), VrRenderer.Listener {
    private lateinit var settings: Settings
    private lateinit var glView: GLSurfaceView
    private lateinit var tracker: HeadTracker
    private lateinit var renderer: VrRenderer
    private lateinit var player: ExoPlayer
    private lateinit var videoKey: String

    private val handler = Handler(Looper.getMainLooper())
    private var title = ""
    private var format = VideoFormat(Projection.FLAT, StereoLayout.MONO)
    private var swapEyes = false
    private var zoom = 1f
    private var videoSize = VideoSize.UNKNOWN
    private var errorText: String? = null

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val ticker = object : Runnable {
        override fun run() {
            pushState()
            handler.postDelayed(this, 500)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }
        settings = Settings(this)
        videoKey = uri.toString()
        title = intent.getStringExtra(EXTRA_TITLE) ?: displayName(uri)
        format = settings.savedFormat(videoKey) ?: VideoFormat.detect(title)
        swapEyes = settings.savedSwap(videoKey)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        @Suppress("DEPRECATION")
        tracker = HeadTracker(this) { windowManager.defaultDisplay.rotation }
        renderer = VrRenderer(tracker, this)
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
        }
        setContentView(glView)

        val dataSources: DataSource.Factory =
            if (uri.scheme == "smb") SmbDataSource.Factory(SmbServers(this)) else DefaultDataSource.Factory(this)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources))
            .build()
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
                applyToRenderer()
            }

            override fun onPlayerError(error: PlaybackException) {
                errorText = getString(R.string.error_prefix, error.cause?.message ?: error.errorCodeName)
                Toast.makeText(this@VrPlayerActivity, errorText, Toast.LENGTH_LONG).show()
                pushState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = pushState()
        })
        player.setMediaItem(MediaItem.fromUri(uri))
        val resumeAt = settings.savedPosition(videoKey)
        if (resumeAt > 0) player.seekTo(resumeAt)
        player.playWhenReady = true
        player.prepare()

        applyToRenderer()
    }

    override fun onResume() {
        super.onResume()
        if (!::player.isInitialized) return
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        glView.onResume()
        tracker.start()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        if (!::player.isInitialized) return
        handler.removeCallbacks(ticker)
        tracker.stop()
        glView.onPause()
        player.pause()
        savePosition()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::player.isInitialized) player.release()
    }

    private fun savePosition() {
        val duration = player.duration
        val position = player.currentPosition
        // Near the end means "watched": start from the beginning next time.
        val keep = duration > 0 && position > 5_000 && position < duration - 10_000
        settings.savePosition(videoKey, if (keep) position else 0)
    }

    // ---- Renderer callbacks (GL thread) -----------------------------------------------------

    override fun onVideoSurface(surface: Surface) {
        runOnUiThread { if (!isDestroyed) player.setVideoSurface(surface) }
    }

    override fun onPanelAction(hit: PanelHit) {
        runOnUiThread { if (!isDestroyed) handle(hit) }
    }

    // ---- Actions ----------------------------------------------------------------------------

    private fun handle(hit: PanelHit) {
        when (hit.action) {
            PanelAction.SEEK -> if (player.duration > 0) player.seekTo((player.duration * hit.fraction).toLong())
            PanelAction.REW_30 -> seekBy(-30_000)
            PanelAction.REW_10 -> seekBy(-10_000)
            PanelAction.FWD_10 -> seekBy(10_000)
            PanelAction.FWD_30 -> seekBy(30_000)
            PanelAction.PLAY_PAUSE -> togglePlay()
            PanelAction.PROJECTION -> setFormat(format.copy(projection = format.projection.next()))
            PanelAction.STEREO -> setFormat(format.copy(stereo = format.stereo.next()))
            PanelAction.SWAP_EYES -> {
                swapEyes = !swapEyes
                settings.saveSwap(videoKey, swapEyes)
            }
            PanelAction.ZOOM_OUT -> zoomBy(1 / ZOOM_STEP)
            PanelAction.ZOOM_IN -> zoomBy(ZOOM_STEP)
            PanelAction.RECENTER -> renderer.recenter()
            PanelAction.SEPARATION_MINUS -> settings.separation -= 1
            PanelAction.SEPARATION_PLUS -> settings.separation += 1
            PanelAction.LENS -> settings.lensLevel = (settings.lensLevel + 1) % Settings.LENS_LEVELS.size
            PanelAction.VR_MODE -> settings.vrMode = !settings.vrMode
            PanelAction.EXIT -> {
                finish()
                return
            }
        }
        applyToRenderer()
    }

    private fun togglePlay() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.isPlaying) player.pause() else player.play()
    }

    private fun seekBy(deltaMs: Long) {
        val max = if (player.duration > 0) player.duration else Long.MAX_VALUE
        player.seekTo((player.currentPosition + deltaMs).coerceIn(0, max))
        pushState()
    }

    private fun zoomBy(factor: Float) {
        zoom = (zoom * factor).coerceIn(0.4f, 3f)
        applyToRenderer()
    }

    private fun setFormat(newFormat: VideoFormat) {
        format = newFormat
        zoom = 1f
        settings.saveFormat(videoKey, newFormat)
    }

    private fun applyToRenderer() {
        val lens = Settings.LENS_LEVELS[settings.lensLevel]
        renderer.format = format
        renderer.swapEyes = swapEyes
        renderer.zoom = zoom
        renderer.vrMode = settings.vrMode
        renderer.separation = settings.separation * 0.005f
        renderer.lensK1 = lens.k1
        renderer.lensK2 = lens.k2
        renderer.videoAspect =
            VideoFormat.eyeAspect(videoSize.width, videoSize.height, format.stereo) * videoSize.pixelWidthHeightRatio
        pushState()
    }

    private fun pushState() {
        if (!::player.isInitialized) return
        renderer.panelState = PanelState(
            title = errorText ?: title,
            // Whole seconds, so the menu texture is only redrawn when the clock changes.
            positionMs = player.currentPosition / 1000 * 1000,
            durationMs = player.duration.coerceAtLeast(0),
            playing = player.isPlaying,
            projection = format.projection.label,
            stereo = format.stereo.label,
            swapEyes = swapEyes,
            zoom = zoom,
            separation = settings.separation,
            lens = Settings.LENS_LEVELS[settings.lensLevel].label,
            vrMode = settings.vrMode,
        )
    }

    // ---- Input ------------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                lastX = event.x; lastY = event.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(this).scaledTouchSlop
                if (!dragging && (abs(event.x - downX) > slop || abs(event.y - downY) > slop)) dragging = true
                if (dragging) renderer.drag(event.x - lastX, event.y - lastY)
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP -> if (!dragging) renderer.tap(event.x, event.y)
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> renderer.click()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_X -> togglePlay()
            KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> seekBy(-10_000)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekBy(10_000)
            KeyEvent.KEYCODE_DPAD_UP -> zoomBy(ZOOM_STEP)
            KeyEvent.KEYCODE_DPAD_DOWN -> zoomBy(1 / ZOOM_STEP)
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_R -> renderer.recenter()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { return it }
                }
            }
        }
        return uri.lastPathSegment ?: uri.toString()
    }

    companion object {
        const val EXTRA_TITLE = "title"
        private const val ZOOM_STEP = 1.15f
    }
}
