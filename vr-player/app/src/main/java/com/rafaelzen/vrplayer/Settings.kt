package com.rafaelzen.vrplayer

import android.content.Context

/** Viewer preferences plus what we remember about each video. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var vrMode: Boolean
        get() = prefs.getBoolean("vrMode", true)
        set(v) = prefs.edit().putBoolean("vrMode", v).apply()

    /** Horizontal shift of each eye image, in steps of 0.5 % of the eye width. */
    var separation: Int
        get() = prefs.getInt("separation", 0)
        set(v) = prefs.edit().putInt("separation", v.coerceIn(-SEPARATION_MAX, SEPARATION_MAX)).apply()

    /** Index into [LENS_LEVELS]. */
    var lensLevel: Int
        get() = prefs.getInt("lens", 2).coerceIn(0, LENS_LEVELS.lastIndex)
        set(v) = prefs.edit().putInt("lens", v).apply()

    fun savedFormat(key: String): VideoFormat? = VideoFormat.decode(prefs.getString("fmt:$key", null))
    fun saveFormat(key: String, format: VideoFormat) = prefs.edit().putString("fmt:$key", format.encode()).apply()

    fun savedSwap(key: String): Boolean = prefs.getBoolean("swap:$key", false)
    fun saveSwap(key: String, swap: Boolean) = prefs.edit().putBoolean("swap:$key", swap).apply()

    fun savedPosition(key: String): Long = prefs.getLong("pos:$key", 0)
    fun savePosition(key: String, positionMs: Long) = prefs.edit().putLong("pos:$key", positionMs).apply()

    class LensLevel(val label: String, val k1: Float, val k2: Float)

    companion object {
        const val SEPARATION_MAX = 20
        val LENS_LEVELS = listOf(
            LensLevel("desl.", 0f, 0f),
            LensLevel("fraca", 0.12f, 0.02f),
            LensLevel("média", 0.22f, 0.05f),
            LensLevel("forte", 0.34f, 0.10f),
        )
    }
}
