package com.rafaelzen.vrplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoFormatTest {
    private fun fmt(p: Projection, s: StereoLayout) = VideoFormat(p, s)

    @Test fun plainVideoIsFlatMono() =
        assertEquals(fmt(Projection.FLAT, StereoLayout.MONO), VideoFormat.detect("Ferias 2024.mp4"))

    @Test fun vr180DefaultsToSideBySide() =
        assertEquals(fmt(Projection.DOME_180, StereoLayout.SIDE_BY_SIDE), VideoFormat.detect("show_180.mp4"))

    @Test fun explicitLayoutsAreRead() {
        assertEquals(fmt(Projection.DOME_180, StereoLayout.SIDE_BY_SIDE), VideoFormat.detect("clip_180x180_3dh_LR.mp4"))
        assertEquals(fmt(Projection.SPHERE_360, StereoLayout.OVER_UNDER), VideoFormat.detect("tour-360-TB.mkv"))
        assertEquals(fmt(Projection.SPHERE_360, StereoLayout.MONO), VideoFormat.detect("tour_360.mp4"))
        assertEquals(fmt(Projection.FLAT, StereoLayout.SIDE_BY_SIDE), VideoFormat.detect("Filme.3D.HSBS.1080p.mkv"))
        assertEquals(fmt(Projection.DOME_180, StereoLayout.MONO), VideoFormat.detect("clip_180_mono.mp4"))
    }

    @Test fun resolutionsAreNotMistakenForAngles() {
        assertEquals(Projection.FLAT, VideoFormat.detect("movie_3600kbps_1080p.mp4").projection)
        assertEquals(Projection.FLAT, VideoFormat.detect("IMG_1802.mp4").projection)
    }

    @Test fun onlyTheFileNameCounts() =
        assertEquals(Projection.FLAT, VideoFormat.detect("smb://nas/videos_360/sbs/normal.mp4").projection)

    @Test fun encodeRoundTrips() {
        for (p in Projection.entries) for (s in StereoLayout.entries) {
            assertEquals(fmt(p, s), VideoFormat.decode(fmt(p, s).encode()))
        }
        assertNull(VideoFormat.decode("nonsense"))
        assertNull(VideoFormat.decode(null))
    }

    @Test fun eyeAspectHandlesFullAndHalfPacking() {
        assertEquals(16f / 9f, VideoFormat.eyeAspect(1920, 1080, StereoLayout.MONO), 1e-4f)
        // Half-SBS: each eye is squeezed, the frame ratio is the real one.
        assertEquals(16f / 9f, VideoFormat.eyeAspect(1920, 1080, StereoLayout.SIDE_BY_SIDE), 1e-4f)
        // Full-SBS: two 16:9 pictures next to each other.
        assertEquals(16f / 9f, VideoFormat.eyeAspect(3840, 1080, StereoLayout.SIDE_BY_SIDE), 1e-4f)
        assertEquals(16f / 9f, VideoFormat.eyeAspect(1920, 2160, StereoLayout.OVER_UNDER), 1e-4f)
        assertEquals(16f / 9f, VideoFormat.eyeAspect(1920, 1080, StereoLayout.OVER_UNDER), 1e-4f)
        assertEquals(16f / 9f, VideoFormat.eyeAspect(0, 0, StereoLayout.MONO), 1e-4f)
    }
}
