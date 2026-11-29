package com.rafaelzen.vrzen

import com.rafaelzen.vrzen.library.LocalMedia
import com.rafaelzen.vrzen.library.MediaEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalMediaTest {
    private fun entry(name: String, folder: String, video: Boolean, date: Long) =
        MediaEntry(null, name, video, 0, date, folder.hashCode().toString(), folder)

    @Test fun groupsByFolderSortedByNameWithNewestFirst() {
        val folders = LocalMedia.group(
            listOf(
                entry("a.mp4", "VR", true, 10),
                entry("foto.jpg", "Camera", false, 5),
                entry("b.mp4", "VR", true, 30),
                entry("pano_360.jpg", "VR", false, 20),
                entry("clip.mp4", "camera2", true, 1),
            )
        )
        assertEquals(listOf("Camera", "camera2", "VR"), folders.map { it.name })
        val vr = folders[2]
        assertEquals(listOf("b.mp4", "pano_360.jpg", "a.mp4"), vr.items.map { it.name })
        assertEquals(2, vr.videoCount)
        assertEquals(1, vr.imageCount)
    }

    @Test fun foldersWithTheSameNameButDifferentIdsStaySeparate() {
        val a = MediaEntry(null, "x.mp4", true, 0, 1, "1", "Download")
        val b = MediaEntry(null, "y.mp4", true, 0, 2, "2", "Download")
        assertEquals(2, LocalMedia.group(listOf(a, b)).size)
    }
}
