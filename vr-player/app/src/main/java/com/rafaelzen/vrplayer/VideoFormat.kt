package com.rafaelzen.vrplayer

/** How the picture is wrapped around the viewer. */
enum class Projection(val label: String) {
    FLAT("Tela"),
    DOME_180("180°"),
    SPHERE_360("360°");

    fun next(): Projection = entries[(ordinal + 1) % entries.size]
}

/** How the two eye images are packed in one frame. */
enum class StereoLayout(val label: String) {
    MONO("2D"),
    SIDE_BY_SIDE("SBS"),
    OVER_UNDER("OU");

    fun next(): StereoLayout = entries[(ordinal + 1) % entries.size]
}

data class VideoFormat(val projection: Projection, val stereo: StereoLayout) {

    /** Compact form used to remember the user's choice per video. */
    fun encode(): String = "${projection.name}/${stereo.name}"

    companion object {
        private val is360 = Regex("(?<!\\d)360(?!\\d)")
        private val is180 = Regex("(?<!\\d)180(?!\\d)|fisheye|vr180")
        private val sbsTokens = setOf("sbs", "hsbs", "fsbs", "lr", "rl", "3dh", "sidebyside", "halfsbs")
        private val ouTokens = setOf("ou", "hou", "tb", "bt", "3dv", "overunder", "topbottom", "tab", "htab")
        private val monoTokens = setOf("mono", "2d")

        /**
         * Guesses the format from the file name, following the naming conventions most
         * VR players share (e.g. "clip_180_sbs.mp4", "movie_360_TB.mkv", "film.3DH.mp4").
         */
        fun detect(name: String): VideoFormat {
            val lower = name.substringAfterLast('/').lowercase()
            val tokens = lower.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()

            val projection = when {
                is360.containsMatchIn(lower) -> Projection.SPHERE_360
                is180.containsMatchIn(lower) -> Projection.DOME_180
                else -> Projection.FLAT
            }
            val stereo = when {
                tokens.any { it in monoTokens } -> StereoLayout.MONO
                tokens.any { it in sbsTokens } -> StereoLayout.SIDE_BY_SIDE
                tokens.any { it in ouTokens } -> StereoLayout.OVER_UNDER
                // VR180 footage is stereoscopic side-by-side in practice.
                projection == Projection.DOME_180 -> StereoLayout.SIDE_BY_SIDE
                else -> StereoLayout.MONO
            }
            return VideoFormat(projection, stereo)
        }

        fun decode(value: String?): VideoFormat? {
            val parts = value?.split('/') ?: return null
            if (parts.size != 2) return null
            val p = Projection.entries.firstOrNull { it.name == parts[0] } ?: return null
            val s = StereoLayout.entries.firstOrNull { it.name == parts[1] } ?: return null
            return VideoFormat(p, s)
        }

        /**
         * Aspect ratio (width / height) of what one eye should see on a flat screen.
         * Half-width SBS and half-height OU are squeezed, so the full frame ratio is the real one.
         */
        fun eyeAspect(width: Int, height: Int, stereo: StereoLayout): Float {
            if (width <= 0 || height <= 0) return 16f / 9f
            val full = width.toFloat() / height
            return when (stereo) {
                StereoLayout.MONO -> full
                StereoLayout.SIDE_BY_SIDE -> if (full / 2f < 1.2f) full else full / 2f
                StereoLayout.OVER_UNDER -> if (full * 2f > 2.6f) full else full * 2f
            }
        }
    }
}
