package com.rafaelzen.vrplayer.vr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextUtils
import android.text.TextPaint

enum class PanelAction {
    SEEK, REW_30, REW_10, PLAY_PAUSE, FWD_10, FWD_30,
    PROJECTION, STEREO, SWAP_EYES, ZOOM_OUT, ZOOM_IN,
    RECENTER, SEPARATION_MINUS, SEPARATION_PLUS, LENS, VR_MODE, EXIT,
}

/** Everything the panel shows. Immutable so it can be handed between threads. */
data class PanelState(
    val title: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val projection: String = "",
    val stereo: String = "",
    val swapEyes: Boolean = false,
    val zoom: Float = 1f,
    val separation: Int = 0,
    val lens: String = "",
    val vrMode: Boolean = true,
)

data class PanelHit(val action: PanelAction, val fraction: Float = 0f)

/** Layout and hit-testing of the in-VR menu, in bitmap pixel space. */
class PanelLayout {
    /** Plain rectangle, so the layout can be tested without the Android framework. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val centerX: Float get() = (left + right) / 2
        val centerY: Float get() = (top + bottom) / 2
        fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
    }

    class Button(val action: PanelAction, val rect: Box)

    val seekBar = Box(40f, 112f, WIDTH - 40f, 152f)
    val buttons: List<Button>

    init {
        val list = ArrayList<Button>()
        fun row(top: Float, vararg actions: PanelAction) {
            val gap = 12f
            val w = (WIDTH - 80f - gap * (actions.size - 1)) / actions.size
            actions.forEachIndexed { i, a ->
                val left = 40f + i * (w + gap)
                list += Button(a, Box(left, top, left + w, top + 78f))
            }
        }
        row(176f, PanelAction.REW_30, PanelAction.REW_10, PanelAction.PLAY_PAUSE, PanelAction.FWD_10, PanelAction.FWD_30)
        row(266f, PanelAction.PROJECTION, PanelAction.STEREO, PanelAction.SWAP_EYES, PanelAction.ZOOM_OUT, PanelAction.ZOOM_IN)
        row(356f, PanelAction.RECENTER, PanelAction.SEPARATION_MINUS, PanelAction.SEPARATION_PLUS, PanelAction.LENS, PanelAction.VR_MODE, PanelAction.EXIT)
        buttons = list
    }

    /** @param u,v position on the panel, 0..1 from the top-left corner. */
    fun hitTest(u: Float, v: Float): PanelHit? {
        if (u !in 0f..1f || v !in 0f..1f) return null
        val x = u * WIDTH
        val y = v * HEIGHT
        // The seek bar gets a taller hit area than it is drawn; it is hard to hold a gaze on.
        if (x >= seekBar.left && x <= seekBar.right && y >= seekBar.top - 14f && y <= seekBar.bottom + 14f) {
            return PanelHit(PanelAction.SEEK, ((x - seekBar.left) / seekBar.width).coerceIn(0f, 1f))
        }
        return buttons.firstOrNull { it.rect.contains(x, y) }?.let { PanelHit(it.action) }
    }

    companion object {
        const val WIDTH = 1024
        const val HEIGHT = 456
    }
}

/** Paints the menu into a bitmap that the renderer uploads as a texture. */
class ControlPanel {
    val layout = PanelLayout()
    val bitmap: Bitmap = Bitmap.createBitmap(PanelLayout.WIDTH, PanelLayout.HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun draw(state: PanelState, hover: PanelAction?) {
        bitmap.eraseColor(Color.TRANSPARENT)
        fill.color = 0xE6101820.toInt()
        canvas.drawRoundRect(0f, 0f, PanelLayout.WIDTH.toFloat(), PanelLayout.HEIGHT.toFloat(), 28f, 28f, fill)

        text.textSize = 30f
        text.textAlign = Paint.Align.LEFT
        val time = "${formatTime(state.positionMs)} / ${formatTime(state.durationMs)}"
        val timeWidth = text.measureText(time)
        val title = TextUtils.ellipsize(state.title, text, PanelLayout.WIDTH - 120f - timeWidth, TextUtils.TruncateAt.MIDDLE)
        canvas.drawText(title, 0, title.length, 40f, 70f, text)
        text.textAlign = Paint.Align.RIGHT
        canvas.drawText(time, PanelLayout.WIDTH - 40f, 70f, text)

        val bar = layout.seekBar
        fill.color = if (hover == PanelAction.SEEK) 0xFF546E7A.toInt() else 0xFF37474F.toInt()
        canvas.drawRoundRect(bar.left, bar.top, bar.right, bar.bottom, 20f, 20f, fill)
        if (state.durationMs > 0) {
            val f = (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            fill.color = 0xFF4FC3F7.toInt()
            canvas.drawRoundRect(bar.left, bar.top, bar.left + bar.width * f, bar.bottom, 20f, 20f, fill)
        }

        text.textAlign = Paint.Align.CENTER
        for (b in layout.buttons) {
            fill.color = if (b.action == hover) 0xFF4FC3F7.toInt() else 0xFF263238.toInt()
            canvas.drawRoundRect(b.rect.left, b.rect.top, b.rect.right, b.rect.bottom, 16f, 16f, fill)
            text.color = if (b.action == hover) Color.BLACK else Color.WHITE
            val label = label(b.action, state)
            text.textSize = 28f
            while (text.measureText(label) > b.rect.width - 12f && text.textSize > 14f) text.textSize -= 1f
            canvas.drawText(label, b.rect.centerX, b.rect.centerY + text.textSize * 0.35f, text)
        }
        text.color = Color.WHITE
    }

    private fun label(action: PanelAction, s: PanelState): String = when (action) {
        PanelAction.SEEK -> ""
        PanelAction.REW_30 -> "« 30s"
        PanelAction.REW_10 -> "‹ 10s"
        PanelAction.PLAY_PAUSE -> if (s.playing) "Pausar" else "Reproduzir"
        PanelAction.FWD_10 -> "10s ›"
        PanelAction.FWD_30 -> "30s »"
        PanelAction.PROJECTION -> "Proj: ${s.projection}"
        PanelAction.STEREO -> "3D: ${s.stereo}"
        PanelAction.SWAP_EYES -> if (s.swapEyes) "Olhos: D/E" else "Olhos: E/D"
        PanelAction.ZOOM_OUT -> "Zoom −"
        PanelAction.ZOOM_IN -> "Zoom + (%.1fx)".format(s.zoom)
        PanelAction.RECENTER -> "Centralizar"
        PanelAction.SEPARATION_MINUS -> "Sep. −"
        PanelAction.SEPARATION_PLUS -> "Sep. + (${s.separation})"
        PanelAction.LENS -> "Lente: ${s.lens}"
        PanelAction.VR_MODE -> if (s.vrMode) "Modo: VR" else "Modo: 2D"
        PanelAction.EXIT -> "Sair"
    }

    companion object {
        fun formatTime(ms: Long): String {
            val total = (ms.coerceAtLeast(0) / 1000)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}
